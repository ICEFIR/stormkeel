package dev.projectneutron.ships;

import dev.projectneutron.neutron.compat.LoadedTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The one target of a ship, which everybody aboard sees. Whoever works the ring marks it, and while nobody does, whoever
 * steers. The client only says that it clicked and where its player looked; what lies there is found here. It is not saved.
 */
final class ShipMark {
    /** So far one can mark, in blocks, and never beyond the land that is loaded. */
    static final double SIGHT = 512;
    /** Ticks between two looks, for each of them asks blocks far away. */
    private static final int PAUSE = 4;
    /** Ticks between two answers that somebody else has the ring. */
    private static final int SILENCE = 20;
    /** Ticks between two words on where a target is that the client does not see itself. */
    private static final int FAR_WORDS = 2;

    /** @param ship the one that the place is aboard of, in her own coordinates, or {@link MarkPackets#WORLD} */
    record Place(int ship, Vec3 at) {}

    /** The part of a look that can meet a hull. Far beyond it lie the blocks of others. */
    record Way(Vec3 from, Vec3 to) {
        /** It begins and ends in the empty block round the hull, for a ray that does so on a block's face does not meet that block. */
        @Nullable
        static Way past(AABB hull, Vec3 start, Vec3 end) {
            AABB room = hull.inflate(1);
            AABB about = room.inflate(0.01); // The box itself holds nothing that lies on its far faces, and a ray from there does not meet it.
            Vec3 from = about.contains(start) ? start : room.clip(start, end).orElse(null);
            Vec3 to = about.contains(end) ? end : room.clip(end, start).orElse(null);
            return from == null || to == null ? null : new Way(from, to);
        }
    }

    private final ServerShip ship;
    private final Seat seat;
    @Nullable
    private Place place;
    private long readyAt;
    private long answersAt;
    /** Whether somebody aboard may still know of a target or have the ring. */
    private boolean spoke;
    /** Blocks with the red stone, or null if they have to be looked for. */
    @Nullable
    private BlockPos[] lamps;
    private boolean lit;

    ShipMark(ServerShip ship) {
        this.ship = ship;
        seat = new Seat(ship, SightingRingBlock.class, "ring");
    }

    @Nullable
    Place place() {
        return place;
    }

    /** What this player was told last, or null if they are not aboard. */
    @Nullable
    MarkPackets.State toldTo(ServerPlayer player) {
        MarkPackets.State told = ShipPlayer.of(player).toldMark();
        return told != null && told.ship() == ship.id ? told : null;
    }

    /** Who works the ring. */
    @Nullable
    ServerPlayer holder() {
        return seat.player();
    }

    /** A block with a red stone came or went, or was put there in another light than hers. */
    void blockChanged(BlockState before, BlockState now) {
        boolean another = before.getBlock() != now.getBlock();
        if (another && before.getBlock() instanceof MarkLamp || now.getBlock() instanceof MarkLamp && (another || now.getValue(MarkLamp.LIT) != lit)) {
            lamps = null;
        }
    }

    /** What to tell the player: that they have the ring, or why not. */
    Component take(ServerPlayer player, BlockPos pos) {
        freeIfLeft();
        Component refused = seat.refuses(player);
        if (refused != null) {
            return refused;
        }
        ship.helm.leave(player); // Nobody works at two places.
        seat.take(player, pos);
        return Component.translatable("message.neutron_ships.ring");
    }

    /** If this player works the ring, they let go of it. The target stays. */
    void leave(ServerPlayer player) {
        if (seat.player() == player) {
            seat.free();
        }
    }

    void release() {
        seat.free();
    }

    /** Before every answer that depends on who works the ring, for they may have gone since the last tick. */
    private void freeIfLeft() {
        ServerPlayer holder = seat.player();
        if (holder != null && (holder.isShiftKeyDown() || !seat.mayStay())) {
            seat.free();
        }
    }

    /** A click. On nothing at all it takes the mark back. */
    void look(ServerPlayer player, MarkPackets.Look look) {
        ShipPlayer state = ShipPlayer.of(player);
        if (state.ridden() != ship || !Float.isFinite(look.yaw()) || !Float.isFinite(look.pitch()) || ship.poseAt(look.poseTick()) == null) {
            return; // Without a pose that she had, nobody knows what the player saw.
        }
        freeIfLeft();
        ServerPlayer holder = seat.player();
        if (holder != player) {
            if (!ship.helm.has(player)) {
                return;
            }
            if (holder != null) {
                if (ship.tick() >= answersAt) {
                    answersAt = ship.tick() + SILENCE;
                    player.displayClientMessage(Component.translatable("message.neutron_ships.ring_taken", holder.getDisplayName()), true);
                }
                return;
            }
        }
        if (ship.tick() < readyAt) {
            return;
        }
        readyAt = ship.tick() + PAUSE;
        state.noticePose(ship, look.poseTick());
        Vec3 eye = state.shownPose(ship).toWorld(state.hostEye(ship));
        place = find(state, eye, eye.add(Vec3.directionFromRotation(look.pitch(), look.yaw()).scale(SIGHT)));
        player.displayClientMessage(Component.translatable(place == null ? "message.neutron_ships.mark_none" : "message.neutron_ships.mark"), true);
    }

    /** The first block of the land or of another ship on this way. Ships are where the player was shown them. */
    @Nullable
    private Place find(ShipPlayer player, Vec3 from, Vec3 to) {
        Place[] first = new Place[1];
        double[] nearest = {Double.POSITIVE_INFINITY};
        double loaded = new LoadedTerrain(ship.worldLevel()).look(from, to, (pos, state, hit, share) -> {
            first[0] = new Place(MarkPackets.WORLD, hit.getLocation());
            nearest[0] = hit.getLocation().distanceTo(from);
            return false;
        });
        nearest[0] = Math.min(nearest[0], loaded * from.distanceTo(to)); // Nobody sees past land that is not there.
        for (ServerShip other : ServerShips.get().all()) {
            if (other == ship || other.world != ship.world || !other.loaded || other.removal != null) {
                continue; // Her own railing and glass are not in the way.
            }
            ShipPose shown = player.shownPose(other);
            Vec3 start = shown.toHost(from);
            Vec3 end = shown.toHost(to);
            Way way = Way.past(other.hostBounds(), start, end);
            if (way == null) {
                continue;
            }
            HitResult hit = other.host.clip(new ClipContext(way.from, way.to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
            double far = hit.getLocation().distanceTo(start);
            if (hit.getType() != HitResult.Type.MISS && far < nearest[0]) {
                nearest[0] = far;
                first[0] = new Place(other.id, hit.getLocation());
            }
        }
        return first[0];
    }

    /** Once per tick, after the helms. */
    void tick() {
        freeIfLeft();
        if (place != null && place.ship != MarkPackets.WORLD) {
            ServerShip target = ServerShips.get().byId(place.ship);
            if (target == null || target.removal != null || target.world != ship.world) {
                place = null;
                ServerShips.get().riders(ship).forEach(rider -> rider.player().displayClientMessage(Component.translatable("message.neutron_ships.mark_gone"), true));
            }
        }
        boolean speaks = place != null || holder() != null;
        if (speaks || spoke) {
            tell();
            spoke = speaks;
        }
        if (ship.loaded && ship.removal == null && (lamps == null || lit != (place != null))) {
            light(place != null);
        }
    }

    private void tell() {
        for (ShipPlayer rider : ServerShips.get().riders(ship)) {
            Place seen = place == null ? new Place(MarkPackets.NOTHING, Vec3.ZERO) : shownTo(rider.player(), place);
            MarkPackets.State now = new MarkPackets.State(ship.id, seat.player() == rider.player(), seen.ship, seen.at);
            MarkPackets.State before = rider.toldMark();
            boolean onlyMoved = before != null && place != null && place.ship != seen.ship && before.target() == seen.ship && before.atRing() == now.atRing();
            if (!onlyMoved || ship.tick() % FAR_WORDS == 0) {
                rider.tellMark(now);
            }
        }
    }

    /** The place as this player's client can find it: a ship too far away for it is not there, so then it is a place in the world. */
    private static Place shownTo(ServerPlayer player, Place place) {
        ServerShip target = place.ship == MarkPackets.WORLD ? null : ServerShips.get().byId(place.ship);
        return target == null || target.watchers.contains(player) ? place : new Place(MarkPackets.WORLD, target.pose().toWorld(place.at));
    }

    /** Also right after loading, for a ship may have been saved with her stones lit. */
    private void light(boolean on) {
        lit = on;
        if (lamps == null) {
            lamps = findLamps();
        }
        for (BlockPos pos : lamps) {
            BlockState state = ship.host.getBlockState(pos);
            if (state.getBlock() instanceof MarkLamp && state.getValue(MarkLamp.LIT) != on) {
                ship.host.setBlock(pos, state.setValue(MarkLamp.LIT, on), Block.UPDATE_CLIENTS);
            }
        }
    }

    private BlockPos[] findLamps() {
        List<BlockPos> found = new ArrayList<>();
        for (ChunkPos at : ship.chunks()) {
            LevelChunk chunk = ship.host.getChunk(at.x, at.z);
            for (int index = 0; index < chunk.getSectionsCount(); index++) {
                LevelChunkSection section = chunk.getSection(index);
                if (!section.maybeHas(state -> state.getBlock() instanceof MarkLamp)) {
                    continue;
                }
                int bottom = chunk.getSectionYFromSectionIndex(index) << 4;
                for (int i = 0; i < 4096; i++) {
                    BlockPos pos = new BlockPos(at.getMinBlockX() + (i & 15), bottom + (i >> 8), at.getMinBlockZ() + (i >> 4 & 15));
                    if (section.getBlockState(i & 15, i >> 8, i >> 4 & 15).getBlock() instanceof MarkLamp && ship.contains(pos)) {
                        found.add(pos);
                    }
                }
            }
        }
        return found.toArray(BlockPos[]::new);
    }
}
