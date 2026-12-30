package test.lattice.core.line;

import cn.kycraft.lattice.content.line.Line;
import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LineNetwork;
import cn.kycraft.lattice.content.line.LinePull;
import cn.kycraft.lattice.content.line.LineRouting;
import cn.kycraft.lattice.content.line.Section;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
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

    private static boolean place(Player player, Block block, BlockPos pos) {
        player.setYRot(-90);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(block));
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        return player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction();
    }

    /** Places both development items, pulls in both directions and breaks each half of the slope. */
    @GameTest(templateNamespace = "lattice", template = "empty")
    public static void inclinedTray(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = helper.makeMockPlayer(GameType.CREATIVE);
        var base = helper.absolutePos(new BlockPos(0, 1, 1));
        var low = base.east();
        var high = low.above();
        var end = high.east();
        var flat = TestTrays.FLAT.getEntry();
        var slope = TestTrays.SLOPE.getEntry();
        var net = LineNetwork.get(level);
        for (var pos : List.of(base, low, end)) level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(high, Blocks.STONE.defaultBlockState());
        helper.assertTrue(!place(player, slope, low) && level.isEmptyBlock(low) && level.getBlockState(high).is(Blocks.STONE),
                "Blocked slope changed the world");
        level.removeBlock(high, false);
        helper.assertTrue(place(player, flat, base) && place(player, slope, low) && place(player, flat, end),
                "Could not place tray items");
        helper.assertTrue(level.getBlockState(high).is(slope), "Upper half missing");
        var hit = new BlockHitResult(Vec3.atCenterOf(high), Direction.UP, high, false);
        level.getBlockState(high).useItemOn(new ItemStack(Items.REDSTONE), level, player, InteractionHand.MAIN_HAND, hit);
        helper.assertTrue(level.getBlockState(high).getValue(TraySample.WIRED)
                && level.getBlockState(low).getValue(TraySample.WIRED), "Slope sample missing");
        var first = LineBlocks.find(net, base, TestTrays.CHANNEL).orElseThrow();
        var last = LineBlocks.find(net, end, TestTrays.CHANNEL).orElseThrow();
        var route = LinePull.route(net, first.a().port(), last.b().port()).orElseThrow();
        var back = net.preview(LinePull.route(net, last.b().port(), first.a().port()).orElseThrow());
        var wire = Line.create(TraySample.WIRE, .02, route);
        net.install(wire);
        var path = net.path(wire.id());
        double length = 2 + Math.sqrt(2);
        helper.assertTrue(Math.abs(path.length() - length) < 1e-8 && Math.abs(back.length() - length) < 1e-8
                && back.at(0).equals(path.at(path.length())), "Unexpected slope length or direction");
        level.removeBlock(high, false);
        helper.assertTrue(level.isEmptyBlock(low) && LineBlocks.find(net, low, TestTrays.CHANNEL).isEmpty()
                && LineBlocks.find(net, high, TestTrays.CHANNEL).isEmpty(), "Partial slope after upper break");
        helper.assertTrue(Math.abs(net.path(wire.id()).length() - length) < 1e-8
                && net.path(wire.id()).at(1.5).distanceTo(path.at(1.5)) < 1e-8, "Existing line moved");
        net.remove(wire.id(), net.line(wire.id()).revision());
        helper.assertTrue(place(player, slope, low), "Could not reinstall slope");
        level.removeBlock(low, false);
        helper.assertTrue(level.isEmptyBlock(high), "Partial slope after lower break");
        level.removeBlock(base, false);
        level.removeBlock(end, false);
        helper.succeed();
    }

    /** Exercises real item clicks and checks both the sample's socket and the elbow's collision opening. */
    @GameTest(templateNamespace = "lattice", template = "empty")
    public static void trayOutlet(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = helper.makeMockPlayer(GameType.CREATIVE);
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var net = LineNetwork.get(level);
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        helper.assertTrue(place(player, TestTrays.FLAT.getEntry(), pos), "Could not place sample");
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var redstone = new ItemStack(Items.REDSTONE);
        level.getBlockState(pos).useItemOn(redstone, level, player, InteractionHand.MAIN_HAND, hit);
        var host = LineBlocks.find(net, pos, TestTrays.CHANNEL).orElseThrow();
        var sample = net.members(host.id()).keySet().iterator().next();
        var socket = new Line.Port(java.util.UUID.randomUUID(), "device");
        net.connect(net.line(sample).b().port(), socket);
        var outlet = net.path(sample).at(1);
        level.getBlockState(pos).useItemOn(ItemStack.EMPTY, level, player, InteractionHand.MAIN_HAND, hit);
        var bend = LineBlocks.find(net, pos, TestTrays.CHANNEL).orElseThrow();
        var path = net.path(bend.id());
        helper.assertTrue(path.at(path.length()).equals(Vec3.atCenterOf(pos).relative(Direction.UP, .5)),
                "New route did not turn up");
        helper.assertTrue(net.path(sample).at(1).equals(outlet)
                && net.mate(socket).orElseThrow().equals(net.line(sample).b().port()), "Outgoing wire changed");
        helper.assertTrue(level.getBlockState(pos).getCollisionShape(level, pos).toAabbs().stream()
                .noneMatch(box -> box.contains(.78, .5, .5)), "Opening blocked");
        level.getBlockState(pos).useItemOn(redstone, level, player, InteractionHand.MAIN_HAND, hit);
        helper.assertTrue(level.getBlockState(pos).getCollisionShape(level, pos).toAabbs().stream()
                .anyMatch(box -> box.contains(.78, .5, .5)), "Opening did not close");
        helper.assertTrue(LineBlocks.find(net, pos, TestTrays.CHANNEL).orElseThrow().id().equals(bend.id()),
                "Removing a wire replaced the tray");
        level.removeBlock(pos, false);
        helper.succeed();
    }
}
