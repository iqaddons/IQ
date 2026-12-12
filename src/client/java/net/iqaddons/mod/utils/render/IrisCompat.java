package net.iqaddons.mod.utils.render;

import lombok.extern.slf4j.Slf4j;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Method;

/**
 * Registers IQ's custom world pipelines with Iris so they get a shader-pack program.
 *
 * <p>Iris only swaps the shader of pipelines it knows. Unknown pipelines (namespace {@code iqaddons})
 * fall back to the vanilla shader inside Iris' gbuffer pass, where the shader pack drops their output:
 * ESP boxes, outlines, circles and waypoint beams vanish with shaders on. Text uses vanilla pipelines
 * that Iris already maps, so it keeps working.</p>
 *
 * <p>Reflection keeps Iris optional and avoids binding to one {@code RenderPipeline} package, which moved
 * between Minecraft versions. Runs once at client init; nothing happens per frame.</p>
 */
@Slf4j
public final class IrisCompat {

    private static boolean registered;

    private IrisCompat() {
    }

    public static synchronized void registerPipelines() {
        if (registered) return;
        registered = true;

        if (!FabricLoader.getInstance().isModLoaded("iris")) return;

        try {
            Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            @SuppressWarnings({"unchecked", "rawtypes"})
            Class<? extends Enum> programClass =
                    (Class<? extends Enum>) Class.forName("net.irisshaders.iris.api.v0.IrisProgram");

            Method assign = null;
            for (Method method : apiClass.getMethods()) {
                if (method.getName().equals("assignPipeline") && method.getParameterCount() == 2
                        && method.getParameterTypes()[1] == programClass) {
                    assign = method;
                    break;
                }
            }
            if (assign == null) {
                log.warn("[IQ] Iris found but IrisApi.assignPipeline is missing; overlays may not render with shaders");
                return;
            }

            @SuppressWarnings("unchecked")
            Object basic = Enum.valueOf(programClass, "BASIC");
            @SuppressWarnings("unchecked")
            Object lines = Enum.valueOf(programClass, "LINES");

            int ok = 0;
            // Position-color geometry: filled boxes, beams, circles and position-color line strips.
            ok += assign(api, assign, WorldRenderUtils.Pipelines.filledCull, basic);
            ok += assign(api, assign, WorldRenderUtils.Pipelines.filledNoCull, basic);
            ok += assign(api, assign, WorldRenderUtils.Pipelines.circleFilledCull, basic);
            ok += assign(api, assign, WorldRenderUtils.Pipelines.circleFilledNoCull, basic);
            ok += assign(api, assign, WorldRenderUtils.Pipelines.circleOutlineCull, basic);
            ok += assign(api, assign, WorldRenderUtils.Pipelines.circleOutlineNoCull, basic);
            ok += assign(api, assign, WorldRenderUtils.Pipelines.lineNoCull, basic);
            // Vanilla line format (normal + line width): box outlines.
            ok += assign(api, assign, WorldRenderUtils.Pipelines.outlineCull, lines);
            ok += assign(api, assign, WorldRenderUtils.Pipelines.outlineNoCull, lines);

            log.info("[IQ] Registered {} world overlay pipelines with Iris", ok);
        } catch (Throwable t) {
            log.warn("[IQ] Iris pipeline registration failed; overlays may not render with shaders", t);
        }
    }

    private static int assign(Object api, Method assign, Object pipeline, Object program) {
        try {
            assign.invoke(api, pipeline, program);
            return 1;
        } catch (Throwable t) {
            log.warn("[IQ] Iris rejected pipeline {}", pipeline, t);
            return 0;
        }
    }
}
