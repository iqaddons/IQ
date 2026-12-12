package net.iqaddons.mod.runs;

import lombok.extern.slf4j.Slf4j;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Refuses run submissions while another mod changes IQ's own code. IQ's mixins only target Minecraft, so any mixin
 * applied to an IQ class comes from a third party (the 2026-12-09 run time spoof hooked IQ's submit code this way).
 * Runs on the client thread: Mixin's class cache is not thread-safe.
 */
@Slf4j
public final class IntegrityCheck {

    private static final String MOD_ID = "iqaddons";
    private static final Set<String> OWN_CONFIGS = Set.of("iq.mixins.json", "iq.client.mixins.json");

    private static volatile List<String> iqClasses;

    private IntegrityCheck() {
    }

    /** @return the first foreign mixin applied to an IQ class ("mixin class -> target"), or empty when IQ is untouched. */
    public static Optional<String> foreignMixin() {
        for (String cls : iqClasses()) {
            for (IMixinInfo info : Mixins.getMixinsForClass(cls)) {
                if (!isOwn(info)) return Optional.of(info.getClassName() + " -> " + cls);
            }
        }
        return Optional.empty();
    }

    static boolean isOwn(IMixinInfo info) {
        return info.getConfig() != null && OWN_CONFIGS.contains(info.getConfig().getName());
    }

    private static List<String> iqClasses() {
        List<String> cached = iqClasses;
        if (cached != null) return cached;
        List<String> found = new ArrayList<>();
        Optional<ModContainer> mod = FabricLoader.getInstance().getModContainer(MOD_ID);
        if (mod.isPresent()) {
            for (Path root : mod.get().getRootPaths()) {
                try (Stream<Path> files = Files.walk(root)) {
                    files.filter(p -> p.toString().endsWith(".class")).forEach(p -> {
                        String rel = root.relativize(p).toString().replace('\\', '/');
                        found.add(rel.substring(0, rel.length() - ".class".length()).replace('/', '.'));
                    });
                } catch (IOException e) {
                    log.warn("IQ integrity check could not list {}", root, e);
                }
            }
        }
        iqClasses = List.copyOf(found);
        return iqClasses;
    }
}
