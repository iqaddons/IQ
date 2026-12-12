package net.iqaddons.mod.nanovg.rendering.minecraft

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import net.iqaddons.mod.nanovg.IqNanoVg
import net.iqaddons.mod.nanovg.util.Rect
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.renderer.texture.AbstractTexture
import net.minecraft.resources.Identifier

/** A textured fill: [source] is the normalized region mapped onto the destination rect. */
internal class IqImageFill(val setup: TextureSetup, val source: Rect)

/**
 * A bundled IQ image with a full mip chain and linear sampling, matching how NanoVG draws it.
 * Minecraft's own textures are nearest-filtered, so icons shrunk 10:1 would lose most of their pixels.
 */
internal class IqImageTexture private constructor(label: String, base: NativeImage) : AbstractTexture() {
    val width = base.width
    val height = base.height
    val setup: TextureSetup

    init {
        // The command encoder rejects levels where the shorter side would shrink below one texel.
        val levels = 32 - Integer.numberOfLeadingZeros(minOf(width, height))
        val device = RenderSystem.getDevice()
        val gpu = device.createTexture(
            label, GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA8_UNORM, width, height, 1, levels,
        )
        val view = device.createTextureView(gpu)
        texture = gpu
        textureView = view
        setup = TextureSetup.singleTexture(view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR, true))
        val encoder = device.createCommandEncoder()
        var current = base
        try {
            for (level in 0 until levels) {
                if (level > 0) {
                    val next = halve(current)
                    if (current !== base) current.close()
                    current = next
                }
                encoder.writeToTexture(gpu, current, level, 0, 0, 0)
            }
        } finally {
            if (current !== base) current.close()
        }
    }

    companion object {
        private val cache = HashMap<String, IqImageTexture?>()

        fun load(resourcePath: String): IqImageTexture? {
            // A failed load is cached as null, so a missing image is not retried every frame.
            if (!cache.containsKey(resourcePath)) cache[resourcePath] = read(resourcePath)
            return cache[resourcePath]
        }

        private fun read(resourcePath: String): IqImageTexture? = try {
            val stream = IqImageTexture::class.java.getResourceAsStream(resourcePath)
                ?: throw java.io.FileNotFoundException(resourcePath)
            stream.use { input ->
                NativeImage.read(input).use { image ->
                    IqImageTexture("IQ $resourcePath", image).also {
                        // The texture manager owns the GPU memory and frees it on shutdown.
                        val id = Identifier.fromNamespaceAndPath("iq", "image/" + resourcePath.removePrefix("/").lowercase())
                        Minecraft.getInstance().textureManager.register(id, it)
                    }
                }
            }
        } catch (e: java.io.IOException) {
            IqNanoVg.logger.warn("Failed to load image: {}", resourcePath, e)
            null
        }

        /** Area average weighted by alpha, so transparent texels do not darken the edges. */
        private fun halve(source: NativeImage): NativeImage {
            val width = source.width / 2
            val height = source.height / 2
            val result = NativeImage(width, height, false)
            for (y in 0 until height) {
                val top = y * source.height / height
                val bottom = (y + 1) * source.height / height
                for (x in 0 until width) {
                    val left = x * source.width / width
                    val right = (x + 1) * source.width / width
                    var a = 0
                    var r = 0
                    var g = 0
                    var b = 0
                    for (sy in top until bottom) for (sx in left until right) {
                        val pixel = source.getPixel(sx, sy)
                        val alpha = pixel ushr 24
                        a += alpha
                        r += (pixel shr 16 and 0xFF) * alpha
                        g += (pixel shr 8 and 0xFF) * alpha
                        b += (pixel and 0xFF) * alpha
                    }
                    val count = (bottom - top) * (right - left)
                    val average = if (a == 0) 0
                    else ((a / count) shl 24) or ((r / a) shl 16) or ((g / a) shl 8) or (b / a)
                    result.setPixel(x, y, average)
                }
            }
            return result
        }
    }
}
