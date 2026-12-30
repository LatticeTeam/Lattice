package test.lattice.core.cable;

import cn.kycraft.lattice.content.cable.Bundle;
import cn.kycraft.lattice.content.cable.Cable;
import cn.kycraft.lattice.content.cable.CableNetwork;
import cn.kycraft.lattice.content.cable.CablePath;
import cn.kycraft.lattice.content.cable.CableRouting;
import cn.kycraft.lattice.content.cable.Section;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.joml.Vector3f;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** Local particle previews for the development run. No installation survives the command. */
@EventBusSubscriber(modid = "lattice")
public final class CableDemo {
    private static final DustParticleOptions GREEN = new DustParticleOptions(new Vector3f(.1f, 1, .45f), 1);
    private static final DustParticleOptions ORANGE = new DustParticleOptions(new Vector3f(1, .38f, .05f), 1);
    private static final DustParticleOptions BLUE = new DustParticleOptions(new Vector3f(.1f, .55f, 1), 1);

    /** Registers the route example and a terrain preview along the player's cardinal facing. */
    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(literal("lattice_cable").requires(s -> s.hasPermission(2))
                .then(literal("demo").executes(c -> demo(c.getSource(), 0))
                        .then(argument("cut", DoubleArgumentType.doubleArg(.01, 41.99))
                                .executes(c -> demo(c.getSource(), DoubleArgumentType.getDouble(c, "cut")))))
                .then(literal("ground").then(argument("blocks", DoubleArgumentType.doubleArg(1, 64))
                        .executes(c -> ground(c.getSource(), DoubleArgumentType.getDouble(c, "blocks"))))));
    }

    private static Vec3 forward(CommandSourceStack source) {
        return Vec3.atLowerCornerOf(Direction.fromYRot(source.getRotation().y).getNormal());
    }

    private static int ground(CommandSourceStack source, double length) {
        Vec3 a = source.getPosition(), b = a.add(forward(source).scale(length));
        try {
            var run = CableRouting.ground(CableRouting.loaded(source.getLevel()), a, b.x, b.z, 1, .04);
            var path = new CableNetwork().preview(List.of(run));
            draw(source, path, GREEN, Vec3.ZERO);
            source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "%.2f m", path.length())), false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int demo(CommandSourceStack source, double cut) {
        Vec3 dir = forward(source), a = source.getPosition().add(0, 3, 0);
        var net = new CableNetwork();
        var bundle = UUID.randomUUID();
        // The carrier runs back towards the player. The main cable enters at 32 and leaves at 8.
        net.install(new Bundle(bundle, 2, List.of(CableRouting.conduit(a.add(dir.scale(42)), a.add(dir.scale(2))))));
        Vec3 entry = a.add(dir.scale(10)), exit = a.add(dir.scale(34));
        var type = ResourceLocation.parse("lattice:demo");
        Cable main = Cable.create(type, .025, List.of(new Cable.Core("1",
                new Cable.Port(UUID.randomUUID(), "A"), new Cable.Port(UUID.randomUUID(), "B"))), List.of(
                CableRouting.straight(p -> List.of(), a, a.add(dir.scale(6)), .025),
                CableRouting.conduit(a.add(dir.scale(6)), entry),
                new Section.Pass(bundle, 32, 8, 0),
                CableRouting.suspended(p -> List.of(), exit, exit.add(dir.scale(6)), 8, .025, 32)));
        Cable other = Cable.create(type, .025, List.of(), List.of(new Section.Pass(bundle, 4, 20, 1)));
        net.install(main);
        net.install(other);
        var parts = cut == 0 ? List.of(main) : net.cut(main.id(), 0, cut, CableNetwork.AtCut.REMOVE);
        draw(source, net.path(parts.getFirst().id()), GREEN, Vec3.ZERO);
        if (cut > 0) draw(source, net.path(parts.getLast().id()), ORANGE, Vec3.ZERO);
        draw(source, net.path(other.id()), BLUE, new Vec3(0, .25, 0));
        var lengths = parts.stream().map(part -> String.format(Locale.ROOT, "%.2f m", net.path(part.id()).length())).toList();
        source.sendSuccess(() -> Component.literal(String.join(" + ", lengths)), false);
        return parts.size();
    }

    private static void draw(CommandSourceStack source, CablePath path, DustParticleOptions color, Vec3 offset) {
        var player = source.getPlayer();
        if (player == null) return;
        int samples = (int) Math.ceil(path.length() * 5);
        for (int i = 0; i <= samples; i++) {
            Vec3 p = path.at(path.length() * ((double) i / samples)).add(offset);
            source.getLevel().sendParticles(player, color, true, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        }
    }
}
