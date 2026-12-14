package litematica.fix;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

/** Run without Minecraft. Wait for the single worker before checking each entry. */
public final class SchematicFilesTest {
    private static void write(Path file, byte[] data) throws Exception {
        try (var out = new GZIPOutputStream(Files.newOutputStream(file))) {
            out.write(data);
        }
    }

    private static void waitForReader() throws Exception {
        var field = SchematicFiles.class.getDeclaredField("READER");
        field.setAccessible(true);
        ((ExecutorService) field.get(null)).submit(() -> {}).get(30, TimeUnit.SECONDS);
    }

    private static void check(Path file, byte[] expected, boolean cached) throws Exception {
        try (var in = SchematicFiles.open(file)) {
            if ((in instanceof ByteArrayInputStream) != cached) throw new AssertionError("Cache hit expected=" + cached);
            if (!Arrays.equals(expected, in.readAllBytes())) throw new AssertionError("Wrong file contents");
        }
    }

    private static void checkLongs(byte[] data) throws Exception {
        for (int offset = 0; offset < 8; offset++) {
            try (var in = new SchematicInput(new ByteArrayInputStream(data));
                 var ref = new DataInputStream(new ByteArrayInputStream(data))) {
                in.readFully(new byte[offset]);
                ref.skipNBytes(offset);
                while (ref.available() >= 12) {
                    if (in.readLong() != ref.readLong()) throw new AssertionError("Wrong long at offset " + offset);
                }
                if (in.readInt() != ref.readInt()) throw new AssertionError("Wrong position");
                try {
                    in.readLong();
                    throw new AssertionError("Expected truncated long");
                } catch (EOFException expected) { }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        var file = Files.createTempFile("litematica-test", ".litematic");
        try {
            var data = new byte[1024 * 1024];
            new Random(42).nextBytes(data);
            checkLongs(data);
            Files.write(file, data);
            check(file, data, false);
            write(file, data);
            check(file, data, false);
            SchematicFiles.prepare(List.of(file));
            waitForReader();
            check(file, data, true);
            check(file, data, false);
            SchematicFiles.prepare(List.of(file));
            waitForReader();
            var time = Files.getLastModifiedTime(file);
            long length = Files.size(file);
            data[199] ^= 1;
            write(file, data);
            Files.setLastModifiedTime(file, time);
            if (Files.size(file) != length) throw new AssertionError("Test requires same size");
            check(file, data, false);
            SchematicFiles.prepare(List.of(file));
            SchematicFiles.clear();
            waitForReader();
            check(file, data, false);
            data = new byte[33 * 1024 * 1024];
            var prefix = new byte[1024 * 1024];
            new Random(23).nextBytes(prefix);
            System.arraycopy(prefix, 0, data, 0, prefix.length);
            write(file, data);
            SchematicFiles.prepare(List.of(file));
            waitForReader();
            check(file, data, false);
            System.out.println("FILE_TEST PASS: long boundaries and EOF, cold read, one-shot hit, same-stamp edit, clear, oversized entry");
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
