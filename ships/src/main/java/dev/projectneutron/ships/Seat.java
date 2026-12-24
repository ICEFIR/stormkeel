package dev.projectneutron.ships;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** The place at a block aboard from which one player at a time works something: the wheel, or the ring that marks a target. */
final class Seat {
    /** How far the player may drift from where they sat down, in blocks. */
    private static final double SWAY = 1;

    private final ServerShip ship;
    private final Class<? extends Block> kind;
    /** Begins the names of its messages. */
    private final String name;
    @Nullable
    private ServerPlayer player;
    private BlockPos block = BlockPos.ZERO;
    private Vec3 stand = Vec3.ZERO;

    Seat(ServerShip ship, Class<? extends Block> kind, String name) {
        this.ship = ship;
        this.kind = kind;
        this.name = name;
    }

    @Nullable
    ServerPlayer player() {
        return player;
    }

    Vec3 stand() {
        return stand;
    }

    /** Why this player cannot have it now, or null. Changes nothing. */
    @Nullable
    Component refuses(ServerPlayer asking) {
        if (player != null && player != asking) {
            return Component.translatable("message.neutron_ships." + name + "_taken", player.getDisplayName());
        }
        return ShipPlayer.of(asking).ridden() == ship ? null : Component.translatable("message.neutron_ships." + name + "_from_deck");
    }

    void take(ServerPlayer by, BlockPos at) {
        player = by;
        block = at.immutable();
        stand = ShipPlayer.of(by).feet();
    }

    boolean mayStay() {
        ShipPlayer state = ShipPlayer.of(player);
        return state.ridden() == ship && state.mayTouch(ship, block) && state.feet().distanceTo(stand) < SWAY
            && kind.isInstance(ship.host.getBlockState(block).getBlock());
    }

    void free() {
        player = null;
    }
}
