#include "flywheel:util/matrix.glsl"

// Use the same conservative visibility bound for neighbouring sub-block parts.
// A socket, its latch and a seated plug can be only millimetres from the panel.
void flw_transformBoundingSphere(in FlwInstance instance, inout vec3 center, inout float radius) {
    transformBoundingSphere(instance.pose, center, radius);
    if (radius < 0.5) {
        center = floor(center) + vec3(0.5);
        // Half the block diagonal plus the maximum radius of a small part.
        radius = 0.866026 + 0.5;
    }
}
