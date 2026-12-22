package dev.projectneutron.neutron.gametest;

import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The game as judge of a ship exported by {@code just verify-build --export}: stands it in the world, lets the world run,
 * and compares every block, and the air round it, with the file.
 */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuildProofGameTests {
    private static final Logger LOG = LogUtils.getLogger();
    private static final int AWAY = 4096;    // far from the other tests
    private static final int FLOOR = -40;
    private static final int SETTLE = 200;   // ticks: sand falls after 2, lava creeps every 30
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private BuildProofGameTests() {}

    @GameTest(template = "empty", timeoutTicks = 12000)
    public static void exportedShipStaysAsItWasBuilt(GameTestHelper helper) throws IOException {
        String file = System.getProperty("neutron.build");
        if (file == null) {  // an ordinary test run asks for no proof
            helper.succeed();
            return;
        }
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO).offset(AWAY, 0, AWAY).atY(FLOOR);
        Map<BlockPos, BlockState> ship = read(helper, file, origin);
        Set<ChunkPos> chunks = new HashSet<>();
        for (BlockPos at : ship.keySet()) {
            helper.assertTrue(!level.isOutsideBuildHeight(at), "the ship does not fit into the height of the world");
            for (Direction side : Direction.values()) {
                chunks.add(new ChunkPos(at.relative(side)));
            }
        }
        chunks.forEach(c -> level.setChunkForced(c.x, c.z, true));
        // Forced chunks start to tick only after they have loaded, so place the ship when all of them do.
        helper.startSequence()
                .thenWaitUntil(() -> chunks.forEach(c -> helper.assertTrue(level.shouldTickBlocksAt(c.toLong()), "chunk " + c + " does not tick yet")))
                .thenExecute(() -> place(level, ship))
                .thenIdle(SETTLE)
                .thenExecute(() -> compare(helper, level, ship, file, origin))
                .thenExecute(() -> chunks.forEach(c -> level.setChunkForced(c.x, c.z, false)))
                .thenSucceed();
    }

    private static Map<BlockPos, BlockState> read(GameTestHelper helper, String file, BlockPos origin) throws IOException {
        CompoundTag tag = NbtIo.readCompressed(Path.of(file), NbtAccounter.unlimitedHeap());
        ListTag palette = tag.getList("palette", Tag.TAG_COMPOUND);
        ListTag blocks = tag.getList("blocks", Tag.TAG_COMPOUND);
        helper.assertTrue(!blocks.isEmpty(), file + " holds no blocks");
        BlockState[] states = new BlockState[palette.size()];
        for (int i = 0; i < states.length; i++) {
            CompoundTag wanted = palette.getCompound(i);
            states[i] = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), wanted);
            CompoundTag got = NbtUtils.writeBlockState(states[i]);
            boolean same = got.getString("Name").equals(wanted.getString("Name")) && got.getCompound("Properties").equals(wanted.getCompound("Properties"));
            helper.assertTrue(same, "the game reads " + wanted + " as " + got);
            helper.assertFalse(states[i].isAir(), "a ship is not made of air: state " + i);
        }
        Map<BlockPos, BlockState> ship = new HashMap<>();
        for (int i = 0; i < blocks.size(); i++) {
            ListTag at = blocks.getCompound(i).getList("pos", Tag.TAG_INT);
            helper.assertTrue(at.size() == 3, "block " + i + " has no place");
            int state = blocks.getCompound(i).contains("state", Tag.TAG_INT) ? blocks.getCompound(i).getInt("state") : -1;
            helper.assertTrue(state >= 0 && state < states.length, "block " + i + " at " + at + " has no state of the file");
            BlockState old = ship.put(origin.offset(at.getInt(0), at.getInt(1), at.getInt(2)), states[state]);
            helper.assertTrue(old == null, "two blocks at " + at);
        }
        return ship;
    }

    /** Places everything first, then lets every block react to its neighbours as if they had just been set. */
    private static void place(ServerLevel level, Map<BlockPos, BlockState> ship) {
        ship.forEach((at, state) -> level.setBlock(at, state, QUIET));
        ship.keySet().forEach(at -> {
            BlockState here = level.getBlockState(at);
            Block.updateOrDestroy(here, Block.updateFromNeighbourShapes(here, level, at), level, at, Block.UPDATE_ALL);
            level.updateNeighborsAt(at, here.getBlock());
        });
    }

    private static void compare(GameTestHelper helper, ServerLevel level, Map<BlockPos, BlockState> ship, String file, BlockPos origin) {
        Map<String, Integer> changed = new TreeMap<>();
        Map<String, BlockPos> first = new HashMap<>();   // where in the file, one place for each kind of change
        Set<BlockPos> spilt = new HashSet<>();
        ship.forEach((at, wanted) -> {
            BlockState now = level.getBlockState(at);
            if (now != wanted) {
                changed.merge(wanted + " became " + now, 1, Integer::sum);
                first.putIfAbsent(wanted + " became " + now, at.subtract(origin));
            }
            for (Direction side : Direction.values()) {
                BlockPos beside = at.relative(side);
                if (!ship.containsKey(beside) && !level.getBlockState(beside).isAir()) {
                    spilt.add(beside);
                }
            }
        });
        int wrong = changed.values().stream().mapToInt(Integer::intValue).sum();
        changed.forEach((what, count) -> LOG.info("build proof: {} times {}, first at {}", count, what, first.get(what).toShortString()));
        spilt.stream().limit(5).forEach(at -> LOG.info("build proof: {} appeared at {}", level.getBlockState(at), at.subtract(origin).toShortString()));
        LOG.info("build proof: {} of {} blocks of {} are unchanged after {} ticks, {} blocks appeared round them", ship.size() - wrong, ship.size(), file, SETTLE, spilt.size());
        helper.assertTrue(wrong == 0 && spilt.isEmpty(), wrong + " blocks changed and " + spilt.size() + " appeared");
        LOG.info("build proof {} PASSED", System.getProperty("neutron.build.token"));  // `just prove-build` waits for its own token
    }
}
