package litematica.fix;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.network.ServuxLitematicaPacket;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LitematicaFix implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Litematica Fix");
    private static final String SETTING = "fixServuxPasteRouting";
    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("litematica_fix.properties");
    private static volatile boolean enabled = loadSetting();

    @Override
    public void onInitializeClient() {
        LOGGER.info("[FIX-002] Independent Servux paste routing: {}", enabled);
    }

    public static boolean wantsPasteOnly() {
        var client = Minecraft.getInstance();
        return enabled && client.level != null && client.getConnection() != null && !client.hasSingleplayerServer()
                && Configs.Generic.PASTE_USING_SERVUX.getBooleanValue()
                && !Configs.Generic.ENTITY_DATA_SYNC.getBooleanValue()
                && ClientPlayNetworking.canSend(ServuxLitematicaPacket.Payload.ID);
    }

    static boolean isEnabled() {
        return enabled;
    }

    static void saveSetting(boolean value) throws IOException {
        var properties = readProperties();
        properties.setProperty(SETTING, Boolean.toString(value));
        Files.createDirectories(CONFIG.getParent());
        var temporary = Files.createTempFile(CONFIG.getParent(), "litematica_fix", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                properties.store(writer, null);
            }
            Files.move(temporary, CONFIG, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
        enabled = value;
    }

    private static Properties readProperties() throws IOException {
        var properties = new Properties();
        if (Files.isRegularFile(CONFIG)) {
            try (var reader = Files.newBufferedReader(CONFIG)) {
                properties.load(reader);
            }
        }
        return properties;
    }

    private static boolean loadSetting() {
        try {
            return !"false".equalsIgnoreCase(readProperties().getProperty(SETTING, "true").trim());
        } catch (IOException | IllegalArgumentException error) {
            LOGGER.warn("Cannot read {}, using default", CONFIG, error);
            return true;
        }
    }
}
