package test.lattice.core.line;

import cn.kycraft.lattice.content.line.Line;
import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LinePull;
import cn.kycraft.lattice.content.line.Section;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import cn.kycraft.lattice.content.line.LineNetwork;
import cn.kycraft.lattice.content.line.LineRouting;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

import java.util.List;

/** Exercises actual block collision shapes and unloaded endpoint chunks in the test world. */
@EventBusSubscriber(modid = "lattice")
public final class LineGameTest {
    /** Registers the development-only line test scene. */
    @SubscribeEvent
    public static void register(RegisterGameTestsEvent event) {
        event.register(LineGameTest.class);
    }

    /** Runs the same preview commands as a development player without a client connection. */
    @GameTest(templateNamespace = "lattice", template = "empty")
    public static void commands(GameTestHelper helper) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var level = helper.getLevel();
        var base = helper.absolutePos(new BlockPos(1, 1, 0));
        for (int i = 0; i < 3; i++) level.setBlockAndUpdate(base.south(i).below(), Blocks.STONE.defaultBlockState());
        var source = level.getServer().createCommandSourceStack().withPosition(Vec3.atBottomCenterOf(base));
        var dispatcher = level.getServer().getCommands().getDispatcher();
        helper.assertTrue(dispatcher.execute("lattice_cable demo", source) == 1, "Main line missing");
        helper.assertTrue(dispatcher.execute("lattice_cable demo 18", source) == 2, "Cut did not produce two pieces");
        helper.assertTrue(dispatcher.execute("lattice_cable ground 2", source) == 1, "No terrain preview");
        helper.succeed();
    }

    /** Edits the middle of a ten-kilometre line while both endpoint chunks remain unloaded. */
    @GameTest(templateNamespace = "lattice", template = "empty")
    public static void unloadedEnds(GameTestHelper helper) {
        var level = helper.getLevel();
        var middle = Vec3.atCenterOf(helper.absolutePos(new BlockPos(1, 1, 1)));
        var start = middle.add(-5000, 0, 0);
        var end = middle.add(5000, 0, 0);
        var a = BlockPos.containing(start);
        var b = BlockPos.containing(end);
        helper.assertTrue(!level.hasChunkAt(a) && !level.hasChunkAt(b), "Expected distant unloaded endpoints");
        var n = LineNetwork.get(level);
        helper.assertTrue(n == LineNetwork.get(level), "Network must persist across lookups");
        var line = Line.create(ResourceLocation.parse("test:underground"), .025,
                List.of(LineRouting.conduit(start, end)));
        n.install(line);
        var selection = n.nearby(middle, 1).stream().filter(s -> s.id().equals(line.id())).findFirst().orElseThrow();
        var pieces = n.cut(line.id(), 0, selection.project(middle), LineNetwork.AtCut.REMOVE);
        for (var piece : pieces) {
            helper.assertTrue(n.path(piece.id()).length() == 5000, "Incorrect cut distance");
            n.remove(piece.id(), piece.revision());
        }
        helper.assertTrue(!level.hasChunkAt(a) && !level.hasChunkAt(b), "Line edit loaded a distant chunk");
        helper.succeed();
    }

    /** Follows a real slab and then crosses a solid wall without changing the wall. */
    @GameTest(templateNamespace = "lattice", template = "empty")
    public static void mixedRoute(GameTestHelper helper) {
        var level = helper.getLevel();
        var terrain = LineRouting.loaded(level);
        var base = helper.absolutePos(new BlockPos(0, 1, 1));
        level.setBlockAndUpdate(base.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(base.east(), Blocks.STONE_SLAB.defaultBlockState());
        var wall = base.east(2);
        level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
        var start = Vec3.atBottomCenterOf(base);
        var run = LineRouting.ground(terrain, start, start.x + 1, start.z, .5, .025);
        var last = run.points().getLast();
        helper.assertTrue(Math.abs(last.y - start.y - .525) < 1e-8, "Did not follow slab");
        Vec3 end = last.add(2, 0, 0);
        boolean blocked = false;
        try {
            LineRouting.straight(terrain, last, end, .025);
        } catch (IllegalArgumentException expected) {
            blocked = true;
        }
        helper.assertTrue(blocked, "Ordinary wire crossed a wall");
        var path = LineNetwork.get(level).preview(List.of(run, LineRouting.conduit(last, end)));
        helper.assertTrue(Math.abs(path.length() - 3.5) < 1e-8, "Wrong mixed path length");
        helper.assertTrue(level.getBlockState(wall).is(Blocks.STONE), "Conduit modified the wall");
        helper.succeed();
    }

    private static final ResourceLocation LEFT = ResourceLocation.parse("test:left");
    private static final ResourceLocation RIGHT = ResourceLocation.parse("test:right");

    /** Uses ordinary blocks without block entities to exercise two independent compartments. */
    @SubscribeEvent
    public static void trays(RegisterCapabilitiesEvent event) {
        event.registerBlock(LineBlocks.CAPABILITY, (level, pos, state, entity, channel) -> {
            if (!LEFT.equals(channel) && !RIGHT.equals(channel)) return null;
            double z = LEFT.equals(channel) ? .25 : .75;
            return LineBlocks.template(pos, channel, 2, .1,
                    new Vec3(0, .5, z), new Vec3(1, .5, z));
        }, Blocks.WAXED_CUT_COPPER);
    }

    /** Three blocks form one continuous run per compartment and survive local removal independently. */
    @GameTest(templateNamespace = "lattice", template = "empty")
    public static void sharedTrays(GameTestHelper helper) {
        var level = helper.getLevel();
        var base = helper.absolutePos(new BlockPos(0, 1, 1));
        for (int i = 0; i < 3; i++) level.setBlockAndUpdate(base.east(i), Blocks.WAXED_CUT_COPPER.defaultBlockState());
        var net = LineNetwork.get(level);
        var left = LineBlocks.install(level, base.east(), LEFT);
        var right = LineBlocks.install(level, base, RIGHT);
        helper.assertTrue(LineBlocks.install(level, base.east(2), LEFT).id().equals(left.id()), "Duplicate tray");
        helper.assertTrue(net.path(left.id()).points().size() == 2 && net.path(left.id()).length() == 3,
                "Straight run was not coalesced");
        var route = LinePull.route(net, left.a().port(), left.b().port()).orElseThrow();
        var wire = Line.create(ResourceLocation.parse("test:wire"), .01, route);
        net.install(wire);
        var device = new Line.Port(java.util.UUID.randomUUID(), "socket");
        net.connect(wire.a().port(), device);
        var samples = net.path(wire.id());
        LineBlocks.remove(level, base.east(), LEFT);
        helper.assertTrue(LineBlocks.find(net, base.east(), LEFT).isEmpty(), "Stale tray");
        helper.assertTrue(LineBlocks.find(net, base.east(), RIGHT).orElseThrow().equals(right), "Other lane lost");
        helper.assertTrue(net.line(wire.id()).route().get(1) instanceof Section.Run, "Middle still depends on tray");
        helper.assertTrue(net.path(wire.id()).length() == samples.length() &&
                net.path(wire.id()).at(1.5).equals(samples.at(1.5)), "Wire moved");
        helper.assertTrue(net.mate(device).orElseThrow().equals(wire.a().port()), "Socket disconnected");
        var restored = LineBlocks.install(level, base.east(), LEFT);
        helper.assertTrue(net.mate(restored.a().port()).isPresent() && net.mate(restored.b().port()).isPresent(),
                "Replacement failed to meet adjacent openings");
        var updated = net.line(wire.id());
        net.remove(updated.id(), updated.revision());
        for (int i = 0; i < 3; i++) {
            LineBlocks.remove(level, base.east(i), LEFT);
            LineBlocks.remove(level, base.east(i), RIGHT);
        }
        helper.succeed();
    }
}
