#version 330
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

uniform sampler2D Sampler0;
in vec3 Position;
in vec4 Color;
in vec2 UV0;
out vec4 vertexColor;
out vec2 texCoord0;
out vec2 glyphCoord;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    vertexColor = Color;
    texCoord0 = UV0;
    // FontTexture insets each UV edge by 0.01 texels. Identify the actual
    // atlas corners even when the GUI batch changes the vertex index order.
    glyphCoord = step(vec2(0.5), fract(UV0 * vec2(textureSize(Sampler0, 0))));
}
