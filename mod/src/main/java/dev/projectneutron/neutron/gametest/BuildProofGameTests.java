package dev.projectneutron.neutron.gametest;

import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/** Stands a ship exported by {@code just verify-build --export} in the world and counts its blocks back. */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuildProofGameTests {
    private static final Logger LOG = LogUtils.getLogger();
    private static final int AWAY = 4096;   // far from the other tests
    private static final int FLOOR = -40;
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private BuildProofGameTests() {}

    @GameTest(template = "empty", timeoutTicks = 12000)
    public static void exportedShipStandsBlockForBlock(GameTestHelper helper) throws IOException {
        String file = System.getProperty("neutron.build", "");
        if (file.isEmpty()) {
            helper.succeed();
            return;
        }
        CompoundTag ship = NbtIo.readCompressed(Path.of(file), NbtAccounter.unlimitedHeap());
        ListTag palette = ship.getList("palette", Tag.TAG_COMPOUND);
        ListTag blocks = ship.getList("blocks", Tag.TAG_COMPOUND);
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO).offset(AWAY, 0, AWAY).atY(FLOOR);
        BlockState[] states = new BlockState[palette.size()];
        for (int i = 0; i < states.length; i++) {
            CompoundTag wanted = palette.getCompound(i);
            states[i] = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), wanted);
            CompoundTag got = NbtUtils.writeBlockState(states[i]);
            helper.assertTrue(got.getString("Name").equals(wanted.getString("Name")), "the game has no " + wanted);
            CompoundTag props = wanted.getCompound("Properties");
            for (String key : props.getAllKeys()) {
                helper.assertTrue(props.getString(key).equals(got.getCompound("Properties").getString(key)), "the game has no such state: " + wanted);
            }
        }
        for (int i = 0; i < blocks.size(); i++) {
            level.setBlock(pos(origin, blocks.getCompound(i)), states[blocks.getCompound(i).getInt("state")], QUIET);
        }
        int standing = 0;
        int falling = 0;
        Map<String, Integer> settling = new TreeMap<>();
        for (int i = 0; i < blocks.size(); i++) {
            BlockPos at = pos(origin, blocks.getCompound(i));
            BlockState wanted = states[blocks.getCompound(i).getInt("state")];
            BlockState placed = level.getBlockState(at);
            if (placed == wanted) {
                standing++;
            }
            BlockState settled = Block.updateFromNeighbourShapes(placed, level, at);
            boolean falls = settled.isAir() || !placed.canSurvive(level, at);
            falling += falls ? 1 : 0;
            if (falls || settled != placed) {
                String name = BuiltInRegistries.BLOCK.getKey(placed.getBlock()) + (falls ? " would drop" : " would join its neighbours another way");
                settling.merge(name, 1, Integer::sum);
            }
        }
        LOG.info("build proof: {} of {} blocks of {} stand in the world", standing, blocks.size(), file);
        settling.forEach((name, count) -> LOG.info("build proof: {} {}", count, name));
        helper.assertTrue(standing == blocks.size(), standing + " of " + blocks.size() + " blocks stand");
        helper.assertTrue(falling == 0, falling + " blocks have nothing to hold them");
        helper.succeed();
    }

    private static BlockPos pos(BlockPos origin, CompoundTag block) {
        ListTag at = block.getList("pos", Tag.TAG_INT);
        return origin.offset(at.getInt(0), at.getInt(1), at.getInt(2));
    }
}
