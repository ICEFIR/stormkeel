package dev.projectneutron.ships;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/** {@code /flight start [speed]}: a gunboat high above the player, with the player on deck. {@code /flight hold}: it stops. */
final class FlightCommand {
    private static final double SPEED = 8;
    private static final int HEIGHT = 60;

    private FlightCommand() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("flight").requires(source -> source.hasPermission(2))
            .then(Commands.literal("start").executes(context -> start(context.getSource(), SPEED))
                .then(Commands.argument("speed", DoubleArgumentType.doubleArg(0, 40))
                    .executes(context -> start(context.getSource(), DoubleArgumentType.getDouble(context, "speed")))))
            .then(Commands.literal("hold").executes(context -> hold(context.getSource()))));
    }

    private static int start(CommandSourceStack source, double speed) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerShip ship = Gunboat.build(player.serverLevel(), player.position().add(0, HEIGHT, 0));
        String refused = ServerShips.get().launch(ship, Course.fly(new Vec3(0, 0, -speed), new Quaterniond()));
        ServerShips.get().board(player, ship, Gunboat.DECK.add(Vec3.atLowerCornerOf(ship.origin)));
        if (refused != null) {
            source.sendFailure(Component.literal("The ship stands still: " + refused));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Ship " + ship.id + " is under way"), false);
        return 1;
    }

    private static int hold(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ShipPlayer rider = ShipPlayer.of(source.getPlayerOrException());
        ServerShip ship = rider.ridden();
        if (ship == null || !ServerShips.get().steer(ship, Course.hover(ship.pose().rotation()))) {
            source.sendFailure(Component.literal("You are not on a flying ship"));
            return 0;
        }
        return 1;
    }
}
