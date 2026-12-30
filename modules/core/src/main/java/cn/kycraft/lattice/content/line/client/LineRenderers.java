package cn.kycraft.lattice.content.line.client;

import cn.kycraft.lattice.content.line.LineView;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Client-thread registry and local mesh cache for types opted into server synchronization. */
@EventBusSubscriber(modid = "lattice", value = Dist.CLIENT)
public final class LineRenderers {
    private LineRenderers() {}

    private record Style(DefaultLineRenderer cable, DefaultLabelRenderer label) {}
    private record Part(LineView view, Style style, AABB bounds, List<DefaultLineRenderer.Quad> quads) {}
    private static final Map<ResourceLocation, Style> STYLES = new HashMap<>();
    private static final Map<UUID, List<Part>> PARTS = new HashMap<>();

    /** Registers a cable renderer and its automatic hover legend during client setup. */
    public static void register(ResourceLocation type, DefaultLineRenderer renderer, DefaultLabelRenderer label) {
        if (STYLES.putIfAbsent(type, new Style(renderer, label)) != null)
            throw new IllegalArgumentException("Duplicate line renderer: " + type);
    }

    /** Applies one ordered server page. A null view removes the cached line. Called on the client thread. */
    public static void accept(ResourceLocation dimension, UUID id, boolean first, LineView view) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(dimension)) return;
        if (first) PARTS.remove(id);
        if (view == null) return;
        var style = STYLES.get(view.type());
        if (style == null) return;
        var quads = new ArrayList<DefaultLineRenderer.Quad>();
        style.cable.build(view, new DefaultLineRenderer.Mesh(quads));
        var bounds = new AABB(view.points().getFirst(), view.points().getFirst());
        for (var point : view.points()) bounds = bounds.minmax(new AABB(point, point));
        PARTS.computeIfAbsent(id, key -> new ArrayList<>())
                .add(new Part(view, style, bounds.inflate(view.radius() * 2 + .05), quads));
    }

    /** Releases every mesh when its client world closes. */
    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel) PARTS.clear();
    }

    /** Batches visible sleeves and jackets in one depth-tested pass. */
    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || PARTS.isEmpty()) return;
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        var layer = RenderType.debugQuads();
        var target = buffers.getBuffer(layer);
        var eye = event.getCamera().getPosition();
        var pose = event.getPoseStack().last().pose();
        var look = new Vec3(event.getCamera().getLookVector());
        double angle = 2d / (Minecraft.getInstance().getWindow().getHeight() * event.getProjectionMatrix().m11());
        for (var pieces : PARTS.values()) for (var piece : pieces) {
            if (!event.getFrustum().isVisible(piece.bounds)) continue;
            if (piece.bounds.distanceToSqr(eye) * angle * angle > 4 * piece.view.radius() * piece.view.radius()) {
                thinSpan(target, pose, eye, look, angle, piece);
                continue;
            }
            for (var q : piece.quads) {
                vertex(target, pose, eye, q.a(), q.colour());
                vertex(target, pose, eye, q.b(), q.colour());
                vertex(target, pose, eye, q.c(), q.colour());
                vertex(target, pose, eye, q.d(), q.colour());
            }
        }
        buffers.endBatch(layer);
    }

    // A tube narrower than a pixel would flicker as the camera moves. Conserve its
    // apparent area with a camera-facing strip and proportional opacity at each end.
    private static void thinSpan(VertexConsumer sink, Matrix4f pose, Vec3 eye, Vec3 look, double angle, Part part) {
        var points = part.view.points();
        double diameter = part.view.radius() * 2;
        int rgb = part.style.cable.colour(part.view) & 0xffffff;
        for (int i = 1; i < points.size(); i++) {
            Vec3 a = points.get(i - 1), b = points.get(i);
            Vec3 normal = b.subtract(a).cross(eye.subtract(a)).normalize();
            double wa = Math.max(diameter, angle * a.subtract(eye).dot(look));
            double wb = Math.max(diameter, angle * b.subtract(eye).dot(look));
            if (wa <= 0 || wb <= 0) continue;
            int ca = rgb | ((int) (255 * diameter / wa) << 24);
            int cb = rgb | ((int) (255 * diameter / wb) << 24);
            vertex(sink, pose, eye, a.add(normal.scale(wa * .5)), ca);
            vertex(sink, pose, eye, b.add(normal.scale(wb * .5)), cb);
            vertex(sink, pose, eye, b.add(normal.scale(-wb * .5)), cb);
            vertex(sink, pose, eye, a.add(normal.scale(-wa * .5)), ca);
        }
    }

    private static void vertex(VertexConsumer sink, Matrix4f matrix, Vec3 eye, Vec3 point, int colour) {
        sink.addVertex(matrix, (float) (point.x - eye.x), (float) (point.y - eye.y), (float) (point.z - eye.z))
                .setColor(colour);
    }

    /** Tests the visible part of the crosshair ray and shows only the frontmost line's label. */
    @SubscribeEvent
    public static void hover(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (PARTS.isEmpty() || mc.player == null || mc.level == null || mc.screen != null || mc.options.hideGui) return;
        var camera = mc.gameRenderer.getMainCamera();
        Vec3 eye = camera.getPosition();
        Vec3 far = eye.add(new Vec3(camera.getLookVector()).scale(mc.player.blockInteractionRange()));
        var stop = mc.level.clip(new ClipContext(eye, far, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
        Vec3 hit = stop.getLocation();
        Part chosen = null;
        for (var pieces : PARTS.values()) for (var piece : pieces) {
            if (!piece.bounds.contains(eye) && piece.bounds.clip(eye, hit).isEmpty()) continue;
            var pick = piece.view.pick(eye, hit, .001);
            if (pick.isEmpty()) continue;
            hit = pick.get();
            chosen = piece;
        }
        if (chosen != null) {
            var labels = chosen.style.label;
            labels.render(event.getGuiGraphics(), labels.select(chosen.view, hit), chosen.style.cable.colour(chosen.view));
        }
    }
}
