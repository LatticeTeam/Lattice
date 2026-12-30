package test.lattice.core.line;

import cn.kycraft.lattice.content.line.LineView;
import cn.kycraft.lattice.content.line.client.DefaultInterfaceRenderer;
import cn.kycraft.lattice.content.line.client.DefaultLabelRenderer;
import cn.kycraft.lattice.content.line.client.DefaultLineRenderer;
import cn.kycraft.lattice.content.line.client.LineRenderers;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/** Adds coloured strain relief to the stock jacket and uses the stock label without overrides. */
@EventBusSubscriber(modid = "lattice", value = Dist.CLIENT)
public final class CableRenderers extends DefaultLineRenderer {
    private final int boot;

    private CableRenderers(int jacket, int boot) {
        super(jacket);
        this.boot = boot;
    }

    /** Client-only setup keeps render classes off the dedicated server. */
    @SubscribeEvent
    public static void register(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            LineRenderers.registerInterface(TestCables.RJ45, new DefaultInterfaceRenderer(.017, .013, 0x2363b3));
            LineRenderers.registerInterface(TestCables.LC, new DefaultInterfaceRenderer(.010, .009, 0x12b798));
            var label = new DefaultLabelRenderer();
            LineRenderers.register(TestCables.COPPER, new CableRenderers(0x229bff, 0x1452a6), label);
            LineRenderers.register(TestCables.FIBRE, new CableRenderers(0xffbd12, 0x2de1b6), label);
        });
    }

    @Override
    protected void fitting(LineView line, LineView.Mark mark, Mesh mesh) {
        super.fitting(line, mark, mesh);
        double r = line.radius();
        if (mark.kind() != LineView.Kind.ATTACHMENT) {
            double z = mark.connected() ? .04 : .05;
            mesh.band(mark, z, z + 2 * r, 1.28 * r, boot);
        }
    }
}
