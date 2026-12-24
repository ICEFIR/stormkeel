package dev.projectneutron.neutron.gametest;

import com.mojang.authlib.GameProfile;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.ShipWatch;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Ships longer than the range in which the world lives, with a player at one end. Each test lies far from all others and by itself. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipWatchGameTests {
    /** The world lives this many chunks round a player, and the ship is longer than all of that. */
    private static final int RANGE = 2, LONG = 160;

    private ShipWatchGameTests() {}

    /** Somebody round whom the world lives. No client is behind them, so whatever is sent to them is dropped. */
    static ServerPlayer player(GameTestHelper helper, Vec3 at) {
        ServerLevel level = helper.getLevel();
        PlayerList list = level.getServer().getPlayerList();
        int range = list.getSimulationDistance(), view = list.getViewDistance();
        list.setViewDistance(RANGE + 1);
        list.setSimulationDistance(RANGE);
        FakePlayer player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "watched"));
        ModuleGameTests.whenOver(helper, () -> {
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            list.setSimulationDistance(range);
            list.setViewDistance(view);
        });
        player.setPos(at);
        level.addNewPlayer(player);
        go(player, at);
        return player;
    }

    private static void go(ServerPlayer player, Vec3 to) {
        player.setNoGravity(true);
        player.setPos(to);
        player.serverLevel().getChunkSource().move(player);
    }

    /** A beam along x with a chest at each end, in the air. */
    static ServerSubLevel beam(GameTestHelper helper, BlockPos at) {
        ServerLevel level = helper.getLevel();
        List<BlockPos> all = new ArrayList<>();
        for (int x = 0; x < LONG; x++) {
            all.add(at.offset(x, 0, 0));
            level.setBlockAndUpdate(at.offset(x, 0, 0), Blocks.STONE.defaultBlockState());
        }
        for (int x : new int[] {0, LONG - 1}) {
            all.add(at.offset(x, 1, 0));
            level.setBlockAndUpdate(at.offset(x, 1, 0), Blocks.CHEST.defaultBlockState());
            ((ChestBlockEntity) level.getBlockEntity(at.offset(x, 1, 0))).setItem(3, new ItemStack(Items.DIAMOND, 1 + x % 7));
        }
        return ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, at, all, new BoundingBox3i(at.getX(), at.getY(), at.getZ(), at.getX() + LONG, at.getY() + 1, at.getZ())));
    }

    private static @Nullable ServerSubLevel find(ServerLevel level, UUID id) {
        SubLevel ship = SubLevelContainer.getContainer(level).getSubLevel(id);
        return ship == null || ship.isRemoved() ? null : (ServerSubLevel) ship;
    }

    /** She hangs in the air, or flies along x with so many blocks a second. */
    static void fly(ServerSubLevel ship, double speed) {
        RigidBodyHandle body = RigidBodyHandle.of(ship);
        body.addLinearAndAngularVelocity(new Vector3d(speed, 0, 0).sub(body.getLinearVelocity(new Vector3d())), body.getAngularVelocity(new Vector3d()).negate());
    }

    /**
     * What any other server has between two ticks, only shorter. This one goes on without, and then what is still to be done for thousands of new
     * chunks piles up: she would lie on her land and nobody would have told the ships' side that it is there.
     */
    private static void pause(ServerLevel level) {
        long end = System.nanoTime() + 10_000_000;
        level.getServer().managedBlock(() -> {
            level.getChunkSource().pollTask();
            return System.nanoTime() >= end;
        });
    }

    private static boolean lives(ServerLevel level, ChunkPos at) {
        return level.getChunkSource().chunkMap.getDistanceManager().inBlockTickingRange(at.toLong());
    }

    /** Every block of the beam and what is in its chests. */
    private static String cargo(ServerLevel level, ServerSubLevel ship) {
        BlockPos middle = ship.getPlot().getCenterBlock();
        StringBuilder all = new StringBuilder();
        int blocks = 0;
        for (BlockPos p : BlockPos.betweenClosed(middle.offset(-LONG, -2, -2), middle.offset(LONG, 2, 2))) {
            if (!level.getBlockState(p).isAir()) {
                blocks++;
                if (level.getBlockEntity(p) instanceof ChestBlockEntity chest) {
                    all.append(p.subtract(middle)).append(chest.getItem(3)).append(' ');
                }
            }
        }
        return blocks + " blocks, " + all;
    }

    private static Vec3 beside(ServerSubLevel ship) {
        AABB box = ship.boundingBox().toMojang();
        return new Vec3(box.minX - 4, box.maxY + 1, box.minZ - 4);
    }

    private static BlockPos far(GameTestHelper helper, int k) {
        BlockPos at = helper.absolutePos(BlockPos.ZERO);
        return new BlockPos(at.getX() + 4000 * k, 120, at.getZ() + 4000);
    }

    /** From her first tick on, although most of her is out of the player's range and the player stands beside her, not on her. */
    @GameTest(template = "empty", batch = "ship_watch_stays", timeoutTicks = 500)
    public static void aLongShipStaysWithAPlayerAtHerEnd(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = far(helper, 1);
        player(helper, Vec3.atLowerCornerOf(at).add(-4, 2, -4));
        ServerSubLevel ship = beam(helper, at);
        helper.startSequence().thenExecuteFor(300, () -> {
            helper.assertTrue(!ship.isRemoved() && find(level, ship.getUniqueId()) == ship, "she was put away under the player's eyes");
            fly(ship, 0);
        }).thenExecute(() -> helper.assertTrue(lives(level, new ChunkPos(at.offset(LONG - 1, 0, 0))) && !lives(level, new ChunkPos(at.offset(LONG + 64, 0, 0))), "all the land under her lives, and no more than that")).thenSucceed();
    }

    /** One flight with a player beside the stern, then everybody leaves, the world is saved, and somebody comes back to one of her ends. */
    @GameTest(template = "empty", batch = "ship_watch_flight", timeoutTicks = 1500)
    public static void aLongShipFliesIsLeftAndComesBackWhole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = far(helper, 2);
        ServerPlayer player = player(helper, Vec3.atLowerCornerOf(at).add(-4, 2, -4));
        ServerSubLevel ship = beam(helper, at);
        UUID id = ship.getUniqueId();
        String cargo = cargo(level, ship);
        Vec3[] end = new Vec3[1];
        Supplier<ServerSubLevel> now = () -> find(level, id);
        helper.startSequence().thenExecuteFor(200, () -> {
            helper.assertTrue(now.get() == ship, "she was put away in flight");
            fly(ship, 30);
            go(player, beside(ship));
        }).thenExecute(() -> {
            AABB box = ship.boundingBox().toMojang();
            helper.assertTrue(box.minX > at.getX() + 200, "she must have flown on, or this test proves nothing: " + box);
            helper.assertTrue(lives(level, new ChunkPos(BlockPos.containing(box.maxX, 0, box.minZ))), "the land under her bow lives");
        }).thenExecuteFor(60, () -> {
            fly(ship, 0);
            go(player, beside(ship));
        }).thenExecute(() -> {
            helper.assertTrue(!lives(level, new ChunkPos(at)), "the land behind her must be let go");
            end[0] = beside(ship);
            go(player, end[0].add(0, 0, 2000));
        }).thenExecuteFor(150, () -> {
            helper.assertTrue(now.get() == ship, "she waits for a while before she goes");
            fly(ship, 0);
        }).thenWaitUntil(() -> helper.assertTrue(now.get() == null, "nobody is near, she must go")).thenExecuteAfter(40, () -> {
            helper.assertTrue(!lives(level, new ChunkPos(BlockPos.containing(end[0]))), "and her land with her");
            level.getServer().saveEverything(true, false, false);
        }).thenExecuteAfter(40, () -> {
            helper.assertTrue(now.get() == null, "saving does not bring her back");
            go(player, end[0]);
        }).thenWaitUntil(() -> {
            pause(level);
            helper.assertTrue(now.get() != null, "somebody is at her stern, she must come back");
        }).thenExecute(() -> {
            ModuleGameTests.ship(helper, now.get());
            helper.assertTrue(cargo(level, now.get()).equals(cargo), "not whole: " + cargo(level, now.get()) + ", it was " + cargo);
        }).thenExecuteFor(100, () -> {
            helper.assertTrue(now.get() != null, "and she stays");
            fly(now.get(), 0);
        }).thenSucceed();
    }

    /** Another ship waits beside her for ever: first for thousands of chunks, and then because she is stored nowhere. That keeps nobody else from coming back. */
    @GameTest(template = "empty", batch = "ship_watch_each", timeoutTicks = 1200)
    public static void aShipComesBackAlthoughAnotherOneCannot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = far(helper, 4);
        ServerPlayer player = player(helper, Vec3.atLowerCornerOf(at).add(-4, 2, -4));
        UUID id = beam(helper, at).getUniqueId();
        int x = at.getX() - 16 >> 4, z = at.getZ() >> 4;
        UUID nowhere = new UUID(0, 1);
        ShipWatch.Land cold = new ShipWatch.Land(x - 48, z + 3, x, z + 50);
        helper.startSequence().thenExecuteFor(20, () -> fly(find(level, id), 0)).thenExecute(() -> go(player, Vec3.atLowerCornerOf(at).add(-4, 2, -5000))).thenWaitUntil(() -> {
            ServerSubLevel ship = find(level, id);
            if (ship != null) {
                fly(ship, 0);
            }
            helper.assertTrue(ship == null, "nobody is near, she must go");
        }).thenExecute(() -> {
            ShipWatch.of(level).remember(nowhere, new ShipWatch.Lies(cold, Set.of()));
            go(player, Vec3.atLowerCornerOf(at).add(-4, 2, -4));
        }).thenWaitUntil(() -> {
            for (int i = -1; i <= LONG >> 4; i++) {   // all of hers is there; what it takes to load it must not decide this test
                level.getChunk((at.getX() >> 4) + i, z);
                level.getChunk((at.getX() >> 4) + i, z - 1);
            }
            pause(level);
            helper.assertTrue(find(level, id) != null, "somebody is at her stern, she must come back");
        }).thenExecute(() -> {
            ModuleGameTests.ship(helper, find(level, id));
            helper.assertTrue(ShipWatch.of(level).knows(nowhere) && find(level, nowhere) == null, "the other one must still be waiting, or this test proves nothing");
        }).thenSucceed();
    }

    /** Two arms of a thousand blocks: under the box round her lie more chunks than anybody may look ahead for, and still she comes back to one end. */
    @GameTest(template = "empty", batch = "ship_watch_huge", timeoutTicks = 5000)
    public static void theLargestShipComesBackToo(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = far(helper, 6);
        int arm = 1040;
        List<BlockPos> all = new ArrayList<>();
        for (int i = 0; i < arm; i++) {
            all.add(at.offset(i, 0, 0));
            if (i > 0) {
                all.add(at.offset(0, 0, i));
            }
        }
        all.forEach(p -> level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS));
        Vec3 end = Vec3.atLowerCornerOf(at).add(arm + 3, 2, -4);
        ServerPlayer player = player(helper, end);
        ServerSubLevel first = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, at.offset(arm / 2, 0, arm / 2), all, new BoundingBox3i(at.getX(), at.getY(), at.getZ(), at.getX() + arm, at.getY(), at.getZ() + arm)));
        UUID id = first.getUniqueId();
        double mass = first.getMassTracker().getMass();
        first.updateBoundingBox();
        AABB box = first.boundingBox().toMojang();
        helper.assertTrue(box.getXsize() / 16 * box.getZsize() / 16 > 4096, "she must be larger than the limit, or this test proves nothing: " + box);
        helper.startSequence().thenExecuteFor(20, () -> fly(find(level, id), 0)).thenExecute(() -> go(player, end.add(0, 0, -5000))).thenWaitUntil(() -> {
            ServerSubLevel ship = find(level, id);
            if (ship != null) {
                fly(ship, 0);
            }
            helper.assertTrue(ship == null, "nobody is near, she must go");
        }).thenExecute(() -> go(player, end)).thenWaitUntil(() -> {
            pause(level);
            helper.assertTrue(find(level, id) != null, "somebody is at one end, she must come back");
        }).thenExecute(() -> {
            ModuleGameTests.ship(helper, find(level, id));
            helper.assertTrue(find(level, id).getMassTracker().getMass() == mass, "not whole: " + find(level, id).getMassTracker().getMass() + ", it was " + mass);
        }).thenSucceed();
    }

    /** A save in the tick in which she is taken up must know of her, and once she is gone for good nothing may keep her land. */
    @GameTest(template = "empty", batch = "ship_watch_gone", timeoutTicks = 200)
    public static void aShipIsKnownAtOnceAndNothingIsLeftOfOneThatIsGone(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = far(helper, 5);
        ShipWatch watch = ShipWatch.of(level);
        watch.setDirty(false);
        ServerSubLevel ship = beam(helper, at);
        UUID id = ship.getUniqueId();
        helper.assertTrue(watch.isDirty() && watch.knows(id), "a save in this tick would miss her");
        CompoundTag saved = watch.save(new CompoundTag(), level.registryAccess()).getList("ships", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).filter(one -> one.getUUID("ship").equals(id)).findFirst().orElseThrow();
        int[] land = saved.getIntArray("land");
        helper.assertTrue(land[0] == at.getX() - 1 >> 4 && land[1] == at.getZ() - 1 >> 4 && land[2] == at.getX() + LONG + 1 >> 4 && land[3] == at.getZ() + 2 >> 4, "it must know where she lies, not " + Arrays.toString(land));
        ChunkPos under = new ChunkPos(at.offset(LONG / 2, 0, 0));
        ServerSubLevelContainer all = SubLevelContainer.getContainer(level);
        helper.startSequence().thenExecuteFor(20, () -> fly(ship, 0)).thenExecute(() -> {
            helper.assertTrue(lives(level, under) && all.getAllTickets().containsKey(id), "she must hold her land now, or this test proves nothing");
            all.removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
            helper.assertTrue(!watch.knows(id) && !all.getAllTickets().containsKey(id), "nobody may wait for her");
        }).thenExecuteAfter(60, () -> helper.assertTrue(!lives(level, under), "her land must be let go")).thenSucceed();
    }

    /** Nobody is near, but somebody steers her. */
    @GameTest(template = "empty", batch = "ship_watch_steered", timeoutTicks = 900)
    public static void aShipSteeredFromAfarStays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerSubLevel ship = beam(helper, far(helper, 3));
        helper.startSequence().thenExecuteFor(400, () -> {
            ShipWatch.steered(level, ship.getUniqueId());
            helper.assertTrue(find(level, ship.getUniqueId()) == ship, "she was put away while somebody steers her");
            fly(ship, 0);
        }).thenWaitUntil(() -> helper.assertTrue(find(level, ship.getUniqueId()) == null, "nobody steers her any more, she must go")).thenSucceed();
    }
}
