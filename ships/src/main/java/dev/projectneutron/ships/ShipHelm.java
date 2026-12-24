package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Who steers a ship, and what they ask of it. One player at a time stands at a wheel and sends the keys that are down; all
 * else is worked out here. By hand every lever stays where it is left. With an automatic control of the second generation
 * or better the keys say where the ship shall go, and it holds its place when they are let go.
 */
final class ShipHelm implements Course {
    /** Metres per second, and radians per second, with a lever all the way over: for a ship without thrusters, which its engine carries by itself. */
    static final double AHEAD = 12;
    private static final double CLIMB = 5;
    private static final double TURN = 0.5;
    /** How far a lever goes in a tick while its key is down. */
    private static final double LEVER_STEP = 0.02;
    /** Ticks without a word from the client after which no key counts as down. */
    private static final int SILENCE = 4 * HelmPackets.REPEAT;
    /** How far the player may drift from where they took the wheel, in blocks. */
    private static final double SWAY = 1;
    private static final double TICK_SECONDS = 0.05;

    /** From -1 to 1. It stops amidships, and goes on beyond that only when the key is pressed again. */
    private static final class Lever {
        private double at;
        private boolean caught;

        void push(int way) {
            caught &= way != 0;
            if (caught || way == 0) {
                return;
            }
            double next = Math.clamp(at + way * LEVER_STEP, -1, 1);
            if (at * next < 0 || at != 0 && Math.abs(next) < 1.0E-9) {
                next = 0;
                caught = true;
            }
            at = next;
        }

        void set(double to) {
            at = to;
            caught = false;
        }
    }

    private final ServerShip ship;
    @Nullable
    private ServerPlayer helmsman;
    private BlockPos wheel = BlockPos.ZERO;
    private Vec3 stand = Vec3.ZERO;
    private Direction bow = Direction.NORTH;
    private int down;
    private int silent;
    private final Lever ahead = new Lever();
    private final Lever turn = new Lever();
    private final Lever climb = new Lever();
    /** Radians about the vertical, by which the ship shall be turned. */
    private double heading;
    private Wish wish = new Wish(Vec3.ZERO, new Quaterniond());
    private final EngineWorld.Order order = new EngineWorld.Order();
    /** Of the best control aboard, or 0. Below 0 it has to be looked for. */
    private int generation = -1;

    ShipHelm(ServerShip ship) {
        this.ship = ship;
    }

    @Nullable
    ServerPlayer helmsman() {
        return helmsman;
    }

    /** Some block came or went that may be a control. */
    void partsChanged() {
        generation = -1;
    }

    int generation() {
        if (generation < 0) {
            generation = 0;
            for (ChunkPos at : ship.chunks()) {
                LevelChunk chunk = ship.host.getChunk(at.x, at.z);
                for (LevelChunkSection section : chunk.getSections()) {
                    if (!section.maybeHas(ShipHelm::isControl)) {
                        continue;
                    }
                    for (int i = 0; i < 4096; i++) {
                        BlockState state = section.getBlockState(i & 15, i >> 8, i >> 4 & 15);
                        if (isControl(state)) {
                            generation = Math.max(generation, state.getValue(ControlBlock.GENERATION));
                        }
                    }
                }
            }
        }
        return generation;
    }

    static boolean isControl(BlockState state) {
        return state.getBlock() instanceof ControlBlock;
    }

    /** The reason if the player cannot have the wheel. A ship that lies still is launched. */
    @Nullable
    Component take(ServerPlayer player, BlockPos pos) {
        if (helmsman != null && !holds()) {
            release();
        }
        if (helmsman == player) {
            return null;
        }
        if (helmsman != null) {
            return Component.translatable("message.neutron_ships.helm_taken", helmsman.getDisplayName());
        }
        if (ShipPlayer.of(player).ridden() != ship) {
            return Component.translatable("message.neutron_ships.helm_from_deck");
        }
        followShip();
        ahead.set(0);
        turn.set(0);
        climb.set(0);
        bow = ship.host.getBlockState(pos).getValue(HelmBlock.FACING);
        work();
        if (!ServerShips.get().steer(ship, this)) {
            String refused = ServerShips.get().launch(ship, this);
            if (refused != null) {
                return Component.translatable("message.neutron_ships.helm_refused", refused);
            }
        }
        helmsman = player;
        wheel = pos.immutable();
        stand = ShipPlayer.of(player).feet();
        down = 0;
        silent = 0;
        tell(true);
        return null;
    }

    /** The ship comes to rest and stays where it is. */
    void release() {
        if (helmsman == null) {
            return;
        }
        tell(false);
        helmsman = null;
        down = 0;
        ahead.set(0);
        turn.set(0);
        climb.set(0);
        work();
    }

    /** The ship could not be launched after all. */
    void refused(String why) {
        if (helmsman != null) {
            helmsman.displayClientMessage(Component.translatable("message.neutron_ships.helm_refused", why), true);
            release();
        }
    }

    void keys(ServerPlayer from, int down) {
        if (from != helmsman) {
            return;
        }
        if (!holds()) {
            release();
            return;
        }
        this.down = down;
        silent = 0;
        if ((down & HelmPackets.LEAVE) != 0) {
            release();
        }
    }

    /**
     * The one place that decides whether the player still has the helm: they stand at the wheel, and this helm is what the ship
     * follows. So another course, a launch that fails, and the end of the ship or of its engine all end it.
     */
    private boolean holds() {
        ShipFleet fleet = ServerShips.get().fleet(ship.world);
        if (fleet == null || !fleet.follows(ship, this)) {
            return false;
        }
        ShipPlayer state = ShipPlayer.of(helmsman);
        return state.ridden() == ship && state.mayTouch(ship, wheel) && state.feet().distanceTo(stand) < SWAY
            && ship.host.getBlockState(wheel).getBlock() instanceof HelmBlock;
    }

    /** Once per tick, before the ships move. */
    void tick() {
        if (helmsman == null) {
            return;
        }
        if (!holds()) {
            release();
            return;
        }
        if (++silent > SILENCE) {
            down &= HelmPackets.BY_HAND;
        }
        work();
        if (ship.tick() % 2 == 0) {
            tell(true);
        }
    }

    private boolean isByHand() {
        return (down & HelmPackets.BY_HAND) != 0 || generation() < 2;
    }

    private int way(int plus, int minus) {
        return ((down & plus) != 0 ? 1 : 0) - ((down & minus) != 0 ? 1 : 0);
    }

    private void work() {
        int[] ways = {way(HelmPackets.AHEAD, HelmPackets.ASTERN), way(HelmPackets.STARBOARD, HelmPackets.PORT), way(HelmPackets.UP, HelmPackets.DOWN)};
        Lever[] levers = {ahead, turn, climb};
        for (int i = 0; i < 3; i++) {
            if (isByHand()) {
                levers[i].push(ways[i]);
            } else {
                levers[i].set(ways[i]);
            }
        }
        ShipDrive drive = drive();
        if (drive != null) {
            followShip();
        }
        Direction to = drive == null ? bow : drive.ahead; // The thrusters know only one bow, also if there is a wheel that looks aft.
        heading = Math.IEEEremainder(heading - turn.at * TURN * TICK_SECONDS, 2 * Math.PI);
        Quaterniond facing = new Quaterniond().rotateY(heading);
        Vector3d on = facing.transform(new Vector3d(to.getStepX(), 0, to.getStepZ())).mul(ahead.at * AHEAD);
        wish = new Wish(new Vec3(on.x, climb.at * CLIMB, on.z), facing);
    }

    /** The same for a ship with thrusters. What these make of it is the engine's business. */
    EngineWorld.Order order(ShipDrive drive) {
        if (isByHand() && drive.generation >= 2) {
            // A control that lets go hands over the levers as it has them, so that nothing jumps.
            ahead.set((drive.levers.port + drive.levers.starboard) / 2);
            turn.set(drive.levers.wheel);
            climb.set(climbOf(drive.levers.lift, drive));
        }
        order.generation = isByHand() ? Math.min(1, generation()) : generation();
        order.port = ahead.at;
        order.starboard = ahead.at;
        order.wheel = turn.at;
        order.lift = liftOf(climb.at, drive);
        order.ahead = ahead.at;
        order.climb = climb.at;
        order.turnToStarboard = turn.at;
        return order;
    }

    /** Share of all lift that carries the ship as it is. */
    private static double carries(ShipDrive drive) {
        return Math.clamp(1 / Math.max(drive.reserve, 0.01), 0.01, 0.99);
    }

    /** Our lever stands amidships when the ship keeps its height; the engine's goes from no lift to all of it. */
    private static double liftOf(double lever, ShipDrive drive) {
        double carries = carries(drive);
        return lever == 0 ? EngineWorld.AMIDSHIPS : lever > 0 ? carries + (1 - carries) * lever : carries * (1 + lever);
    }

    private static double climbOf(double lift, ShipDrive drive) {
        double carries = carries(drive);
        double lever = lift == EngineWorld.AMIDSHIPS ? 0 : lift > carries ? (lift - carries) / (1 - carries) : lift / carries - 1;
        return Math.clamp(lever, -1, 1);
    }

    /** A level direction in the world, or none if nobody asks to go anywhere. */
    Vec3 wayAsked() {
        return wish.velocity().multiply(1, 0, 1);
    }

    /** With thrusters the ship turns as it can, and this follows it for the time when nobody has the wheel. */
    private void followShip() {
        Vector3d north = ship.pose().rotation().transform(new Vector3d(0, 0, -1));
        heading = Math.atan2(-north.x, -north.z);
    }

    @Nullable
    private ShipDrive drive() {
        ShipFleet fleet = ServerShips.get().fleet(ship.world);
        return fleet == null ? null : fleet.driveOf(ship);
    }

    @Override
    public Wish at(double seconds) {
        return wish;
    }

    private void tell(boolean yours) {
        if (!helmsman.hasDisconnected()) {
            ShipNetwork.send(helmsman, new HelmPackets.State(ship.id, yours, isByHand(), (byte) generation(), (float) ahead.at, (float) turn.at,
                (float) climb.at, (float) (ship.velocityAt(stand).length() * 20), HelmPackets.Drive.of(drive())));
        }
    }
}
