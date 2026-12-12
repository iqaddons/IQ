package net.iqaddons.mod.nanovg.rendering.minecraft

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.renderpearl.api.pipeline.RenderPipeline
import com.mojang.renderpearl.api.textures.FilterMode
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.font.TextRenderable
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import net.minecraft.client.renderer.state.gui.GuiElementRenderState
import org.joml.Matrix3x2f
import org.joml.Matrix4f

private val coveragePipeline = RenderPipelines.register(
    RenderPipeline.builder(RenderPipelines.GUI_TEXT_SNIPPET)
        .withLocation(Identifier.fromNamespaceAndPath("iq", "pipeline/gui_font"))
        .withVertexShader(Identifier.fromNamespaceAndPath("iq", "core/gui_font"))
        .withFragmentShader(Identifier.fromNamespaceAndPath("iq", "core/gui_font"))
        .build()
)

/** Use Minecraft's glyph cache and shaping, with a linear sampler limited to IQ text. */
internal fun submitIqText(graphics: GuiGraphicsExtractor, text: Font.PreparedText) {
    val batch = IqTextBatch(graphics)
    batch.add(text)
    batch.flush()
}

/**
 * Collects consecutive texts into as few GUI elements as possible: the GUI state compares each new
 * element with the ones already submitted. Glyphs keep their order, and a new element starts
 * whenever the texture, pipeline or clip changes.
 */
internal class IqTextBatch(private val graphics: GuiGraphicsExtractor) {
    private val elements = ArrayList<IqTextElement>()

    fun add(text: Font.PreparedText) {
        val pose = Matrix3x2f(graphics.pose())
        val clip = graphics.scissorStack.peek()
        val area = text.bounds()?.transformMaxBounds(pose) ?: return
        val visible = if (clip == null) area else area.intersection(clip) ?: return
        val matrix = Matrix4f().mul(pose)
        text.visit(object : Font.GlyphVisitor {
            override fun acceptRenderable(glyph: TextRenderable) {
                val last = elements.lastOrNull()
                val element = if (last != null && last.accepts(glyph, clip)) last
                else IqTextElement(glyph, clip, visible).also { elements += it }
                element.add(glyph, matrix, visible)
            }
        })
    }

    fun flush() {
        for (element in elements) graphics.guiRenderState.addGuiElement(element)
        elements.clear()
    }
}

private class IqTextElement(
    first: TextRenderable,
    private val clip: ScreenRectangle?,
    private var area: ScreenRectangle,
) : GuiElementRenderState {
    private val view = first.textureView()
    private val glyphPipeline = first.guiPipeline()
    private val pipeline = if (glyphPipeline === RenderPipelines.GUI_TEXT_GRAYSCALE) coveragePipeline else glyphPipeline
    private val texture = TextureSetup.singleTextureWithLightmap(view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR))
    private val glyphs = ArrayList<TextRenderable>()
    private val matrices = ArrayList<Matrix4f>()
    private var lastVisible = area

    fun accepts(glyph: TextRenderable, clip: ScreenRectangle?) =
        glyph.textureView() === view && glyph.guiPipeline() === glyphPipeline && clip == this.clip

    fun add(glyph: TextRenderable, matrix: Matrix4f, visible: ScreenRectangle) {
        glyphs += glyph
        matrices += matrix
        if (visible !== lastVisible) {
            lastVisible = visible
            area = union(area, visible)
        }
    }

    private fun union(a: ScreenRectangle, b: ScreenRectangle): ScreenRectangle {
        val left = minOf(a.left(), b.left())
        val top = minOf(a.top(), b.top())
        return ScreenRectangle(left, top, maxOf(a.right(), b.right()) - left, maxOf(a.bottom(), b.bottom()) - top)
    }

    override fun pipeline() = pipeline
    override fun textureSetup() = texture
    override fun scissorArea() = clip
    override fun bounds() = area
    override fun buildVertices(buffer: VertexConsumer) {
        for (i in glyphs.indices) glyphs[i].render(matrices[i], buffer, 0xF000F0, true)
    }
}
