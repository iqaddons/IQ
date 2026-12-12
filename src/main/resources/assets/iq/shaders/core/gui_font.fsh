#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
layout(location = 2) in vec4 vertexColor;
layout(location = 3) in vec2 texCoord0;
layout(location = 4) in vec2 glyphCoord;
layout(location = 0) out vec4 fragColor;

// Emulate a transparent border around this glyph, even if its atlas neighbors contain ink.
float sampleGlyph(vec2 point, vec2 firstCenter, vec2 lastCenter, vec2 atlasSize) {
    vec2 inside = clamp(point, firstCenter, lastCenter);
    vec2 weight = max(vec2(1.0) - abs(point - inside) * atlasSize, vec2(0.0));
    return textureLod(Sampler0, inside, 0.0).r * weight.x * weight.y;
}

void main() {
    vec2 dx = dFdx(texCoord0);
    vec2 dy = dFdy(texCoord0);
    // Each atlas axis is an affine function of its corresponding unit-quad axis.
    vec2 extent = (abs(dx) + abs(dy)) / max(fwidth(glyphCoord), vec2(1e-8));
    vec2 origin = texCoord0 - glyphCoord * extent;
    vec2 atlasSize = vec2(textureSize(Sampler0, 0));
    vec2 firstCenter = (round(origin * atlasSize) + 0.5) / atlasSize;
    vec2 lastCenter = (round((origin + extent) * atlasSize) - 0.5) / atlasSize;

    // One texel per pixel (the backend snaps size and position for this): read the texel as is.
    // The 4-tap average below would blend each texel with its neighbors and soften small text.
    vec2 texelsPerPixel = vec2(length(dx * atlasSize), length(dy * atlasSize));
    float coverage;
    if (all(lessThan(abs(texelsPerPixel - vec2(1.0)), vec2(0.02)))) {
        coverage = sampleGlyph(texCoord0, firstCenter, lastCenter, atlasSize);
    } else {
        vec2 x = 0.25 * dx;
        vec2 y = 0.25 * dy;
        coverage = 0.25 * (sampleGlyph(texCoord0 - x - y, firstCenter, lastCenter, atlasSize)
                         + sampleGlyph(texCoord0 + x - y, firstCenter, lastCenter, atlasSize)
                         + sampleGlyph(texCoord0 - x + y, firstCenter, lastCenter, atlasSize)
                         + sampleGlyph(texCoord0 + x + y, firstCenter, lastCenter, atlasSize));
    }
    // GUI_TEXT uses straight-alpha blending. Coverage belongs only in alpha.
    // Give partial pixels a small lift to match NanoVG's thin stems on dark panels.
    coverage += 0.24 * coverage * (1.0 - coverage);
    vec4 ink = vertexColor * ColorModulator;
    fragColor = vec4(ink.rgb, ink.a * coverage);
}
