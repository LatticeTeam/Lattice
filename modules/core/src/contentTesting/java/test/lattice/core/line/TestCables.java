package test.lattice.core.line;

import cn.kycraft.lattice.content.line.Label;
import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LineEntry;
import cn.kycraft.lattice.content.line.LineViews;
import cn.kycraft.lattice.registration.minecraft.block.BlockReg;
import cn.kycraft.lattice.registration.minecraft.item.ItemReg;
import io.micronaut.context.annotation.Context;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import test.lattice.core.CoreTestApplication;

/** Development-only cable reels, writable tag and open patch cabinet. */
@Context
@EventBusSubscriber(modid = "lattice")
public class TestCables {
    static final ResourceLocation COPPER = ResourceLocation.parse("lattice:test_ethernet");
    static final ResourceLocation FIBRE = ResourceLocation.parse("lattice:test_fibre");
    static final ResourceLocation RJ45 = ResourceLocation.parse("lattice:rj45");
    static final ResourceLocation LC = ResourceLocation.parse("lattice:lc");
    static final ResourceLocation TAG = ResourceLocation.parse("lattice:test_cable_label");
    static final BlockReg<PatchRackBlock> RACK = BlockReg.of("test_patch_rack", PatchRackBlock::new)
            .withDefaultBlockItem("test_patch_rack").setParent(CoreTestApplication.registry);
    static final ItemReg<CableReel> ETHERNET = ItemReg.of(COPPER.getPath(),
            props -> new CableReel(props, COPPER, new Label("CAT 6A"))).setParent(CoreTestApplication.registry);
    static final ItemReg<CableReel> OPTICAL = ItemReg.of(FIBRE.getPath(),
            props -> new CableReel(props, FIBRE, new Label("OS2  ·  LC"))).setParent(CoreTestApplication.registry);
    static final ItemReg<CableTag> LABEL = ItemReg.of(TAG.getPath(),
            props -> new CableTag(props, new Label("ID  01"))).setParent(CoreTestApplication.registry);

    /** Enables only the two public test cable types. Tray carriers remain invisible. */
    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        LineViews.register(COPPER);
        LineViews.register(FIBRE);
        LineViews.registerSockets(RJ45);
        LineViews.registerSockets(LC);
    }

    /** Delegates all internal wiring decisions to the cabinet. */
    @SubscribeEvent
    public static void rack(RegisterCapabilitiesEvent event) {
        event.registerBlock(LineBlocks.CAPABILITY, (level, pos, state, entity, channel) ->
                PatchRackBlock.channel(pos, state, channel), RACK.getEntry());
        event.registerBlock(LineEntry.CAPABILITY, (level, pos, state, entity, request) ->
                PatchRackBlock.entry(pos, state, request), RACK.getEntry());
    }

    /** Groups the fixtures with the other functional test blocks. */
    @SubscribeEvent
    public static void items(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() != CreativeModeTabs.FUNCTIONAL_BLOCKS) return;
        event.accept(RACK.getEntry());
        event.accept(ETHERNET.getEntry());
        event.accept(OPTICAL.getEntry());
        event.accept(LABEL.getEntry());
    }
}
