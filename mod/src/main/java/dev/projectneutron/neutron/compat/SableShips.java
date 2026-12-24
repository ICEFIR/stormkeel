package dev.projectneutron.neutron.compat;

import dev.projectneutron.neutron.net.NeutronShipIdsPayload;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Ships that Sable moves, for gun and shield. Their blocks are in plots of the world's own level. Shots do not break their
 * blocks and do not push them so far: {@link Ship#shootAway} and {@link Ship#push} do nothing.
 */
public final class SableShips extends Ships {
    private record SableShip(ServerLevel world, long id, ShipPose before, ShipPose now) implements Ship {
        @Override
        public ServerLevel host() {
            return world;
        }

        @Override
        public boolean contains(BlockPos hostPos) {
            return SubLevelAdapter.anchorOf(world, hostPos).subLevelId() == id;
        }

        @Override
        public long blocksMark() {
            return SubLevelAdapter.blocksMark(world, id);
        }

        @Override
        public void eachColumn(Columns visit) {
            SubLevelAdapter.eachColumn(world, id, visit);
        }

        @Override
        public void shootAway(Collection<BlockPos> hostBlocks) {}

        @Override
        public boolean push(Vec3 hostPoint, Vec3 worldImpulse) {
            return false;
        }
    }

    private static @Nullable Spot spot(@Nullable SubLevelAdapter.Anchor anchor) {
        return anchor == null ? null : new Spot(anchor.subLevelId(), anchor.localPos());
    }

    @Override
    public void near(ServerLevel world, Vec3 start, Vec3 end, Consumer<Ship> visit) {
        SubLevelAdapter.shipsNear(world, new AABB(start, end)).forEach(id -> {
            Ship ship = byId(world, id);
            if (ship != null) {
                visit.accept(ship);
            }
        });
    }

    @Override
    public Spot spotOf(ServerLevel level, BlockPos pos) {
        return spot(SubLevelAdapter.anchorOf(level, pos));
    }

    @Override
    public @Nullable Spot spotOf(ServerLevel level, BlockEntity block) {
        return spot(SubLevelAdapter.anchorOf(level, block));
    }

    @Override
    public @Nullable Ship byId(ServerLevel world, long id) {
        SubLevelAdapter.Poses poses = SubLevelAdapter.posesOf(world, id);
        return poses == null ? null : new SableShip(world, id, poses.before(), poses.now());
    }

    @Override
    public LongSet seenBy(ServerPlayer player) {
        return new LongOpenHashSet(SubLevelAdapter.shipsTrackedBy(player).keySet());
    }

    /** A client knows Sable's ships by another name, which goes along. */
    @Override
    public void introduce(ServerPlayer player, Collection<Long> more, Collection<Long> noLonger) {
        Map<Long, UUID> names = SubLevelAdapter.shipsTrackedBy(player);
        PacketDistributor.sendToPlayer(player, new NeutronShipIdsPayload(
            more.stream().filter(names::containsKey).map(id -> new NeutronShipIdsPayload.Entry(id, names.get(id))).toList(), List.copyOf(noLonger)
        ));
    }

    @Override
    public Vec3 inWorld(ServerLevel level, Vec3 position) {
        return SubLevelAdapter.outOfPlot(level, position);
    }

    @Override
    public Places placesNear(ServerLevel level, Vec3 somewhere) {
        SubLevelAdapter.Places places = new SubLevelAdapter.Places(level, somewhere);
        return new Places() {
            @Override
            public boolean isInWorld(double x, double z) {
                return places.isInWorld(x, z);
            }

            @Override
            public Vec3 inWorld(Vec3 position) {
                return places.outOfPlot(position);
            }
        };
    }

    @Override
    public double freeWay(ServerLevel world, Entity flying, Vec3 start, Vec3 end) {
        return SubLevelAdapter.freeWay(world, flying, start, end);
    }

    @Override
    public @Nullable Vec3 drawnAt(Level level, long ship, Vec3 aboard) {
        return SubLevelAdapter.toWorldPos(level, ship, aboard);
    }

    @Override
    public boolean isTrueToSize(Level level, long ship) {
        return SubLevelAdapter.isTrueToSize(level, ship);
    }

    @Override
    public @Nullable WorldHit clipWorld(Level level, Vec3 from, Vec3 to) {
        return SubLevelAdapter.clipWorld(level, from, to);
    }

    @Override
    public void forgetAll() {
        SubLevelAdapter.clearClientShipIds();
    }
}
