package cn.kycraft.lattice.create.client;

import cn.kycraft.lattice.content.line.client.LineInstanceCache;
import cn.kycraft.lattice.content.line.client.LineModel;
import cn.kycraft.lattice.content.line.client.LineRenderBackend;
import dev.engine_room.flywheel.api.backend.BackendManager;
import dev.engine_room.flywheel.api.model.Model;
import dev.engine_room.flywheel.api.vertex.MutableVertexList;
import dev.engine_room.flywheel.api.visual.Effect;
import dev.engine_room.flywheel.api.visual.EffectVisual;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import dev.engine_room.flywheel.lib.instance.InstanceTypes;
import dev.engine_room.flywheel.lib.instance.SimpleInstanceType;
import dev.engine_room.flywheel.lib.instance.TransformedInstance;
import dev.engine_room.flywheel.lib.material.SimpleMaterial;
import dev.engine_room.flywheel.lib.model.QuadMesh;
import dev.engine_room.flywheel.lib.model.SimpleModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector4f;
import org.joml.Vector4fc;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Uses the level's effect manager so cables can span chunks without a block entity. */
final class FlywheelLineBackend implements LineRenderBackend {
    private final Map<LineInstanceCache, Batch> batches = new IdentityHashMap<>();
    private VisualizationManager manager;

    @Override public int priority() { return 100; }

    @Override
    public boolean available(ClientLevel level) {
        return BackendManager.isBackendOn() && VisualizationManager.supportsVisualization(level)
                && VisualizationManager.get(level) != null;
    }

    @Override
    public void add(LineInstanceCache batch) {
        var effect = new Batch(Minecraft.getInstance().level, batch);
        batches.put(batch, effect);
        if (manager != null) manager.effects().queueAdd(effect);
    }

    @Override
    public void remove(LineInstanceCache batch) {
        var effect = batches.remove(batch);
        if (manager != null && effect != null) manager.effects().queueRemove(effect);
    }

    @Override
    public void render(RenderLevelStageEvent event) {
        var current = VisualizationManager.get(Minecraft.getInstance().level);
        if (current == manager) return;
        detach();
        manager = current;
        if (manager != null) batches.values().forEach(manager.effects()::queueAdd);
    }

    private void detach() {
        if (manager != null) batches.values().forEach(manager.effects()::queueRemove);
        manager = null;
    }

    @Override
    public void clear() {
        detach();
        batches.clear();
    }

    private record Batch(ClientLevel level, LineInstanceCache cache) implements Effect {
        @Override
        public EffectVisual<?> visualize(VisualizationContext context, float partialTick) {
            return new CableVisual(context, cache);
        }
    }

    private static final class CableVisual implements EffectVisual<Batch> {
        private static final SimpleInstanceType<TransformedInstance> LINE = SimpleInstanceType
                .<TransformedInstance>builder(TransformedInstance::new)
                .layout(InstanceTypes.TRANSFORMED.layout())
                .writer(InstanceTypes.TRANSFORMED.writer())
                .vertexShader(InstanceTypes.TRANSFORMED.vertexShader())
                .cullShader(ResourceLocation.fromNamespaceAndPath("lattice", "instance/cull/line.glsl"))
                .build();
        private static final Model BOX = model(LineModel.BOX);
        private static final Model TUBE = model(LineModel.TUBE);
        private final TransformedInstance[] instances;

        private static Model model(LineModel shape) {
            var material = new SimpleMaterial.Builder()
                    .texture(ResourceLocation.fromNamespaceAndPath("neoforge", "textures/white.png"))
                    .mipmap(false).useOverlay(false).useLight(true).build();
            return new SimpleModel(List.of(new Model.ConfiguredMesh(material, new UnitMesh(shape))));
        }

        CableVisual(VisualizationContext context, LineInstanceCache cache) {
            var origin = Vec3.atLowerCornerOf(context.renderOrigin());
            var boxes = context.instancerProvider().instancer(LINE, BOX);
            var tubes = context.instancerProvider().instancer(LINE, TUBE);
            instances = new TransformedInstance[cache.size()];
            for (int i = 0; i < instances.length; i++) {
                var instance = (cache.model(i) == LineModel.BOX ? boxes : tubes).createInstance();
                cache.transform(i, origin, instance.pose);
                instance.colorRgb(cache.colour(i)).light(cache.light(i));
                instance.setChanged();
                instances[i] = instance;
            }
        }

        @Override public void update(float partialTick) {} // Immutable batches are replaced on edit.

        @Override
        public void delete() {
            for (var instance : instances) instance.delete();
        }
    }

    private record UnitMesh(LineModel model) implements QuadMesh {
        @Override public int vertexCount() { return model.vertexCount(); }
        @Override public Vector4fc boundingSphere() { return new Vector4f(.5f, .5f, .5f, .867f); }

        @Override
        public void write(MutableVertexList out) {
            for (int i = 0; i < model.vertexCount(); i++) {
                out.x(i, model.component(i, 0));
                out.y(i, model.component(i, 1));
                out.z(i, model.component(i, 2));
                out.normalX(i, model.component(i, 3));
                out.normalY(i, model.component(i, 4));
                out.normalZ(i, model.component(i, 5));
                out.u(i, .5f);
                out.v(i, .5f);
                out.r(i, 1);
                out.g(i, 1);
                out.b(i, 1);
                out.a(i, 1);
                out.light(i, 0);
                out.overlay(i, OverlayTexture.NO_OVERLAY);
            }
        }
    }
}
