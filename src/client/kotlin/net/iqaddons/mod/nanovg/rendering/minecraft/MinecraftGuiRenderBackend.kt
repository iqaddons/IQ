package net.iqaddons.mod.nanovg.rendering.minecraft

import net.iqaddons.mod.nanovg.rendering.backend.*
import net.iqaddons.mod.nanovg.util.CornerRadius
import net.iqaddons.mod.nanovg.util.Point
import net.iqaddons.mod.nanovg.util.Rect
import net.iqaddons.mod.render.text.AnimatedBrandingText
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.network.chat.Style
import net.minecraft.resources.Identifier
import net.minecraft.util.FormattedCharSequence
import java.util.IdentityHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * GUI-extraction backend used when Minecraft is running its Vulkan renderer.
 * It records ordinary Minecraft GUI commands and never touches the OpenGL API.
 */
class MinecraftGuiRenderBackend(private val graphics: GuiGraphicsExtractor) : RenderBackend {
    private data class SavedState(val opacity: Float, val scissorDepth: Int)

    private var opacity = 1f
    private var scissorDepth = 0
    private val stateStack = ArrayDeque<SavedState>()
    private var textBatch: IqTextBatch? = null

    override fun beginFrame(width: Float, height: Float, devicePixelRatio: Float) {
        graphics.nextStratum()
    }

    override fun endFrame() = Unit

    override fun save() {
        stateStack.addLast(SavedState(opacity, scissorDepth))
        graphics.pose().pushMatrix()
    }

    override fun restore() {
        if (stateStack.isNotEmpty()) {
            val state = stateStack.removeLast()
            while (scissorDepth > state.scissorDepth) {
                graphics.disableScissor()
                scissorDepth--
            }
            opacity = state.opacity
        }
        graphics.pose().popMatrix()
    }

    override fun translate(dx: Float, dy: Float) { graphics.pose().translate(dx, dy) }
    override fun scale(sx: Float, sy: Float) { graphics.pose().scale(sx, sy) }
    override fun rotate(radians: Float) { graphics.pose().rotate(radians) }

    override fun scissor(rect: Rect) = setScissor(rect)
    override fun intersectScissor(rect: Rect) = setScissor(rect)
    override fun resetScissor() {
        while (scissorDepth > 0) {
            graphics.disableScissor()
            scissorDepth--
        }
    }

    private fun setScissor(rect: Rect) {
        graphics.enableScissor(rect.x.roundToInt(), rect.y.roundToInt(), rect.right.roundToInt(), rect.bottom.roundToInt())
        scissorDepth++
    }

    override fun globalAlpha(alpha: Float) { opacity *= alpha.coerceIn(0f, 1f) }

    override fun fillRect(rect: Rect, paint: Paint, radius: CornerRadius) =
        submitShape(graphics, rect, radius, paint, 0f, pack = ::argb)

    override fun strokeRect(rect: Rect, paint: Paint, strokeWidth: Float, radius: CornerRadius) {
        if (strokeWidth > 0f) submitShape(graphics, rect, radius, paint, strokeWidth, pack = ::argb)
    }

    override fun fillCircle(center: Point, radius: Float, paint: Paint) =
        fillRect(Rect(center.x-radius, center.y-radius, radius*2, radius*2), paint, CornerRadius.uniform(radius))

    override fun strokeCircle(center: Point, radius: Float, paint: Paint, strokeWidth: Float) =
        strokeRect(Rect(center.x-radius, center.y-radius, radius*2, radius*2), paint, strokeWidth, CornerRadius.uniform(radius))
    override fun line(from: Point, to: Point, paint: Paint, strokeWidth: Float) {
        val color = solidColor(paint) ?: return
        if (strokeWidth <= 0f || (argb(color) ushr 24) == 0) return
        val dx = to.x - from.x
        val dy = to.y - from.y
        val length = kotlin.math.sqrt(dx * dx + dy * dy)
        graphics.pose().pushMatrix()
        graphics.pose().translate(from.x, from.y)
        graphics.pose().rotate(kotlin.math.atan2(dy, dx))
        fillRect(Rect(0f, -strokeWidth / 2f, length, strokeWidth), Paint.solid(color), CornerRadius.ZERO)
        graphics.pose().popMatrix()
    }

    override fun fillPath(path: VectorPath, paint: Paint) {
        val color = solidColor(paint) ?: return
        val contours = mutableListOf<MutableList<Point>>()
        var contour = mutableListOf<Point>()
        var current = Point.ZERO
        var start = Point.ZERO
        path.commands.forEach { command ->
            when (command) {
                is VectorPath.Command.MoveTo -> {
                    if (contour.size >= 3) contours += contour
                    contour = mutableListOf(Point(command.x, command.y))
                    current = contour.last()
                    start = current
                }
                is VectorPath.Command.LineTo -> {
                    current = Point(command.x, command.y)
                    contour += current
                }
                is VectorPath.Command.CubicTo -> {
                    val origin = current
                    for (step in 1..12) {
                        val t = step / 12f
                        val u = 1f - t
                        current = Point(
                            u * u * u * origin.x + 3f * u * u * t * command.c1x + 3f * u * t * t * command.c2x + t * t * t * command.x,
                            u * u * u * origin.y + 3f * u * u * t * command.c1y + 3f * u * t * t * command.c2y + t * t * t * command.y,
                        )
                        contour += current
                    }
                }
                VectorPath.Command.Close -> {
                    if (contour.size >= 3) contours += contour
                    contour = mutableListOf()
                    current = start
                }
            }
        }
        if (contour.size >= 3) contours += contour
        if (contours.isEmpty()) return

        val top = contours.flatten().minOf { it.y }.roundToInt()
        val bottom = contours.flatten().maxOf { it.y }.roundToInt()
        for (y in top until bottom) {
            val scanY = y + 0.5f
            val intersections = mutableListOf<Float>()
            contours.forEach { polygon ->
                for (index in polygon.indices) {
                    val a = polygon[index]
                    val b = polygon[(index + 1) % polygon.size]
                    if ((a.y <= scanY && b.y > scanY) || (b.y <= scanY && a.y > scanY)) {
                        intersections += a.x + (scanY - a.y) * (b.x - a.x) / (b.y - a.y)
                    }
                }
            }
            intersections.sort()
            for (index in 0 until intersections.size - 1 step 2) {
                val left = intersections[index]
                val right = intersections[index + 1]
                fill(Rect(left, y.toFloat(), right - left, 1f), color)
            }
        }
    }

    override fun strokePath(path: VectorPath, paint: Paint, strokeWidth: Float) {
        val color = solidColor(paint) ?: return
        var current = Point.ZERO
        var start = Point.ZERO
        var hasCurrent = false
        path.commands.forEach { command ->
            when (command) {
                is VectorPath.Command.MoveTo -> {
                    current = Point(command.x, command.y)
                    start = current
                    hasCurrent = true
                }
                is VectorPath.Command.LineTo -> {
                    val next = Point(command.x, command.y)
                    if (hasCurrent) line(current, next, Paint.solid(color), strokeWidth)
                    current = next
                    hasCurrent = true
                }
                is VectorPath.Command.CubicTo -> {
                    if (!hasCurrent) return@forEach
                    val origin = current
                    for (step in 1..8) {
                        val t = step / 8f
                        val u = 1f - t
                        val next = Point(
                            u * u * u * origin.x + 3f * u * u * t * command.c1x + 3f * u * t * t * command.c2x + t * t * t * command.x,
                            u * u * u * origin.y + 3f * u * u * t * command.c1y + 3f * u * t * t * command.c2y + t * t * t * command.y,
                        )
                        line(current, next, Paint.solid(color), strokeWidth)
                        current = next
                    }
                }
                VectorPath.Command.Close -> {
                    if (hasCurrent) line(current, start, Paint.solid(color), strokeWidth)
                    current = start
                }
            }
        }
    }

    override fun boxShadow(rect: Rect, radius: CornerRadius, blur: Float, spread: Float, color: Color) {
        // Rounded, soft layers that follow the box radius (square fills showed as stepped boxes around tooltips).
        val baseRadius = (radius.topLeft + radius.topRight + radius.bottomRight + radius.bottomLeft) / 4f
        val layers = 4
        for (layer in layers downTo 1) {
            val outset = blur * layer / layers + spread
            if (outset <= 0.5f) continue
            val alpha = color.a * (0.10f / layer)
            val shadowRect = Rect(rect.x - outset, rect.y - outset, rect.width + outset * 2, rect.height + outset * 2)
            fillRect(shadowRect, Paint.solid(color.withAlpha(alpha)), CornerRadius.uniform(baseRadius + outset))
        }
    }

    override fun backdropBlur(rect: Rect, radius: CornerRadius, strength: Float) {
        // Vulkan GUI extraction does not expose a safe in-frame backdrop capture; keep a light glass tint.
        fill(rect, Color.of(0.05f, 0.06f, 0.08f, (0.12f + strength * 0.12f).coerceIn(0.08f, 0.24f)))
    }

    private class TextFace(val style: Style, val size: Float)

    /**
     * Picks the raster closest to the on-screen size. When it is within [SNAP_RATIO], the text size is
     * nudged so one atlas texel lands on exactly one screen pixel: any other ratio resamples the glyphs
     * through the linear sampler and small text (descriptions) looks soft and uneven.
     */
    private fun textFace(family: String, size: Float): TextFace {
        val pose = graphics.pose()
        val poseScale = kotlin.math.hypot(pose.m10(), pose.m11())
        val guiScale = Minecraft.getInstance().window.guiScale.toFloat()
        val onScreen = size * poseScale * guiScale
        val bold = family.endsWith("Bold", ignoreCase = true)
        // Font atlases are sampled with nearest filtering, so the raster size must track the
        // on-screen size closely; a 2:1 downscale drops whole glyph columns and warps letters.
        val wanted = (onScreen / FONT_BASE_SIZE).coerceAtLeast(0.01f)
        var best = 0
        for (index in OVERSAMPLE_TIERS.indices) {
            val ratio = kotlin.math.abs(kotlin.math.ln(OVERSAMPLE_TIERS[index] / wanted))
            if (ratio < kotlin.math.abs(kotlin.math.ln(OVERSAMPLE_TIERS[best] / wanted))) best = index
        }
        val tier = OVERSAMPLE_TIERS[best]
        val snapped = if (poseScale > 0f && guiScale > 0f && kotlin.math.abs(kotlin.math.ln(tier / wanted)) <= SNAP_RATIO) {
            FONT_BASE_SIZE * tier / (poseScale * guiScale)
        } else {
            size
        }
        return TextFace(if (bold) boldFaces[best] else regularFaces[best], snapped)
    }

    /** Snaps the pose translation to the physical pixel grid so glyph texels map 1:1. */
    private fun snapToPixel() {
        val pose = graphics.pose()
        if (pose.m01() != 0f || pose.m10() != 0f || pose.m00() == 0f || pose.m11() == 0f) return
        val guiScale = Minecraft.getInstance().window.guiScale.toFloat()
        if (guiScale <= 0f) return
        val dx = (pose.m20() * guiScale).roundToInt() / guiScale - pose.m20()
        val dy = (pose.m21() * guiScale).roundToInt() / guiScale - pose.m21()
        pose.translate(dx / pose.m00(), dy / pose.m11())
    }

    override fun drawText(text: String, position: Point, fontFamily: String, size: Float, color: Color, align: TextAlign) =
        drawShaped(text, position, fontFamily, size, color, align) { AnimatedBrandingText.fixedColors(it) }

    /** One run for the whole text, so every letter shares the same pixel snapping. */
    override fun drawNickText(text: String, position: Point, fontFamily: String, size: Float, color: Color, align: TextAlign) =
        drawShaped(text, position, fontFamily, size, color, align) {
            AnimatedBrandingText.transform(it, System.currentTimeMillis(), false)
        }

    private inline fun drawShaped(
        text: String, position: Point, fontFamily: String, size: Float, color: Color, align: TextAlign,
        colorize: (FormattedCharSequence) -> FormattedCharSequence,
    ) {
        if (text.isEmpty() || size <= 0f) return
        val font = Minecraft.getInstance().font
        val face = textFace(fontFamily, size)
        val shaped = shapedText(text, face.style)
        val run = colorize(shaped.sequence)
        val scale = face.size / FONT_BASE_SIZE
        val offset = when (align) {
            TextAlign.LEFT -> 0f
            TextAlign.CENTER -> -shaped.width * 0.5f
            TextAlign.RIGHT -> -shaped.width
        }
        // NanoVG receives the top of the line. Minecraft places the baseline seven units below its origin.
        // The baseline is what gets snapped: glyph tops sit a whole number of texels above it.
        val baseline = size * ASCENT
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(position.x, position.y + baseline)
            snapToPixel()
            pose.translate(0f, -7f * scale)
            pose.scale(scale, scale)
            val prepared = font.prepareText(run, offset, 0f, argb(color), false, false, 0)
            val batch = textBatch
            if (batch != null) batch.add(prepared) else submitIqText(graphics, prepared)
        } finally {
            pose.popMatrix()
        }
    }

    override fun beginTextBatch() {
        textBatch = IqTextBatch(graphics)
    }

    override fun endTextBatch() {
        textBatch?.flush()
        textBatch = null
    }

    override fun measureText(text: String, fontFamily: String, size: Float): TextMetrics {
        val face = textFace(fontFamily, size)
        val width = shapedText(text, face.style).width * face.size / FONT_BASE_SIZE
        return TextMetrics(width, size * ASCENT, size * (ASCENT - 1f), size)
    }

    override fun drawImage(textureHandle: Int, rect: Rect, tint: Color?, cornerRadius: CornerRadius) = Unit

    override fun drawPixelsRegion(
        key: String, width: Int, height: Int, argb: IntArray, version: Long,
        u0: Float, v0: Float, u1: Float, v1: Float, rect: Rect,
    ) {
        if (width <= 0 || height <= 0 || argb.size < width * height) return
        var entry = pixelTextures[key]
        if (entry == null || entry.width != width || entry.height != height) {
            entry?.let { Minecraft.getInstance().textureManager.release(it.id) }
            val id = Identifier.fromNamespaceAndPath("iq", "dynamic/" + key.lowercase().replace(Regex("[^a-z0-9_./-]"), "_"))
            val texture = net.minecraft.client.renderer.texture.DynamicTexture({ "IQ $key" }, width, height, true)
            Minecraft.getInstance().textureManager.register(id, texture)
            entry = PixelTexture(id, texture, width, height, Long.MIN_VALUE)
            pixelTextures[key] = entry
        }
        if (entry.version != version) {
            val pixels = entry.texture.pixels ?: return
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) pixels.setPixel(x, y, argb[row + x])
            }
            entry.texture.upload()
            entry = entry.copy(version = version)
            pixelTextures[key] = entry
        }
        blitNormalized(entry.id, u0, v0, u1, v1, rect)
    }

    /** Blits normalized UVs into a float rect: a 1x1 quad scaled by the pose, so nothing is rounded. */
    private fun blitNormalized(id: Identifier, u0: Float, v0: Float, u1: Float, v1: Float, rect: Rect) {
        if (rect.width <= 0f || rect.height <= 0f) return
        graphics.pose().pushMatrix()
        graphics.pose().translate(rect.x, rect.y)
        graphics.pose().scale(rect.width, rect.height)
        // The colored overload takes integer region sizes, so UVs go through a fine virtual grid.
        val grid = UV_GRID
        graphics.blit(
            RenderPipelines.GUI_TEXTURED, id,
            0, 0, u0 * grid, v0 * grid, 1, 1,
            ((u1 - u0) * grid).roundToInt(), ((v1 - v0) * grid).roundToInt(), grid, grid,
            argb(Color.of(1f, 1f, 1f, 1f)),
        )
        graphics.pose().popMatrix()
    }

    override fun drawTextureRegion(
        texture: String,
        textureWidth: Int,
        textureHeight: Int,
        u: Float,
        v: Float,
        regionWidth: Float,
        regionHeight: Float,
        rect: Rect,
    ) {
        val identifier = Identifier.tryParse(texture) ?: return
        if (regionWidth <= 0f || regionHeight <= 0f) return
        blitNormalized(
            identifier,
            u / textureWidth, v / textureHeight, (u + regionWidth) / textureWidth, (v + regionHeight) / textureHeight,
            rect,
        )
    }

    private data class PixelTexture(
        val id: Identifier,
        val texture: net.minecraft.client.renderer.texture.DynamicTexture,
        val width: Int,
        val height: Int,
        val version: Long,
    )

    override fun drawImageResource(resourcePath: String, rect: Rect, tint: Color?, cornerRadius: CornerRadius) {
        val image = IqImageTexture.load(resourcePath) ?: return
        fillImage(image, Rect(0f, 0f, 1f, 1f), rect, tint, cornerRadius)
    }

    override fun drawImageResourceRegion(
        resourcePath: String,
        rect: Rect,
        sourceX: Float,
        sourceY: Float,
        sourceWidth: Float,
        sourceHeight: Float,
    ) {
        if (sourceWidth <= 0f || sourceHeight <= 0f) return
        val image = IqImageTexture.load(resourcePath) ?: return
        val source = Rect(sourceX / image.width, sourceY / image.height, sourceWidth / image.width, sourceHeight / image.height)
        fillImage(image, source, rect, null, CornerRadius.ZERO)
    }

    /** Uses the shape mesh, so images share the exact position, corners and antialiasing of the borders around them. */
    private fun fillImage(image: IqImageTexture, source: Rect, rect: Rect, tint: Color?, radius: CornerRadius) =
        submitShape(
            graphics, rect, radius, Paint.solid(tint ?: Color.of(1f, 1f, 1f, 1f)), 0f,
            IqImageFill(image.setup, source), ::argb,
        )

    private fun solidColor(paint: Paint): Color? = when (paint) {
        is Paint.Solid -> paint.color
        is Paint.LinearGradient -> paint.startColor.lerp(paint.endColor, 0.5f)
        is Paint.RadialGradient -> paint.startColor.lerp(paint.endColor, 0.5f)
    }

    private fun fill(rect: Rect, color: Color) {
        if (rect.width <= 0f || rect.height <= 0f || color.a <= 0f) return
        graphics.fill(rect.x.roundToInt(), rect.y.roundToInt(), rect.right.roundToInt(), rect.bottom.roundToInt(), argb(color))
    }

    private fun argb(color: Color): Int {
        val alpha = (color.a * opacity * 255f).roundToInt().coerceIn(0, 255)
        val red = (color.r * 255f).roundToInt().coerceIn(0, 255)
        val green = (color.g * 255f).roundToInt().coerceIn(0, 255)
        val blue = (color.b * 255f).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (red shl 16) or (green shl 8) or blue
    }

    companion object {
        private val pixelTextures = HashMap<String, PixelTexture>()
        private const val UV_GRID = 1 shl 16
        // Both optical resolutions use the same logical em size.
        private const val FONT_BASE_SIZE = 16f
        // Both bundled Rajdhani faces have hhea ascent 930, descent -346.
        private const val ASCENT = 930f / 1276f
        private fun face(id: String) = Style.EMPTY.withFont(FontDescription.Resource(Identifier.fromNamespaceAndPath("iq", id)))
        // Oversample tiers backed by assets/iq/font/rajdhani[_bold]_x<tier*100>.json (raster em = 16 * tier px).
        private val OVERSAMPLE_TIERS = floatArrayOf(1f, 1.125f, 1.25f, 1.375f, 1.5f, 1.625f, 1.75f, 1.875f, 2f, 2.25f, 2.5f, 2.75f, 3f, 3.5f, 4f)
        // Up to 7% size change to get a 1:1 raster; below 3x the tiers are close enough that every size snaps.
        private val SNAP_RATIO = kotlin.math.ln(1.07f)
        private val regularFaces = OVERSAMPLE_TIERS.map { face("rajdhani_x${(it * 100).roundToInt()}") }
        private val boldFaces = OVERSAMPLE_TIERS.map { face("rajdhani_bold_x${(it * 100).roundToInt()}") }

        private class ShapedText(val sequence: FormattedCharSequence, val width: Float)

        // The backend is rebuilt every frame, so shaped text lives here. Entries are dropped
        // periodically so resource-pack or language reloads are picked up within a few seconds.
        private const val TEXT_CACHE_LIMIT = 1024
        private const val TEXT_CACHE_TTL_MS = 5_000L
        // Font faces are the fixed instances above, so identity is enough and avoids comparing every style field.
        private val shapedTextCache = IdentityHashMap<Style, HashMap<String, ShapedText>>()
        private var shapedTextCount = 0
        private var shapedTextCacheBirth = 0L

        private fun shapedText(text: String, style: Style): ShapedText {
            val now = System.currentTimeMillis()
            if (shapedTextCount >= TEXT_CACHE_LIMIT || now - shapedTextCacheBirth > TEXT_CACHE_TTL_MS) {
                shapedTextCache.clear()
                shapedTextCount = 0
                shapedTextCacheBirth = now
            }
            return shapedTextCache.getOrPut(style) { HashMap() }.getOrPut(text) {
                shapedTextCount++
                val sequence = Component.literal(text).setStyle(style).visualOrderText
                ShapedText(sequence, Minecraft.getInstance().font.splitter.stringWidth(sequence))
            }
        }
    }
}
