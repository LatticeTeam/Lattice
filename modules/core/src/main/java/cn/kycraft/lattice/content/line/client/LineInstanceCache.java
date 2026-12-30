package cn.kycraft.lattice.content.line.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.Arrays;
import java.util.function.ToIntFunction;

/**
 * Immutable batch shared by client backends. Stores twelve contiguous floats per affine
 * transform, an RGB/model word and packed block/sky light. The double-precision origin
 * keeps small plugs stable at large coordinates. Safe to read from visual worker threads.
 */
public final class LineInstanceCache {
    private static final int FIXED_LIGHT = 1 << 30;
    private final Vec3 origin;
    private final AABB bounds;
    private final float[] transforms;
    private final int[] colours;
    private final int[] lights;

    LineInstanceCache(Builder b) {
        origin = b.origin;
        bounds = b.bounds;
        transforms = Arrays.copyOf(b.transforms, b.size * 12);
        colours = Arrays.copyOf(b.colours, b.size);
        lights = Arrays.copyOf(b.lights, b.size);
    }

    private LineInstanceCache(LineInstanceCache source, int[] lights) {
        this.origin = source.origin;
        this.bounds = source.bounds;
        this.transforms = source.transforms;
        this.colours = source.colours;
        this.lights = lights;
    }

    LineInstanceCache relight(ToIntFunction<BlockPos> sample, BlockPos.MutableBlockPos pos) {
        int[] changed = null;
        for (int i = 0, j = 9; i < size(); i++, j += 12) {
            if ((colours[i] & FIXED_LIGHT) != 0) continue;
            int value = sample.applyAsInt(pos.set(origin.x + transforms[j], origin.y + transforms[j + 1],
                    origin.z + transforms[j + 2]));
            if (value == lights[i]) continue;
            if (changed == null) changed = lights.clone();
            changed[i] = value;
        }
        return changed == null ? this : new LineInstanceCache(this, changed);
    }

    /** World origin of all stored transforms, in blocks. */
    public Vec3 origin() { return origin; }

    /** World bounds enclosing all models, including end fittings. */
    public AABB bounds() { return bounds; }

    /** Number of instances. */
    public int size() { return colours.length; }

    /** Unit model at a zero-based instance index. */
    public LineModel model(int i) { return colours[i] < 0 ? LineModel.TUBE : LineModel.BOX; }

    /** Opaque RGB tint at a zero-based instance index. */
    public int colour(int i) { return colours[i] & 0xffffff; }

    /** Minecraft packed light at a zero-based instance index. */
    public int light(int i) { return lights[i]; }

    /** Writes a transform relative to the supplied world render origin into the caller's reusable matrix. */
    public Matrix4f transform(int i, Vec3 renderOrigin, Matrix4f out) {
        int j = i * 12;
        return out.set(transforms[j], transforms[j + 1], transforms[j + 2], 0,
                transforms[j + 3], transforms[j + 4], transforms[j + 5], 0,
                transforms[j + 6], transforms[j + 7], transforms[j + 8], 0,
                corner(j, origin.x - renderOrigin.x),
                corner(j + 1, origin.y - renderOrigin.y),
                corner(j + 2, origin.z - renderOrigin.z), 1);
    }

    // Storing the axis centre keeps millimetre offsets out of the long-run translation.
    private float corner(int j, double offset) {
        return (float) (offset + transforms[j + 9]
                - .5 * ((double) transforms[j] + transforms[j + 3] + transforms[j + 6]));
    }

    static final class Builder {
        private final Vec3 origin;
        private final ToIntFunction<BlockPos> light;
        private AABB bounds;
        private float[] transforms = new float[12 * 16];
        private int[] colours = new int[16];
        private int[] lights = new int[16];
        private int size;

        Builder(Vec3 origin, ToIntFunction<BlockPos> light) {
            this.origin = origin;
            this.light = light;
            bounds = new AABB(origin, origin);
        }

        void add(LineModel model, Vec3 corner, Vec3 x, Vec3 y, Vec3 z, int colour, int packedLight) {
            if (size == colours.length) {
                transforms = Arrays.copyOf(transforms, size * 24);
                colours = Arrays.copyOf(colours, size * 2);
                lights = Arrays.copyOf(lights, size * 2);
            }
            int j = size * 12;
            put(j, x);
            put(j + 3, y);
            put(j + 6, z);
            Vec3 centre = corner.add(x.add(y).add(z).scale(.5));
            put(j + 9, centre.subtract(origin));
            bounds = bounds.minmax(new AABB(centre, centre).inflate(
                    extent(x.x, y.x, z.x), extent(x.y, y.y, z.y), extent(x.z, y.z, z.z)));
            colours[size] = (colour & 0xffffff) | (model == LineModel.TUBE ? Integer.MIN_VALUE : 0);
            if (packedLight >= 0) colours[size] |= FIXED_LIGHT;
            lights[size++] = packedLight < 0 ? light.applyAsInt(BlockPos.containing(centre)) : packedLight;
        }

        private static double extent(double a, double b, double c) {
            return (Math.abs(a) + Math.abs(b) + Math.abs(c)) * .5;
        }

        private void put(int j, Vec3 v) {
            transforms[j] = (float) v.x;
            transforms[j + 1] = (float) v.y;
            transforms[j + 2] = (float) v.z;
        }
    }
}
