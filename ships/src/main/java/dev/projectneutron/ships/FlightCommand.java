package dev.projectneutron.ships;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import java.util.function.BiFunction;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;

/**
 * {@code /flight start [speed]}: a gunboat high above the player, with the player on deck. {@code /flight hold}: it stops.
 * {@code /flight skiff}: a small ship that lies still until the player takes its wheel. {@code /flight clear}: all these gunboats go. There are never more than a few, also after a restart: each keeps its plot
 * loaded and is told to every player near it, flying or not.
 */
final class FlightCommand {
    static final int LIMIT = 8;
    private static final double SPEED = 8;
    private static final int HEIGHT = 60;

    private FlightCommand() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("flight").requires(source -> source.hasPermission(2))
            .then(Commands.literal("start").executes(context -> start(context.getSource(), SPEED))
                .then(Commands.argument("speed", DoubleArgumentType.doubleArg(0, 40))
                    .executes(context -> start(context.getSource(), DoubleArgumentType.getDouble(context, "speed")))))
            .then(Commands.literal("skiff").executes(context -> skiff(context.getSource())))
            .then(Commands.literal("hold").executes(context -> hold(context.getSource())))
            .then(Commands.literal("clear").executes(context -> clear(context.getSource()))));
    }

    private static int start(CommandSourceStack source, double speed) throws CommandSyntaxException {
        String refused = start(source.getPlayerOrException(), Course.fly(new Vec3(0, 0, -speed), new Quaterniond()));
        if (refused != null) {
            source.sendFailure(Component.literal("No ship: " + refused));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Your ship is under way"), false);
        return 1;
    }

    private static int skiff(CommandSourceStack source) throws CommandSyntaxException {
        String refused = start(source.getPlayerOrException(), Course.fly(Vec3.ZERO, new Quaterniond()), Skiff::build, Skiff.DECK, 25);
        if (refused != null) {
            source.sendFailure(Component.literal("No ship: " + refused));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.neutron_ships.skiff"), false);
        return 1;
    }

    /** The reason if it cannot be. Then there is no ship, and the player has not moved. */
    @Nullable
    static String start(ServerPlayer player, Course course) {
        return start(player, course, Gunboat::build, Gunboat.DECK, HEIGHT);
    }

    /** @param deck where the player stands, in ship-local coordinates */
    @Nullable
    private static String start(ServerPlayer player, Course course, BiFunction<ServerLevel, Vec3, ServerShip> build, Vec3 deck, int height) {
        ServerShips ships = ServerShips.get();
        if (trials().size() >= LIMIT) {
            return "there are " + LIMIT + " of these already, /flight clear takes them away";
        }
        String closed = ships.whyNoLaunch(player.level().dimension());
        if (closed != null) {
            return closed;
        }
        ServerShip ship = build.apply(player.serverLevel(), player.position().add(0, height, 0));
        ship.trial = true;
        String refused = ships.launch(ship, course);
        if (refused != null) {
            ships.drop(ship);
            return refused;
        }
        ships.board(player, ship, deck.add(Vec3.atLowerCornerOf(ship.origin)));
        return null;
    }

    private static int hold(CommandSourceStack source) throws CommandSyntaxException {
        ShipPlayer rider = ShipPlayer.of(source.getPlayerOrException());
        ServerShip ship = rider.ridden();
        if (ship == null || !ServerShips.get().steer(ship, Course.hover(ship.pose().rotation()))) {
            source.sendFailure(Component.literal("You are not on a flying ship"));
            return 0;
        }
        return 1;
    }

    private static int clear(CommandSourceStack source) {
        List<ServerShip> trials = trials();
        trials.forEach(ServerShips.get()::remove);
        source.sendSuccess(() -> Component.literal(trials.size() + " ships go"), false);
        return trials.size();
    }

    /** With those on their way out, whose plots are still loaded. */
    static List<ServerShip> trials() {
        return ServerShips.get().all().stream().filter(ship -> ship.trial).toList();
    }
}
