package net.iqaddons.mod.nanovg

import com.mojang.blaze3d.systems.RenderSystem
import net.iqaddons.mod.nanovg.assets.FontManager
import net.iqaddons.mod.nanovg.assets.IconManager
import net.iqaddons.mod.nanovg.assets.TextureManager
import net.iqaddons.mod.nanovg.event.UiEventBus
import net.iqaddons.mod.nanovg.rendering.nanovg.NanoVGBackend
import net.iqaddons.mod.nanovg.rendering.nanovg.NanoVGContext
import net.iqaddons.mod.nanovg.rendering.minecraft.MinecraftGuiRenderBackend
import net.iqaddons.mod.nanovg.rendering.renderer.Renderer2D
import net.iqaddons.mod.nanovg.ui.theme.ThemeManager
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.AlertScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import org.lwjgl.opengl.GL33.*
import org.slf4j.LoggerFactory

interface IqNanoVgRenderable {
    fun renderNanoVg(renderer: Renderer2D, mouseX: Float, mouseY: Float)
}

object IqNanoVg {
    private const val RECREATE_DELAY_FRAMES = 10
    private const val SCREEN_TRACE_FRAMES = 5

    @JvmField
    val logger = LoggerFactory.getLogger("IQ-NanoVG")

    private class Runtime {
        val events = UiEventBus()
        val context = NanoVGContext(IqNanoVgConfiguration.traceStencilStrokesEnabled())
        val fontManager = FontManager(context)
        val iconManager = IconManager()
        val textureManager = TextureManager(context)
        val themeManager = ThemeManager(events)
        val backend = NanoVGBackend(
            context,
            fontHandle = fontManager::handleFor,
            textureHandle = textureManager::textureFor,
            textureSize = textureManager::textureSize,
            blurEnabled = IqNanoVgConfiguration.traceBlurEnabled(),
        )
        val renderer = Renderer2D(backend, iconManager)
    }

    @Volatile
    private var runtime: Runtime? = null

    private val frameDelay = NanoVgFrameDelay()
    private val nativeIcons = IconManager()

    @Volatile
    private var traceFramesRemaining = 0

    private var traceFrameNumber = 0L

    /**
     * Set when the NanoVG native library cannot be loaded (for example Windows Smart App Control
     * blocking `lwjgl_nanovg.dll`). Once set, IQ stops touching NanoVG for the rest of the session
     * and [isSupported] reports false, so the HUD falls back to the vanilla renderer instead of
     * crashing the game.
     */
    @Volatile
    private var nativeFailure: Throwable? = null

    private fun runtime(): Runtime = runtime ?: synchronized(this) {
        runtime ?: Runtime().also { runtime = it }
    }

    val theme get() = runtime().themeManager.active

    @JvmStatic
    fun isNativeUnavailable(): Boolean = nativeFailure != null

    /** Alert shown instead of an IQ NanoVG screen when NanoVG cannot run on this client. */
    @JvmStatic
    fun unsupportedScreen(onClose: Runnable): Screen = if (isNativeUnavailable()) {
        AlertScreen(
            onClose,
            Component.literal("IQ interface unavailable"),
            Component.literal(
                "Windows blocked lwjgl_nanovg.dll (Smart App Control / App Control policy). " +
                    "IQ widgets use the classic HUD for now. Allow the file or turn off Smart App Control, then restart the game.",
            ),
        )
    } else {
        AlertScreen(
            onClose,
            Component.literal("IQ requires OpenGL"),
            Component.literal("Select OpenGL in Minecraft's video settings and restart the game to use the IQ interface."),
        )
    }

    private inline fun guardNative(action: () -> Unit) {
        if (nativeFailure != null) return
        try {
            action()
        } catch (error: LinkageError) {
            markNativeUnavailable(error)
        }
    }

    private fun markNativeUnavailable(error: LinkageError) {
        if (nativeFailure != null) return
        nativeFailure = error
        // NanoVG classes failed to initialize: calling dispose() would only throw again.
        runtime = null
        logger.error(
            "NanoVG native library could not be loaded; IQ NanoVG rendering is disabled for this session " +
                "and the HUD falls back to the classic renderer. If Windows Smart App Control or an App Control " +
                "policy blocked lwjgl_nanovg.dll, allow the file or turn the policy off and restart.",
            error,
        )
        val client = Minecraft.getInstance()
        // Queued, never run inline: this can fire inside Screen.init() of an IQ screen.
        client.schedule(Runnable {
            if (client.gui.screen() is IqNanoVgRenderable) {
                client.gui.setScreen(unsupportedScreen { client.gui.setScreen(null) })
            }
        })
    }

    fun prepare() {
        guardNative { prepareUnguarded() }
    }

    private fun prepareUnguarded() {
        if (!isOpenGl()) return
        IqNanoVgConfiguration.mode().runPreparation {
            val active = runtime()
            if (!active.context.isReady) {
                traceCheckpoint("before NanoVGContext creation", force = true)
                active.context.start()
                traceCheckpoint("after NanoVGContext creation", finish = true, force = true)
            }
            if (!active.fontManager.isReady) active.fontManager.start()
            active.themeManager.start()
        }
    }

    @JvmStatic
    fun dispose() {
        val active = runtime ?: return
        traceCheckpoint("before NanoVG resource destruction", force = true)
        active.backend.dispose()
        active.textureManager.stop()
        active.context.stop()
        active.fontManager.stop()
        active.themeManager.stop()
        runtime = null
        traceCheckpoint("after NanoVG resource destruction", finish = true, force = true)
    }

    @JvmStatic
    fun resetAfterRenderTransition(reason: String) {
        IqNanoVgConfiguration.mode().runReset {
            if (reason == "client level change") {
                logger.info("Ignored IQ NanoVG reset after {}; level changes preserve the active GL context", reason)
                return@runReset
            }
            frameDelay.reset(RECREATE_DELAY_FRAMES)
            if (IqNanoVgConfiguration.mode().tracesGl()) {
                traceFramesRemaining = RECREATE_DELAY_FRAMES + SCREEN_TRACE_FRAMES
            }
            if (runtime == null) {
                logger.info(
                    "IQ NanoVG reset requested after {}, but no NanoVG runtime/context was created; delaying render for {} frames",
                    reason,
                    RECREATE_DELAY_FRAMES,
                )
                return@runReset
            }
            traceCheckpoint("before reset: $reason", force = true)
            dispose()
            logger.info("Reset IQ NanoVG resources after {}; delaying render for {} frames", reason, RECREATE_DELAY_FRAMES)
            traceCheckpoint("after reset: $reason", finish = true, force = true)
        }
    }

    @JvmStatic
    fun isOpenGl(): Boolean = nativeFailure == null && RenderSystem.tryGetDevice()?.deviceInfo?.backendName() == "OpenGL"

    @JvmStatic
    fun isVulkan(): Boolean = RenderSystem.tryGetDevice()?.deviceInfo?.backendName()?.contains("Vulkan", ignoreCase = true) == true

    @JvmStatic
    fun isSupported(): Boolean = isOpenGl() || isVulkan()

    @JvmStatic
    fun onScreenChanged(previous: Screen?, current: Screen?) {
        if (!IqNanoVgConfiguration.mode().tracesGl()) return
        traceFramesRemaining = maxOf(traceFramesRemaining, SCREEN_TRACE_FRAMES)
        logger.info(
            "[IQ NanoVG trace] GUI changed: {} -> {}; detailed checkpoints enabled for {} frames",
            previous?.javaClass?.name ?: "<none>",
            current?.javaClass?.name ?: "<none>",
            SCREEN_TRACE_FRAMES,
        )
    }

    @JvmStatic
    fun renderCurrentScreen(client: Minecraft) {
        if (!isOpenGl()) return
        IqNanoVgConfiguration.mode().runScreen {
            val screen = client.gui.screen() as? IqNanoVgRenderable ?: return@runScreen
            guardNative {
                renderFrame(client, "screen") { renderer, mouseX, mouseY ->
                    screen.renderNanoVg(renderer, mouseX, mouseY)
                }
            }
        }
    }

    fun renderOverlay(client: Minecraft, draw: (Renderer2D, Float, Float) -> Unit) {
        if (!isOpenGl()) return
        IqNanoVgConfiguration.mode().runHud { guardNative { renderFrame(client, "HUD", draw) } }
    }

    @JvmStatic
    fun renderNativeScreen(graphics: GuiGraphicsExtractor, screen: Screen, mouseX: Int, mouseY: Int) {
        if (!isVulkan() || screen !is IqNanoVgRenderable) return
        IqNanoVgConfiguration.mode().runScreen {
            renderNative(graphics) { renderer -> screen.renderNanoVg(renderer, mouseX.toFloat(), mouseY.toFloat()) }
        }
    }

    @JvmStatic
    fun renderNativeOverlay(graphics: GuiGraphicsExtractor, draw: (Renderer2D) -> Unit) {
        if (!isVulkan()) return
        IqNanoVgConfiguration.mode().runHud { renderNative(graphics, draw) }
    }

    private inline fun renderNative(graphics: GuiGraphicsExtractor, draw: (Renderer2D) -> Unit) {
        val backend = MinecraftGuiRenderBackend(graphics)
        val renderer = Renderer2D(backend, nativeIcons)
        backend.beginFrame(graphics.guiWidth().toFloat(), graphics.guiHeight().toFloat(), 1f)
        try {
            draw(renderer)
        } finally {
            backend.endFrame()
        }
    }

    @JvmStatic
    fun shouldSkipRenderFrame(): Boolean = frameDelay.consumeFrame()

    @JvmStatic
    fun tracePresent(phase: String) {
        if (!isOpenGl() || !isDetailedTraceActive()) return
        traceCheckpoint(phase, finish = phase.startsWith("after"))
        if (phase == "after GpuSurface.present()") {
            traceFrameNumber++
            traceFramesRemaining = (traceFramesRemaining - 1).coerceAtLeast(0)
        }
    }

    private inline fun renderFrame(
        client: Minecraft,
        drawPhase: String,
        draw: (Renderer2D, Float, Float) -> Unit,
    ) {
        val window = client.window
        val width = window.guiScaledWidth.toFloat()
        val height = window.guiScaledHeight.toFloat()
        val scale = window.guiScale.toFloat()
        val mouseX = (client.mouseHandler.xpos() / window.guiScale).toFloat()
        val mouseY = (client.mouseHandler.ypos() / window.guiScale).toFloat()

        traceCheckpoint("begin $drawPhase frame")
        traceCheckpoint("before GL state capture")
        val oldState = GlStateSnapshot.capture()
        traceCheckpoint("after GL state capture")

        try {
            traceCheckpoint("before framebuffer bind")
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glViewport(0, 0, window.width, window.height)
            glUseProgram(0)
            glBindVertexArray(0)
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0)
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0)
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, 0)
            glBindSampler(0, 0)
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
            glDisable(GL_SCISSOR_TEST)
            glDisable(GL_DEPTH_TEST)
            glDisable(GL_CULL_FACE)
            glDisable(GL_STENCIL_TEST)
            glEnable(GL_BLEND)
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
            glColorMask(true, true, true, true)
            traceCheckpoint("after framebuffer bind", finish = true)

            prepareUnguarded()
            val active = runtime()
            traceCheckpoint("before nvgBeginFrame")
            active.backend.beginFrame(width, height, scale)
            traceCheckpoint("after nvgBeginFrame", finish = true)
            try {
                traceCheckpoint("before $drawPhase draw")
                draw(active.renderer, mouseX, mouseY)
                traceCheckpoint("after $drawPhase draw", finish = true)
            } finally {
                traceCheckpoint("before nvgEndFrame")
                active.backend.endFrame()
                traceCheckpoint("after nvgEndFrame", finish = true)
            }
        } finally {
            traceCheckpoint("before GL state restoration")
            oldState.restore()
            traceCheckpoint("after GL state restoration", finish = true)
            traceCheckpoint("end $drawPhase frame")
        }
    }

    private fun isDetailedTraceActive(): Boolean =
        IqNanoVgConfiguration.mode().tracesGl() && traceFramesRemaining > 0

    private fun traceCheckpoint(phase: String, finish: Boolean = false, force: Boolean = false) {
        if (!isOpenGl() || !IqNanoVgConfiguration.mode().tracesGl() || (!force && !isDetailedTraceActive())) return
        if (finish) glFinish()
        val error = glGetError()
        logger.info(
            "[IQ NanoVG trace frame={}] {} | glError=0x{} | {}",
            traceFrameNumber,
            phase,
            error.toString(16).uppercase().padStart(4, '0'),
            GlStateSnapshot.currentSummary(),
        )
    }
}
