#version 150
uniform samplerBuffer Instances;
uniform mat4 Projection;
uniform vec3 Offset;
uniform int First;
uniform bool Tube;
uniform float Pixel;
uniform float Darken;
in vec3 Position;
in vec3 Normal;
out vec4 colour;

void main() {
    int base = 4 * (First + gl_InstanceID);
    vec4 x = texelFetch(Instances, base);
    vec4 y = texelFetch(Instances, base + 1);
    vec4 z = texelFetch(Instances, base + 2);
    vec4 tint = texelFetch(Instances, base + 3);
    mat3 axes = transpose(mat3(x.xyz, y.xyz, z.xyz));
    vec3 origin = Offset + vec3(x.w, y.w, z.w);
    int light = int(tint.w);
    float brightness = max(float((light >> 4) & 15), float(light >> 20) - Darken);
    vec3 rgb = tint.rgb * (0.35 + 0.65 * brightness / 15.0);
    if (Tube) {
        vec3 a = origin + (axes[0] + axes[1]) * 0.5;
        vec3 b = a + axes[2];
        float diameter = length(axes[0]);
        float pixelA = Pixel * (Projection * vec4(a, 1.0)).w;
        float pixelB = Pixel * (Projection * vec4(b, 1.0)).w;
        // For sub-pixel cables the first quad becomes a screen-facing strip.
        if (min(pixelA, pixelB) > diameter) {
            int i = gl_VertexID;
            bool end = i == 1 || i == 2 || i == 4;
            float width = end ? pixelB : pixelA;
            vec3 direction = cross(axes[2], a);
            vec3 side = direction / max(length(direction), 1e-10);
            vec3 p = (end ? b : a) + side * width * ((i == 2 || i == 4 || i == 5) ? 0.5 : -0.5);
            gl_Position = Projection * vec4(p, 1.0);
            colour = vec4(rgb, diameter / width);
            return;
        }
    }
    vec3 n = normalize(mat3(normalize(axes[0]), normalize(axes[1]), normalize(axes[2])) * Normal);
    colour = vec4(rgb * (0.78 + dot(n, vec3(0.09, 0.21, -0.08))), 1.0);
    gl_Position = Projection * vec4(origin + axes * Position, 1.0);
}
