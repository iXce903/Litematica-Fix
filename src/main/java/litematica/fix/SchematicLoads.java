package litematica.fix;

import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.data.SchematicHolder;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.conversion.SchematicConversionMaps;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.util.DataFixerMode;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.Message.MessageType;
import fi.dy.masa.malilib.util.InfoUtils;
import fi.dy.masa.malilib.util.data.tag.CompoundData;
import fi.dy.masa.malilib.util.data.tag.ListData;
import fi.dy.masa.malilib.util.data.tag.util.SizeTracker;
import java.io.FilterInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.slf4j.LoggerFactory;

/** File and NBT workers never publish a partial schematic or touch the live world. */
public final class SchematicLoads {
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Litematica Fix load").factory());
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("Litematica Fix");
    private static final int MIN_TILES = 128;
    private static volatile TileConversions cache = new TileConversions();
    private static volatile Request pending;
    private static final ThreadLocal<Prepared> CURRENT = new ThreadLocal<>();

    private SchematicLoads() {}

    private record Request(Path file, BlockPos origin, boolean enabled) {}
    private record Prepared(Path file, CompoundData data, int version,
                            Map<CompoundData, CompoundData> tiles, Map<ListData, ListData> lists) {}

    public static void worldChanged(boolean resetCache) {
        pending = null;
        if (resetCache) cache = new TileConversions();
    }

    public static boolean start(Path file) {
        var mc = Minecraft.getInstance();
        if (!mc.isSameThread() || mc.level == null || mc.player == null || !file.toString().endsWith(".litematic"))
            return false;
        if (pending != null) {
            InfoUtils.showGuiOrInGameMessage(MessageType.INFO, "litematica_fix.load.busy", pending.file.getFileName());
            return true;
        }
        var origin = DataManager.getCreatePlacementOnLoad() ? mc.player.blockPosition().immutable() : null;
        var request = new Request(file.toAbsolutePath().normalize(), origin, !GuiBase.isShiftDown());
        pending = request;
        InfoUtils.showGuiOrInGameMessage(MessageType.INFO, "litematica_fix.load.start", file.getFileName());
        CompletableFuture.supplyAsync(() -> read(request), READER)
                .thenComposeAsync(data -> prepare(request, data), mc)
                .handleAsync((prepared, error) -> {
                    finish(request, prepared, error);
                    return null;
                }, mc).exceptionally(error -> {
                    LOG.error("Could not publish schematic {}", request.file, error);
                    return null;
                });
        return true;
    }

    private static CompoundData read(Request request) {
        if (pending != request) throw new CancellationException();
        try (var in = new SchematicInput(new FilterInputStream(SchematicFiles.open(request.file)) {
            @Override public int read(byte[] bytes, int off, int len) throws IOException {
                if (pending != request) throw new CancellationException();
                return super.read(bytes, off, len);
            }
        })) {
            // DataFileUtils reports malformed files via GUI callbacks on the caller thread.
            if (in.readUnsignedByte() != 10) throw new IOException("Expected compound NBT root");
            in.readUTF();
            return CompoundData.read(in, 0, new SizeTracker(1L << 31));
        } catch (IOException e) {
            throw new CompletionException(e);
        }
    }

    private static CompletableFuture<Prepared> prepare(Request request, CompoundData data) {
        if (pending != request || data == null) return CompletableFuture.completedFuture(null);
        int floor = Configs.Generic.DATAFIXER_DEFAULT_SCHEMA.getIntegerValue();
        int version = Math.max(floor, data.getIntOrDefault("MinecraftDataVersion", floor));
        int format = data.getIntOrDefault("Version", 0);
        if (!TileConversions.SUPPORTED || format < 2 || format > 7 || version >= LitematicaSchematic.MINECRAFT_DATA_VERSION
                || DataFixerMode.getEffectiveSchema(version) == null) {
            return CompletableFuture.completedFuture(new Prepared(request.file, data, version, Map.of(), Map.of()));
        }
        var session = cache;
        return CompletableFuture.supplyAsync(() -> {
            var input = new ArrayList<CompoundData>(TileConversions.WINDOW);
            var converted = new IdentityHashMap<CompoundData, CompoundData>();
            var lists = new IdentityHashMap<ListData, ListData>();
            var regions = data.getCompound("Regions");
            for (var name : regions.getKeys()) {
                if (pending != request) throw new CancellationException();
                var region = regions.getCompound(name);
                convertList(request, lists, region.getList("Entities"), version, false);
                if (format >= 5 && version >= 1631)
                    convertList(request, lists, region.getList("BlockStatePalette"), version, true);
                var list = region.getList("TileEntities");
                for (int i = 0; i < list.size(); i++) {
                    if ((i & 63) == 0 && pending != request) throw new CancellationException();
                    input.add(list.getCompoundAt(i));
                    if (input.size() == TileConversions.WINDOW) {
                        session.prepare(input, version, () -> pending != request, converted);
                        input.clear();
                    }
                }
            }
            session.prepare(input, version, () -> pending != request, converted);
            return new Prepared(request.file, data, version, converted, lists);
        }, READER).exceptionally(error -> {
            Throwable cause = error instanceof CompletionException ? error.getCause() : error;
            if (pending != request || cause instanceof Error && !(cause instanceof LinkageError))
                throw new CompletionException(cause);
            LOG.warn("Using original conversion with already parsed NBT", cause);
            return new Prepared(request.file, data, version, Map.of(), Map.of());
        });
    }

    // Transform private NBT only. The client still resolves the palette against its registries.
    private static void convertList(Request request, Map<ListData, ListData> lists, ListData input,
                                    int version, boolean palette) {
        if (input.size() == 0) return;
        var result = new ListData();
        for (int i = 0; i < input.size(); i++) {
            if ((i & 63) == 0 && pending != request) throw new CancellationException();
            var source = input.getCompoundAt(i).copy();
            result.add(palette ? SchematicConversionMaps.updateBlockStates(source, version)
                    : SchematicConversionMaps.updateEntity(source, version));
        }
        lists.put(input, result);
    }

    public static ListData preparedList(ListData raw, int version) {
        var prepared = CURRENT.get();
        return prepared == null || prepared.version != version ? null : prepared.lists.get(raw);
    }

    private static void finish(Request request, Prepared prepared, Throwable error) {
        if (pending != request) return;
        pending = null;
        if (error != null || prepared == null) {
            LOG.error("Could not read schematic {}", request.file, error);
            InfoUtils.showGuiOrInGameMessage(MessageType.ERROR, "litematica.error.schematic_load.cant_read_file", request.file.getFileName());
            return;
        }
        // Run upstream validation, palette/registry resolution and placement on the client.
        var file = request.file;
        LitematicaSchematic schematic;
        try {
            CURRENT.set(prepared);
            schematic = LitematicaSchematic.createFromFile(file.getParent(), file.getFileName().toString());
        } catch (RuntimeException ex) {
            LOG.error("Could not load schematic", ex);
            InfoUtils.showGuiOrInGameMessage(MessageType.ERROR, "litematica.error.schematic_load.cant_read_file", file.getFileName());
            return;
        } finally {
            CURRENT.remove();
        }
        if (schematic == null) return;
        boolean loaded = false;
        try {
            SchematicHolder.getInstance().addSchematic(schematic, true);
            loaded = true;
            if (request.origin != null) {
                var manager = DataManager.getSchematicPlacementManager();
                var placement = SchematicPlacement.createFor(schematic, request.origin, schematic.getMetadata().getName(),
                        request.enabled, request.enabled);
                manager.addSchematicPlacement(placement, true);
                if (!manager.getAllSchematicsPlacements().contains(placement))
                    throw new IllegalStateException("Placement was not added");
                manager.setSelectedSchematicPlacement(placement);
            }
        } catch (RuntimeException | LinkageError ex) {
            LOG.error("Could not finish loading {}", file, ex);
            InfoUtils.showGuiOrInGameMessage(MessageType.ERROR, loaded ? "litematica_fix.load.placement_failed" :
                    "litematica.error.schematic_load.cant_read_file", file.getFileName());
            return;
        }
        InfoUtils.showGuiOrInGameMessage(MessageType.SUCCESS, "litematica.info.schematic_load.schematic_loaded", file.getFileName());
    }

    public static CompoundData preparedFile(Path file) {
        var prepared = CURRENT.get();
        return prepared != null && prepared.file.equals(file.toAbsolutePath().normalize()) ? prepared.data : null;
    }

    // Called only after Litematica has checked its schema and applied its configured version floor.
    public static Map<BlockPos, CompoundData> convert(Map<BlockPos, CompoundData> raw, int version) {
        var prepared = CURRENT.get();
        if (prepared != null) {
            return prepared.version == version && !prepared.tiles.isEmpty()
                    ? TileConversions.assemble(raw, prepared.tiles) : null;
        }
        if (!TileConversions.SUPPORTED || raw.size() < MIN_TILES) return null;
        // Synchronous callers (including dimension restore) require a complete return value.
        try {
            return cache.restore(raw, version);
        } catch (RuntimeException | LinkageError ex) {
            LOG.warn("Parallel conversion failed, using upstream conversion", ex);
            return null;
        }
    }
}
