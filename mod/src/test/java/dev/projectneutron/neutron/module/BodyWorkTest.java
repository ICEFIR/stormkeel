package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.life.Alone;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BodyWorkTest {
    private static final BlockPos BODY = new BlockPos(15, 64, 0), FOOT = BODY.east();

    /** One solid body at the edge of its chunk. Its foot lies in the next one, which is not loaded: nobody can tell yet whether it is right. */
    private static class Edge extends Site {
        private final Fills body = Fills.NONE.with(new Part(FOOT, 0), Fill.of(1L));
        private long now;
        private int looks;
        private boolean hasSeenBody;

        @Override
        @Nullable Fills at(BlockPos from, BlockPos space) {
            looks++;
            hasSeenBody |= space.equals(BODY);
            return space.equals(BODY) ? body : null;
        }

        @Override
        boolean loaded(BlockPos at) {
            return !at.equals(FOOT);
        }

        @Override
        boolean owned(BlockPos space, Part part) {
            return false;
        }

        @Override
        long time() {
            return now;
        }

        void tick(long to) {
            now = to;
        }

        @Override
        boolean looksOnly() {
            return false;
        }

        private static AssertionError notAsked() {
            return new AssertionError("this body needs nothing of that");
        }

        @Override
        void write(BlockPos space, Fills fills) {
            throw notAsked();
        }

        @Override
        BodyWork work() {
            throw notAsked();
        }

        @Override
        BlockState state(BlockPos from, BlockPos at) {
            throw notAsked();
        }

        @Override
        VoxelShape shape(BlockPos from, BlockPos at) {
            throw notAsked();
        }

        @Override
        VoxelShape wall(BlockPos from, BlockPos at) {
            throw notAsked();
        }

        @Override
        PlateKeeper keeper(BlockPos from, BlockPos at) {
            throw notAsked();
        }

        @Override
        void lookAtPlates(BlockPos keeper, int ticks) {
            throw notAsked();
        }

        @Override
        void dropPlates(BlockPos at, int count) {
            throw notAsked();
        }

        @Override
        boolean signal(BlockPos from, BlockPos at) {
            throw notAsked();
        }

        @Override
        List<AABB> creatures(BlockPos from, AABB area) {
            throw notAsked();
        }

        @Override
        Vec3 down(BlockPos from) {
            throw notAsked();
        }
    }

    /** Every body here is left over: its owner is loaded and wants it no more. So each look changes something. */
    private static final class LeftOver extends Edge {
        private final Set<BlockPos> gone = new HashSet<>();

        @Override
        Fills at(BlockPos from, BlockPos space) {
            return gone.contains(space) ? null : super.at(from, BODY);
        }

        @Override
        boolean loaded(BlockPos at) {
            return true;
        }

        @Override
        void write(BlockPos space, Fills fills) {
            gone.add(space);
        }
    }

    /** While modules take all they may, 16 changes a tick are left for both lines. */
    @Test
    void neitherLineWaitsForAllOfTheOther() {
        for (boolean isSoon : new boolean[] {false, true}) {
            LeftOver site = new LeftOver();
            BodyWork work = new BodyWork(Alone.life());
            for (int i = 0; i < 16_000; i++) {
                BlockPos one = new BlockPos(i, 0, 100);
                if (isSoon) {
                    work.lookLater(one, 0);
                } else {
                    work.lookSoon(one);
                }
            }
            if (!isSoon) {
                work.lookLater(BODY, 0);
            }
            work.turn(BodyWork.LATER - 1, FOOT, 1000, true); // what is asked for in one tick is given in the next
            for (int tick = 0; tick < 5; tick++) {
                site.tick(BodyWork.LATER + tick);
                if (isSoon && tick == 0) {
                    work.lookSoon(BODY);
                }
                work.turn(site.time(), FOOT, 1000, true);
                work.look(site);
            }
            assertTrue(site.gone.contains(BODY), "the one " + (isSoon ? "to be looked at soon" : "that is due") + " still waits behind the others");
            assertTrue(site.gone.size() > 40 && site.gone.size() <= 5 * BodyWork.A_TICK, site.gone.size() + " in five ticks");
        }
    }

    @Test
    void aBodyThatIsLoadedAgainAndAgainIsNotLookedAtMoreAndMore() {
        Edge site = new Edge();
        BodyWork work = new BodyWork(Alone.life());
        for (int load = 0; load < 100; load++) {
            work.lookLater(BODY, site.now);
            for (int tick = 0; tick < BodyWork.LATER + 3; tick++) {
                site.now++;
                work.look(site);
            }
        }
        assertTrue(site.looks >= 100, "it must be looked at after each load, but was only " + site.looks + " times");
        site.looks = 0;
        for (int tick = 0; tick < 10 * BodyWork.LATER; tick++) {
            site.now++;
            work.look(site);
        }
        assertEquals(10, site.looks, "one look for each time it waits, not one for each load");
    }

    /** A look that was to come soon must not take the body away before its owner had time to come. */
    @Test
    void aBodyThatHasJustComeWaitsAlsoIfItWasToBeLookedAtSoon() {
        Edge site = new Edge();
        BodyWork work = new BodyWork(Alone.life());
        work.lookSoon(BODY);
        work.lookLater(BODY, site.now);
        for (int tick = 1; tick < BodyWork.LATER; tick++) {
            site.now++;
            work.look(site);
        }
        assertEquals(0, site.looks);
        work.lookSoon(BODY); // its owner went, and that counts at once
        site.now++;
        work.look(site);
        assertEquals(1, site.looks);
    }

    /** As when a very large ship is loaded: all are looked at, and in no tick more than a few. */
    @Test
    void manyThatAreDueAtOnceAreAllLookedAtOneAfterTheOther() {
        Edge site = new Edge();
        BodyWork work = new BodyWork(Alone.life());
        int many = 20_000;
        for (int i = 0; i < many; i++) {
            work.lookLater(new BlockPos(i, 0, 0), 0);
        }
        site.now = BodyWork.LATER;
        for (int ticks = 0; site.looks < many; ticks++) {
            int before = site.looks;
            work.look(site);
            assertTrue(site.looks - before <= 512 && ticks < 60, "tick " + ticks + " had " + (site.looks - before) + " looks");
            site.now++;
        }
        assertEquals(many, site.looks);
    }

    @Test
    void whoIsDueIsLookedAtAlsoWhileOthersKeepComing() {
        Edge site = new Edge();
        BodyWork work = new BodyWork(Alone.life());
        work.lookLater(BODY, 0);
        int next = 0;
        for (int i = 0; i < 1 << 18; i++) { // as many as the line holds
            work.lookSoon(new BlockPos(next++, 0, 0));
        }
        for (site.now = 1; !site.hasSeenBody; site.now++) {
            assertTrue(site.now <= BodyWork.LATER, "it still waits, and is due since tick " + BodyWork.LATER);
            for (int i = 0; i < 512; i++) { // as many as are looked at
                work.lookSoon(new BlockPos(next++, 0, 0));
            }
            work.look(site);
        }
    }
}
