package net.iqaddons.mod.nanovg.rendering.minecraft

import com.mojang.blaze3d.vertex.VertexConsumer
import net.iqaddons.mod.nanovg.rendering.backend.Color
import net.iqaddons.mod.nanovg.rendering.backend.Paint
import net.iqaddons.mod.nanovg.util.CornerRadius
import net.iqaddons.mod.nanovg.util.Rect
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.state.gui.GuiElementRenderState
import org.joml.Matrix3x2f
import kotlin.math.*

/** One mesh per shape. The transparent fringe covers one physical pixel, including under HUD scaling. */
internal fun submitShape(g: GuiGraphicsExtractor, rect: Rect, radii: CornerRadius, paint: Paint,
                         stroke: Float, image: IqImageFill? = null, pack: (Color) -> Int) {
    if (rect.width <= 0f || rect.height <= 0f) return
    val pose = Matrix3x2f(g.pose())
    val pixel = 1f / (hypot(pose.m00(), pose.m01()) * Minecraft.getInstance().window.guiScale).coerceAtLeast(0.1f)
    val half = stroke * 0.5f
    val feather = if (stroke > 0f) min(pixel, stroke) else pixel
    val edge = half + feather / 2f
    val clip = g.scissorStack.peek()
    val left = floor(rect.x - edge).toInt()
    val top = floor(rect.y - edge).toInt()
    val area = ScreenRectangle(left, top, ceil(rect.right + edge).toInt()-left,
        ceil(rect.bottom + edge).toInt()-top).transformMaxBounds(pose)
    val visible = if (clip == null) area else area.intersection(clip) ?: return
    val limit = min(rect.width, rect.height) / 2f
    val corners = floatArrayOf(radii.topLeft, radii.topRight, radii.bottomRight, radii.bottomLeft)
    val steps = ceil(sqrt((corners.max() + edge) / pixel) * 1.5f).toInt().coerceIn(1,16)
    val square = radii == CornerRadius.ZERO
    val count = if (square) 4 else 4 * (steps + 1)
    fun contour(offset: Float): FloatArray {
        if (square) {
            val d = offset.coerceAtLeast(-limit)
            return floatArrayOf(rect.x-d, rect.y-d, rect.right+d, rect.y-d,
                rect.right+d, rect.bottom+d, rect.x-d, rect.bottom+d)
        }
        val points = FloatArray(count * 2)
        for (c in corners.indices) {
            val r = corners[c].coerceIn(0f,limit)
            val inset = max(r, -offset).coerceAtMost(limit)
            val cx = if (c == 0 || c == 3) rect.x + inset else rect.right - inset
            val cy = if (c < 2) rect.y + inset else rect.bottom - inset
            val radius = (inset + offset).coerceAtLeast(0f)
            for (i in 0..steps) {
                val angle = PI + (c + i.toDouble()/steps) * PI / 2
                val j = (c * (steps + 1) + i) * 2
                points[j] = cx + radius * cos(angle).toFloat()
                points[j+1] = cy + radius * sin(angle).toFloat()
            }
        }
        return points
    }
    fun color(x: Float, y: Float): Int = pack(when (paint) {
        is Paint.Solid -> paint.color
        is Paint.LinearGradient -> {
            val dx = paint.to.x - paint.from.x
            val dy = paint.to.y - paint.from.y
            paint.startColor.lerp(paint.endColor, ((x-paint.from.x)*dx + (y-paint.from.y)*dy)/(dx*dx+dy*dy).coerceAtLeast(0.00001f))
        }
        is Paint.RadialGradient -> paint.startColor.lerp(paint.endColor,
            (hypot(x-paint.center.x, y-paint.center.y)-paint.innerRadius)/(paint.outerRadius-paint.innerRadius).coerceAtLeast(0.00001f))
    })
    val outer = contour(edge)
    val face = contour(half - feather / 2f)
    val ring = stroke > 0f && half + feather / 2f < limit
    val inside = if (ring) contour(-half + feather / 2f) else face
    val hole = if (ring) contour(-edge) else inside
    // Evaluate colors now, while the backend still has this shape's opacity.
    val colors = IntArray(count) { color(face[it*2],face[it*2+1]) }
    val center = color(rect.centerX,rect.centerY)
    g.guiRenderState.addGuiElement(object : GuiElementRenderState {
        override fun pipeline() = if (image == null) RenderPipelines.GUI else RenderPipelines.GUI_TEXTURED
        override fun textureSetup() = image?.setup ?: TextureSetup.noTexture()
        override fun scissorArea() = clip
        override fun bounds() = visible
        override fun buildVertices(buffer: VertexConsumer) {
            fun vertex(x: Float, y: Float, rgba: Int) {
                val vertex = buffer.addVertexWith2DPose(pose,x,y)
                // The fringe sits just outside the rect; keep it inside the source region.
                if (image != null) vertex.setUv(
                    image.source.x + ((x-rect.x)/rect.width).coerceIn(0f,1f) * image.source.width,
                    image.source.y + ((y-rect.y)/rect.height).coerceIn(0f,1f) * image.source.height)
                vertex.setColor(rgba)
            }
            fun v(points: FloatArray, i: Int, transparent: Boolean = false) =
                vertex(points[i*2], points[i*2+1], if (transparent) colors[i] and 0xffffff else colors[i])
            for (i in 0 until count) {
                val j = (i+1) % count
                v(outer,i,true); v(face,i); v(face,j); v(outer,j,true)
                if (ring) {
                    v(face,i); v(inside,i); v(inside,j); v(face,j)
                    v(inside,i); v(hole,i,true); v(hole,j,true); v(inside,j)
                } else {
                    vertex(rect.centerX,rect.centerY,center)
                    v(face,j); v(face,i); v(face,i)
                }
            }
        }
    })
}

