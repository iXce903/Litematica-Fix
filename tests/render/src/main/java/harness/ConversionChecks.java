package harness;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.data.SchematicHolder;
import fi.dy.masa.litematica.gui.GuiSchematicLoad;
import fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.button.IButtonActionListener;
import fi.dy.masa.malilib.gui.widgets.WidgetFileBrowserBase.DirectoryEntry;
import fi.dy.masa.malilib.gui.widgets.WidgetFileBrowserBase.DirectoryEntryType;
import fi.dy.masa.malilib.util.data.tag.BaseData;
import fi.dy.masa.malilib.util.data.tag.CompoundData;
import fi.dy.masa.malilib.util.data.tag.ListData;
import java.io.DataOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.TreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/** Actual Litematica load button, then a repeat and a synchronous restore-style read. */
public final class ConversionChecks {
    private final Path file = Path.of(System.getProperty("conversionFixture"));
    private final boolean base = Boolean.getBoolean("conversionBase");
    private final byte[] original = Files.readAllBytes(file);
    private int round, ticks, frames, pair;
    private long start, previous, maxGap, peak, returned;
    private String first, paletteHash;
    private LitematicaSchematic direct;
    private final IButtonActionListener button;
    private BlockPos clicked;
    private final BlockPos far = new BlockPos(10000, 192, 0);

    public ConversionChecks() throws Exception {
        DataManager.setCreatePlacementOnLoad(false);
        var gui = new GuiSchematicLoad();
        GuiBase.openGui(gui);
        var widget = GuiListBase.class.getDeclaredMethod("getListWidget");
        widget.setAccessible(true);
        var entry = DirectoryEntry.class.getConstructors()[0];
        Object[] args = {DirectoryEntryType.FILE, file.getParent(), file.getFileName().toString(), "", false};
        ((WidgetSchematicBrowser) widget.invoke(gui)).setLastSelectedEntry(
                (DirectoryEntry) entry.newInstance(Arrays.copyOf(args, entry.getParameterCount())), 0);
        var type = Class.forName(GuiSchematicLoad.class.getName() + "$ButtonListener$Type");
        var ctor = Class.forName(GuiSchematicLoad.class.getName() + "$ButtonListener").getDeclaredConstructor(type, GuiSchematicLoad.class);
        ctor.setAccessible(true);
        button = (IButtonActionListener) ctor.newInstance(type.getField("LOAD_SCHEMATIC").get(null), gui);
    }

    // A compound is unordered. Preserve every type, scalar and list position across JVMs.
    private static void canonical(BaseData data, DataOutputStream out) throws Exception {
        out.writeInt(data.getType());
        if (data instanceof CompoundData tag) {
            out.writeInt(tag.size());
            for (String key : new java.util.TreeSet<>(tag.getKeys())) {
                out.writeUTF(key);
                canonical(tag.getData(key).orElseThrow(), out);
            }
        } else if (data instanceof ListData list) {
            out.writeInt(list.size());
            for (int i = 0; i < list.size(); i++) canonical(list.get(i), out);
        } else data.write(out);
    }

    public void frame() {
        if (start == 0) return;
        var now = System.nanoTime();
        maxGap = Math.max(maxGap, now - previous);
        previous = now;
        frames++;
        peak = Math.max(peak, Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
    }

    public void tick(Minecraft mc) throws Exception {
        var holder = SchematicHolder.getInstance();
        if (!base && round >= 3 && round < 7) {
            placementChecks(mc);
            return;
        }
        if (start == 0) {
            if (++ticks < 25) return;
            if (round == 7) {
                // Invalidate a queued request before the next main-thread callback can publish it.
                var loads = Class.forName("litematica.fix.SchematicLoads");
                if (!(boolean) loads.getMethod("start", Path.class).invoke(null, file)) throw new AssertionError("Not queued");
                loads.getMethod("worldChanged", boolean.class).invoke(null, true);
                ticks = 0;
                round++;
                return;
            }
            if (round == 8) {
                if (holder.getAllSchematics().size() != 1) throw new AssertionError("Cancelled request published");
                System.out.println("CONVERT pending request invalidated");
            }
            if (round == 8 && Boolean.getBoolean("suite")) {
                var broken = Path.of("schematics", "truncated.litematic").toAbsolutePath();
                Files.write(broken, new byte[]{10, 0, 0, 9}, java.nio.file.StandardOpenOption.CREATE_NEW);
                var loads = Class.forName("litematica.fix.SchematicLoads");
                if (!(boolean) loads.getMethod("start", Path.class).invoke(null, broken)) throw new AssertionError();
                ticks = 0;
                round++;
                return;
            }
            if (round == 9) {
                var field = Class.forName("litematica.fix.SchematicLoads").getDeclaredField("pending");
                field.setAccessible(true);
                if (field.get(null) != null || holder.getAllSchematics().size() != 1)
                    throw new AssertionError("Invalid file was published or remained busy");
                System.out.println("CONVERT malformed input rejected");
            }
            if (round == 3 || round == 8 || round == 9) {
                if (!Arrays.equals(original, Files.readAllBytes(file))) throw new AssertionError("Source changed");
                System.out.println("CONVERT PASS");
                mc.stop();
                return;
            }
            frames = 0;
            maxGap = peak = 0;
            start = previous = System.nanoTime();
            if (round == 2) direct = LitematicaSchematic.createFromFile(file.getParent(), file.getFileName().toString());
            else button.actionPerformedWithButton(null, 0);
            returned = System.nanoTime() - start;
            if (!base && round < 2 && !holder.getAllSchematics().isEmpty()) throw new AssertionError("Synchronous button");
            return;
        }
        if (System.nanoTime() - start > 150_000_000_000L) throw new AssertionError("Timeout");
        if (direct == null && holder.getAllSchematics().isEmpty()) return;
        if (round < 2 && holder.getAllSchematics().size() != 1) throw new AssertionError("Duplicate");
        var model = direct == null ? holder.getAllSchematics().iterator().next() : direct;
        double elapsed = (System.nanoTime() - start) / 1e6;
        frame();
        start = 0;
        var digest = MessageDigest.getInstance("SHA-256");
        var contents = MessageDigest.getInstance("SHA-256");
        var sorted = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), contents));
        var palette = MessageDigest.getInstance("SHA-256");
        int tiles = 0, entities = 0;
        try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
            for (var name : new java.util.TreeSet<>(model.getAreas().keySet())) {
                out.writeUTF(name);
                sorted.writeUTF(name);
                var mapping = model.getSubRegionContainer(name).getPalette();
                for (int i = 0; i < mapping.getPaletteSize(); i++)
                    palette.update(String.valueOf(mapping.getBlockState(i)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                for (var word : model.getSubRegionContainer(name).getBackingLongArray()) {
                    out.writeLong(word);
                    sorted.writeLong(word);
                }
                for (var entry : new TreeMap<>(model.getBlockEntityMapForRegion(name)).entrySet()) {
                    out.writeLong(entry.getKey().asLong());
                    entry.getValue().write(out);
                    sorted.writeLong(entry.getKey().asLong());
                    canonical(entry.getValue(), sorted);
                    tiles++;
                }
                for (var entity : model.getEntityListForRegion(name)) {
                    entity.nbt().write(out);
                    canonical(entity.nbt(), sorted);
                    entities++;
                }
            }
        }
        var hash = HexFormat.of().formatHex(contents.digest());
        System.out.println("CONVERT raw=" + HexFormat.of().formatHex(digest.digest()));
        if (round == 7) System.out.println("CONVERT restore sha=" + hash);
        else System.out.printf(Locale.ROOT, "CONVERT round=%d button_ms=%.1f total_ms=%.1f max_gap_ms=%.1f samples=%d heap_mib=%d tiles=%d entities=%d sha=%s%n",
                round, returned/1e6, elapsed, maxGap/1e6, frames, peak >> 20, tiles, entities, hash);
        if (tiles == 0 || (first != null && !first.equals(hash))) throw new AssertionError("Conversion mismatch");
        var states = HexFormat.of().formatHex(palette.digest());
        if (paletteHash != null && !paletteHash.equals(states)) throw new AssertionError("Palette mismatch");
        System.out.println("CONVERT palette=" + states);
        paletteHash = states;
        first = hash;
        if (!base && round == 0) {
            for (var name : model.getAreas().keySet()) {
                for (var tile : model.getBlockEntityMapForRegion(name).values()) tile.putInt("mutationProbe", 42);
            }
        }
        if (direct == null) holder.removeSchematic(model);
        if (Boolean.getBoolean("suite") && round == 1 && ++pair < 5) {
            // Reset only the mod cache. JVM, OS and the upstream data fixer stay warm.
            Class.forName("litematica.fix.SchematicLoads").getMethod("worldChanged", boolean.class).invoke(null, true);
            round = 0;
        } else if (round != 7) round++;
        ticks = 0;
    }

    private void placementChecks(Minecraft mc) throws Exception {
        if (++ticks > 1200) throw new AssertionError("Placement timeout " + round);
        if (mc.player == null || mc.level == null) return;
        var pm = DataManager.getSchematicPlacementManager();
        var placements = pm.getAllSchematicsPlacements();
        if (round == 3) {
            direct = null;
            DataManager.setCreatePlacementOnLoad(true);
            clicked = mc.player.blockPosition();
            button.actionPerformedWithButton(null, 0);
            button.actionPerformedWithButton(null, 0);
            GuiBase.openGui(null);
            DataManager.setCreatePlacementOnLoad(false);
            round++;
        } else if (round == 4 && !placements.isEmpty()) {
            if (placements.size() != 1 || !placements.getFirst().getOrigin().equals(clicked)
                    || pm.getSelectedSchematicPlacement() != placements.getFirst())
                throw new AssertionError("Load placement lost or duplicated");
            placements.getFirst().setOrigin(far, System.out::println);
            Class.forName("ml.mypals.litematicafastmove.sync.IFastMoveManager")
                    .getMethod("litematicafastmove$commitAll").invoke(pm);
            mc.player.connection.sendCommand("execute in minecraft:the_nether run tp @s 0 129 0");
            ticks = 0;
            round++;
        } else if (round == 5 && mc.level.dimension() == Level.NETHER && ticks > 40 && TestClient.screen(mc) == null) {
            if (!placements.isEmpty()) throw new AssertionError("Placement leaked across dimensions");
            mc.player.connection.sendCommand("execute in minecraft:overworld run tp @s 160 130 160");
            round++;
        } else if (round == 6 && mc.level.dimension() == Level.OVERWORLD && TestClient.screen(mc) == null) {
            var field = Class.forName("ml.mypals.litematicafastmove.mesh.PlacementMeshManager").getDeclaredField("MESHES");
            field.setAccessible(true);
            if (placements.size() != 1 || !placements.getFirst().getOrigin().equals(far)
                    || !((java.util.Map<?, ?>) field.get(null)).isEmpty()) throw new AssertionError("Failed remote restore");
            System.out.println("CONVERT duplicate click, closed screen, auto placement and dimension restore passed");
            direct = placements.getFirst().getSchematic();
            previous = start = System.nanoTime();
            round++;
        }
    }
}
