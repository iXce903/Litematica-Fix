package litematica.fix;

import fi.dy.masa.litematica.schematic.conversion.SchematicConversionMaps;
import fi.dy.masa.malilib.util.data.tag.CompoundData;
import fi.dy.masa.malilib.util.data.tag.util.SizeTracker;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;

/** A session owns only serialized NBT. Never share editable tags between placements. */
final class TileConversions {
    // Older releases have different id normalization and retain empty tags.
    static final boolean SUPPORTED = hasModernConversion();

    private static boolean hasModernConversion() {
        try {
            SchematicConversionMaps.class.getMethod("checkForIdTag", CompoundData.class, int.class);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static final int THREADS = Math.clamp(Runtime.getRuntime().availableProcessors() / 3, 1, 4);
    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(THREADS,
            Thread.ofPlatform().daemon().name("Litematica Fix conversion-", 1).priority(4).factory());
    private static final int MAX_BYTES = 24 << 20;
    private static final int MAX_ENTRIES = 32768;
    private final LinkedHashMap<Key, byte[]> cache = new LinkedHashMap<>(256, .75f, true);
    private int bytes;

    private record Key(int version, ByteBuffer tag) {}

    private synchronized byte[] find(Key key) {
        return cache.get(key);
    }

    private synchronized void remember(Key key, byte[] value) {
        long weight = (long) key.tag.remaining() + value.length;
        if (weight > MAX_BYTES / 8 || cache.putIfAbsent(key, value) != null) return;
        bytes += weight;
        while (bytes > MAX_BYTES || cache.size() > MAX_ENTRIES) {
            var oldest = cache.pollFirstEntry();
            bytes -= oldest.getKey().tag.remaining() + oldest.getValue().length;
        }
    }

    private static byte[] encode(CompoundData tag) throws IOException {
        var out = new ByteArrayOutputStream();
        tag.write(new DataOutputStream(out));
        return out.toByteArray();
    }

    // Only modern, position-independent vanilla inventories and comparators can
    // share a template. Keep all nested positions, components, loot and item data.
    private static boolean template(CompoundData tag, int version) {
        if (version < 3837 || !tag.contains("x", 3) || !tag.contains("y", 3) || !tag.contains("z", 3)) return false;
        return switch (tag.getStringOrDefault("id", "")) {
            case "minecraft:hopper", "minecraft:chest", "minecraft:barrel", "minecraft:dropper",
                 "minecraft:dispenser", "minecraft:comparator", "minecraft:shulker_box" -> true;
            default -> false;
        };
    }

    private CompoundData convert(CompoundData source, int version) throws IOException {
        var input = source.copy();
        boolean shared = template(input, version);
        int x = 0, y = 0, z = 0;
        if (shared) {
            x = input.getInt("x");
            y = input.getInt("y");
            z = input.getInt("z");
            input.putInt("x", 0).putInt("y", 0).putInt("z", 0);
        }
        var key = new Key(version, ByteBuffer.wrap(encode(input)));
        if (shared) input.putInt("x", x).putInt("y", y).putInt("z", z);
        byte[] hit = find(key);
        if (hit != null) {
            var tag = CompoundData.read(new DataInputStream(new ByteArrayInputStream(hit)), 0, new SizeTracker(1L << 31));
            if (shared) tag.putInt("x", x).putInt("y", y).putInt("z", z);
            return tag;
        }
        var checked = SchematicConversionMaps.checkForIdTag(input, version);
        var result = SchematicConversionMaps.updateBlockEntity(checked, version);
        // Upstream returns the input itself on conversion failure. Do not memoize failures.
        if (result == checked) throw new IOException("Block entity conversion fell back to source data");
        if (!shared || (template(result, version) && result.getInt("x") == x &&
                result.getInt("y") == y && result.getInt("z") == z)) remember(key, encode(result));
        return result;
    }

    // Bound transient arrays even for a single enormous region. The result is handed
    // to the client only after every batch succeeds.
    static final int WINDOW = 2048;

    void prepare(List<CompoundData> input, int version, BooleanSupplier cancelled,
                 Map<CompoundData, CompoundData> result) {
        if (input.isEmpty()) return;
        if (input.size() > WINDOW) throw new IllegalArgumentException("Conversion window exceeded");
        var output = new CompoundData[input.size()];
        var cursor = new AtomicInteger();
        var jobs = new CompletableFuture<?>[Math.min(THREADS, (input.size() + 63) / 64)];
        for (int i = 0; i < jobs.length; i++) {
            jobs[i] = CompletableFuture.runAsync(() -> {
                for (int from; (from = cursor.getAndAdd(64)) < input.size();) {
                    if (cancelled.getAsBoolean()) throw new CancellationException();
                    for (int j = from; j < Math.min(from + 64, input.size()); j++) {
                        try {
                            output[j] = convert(input.get(j), version);
                        } catch (IOException ex) {
                            throw new CompletionException(ex);
                        }
                    }
                }
            }, WORKERS);
        }
        CompletableFuture.allOf(jobs).join();
        for (int i = 0; i < output.length; i++) result.put(input.get(i), output[i]);
    }

    Map<BlockPos, CompoundData> restore(Map<BlockPos, CompoundData> raw, int version) {
        var input = new ArrayList<CompoundData>(WINDOW);
        var converted = new java.util.IdentityHashMap<CompoundData, CompoundData>(raw.size());
        for (var tag : raw.values()) {
            input.add(tag);
            if (input.size() == WINDOW) {
                prepare(input, version, () -> false, converted);
                input.clear();
            }
        }
        prepare(input, version, () -> false, converted);
        return assemble(raw, converted);
    }

    static Map<BlockPos, CompoundData> assemble(Map<BlockPos, CompoundData> raw,
                                                 Map<CompoundData, CompoundData> converted) {
        var result = new HashMap<BlockPos, CompoundData>();
        for (var entry : raw.entrySet()) {
            var tile = converted.get(entry.getValue());
            if (tile == null) return null;
            if (!tile.isEmpty()) result.put(entry.getKey(), tile);
        }
        return result;
    }
}
