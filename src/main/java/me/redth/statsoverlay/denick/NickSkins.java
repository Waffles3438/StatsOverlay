package me.redth.statsoverlay.denick;

import net.fabricmc.loader.api.FabricLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Texture hashes of Hypixel's default nick skins. A nicked player wearing one
 * of these reveals nothing, because the skin's owner isn't the player.
 *
 * The bundled list ships in the jar; config/statsoverlay-nickskins.txt adds
 * more without a rebuild and is re-read whenever it changes.
 */
public final class NickSkins {
    private static final Logger LOGGER = LogManager.getLogger("StatsOverlay");
    private static final String BUNDLED_RESOURCE = "/statsoverlay/nick-skins.txt";
    private static final String USER_FILE = "statsoverlay-nickskins.txt";

    private static final Set<String> BUNDLED = loadBundled();
    private static volatile Set<String> userHashes = Set.of();
    private static long userFileModified = Long.MIN_VALUE;

    private NickSkins() {
    }

    public static boolean isNickSkin(String hash) {
        refreshUserFile();
        String key = hash.toLowerCase(Locale.ROOT);
        return BUNDLED.contains(key) || userHashes.contains(key);
    }

    static Set<String> bundled() {
        return BUNDLED;
    }

    /** One hash per line; blank lines and lines starting with # are ignored. */
    static Set<String> parse(List<String> lines) {
        Set<String> hashes = new HashSet<>();
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                hashes.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }
        return hashes;
    }

    private static Set<String> loadBundled() {
        try (InputStream in = NickSkins.class.getResourceAsStream(BUNDLED_RESOURCE)) {
            if (in == null) {
                LOGGER.error("The bundled nick-skin list {} is missing.", BUNDLED_RESOURCE);
                return Set.of();
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            return Set.copyOf(parse(reader.lines().toList()));
        } catch (IOException e) {
            LOGGER.error("Could not read the bundled nick-skin list.", e);
            return Set.of();
        }
    }

    private static synchronized void refreshUserFile() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve(USER_FILE);
        try {
            long modified = Files.exists(file) ? Files.getLastModifiedTime(file).toMillis() : -1;
            if (modified == userFileModified) {
                return;
            }
            userFileModified = modified;
            userHashes = modified < 0 ? Set.of() : Set.copyOf(parse(Files.readAllLines(file, StandardCharsets.UTF_8)));
        } catch (IOException e) {
            LOGGER.warn("Could not read {}.", file, e);
        }
    }
}
