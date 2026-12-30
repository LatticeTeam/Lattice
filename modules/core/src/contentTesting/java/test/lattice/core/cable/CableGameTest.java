package test.lattice.core.cable;

import cn.kycraft.lattice.content.cable.Cable;
import cn.kycraft.lattice.content.cable.CableNetwork;
import cn.kycraft.lattice.content.cable.CableRouting;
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
public final class CableGameTest {
    /** Registers the development-only cable test scene. */
    @SubscribeEvent
    public static void register(RegisterGameTestsEvent event) {
        event.register(CableGameTest.class);
    }

    /** Runs the same preview commands as a development player without a client connection. */
    @GameTest(templateNamespace = "lattice", template = "empty")
    public static void commands(GameTestHelper helper) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var level = helper.getLevel();
        var base = helper.absolutePos(new BlockPos(1, 1, 0));
        for (int i = 0; i < 3; i++) level.setBlockAndUpdate(base.south(i).below(), Blocks.STONE.defaultBlockState());
        var source = level.getServer().createCommandSourceStack().withPosition(Vec3.atBottomCenterOf(base));
        var dispatcher = level.getServer().getCommands().getDispatcher();
        helper.assertTrue(dispatcher.execute("lattice_cable demo", source) == 1, "Main cable missing");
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
        var n = CableNetwork.get(level);
        helper.assertTrue(n == CableNetwork.get(level), "Network must persist across lookups");
        var cable = Cable.create(ResourceLocation.parse("test:underground"), .025, List.of(),
                List.of(CableRouting.conduit(start, end)));
        n.install(cable);
        var selection = n.nearby(middle, 1).stream().filter(s -> s.id().equals(cable.id())).findFirst().orElseThrow();
        var pieces = n.cut(cable.id(), 0, selection.project(middle), CableNetwork.AtCut.REMOVE);
        for (var piece : pieces) {
            helper.assertTrue(n.path(piece.id()).length() == 5000, "Incorrect cut distance");
            n.remove(piece.id(), piece.revision());
        }
        helper.assertTrue(!level.hasChunkAt(a) && !level.hasChunkAt(b), "Cable edit loaded a distant chunk");
        helper.succeed();
    }

    /** Follows a real slab and then crosses a solid wall without changing the wall. */
    @GameTest(templateNamespace = "lattice", template = "empty")
    public static void mixedRoute(GameTestHelper helper) {
        var level = helper.getLevel();
        var terrain = CableRouting.loaded(level);
        var base = helper.absolutePos(new BlockPos(0, 1, 1));
        level.setBlockAndUpdate(base.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(base.east(), Blocks.STONE_SLAB.defaultBlockState());
        var wall = base.east(2);
        level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
        var start = Vec3.atBottomCenterOf(base);
        var run = CableRouting.ground(terrain, start, start.x + 1, start.z, .5, .025);
        var last = run.points().getLast();
        helper.assertTrue(Math.abs(last.y - start.y - .525) < 1e-8, "Did not follow slab");
        Vec3 end = last.add(2, 0, 0);
        boolean blocked = false;
        try {
            CableRouting.straight(terrain, last, end, .025);
        } catch (IllegalArgumentException expected) {
            blocked = true;
        }
        helper.assertTrue(blocked, "Ordinary wire crossed a wall");
        var path = CableNetwork.get(level).preview(List.of(run, CableRouting.conduit(last, end)));
        helper.assertTrue(Math.abs(path.length() - 3.5) < 1e-8, "Wrong mixed path length");
        helper.assertTrue(level.getBlockState(wall).is(Blocks.STONE), "Conduit modified the wall");
        helper.succeed();
    }
}
