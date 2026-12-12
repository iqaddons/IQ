package net.iqaddons.mod;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import lombok.extern.slf4j.Slf4j;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Persists IQ key mappings in a dedicated file, independent of vanilla {@code options.txt}.
 *
 * <p>Vanilla {@code Options.save()} only writes key mappings that are registered at that moment.
 * If the game is launched once with IQ disabled, every {@code key_key.iq.*} entry is dropped from
 * {@code options.txt}, and re-enabling IQ falls back to the default keys. This store keeps a copy
 * in {@code config/iqaddons-keybinds.json} and restores it once the client has started.
 */
@Slf4j
public final class IQKeyBindingStore {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final List<KeyMapping> TRACKED = new ArrayList<>();

    // Options.save() can run during startup before stored keys are restored; saving then would
    // overwrite the file with default keys.
    private static volatile boolean restored = false;

    private IQKeyBindingStore() {
    }

    public static @NotNull KeyMapping track(@NotNull KeyMapping mapping) {
        TRACKED.add(mapping);
        return mapping;
    }

    public static @NotNull List<KeyMapping> tracked() {
        return Collections.unmodifiableList(TRACKED);
    }

    /**
     * Applies stored keys to the tracked mappings. Must run after vanilla options were loaded.
     */
    public static synchronized void restore(@NotNull Minecraft client) {
        Path file = storePath();
        boolean changed = false;

        if (Files.exists(file)) {
            try {
                JsonElement parsed = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
                if (parsed != null && parsed.isJsonObject()) {
                    JsonObject stored = parsed.getAsJsonObject();
                    for (KeyMapping mapping : TRACKED) {
                        JsonElement value = stored.get(mapping.getName());
                        if (value == null || !value.isJsonPrimitive()) continue;

                        String keyName = value.getAsString();
                        if (keyName.equals(mapping.saveString())) continue;

                        try {
                            mapping.setKey(InputConstants.getKey(keyName));
                            changed = true;
                        } catch (Exception e) {
                            log.warn("Ignoring invalid stored IQ keybind {} = {}", mapping.getName(), keyName);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Failed to read IQ keybinds file; keeping keys from options.txt", e);
            }
        }

        restored = true;

        if (changed) {
            KeyMapping.resetMapping();
            // Writes options.txt back in sync; also triggers save() below through the Options mixin.
            client.options.save();
        } else {
            save();
        }
    }

    /**
     * Writes the current IQ keys to the store file. Called after every vanilla {@code Options.save()}.
     */
    public static synchronized void save() {
        if (!restored || TRACKED.isEmpty()) return;

        JsonObject json = new JsonObject();
        for (KeyMapping mapping : TRACKED) {
            json.addProperty(mapping.getName(), mapping.saveString());
        }

        try {
            Path file = storePath();
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(json), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("Failed to save IQ keybinds file", e);
        }
    }

    private static @NotNull Path storePath() {
        return FabricLoader.getInstance().getConfigDir().resolve("iqaddons-keybinds.json");
    }
}
