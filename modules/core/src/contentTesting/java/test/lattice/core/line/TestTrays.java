package test.lattice.core.line;

import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.TrayPath;
import cn.kycraft.lattice.registration.minecraft.block.BlockReg;
import io.micronaut.context.annotation.Context;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import test.lattice.core.CoreTestApplication;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.DOUBLE_BLOCK_HALF;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;

/** Placeable line fixtures for development worlds. Both items use the same physical channel. */
@Context
@EventBusSubscriber(modid = "lattice")
public class TestTrays {
    static final ResourceLocation CHANNEL = ResourceLocation.parse("lattice:test_tray");
    static final BlockReg<TestTrayBlock> FLAT = BlockReg.of("test_line_tray", TestTrayBlock::new)
            .withDefaultBlockItem("test_line_tray").setParent(CoreTestApplication.registry);
    static final BlockReg<CornerTrayBlock> CORNER = BlockReg.of("test_tray_corner", CornerTrayBlock::new)
            .withDefaultBlockItem("test_tray_corner").setParent(CoreTestApplication.registry);
    static final BlockReg<TestSlopeBlock> SLOPE = BlockReg.of("test_slope_tray", TestSlopeBlock::new)
            .withDefaultBlockItem("test_slope_tray").setParent(CoreTestApplication.registry);

    /** Exposes both test items alongside the vanilla functional blocks. */
    @SubscribeEvent
    public static void items(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(FLAT.getEntry());
            event.accept(SLOPE.getEntry());
            event.accept(CORNER.getEntry());
        }
    }

    /** Supplies one path per occupied block, shared by both halves of the incline. */
    @SubscribeEvent
    public static void register(RegisterCapabilitiesEvent event) {
        event.registerBlock(LineBlocks.CAPABILITY, (level, pos, state, entity, channel) -> {
            if (!CHANNEL.equals(channel)) return null;
            var path = state.is(FLAT.getEntry()) ? TestTrayBlock.path(state)
                    : state.is(CORNER.getEntry()) ? CornerTrayBlock.path(state)
                    : TrayPath.slope(state.getValue(HORIZONTAL_FACING), state.getValue(DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER);
            return path.template(pos, channel, 96, .2);
        }, FLAT.getEntry(), SLOPE.getEntry(), CORNER.getEntry());
    }
}
