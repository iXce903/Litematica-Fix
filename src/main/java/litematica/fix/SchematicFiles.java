package litematica.fix;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.CRC32C;
import java.util.zip.CheckedInputStream;
import java.util.zip.GZIPInputStream;

/** Only raw file bytes cross threads. Never retain a world, registry or editable schematic. */
public final class SchematicFiles {
    private static final int BUFFER = 64 * 1024;
    private static final int MAX_ENTRY = 32 * 1024 * 1024;
    private static final int CAPACITY = 2 * MAX_ENTRY;
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Litematica Fix file reader").priority(Thread.MIN_PRIORITY).factory());
    private static final LinkedHashMap<Path, Entry> CACHE = new LinkedHashMap<>();
    private static volatile long session;
    private static int bytes;

    private record Stamp(long size, FileTime modified, Object fileKey) {
        static Stamp of(Path file) throws IOException {
            var info = Files.readAttributes(file, BasicFileAttributes.class);
            return new Stamp(info.size(), info.lastModifiedTime(), info.fileKey());
        }
    }
    private record Entry(Stamp stamp, long checksum, byte[] data) {}

    private SchematicFiles() {}

    public static synchronized void clear() {
        session++;
        CACHE.clear();
        bytes = 0;
    }

    public static void prepare(List<Path> files) {
        long token = session;
        READER.execute(() -> {
            for (Path path : files) {
                if (token != session) return;
                try {
                    prefetch(path.toAbsolutePath().normalize(), token);
                } catch (IOException | SecurityException ignored) {
                    // Optional read. Report errors only through Litematica's normal load.
                }
            }
        });
    }

    private static void prefetch(Path path, long token) throws IOException {
        var stamp = Stamp.of(path);
        if (stamp.size < 256 * 1024 || stamp.size > MAX_ENTRY) return;
        synchronized (SchematicFiles.class) {
            Entry old = CACHE.get(path);
            if (old != null && old.stamp.equals(stamp)) return;
        }
        var checksum = new CRC32C();
        byte[] data;
        try (var raw = new CheckedInputStream(Files.newInputStream(path), checksum);
             var gzip = new GZIPInputStream(raw, BUFFER)) {
            data = gzip.readNBytes(MAX_ENTRY + 1);
        }
        if (data.length > MAX_ENTRY || !stamp.equals(Stamp.of(path))) return;
        synchronized (SchematicFiles.class) {
            if (session != token) return;
            Entry old = CACHE.remove(path);
            if (old != null) bytes -= old.data.length;
            while (bytes + data.length > CAPACITY || CACHE.size() >= 16) {
                bytes -= CACHE.pollFirstEntry().getValue().data.length;
            }
            CACHE.put(path, new Entry(stamp, checksum.getValue(), data));
            bytes += data.length;
        }
    }

    public static InputStream open(Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        Entry entry;
        synchronized (SchematicFiles.class) {
            entry = CACHE.remove(path);
            if (entry != null) bytes -= entry.data.length;
        }
        // A schematic editor may preserve both timestamp and file length.
        if (entry != null && entry.stamp.equals(Stamp.of(path))) {
            var checksum = new CRC32C();
            try (var raw = new CheckedInputStream(Files.newInputStream(path), checksum)) {
                raw.transferTo(OutputStream.nullOutputStream());
            }
            if (entry.checksum == checksum.getValue()) return new ByteArrayInputStream(entry.data);
        }
        var raw = new PushbackInputStream(Files.newInputStream(path), 2);
        try {
            byte[] header = raw.readNBytes(2);
            raw.unread(header);
            if (header.length == 2 && header[0] == 0x1f && header[1] == (byte) 0x8b)
                return new GZIPInputStream(raw, BUFFER);
            return raw; // Litematica also accepts uncompressed NBT.
        } catch (IOException e) {
            raw.close();
            throw e;
        }
    }
}
