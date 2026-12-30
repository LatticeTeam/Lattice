package test.lattice.core.line;

import cn.kycraft.lattice.content.line.EndFlag;
import cn.kycraft.lattice.content.line.Label;
import cn.kycraft.lattice.content.line.Line;
import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LineEntry;
import cn.kycraft.lattice.content.line.LineNetwork;
import cn.kycraft.lattice.content.line.LinePull;
import cn.kycraft.lattice.content.line.LineRouting;
import cn.kycraft.lattice.content.line.Section;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

import java.util.List;
import java.util.Optional;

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

    /** Each rack carries parallel patches in two distinct channels. Removing a module releases passing fibres. */
    @GameTest(templateNamespace = "lattice", template = "room")
    public static void machineRoom(GameTestHelper helper) {
        var level = helper.getLevel();
        var base = helper.absolutePos(new BlockPos(0, 1, 0));
        var room = new MachineRoom(level, base);
        var net = LineNetwork.get(level);
        helper.assertTrue(room.clear(), "Room volume obstructed");
        helper.assertTrue(room.build() == 756, "Missing patch cables");
        var middle = base.offset(9, 2, 3);
        var optical = LineBlocks.find(net, middle, PatchRackBlock.RIGHT).orElseThrow();
        var copper = LineBlocks.find(net, middle, PatchRackBlock.LEFT).orElseThrow();
        var strands = net.members(optical.id());
        helper.assertTrue(strands.size() == 24 && net.members(copper.id()).size() == 24, "Missing vertical bundles");
        helper.assertTrue(strands.values().stream().flatMap(List::stream).map(Section.Pass::offset).distinct().count() == 24,
                "Strands coincided");
        var bottom = LineBlocks.find(net, middle.below(), PatchRackBlock.RIGHT).orElseThrow();
        var id = net.members(bottom.id()).keySet().iterator().next();
        var ports = new java.util.HashSet<Line.Port>();
        var tray = LineBlocks.find(net, base.offset(3, 5, 3), TestTrays.CHANNEL).orElseThrow();
        helper.assertTrue(net.members(tray.id()).size() == 72, "Missing cabinet-to-cabinet runs");
        for (var cable : net.lines()) {
            if (!(cable.type().equals(TestCables.COPPER) || cable.type().equals(TestCables.FIBRE))) continue;
            var point = net.path(cable.id()).at(0).subtract(Vec3.atLowerCornerOf(base));
            if (point.x < 0 || point.x >= 19 || point.z < 0 || point.z >= 17 || point.y < 0 || point.y >= 9) continue;
            var a = net.mate(cable.a().port()).orElseThrow();
            var b = net.mate(cable.b().port()).orElseThrow();
            var expected = CableReel.fitting(cable.type());
            for (var plug : List.of(cable.a(), cable.b())) {
                var panel = net.socket(net.mate(plug.port()).orElseThrow()).orElseThrow();
                var path = net.path(cable.id()).points();
                var seat = plug == cable.a() ? path.getFirst() : path.getLast();
                helper.assertTrue(plug.fitting().equals(expected) && expected.orElseThrow().equals(panel.fitting()),
                        "Wrong plug in " + panel.port().name());
                helper.assertTrue(plug.label().text().equals(panel.port().name()), "Flag has the wrong socket number");
                helper.assertTrue(seat.distanceTo(panel.point()) < 1e-7, "Cable missed the socket");
            }
            helper.assertTrue(!a.owner().equals(b.owner()) && ports.add(a) && ports.add(b), "Reused socket");
            helper.assertTrue(cable.route().stream().anyMatch(section -> section instanceof Section.Pass pass
                    && net.line(pass.carrier()).type().equals(TestTrays.CHANNEL)), "Cable skipped the overhead tray");
        }
        helper.assertTrue(ports.size() == 1512, "Missing rack terminations");
        var panel = middle.above();
        var request = new LineEntry.Request(TestCables.COPPER, Optional.of(TestCables.RJ45), Direction.UP, Vec3.ZERO, "ETH3");
        var seat = level.getCapability(LineEntry.CAPABILITY, panel, request).socket();
        var plug = net.mate(seat).orElseThrow();
        var before = net.line(net.owner(plug).orElseThrow());
        var other = net.mate(before.a().port()).orElseThrow();
        var measured = net.path(before.id()).length();
        var loose = room.unplugSample();
        var hanging = net.path(loose.id());
        helper.assertTrue(net.mate(seat).isEmpty() && net.mate(plug).isEmpty()
                && net.mate(loose.a().port()).orElseThrow().equals(other), "Wrong connection released");
        helper.assertTrue(before.b().equals(loose.b()) && loose.b().label().text().equals("ETH3")
                && Math.abs(measured - hanging.length()) < 1e-8, "Plug, flag or cable length changed");
        helper.assertTrue(hanging.points().getLast().distanceTo(net.socket(seat).orElseThrow().point()) > .2,
                "Unplugged connector stayed inside the panel");
        var flag = EndFlag.at(hanging.points(), false, loose.radius());
        var eye = flag.centre().add(flag.normal().scale(.16));
        var stop = flag.centre().subtract(flag.normal().scale(.05));
        CableTag.apply(net, eye, stop, new Label("SPARE"));
        var renamed = net.line(loose.id());
        helper.assertTrue(renamed.a().equals(loose.a()) && renamed.b().label().text().equals("SPARE")
                && renamed.b().port().equals(plug) && renamed.attachments().isEmpty(), "Tab edited the wrong part");
        CableTag.apply(net, eye, stop, Label.EMPTY);
        helper.assertTrue(net.line(loose.id()).b().label().equals(Label.EMPTY), "Flag removal failed");
        var path = net.path(id);
        var line = net.line(id);
        helper.assertTrue(line.type().equals(TestCables.FIBRE) && line.radius() == .0015, "Wrong rack channel");
        var socket = net.mate(line.a().port()).orElseThrow();
        level.removeBlock(middle, false);
        helper.assertTrue(net.mate(line.a().port()).orElseThrow().equals(socket), "Removed unrelated connection");
        helper.assertTrue(path.at(1).distanceTo(net.path(id).at(1)) < 1e-8
                && Math.abs(path.length() - net.path(id).length()) < 1e-8, "Released fibre moved");
        for (var wire : net.lines()) {
            if (!(wire.type().equals(TestCables.COPPER) || wire.type().equals(TestCables.FIBRE))) continue;
            var point = net.path(wire.id()).at(0).subtract(Vec3.atLowerCornerOf(base));
            if (point.x >= 0 && point.x < 19 && point.z >= 0 && point.z < 17 && point.y >= 0 && point.y < 9)
                net.remove(wire.id(), wire.revision());
        }
        helper.succeed();
    }

    /** A reel installs into the side channel and a renamed tag edits only the selected strand. */
    @GameTest(templateNamespace = "lattice", template = "empty")
    public static void reelAndTag(GameTestHelper helper) {
        var level = helper.getLevel();
        var net = LineNetwork.get(level);
        var low = helper.absolutePos(new BlockPos(1, 1, 0));
        var player = helper.makeMockPlayer(GameType.CREATIVE);
        var rack = TestCables.RACK.getEntry().defaultBlockState().setValue(
                BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(TestCables.ETHERNET.getEntry()));
        for (var pos : List.of(low, low.above())) {
            level.setBlockAndUpdate(pos, rack);
            var point = Vec3.atLowerCornerOf(pos).add(.215, .375, .625);
            var hit = new BlockHitResult(point, Direction.SOUTH, pos, false);
            helper.assertTrue(player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit))
                    .consumesAction(), "Reel failed to accept a patch socket");
        }
        var wrong = new LineEntry.Request(TestCables.COPPER,
                Optional.of(TestCables.LC), Direction.SOUTH, Vec3.ZERO, "ETH1");
        helper.assertTrue(level.getCapability(LineEntry.CAPABILITY, low, wrong) == null,
                "An LC plug entered ETH1");
        var carrier = LineBlocks.find(net, low, PatchRackBlock.LEFT).orElseThrow();
        var id = net.members(carrier.id()).keySet().iterator().next();
        var line = net.line(id);
        helper.assertTrue(line.radius() == .0034 && net.mate(line.a().port()).isPresent()
                && net.mate(line.b().port()).isPresent(), "Unplugged patch");
        var target = net.path(id).at(net.path(id).length() * .5);
        player.setPos(target.x, target.y - player.getEyeHeight(), target.z + .8);
        player.setYRot(180);
        player.setYHeadRot(180);
        player.setOldPosAndRot();
        player.setXRot(0);
        var tag = new ItemStack(TestCables.LABEL.getEntry());
        tag.set(DataComponents.CUSTOM_NAME, Component.literal("A-17"));
        player.setItemInHand(InteractionHand.MAIN_HAND, tag);
        tag.use(level, player, InteractionHand.MAIN_HAND);
        var updated = net.line(id);
        helper.assertTrue(updated.attachments().size() == 1 && updated.attachments().getFirst().label().text().equals("A-17"),
                "Tag missed the chosen wire");
        net.remove(id, updated.revision());
        level.removeBlock(low, false);
        level.removeBlock(low.above(), false);
        helper.succeed();
    }
}
