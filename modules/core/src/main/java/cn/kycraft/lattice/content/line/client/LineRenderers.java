package cn.kycraft.lattice.content.line.client;

import cn.kycraft.lattice.content.line.EndFlag;
import cn.kycraft.lattice.content.line.Label;
import cn.kycraft.lattice.content.line.LineView;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;

/** Client-thread registry and local mesh cache for types opted into server synchronization. */
@EventBusSubscriber(modid = "lattice", value = Dist.CLIENT)
public final class LineRenderers {
    private LineRenderers() {}

    private record Style(DefaultLineRenderer cable, DefaultLabelRenderer label) {}
    private record Flag(EndFlag face, Label label) {}
    private record Part(LineView view, Style style, AABB bounds, LineInstanceCache batch, List<Flag> flags) {}
    private static final Map<ResourceLocation, DefaultInterfaceRenderer> FITTINGS = new HashMap<>();
    private static final Map<Long, List<LineInstanceCache>> PANELS = new HashMap<>();
    private static final List<LineRenderBackend> BACKENDS = new ArrayList<>(List.of(new OpenGlLineBackend()));
    private static LineRenderBackend active;
    private static final Map<ResourceLocation, Style> STYLES = new HashMap<>();
    private static final Set<ResourceLocation> MARK_TYPES = new HashSet<>();
    private static final Map<UUID, List<LineView.Mark>> MARKS = new HashMap<>();
    private static final Map<UUID, List<Part>> PARTS = new HashMap<>();

    /**
     * Requests local fitting marks for a type drawn by an external carrier renderer. Call during
     * client setup alongside the common LineViews registration. A cable mesh is optional.
     */
    public static void trackMarks(ResourceLocation type) {
        MARK_TYPES.add(type);
    }

    /**
     * Returns the immutable, world-space marks currently in view for this carrier on the client
     * thread. The same list can be used as a cache key until a page changes or the view unloads.
     */
    public static List<LineView.Mark> marks(UUID id) {
        return MARKS.getOrDefault(id, List.of());
    }

    /** Registers a cable renderer and its automatic hover legend during client setup. */
    public static void register(ResourceLocation type, DefaultLineRenderer renderer, DefaultLabelRenderer label) {
        if (STYLES.putIfAbsent(type, new Style(renderer, label)) != null)
            throw new IllegalArgumentException("Duplicate line renderer: " + type);
    }

    /** Registers a socket and plug renderer for one mechanical family during client setup. */
    public static void registerInterface(ResourceLocation type, DefaultInterfaceRenderer renderer) {
        if (FITTINGS.putIfAbsent(type, renderer) != null)
            throw new IllegalArgumentException("Duplicate interface renderer: " + type);
    }

    /** Registers a client backend in descending priority order. Earlier registrations win ties. */
    public static void registerBackend(LineRenderBackend backend) {
        BACKENDS.add(backend);
        BACKENDS.sort(Comparator.comparingInt(LineRenderBackend::priority).reversed());
    }

    static void fitting(LineView.Mark mark, DefaultLineRenderer.Mesh mesh) {
        var renderer = mark.fitting().map(FITTINGS::get).orElse(null);
        if (renderer == null) return;
        if (mark.kind() == LineView.Kind.SOCKET) renderer.socket(mark, mesh);
        else renderer.plug(mark, mesh);
    }

    /** Replaces or appends one section's visible device receptacles on the client thread. */
    public static void sockets(ResourceLocation dimension, long section, boolean first, List<LineView.Mark> marks) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(dimension)) return;
        if (first) {
            var old = PANELS.remove(section);
            if (active != null && old != null) old.forEach(active::remove);
        }
        if (marks.isEmpty()) return;
        var origin = Vec3.atLowerCornerOf(SectionPos.of(section).origin());
        var builder = new LineInstanceCache.Builder(origin, pos -> LevelRenderer.getLightColor(level, pos));
        var mesh = new DefaultLineRenderer.Mesh(builder);
        marks.forEach(mark -> fitting(mark, mesh));
        var batch = new LineInstanceCache(builder);
        if (batch.size() == 0) return;
        PANELS.computeIfAbsent(section, key -> new ArrayList<>()).add(batch);
        if (active != null) active.add(batch);
    }

    /** Applies one ordered server page. A null view removes the cached line. Called on the client thread. */
    public static void accept(ResourceLocation dimension, UUID id, boolean first, LineView view) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(dimension)) return;
        if (first) {
            MARKS.remove(id);
            var old = PARTS.remove(id);
            if (active != null && old != null) old.forEach(part -> active.remove(part.batch));
        }
        if (view == null) return;
        if (MARK_TYPES.contains(view.type()) && !view.marks().isEmpty()) {
            var marks = new ArrayList<>(marks(id));
            marks.addAll(view.marks());
            MARKS.put(id, List.copyOf(marks));
        }
        var style = STYLES.get(view.type());
        if (style == null) return;
        var builder = new LineInstanceCache.Builder(view.points().getFirst(), pos -> LevelRenderer.getLightColor(level, pos));
        var mesh = new DefaultLineRenderer.Mesh(builder);
        style.cable.build(view, mesh);
        var flags = new ArrayList<Flag>(2);
        for (var mark : view.marks()) {
            if (mark.label().text().isBlank()) continue;
            if (mark.kind() != LineView.Kind.A && mark.kind() != LineView.Kind.B) continue;
            var face = EndFlag.at(view.points(), mark.kind() == LineView.Kind.A, view.radius());
            style.label.flag(face, view.radius(), style.cable.colour(view), mesh);
            flags.add(new Flag(face, mark.label()));
        }
        var batch = new LineInstanceCache(builder);
        if (batch.size() == 0) return;
        PARTS.computeIfAbsent(id, key -> new ArrayList<>()).add(new Part(view, style, batch.bounds().inflate(.002), batch, flags));
        if (active != null) active.add(batch);
    }

    /** Refreshes late chunk light and lamp changes once per second, sampling each occupied block once. */
    @SubscribeEvent
    public static void refreshLight(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (active == null || mc.level == null || mc.player == null || mc.player.tickCount % 20 != 0 || mc.isPaused()) return;
        var levels = new Long2IntOpenHashMap();
        levels.defaultReturnValue(-1);
        var cursor = new BlockPos.MutableBlockPos();
        ToIntFunction<BlockPos> sample = pos -> {
            long key = pos.asLong();
            int light = levels.get(key);
            if (light < 0) {
                light = LevelRenderer.getLightColor(mc.level, pos);
                levels.put(key, light);
            }
            return light;
        };
        for (var list : PARTS.values()) list.replaceAll(part -> {
            var batch = refresh(part.batch, sample, cursor);
            return part.batch == batch ? part : new Part(part.view, part.style, part.bounds, batch, part.flags);
        });
        for (var list : PANELS.values()) list.replaceAll(batch -> refresh(batch, sample, cursor));
    }

    private static LineInstanceCache refresh(LineInstanceCache batch, ToIntFunction<BlockPos> sample,
                                             BlockPos.MutableBlockPos cursor) {
        var updated = batch.relight(sample, cursor);
        if (batch != updated) {
            active.remove(batch);
            active.add(updated);
        }
        return updated;
    }

    /** Releases retained meshes and the selected backend when the client world closes. */
    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ClientLevel)) return;
        if (active != null) active.clear();
        active = null;
        PANELS.clear();
        PARTS.clear();
        MARKS.clear();
    }

    static LineRenderBackend select(ClientLevel level) {
        for (var backend : BACKENDS) if (backend.available(level)) return backend;
        throw new IllegalStateException("Missing built-in line backend");
    }

    /** Rechecks engine availability across renderer reloads and transfers ownership exactly once. */
    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
        var level = Minecraft.getInstance().level;
        if (level == null || active == null && PARTS.isEmpty() && PANELS.isEmpty()) return;
        var selected = select(level);
        if (active != selected) {
            if (active != null) active.clear();
            active = selected;
            PARTS.values().forEach(list -> list.forEach(part -> active.add(part.batch)));
            PANELS.values().forEach(list -> list.forEach(active::add));
        }
        active.render(event);
        printFlags(event);
    }

    private static void printFlags(RenderLevelStageEvent event) {
        var mc = Minecraft.getInstance();
        var eye = event.getCamera().getPosition();
        var buffers = mc.renderBuffers().bufferSource();
        // Omit unreadably small glyphs at a distance. The physical flags remain instanced.
        double reach = Math.min(3, .0011 * mc.getWindow().getHeight() * event.getProjectionMatrix().m11());
        boolean printed = false;
        for (var pieces : PARTS.values()) for (var part : pieces) {
            if (part.flags.isEmpty() || part.bounds.distanceToSqr(eye) > reach * reach) continue;
            for (var flag : part.flags) {
                if (eye.distanceToSqr(flag.face.centre()) > reach * reach
                        || !event.getFrustum().isVisible(new AABB(flag.face.centre(), flag.face.centre()).inflate(.03))) continue;
                part.style.label.print(flag.face, flag.label, eye, buffers);
                printed = true;
            }
        }
        if (printed) buffers.endBatch();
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
        Label selectedFlag = null;
        for (var pieces : PARTS.values()) for (var piece : pieces) {
            if (!piece.bounds.contains(eye) && piece.bounds.clip(eye, hit).isEmpty()) continue;
            var pick = piece.view.pick(eye, hit, .001);
            if (pick.isPresent()) {
                hit = pick.get();
                chosen = piece;
                selectedFlag = null;
            }
            for (var flag : piece.flags) {
                var tab = flag.face.pick(eye, hit);
                if (tab.isPresent()) {
                    hit = tab.get();
                    chosen = piece;
                    selectedFlag = flag.label;
                }
            }
            for (var mark : piece.view.marks()) {
                var renderer = mark.fitting().map(FITTINGS::get).orElse(null);
                if (renderer == null) continue;
                var plug = renderer.pick(mark, eye, hit);
                if (plug.isPresent()) {
                    hit = plug.get();
                    chosen = piece;
                    selectedFlag = null;
                }
            }
        }
        if (chosen != null) {
            var labels = chosen.style.label;
            var label = selectedFlag == null ? labels.select(chosen.view, hit) : selectedFlag;
            labels.render(event.getGuiGraphics(), label, chosen.style.cable.colour(chosen.view));
        }
    }
}
