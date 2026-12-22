package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Asks the game how a fence, a wall, bars and a pane join every state of the ship blocks, for {@code just joins-table}. The block
 * check of the ship tools works that out by itself, and its test compares the two.
 */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JoinTableGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private JoinTableGameTests() {}

    @GameTest(template = "empty", batch = "join_table")
    public static void theGameJoinsEveryShipBlock(GameTestHelper helper) throws IOException {
        String file = System.getProperty("neutron.joins");
        if (file == null) {  // an ordinary test run asks for no table
            helper.succeed();
            return;
        }
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        BlockState iron = Blocks.IRON_BLOCK.defaultBlockState(), wall = Blocks.COBBLESTONE_WALL.defaultBlockState();
        List<String> out = new ArrayList<>();
        for (String id : Files.readAllLines(Path.of(file))) {
            Block block = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow(() -> new IllegalArgumentException("no block " + id));
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                clear(level, at);
                level.setBlock(at.east(), state, QUIET);
                StringBuilder row = new StringBuilder(BlockStateParser.serialize(state)).append(' ');
                row.append(bit(joined(level, at, Blocks.OAK_FENCE.defaultBlockState()).getValue(FenceBlock.EAST)));
                row.append(bit(joined(level, at, Blocks.IRON_BARS.defaultBlockState()).getValue(IronBarsBlock.EAST)));
                row.append(bit(joined(level, at, wall).getValue(WallBlock.EAST_WALL) != WallSide.NONE)).append(' ');
                clear(level, at);
                level.setBlock(at.above(), state, QUIET);
                level.setBlock(at.east(), iron, QUIET);
                level.setBlock(at.west(), iron, QUIET);
                row.append(bit(joined(level, at, wall).getValue(WallBlock.UP)));
                level.setBlock(at.north(), iron, QUIET);
                level.setBlock(at.south(), iron, QUIET);
                BlockState cross = joined(level, at, wall);
                for (var side : List.of(WallBlock.NORTH_WALL, WallBlock.WEST_WALL, WallBlock.SOUTH_WALL, WallBlock.EAST_WALL)) {
                    row.append(bit(cross.getValue(side) == WallSide.TALL));
                }
                out.add(row.append(bit(cross.getValue(WallBlock.UP))).toString());
            }
        }
        clear(level, at);
        Files.write(Path.of(file + ".out"), out);
        helper.succeed();
    }

    private static BlockState joined(ServerLevel level, BlockPos at, BlockState state) {
        return Block.updateFromNeighbourShapes(state, level, at);
    }

    private static char bit(boolean yes) {
        return yes ? '1' : '0';
    }

    private static void clear(ServerLevel level, BlockPos at) {
        for (Direction side : Direction.values()) {
            level.setBlock(at.relative(side), Blocks.AIR.defaultBlockState(), QUIET);
        }
    }
}
