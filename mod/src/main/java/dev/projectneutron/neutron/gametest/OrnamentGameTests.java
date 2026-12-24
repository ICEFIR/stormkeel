package dev.projectneutron.neutron.gametest;

import com.simibubi.create.content.contraptions.AssemblyException;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.bearing.BearingContraption;
import com.simibubi.create.content.schematics.requirement.ItemRequirement;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.ClockFaceBlock;
import dev.projectneutron.neutron.block.FishingNetBlock;
import dev.projectneutron.neutron.block.GreatClockBlock;
import dev.projectneutron.neutron.block.OrnamentBlock;
import dev.projectneutron.neutron.block.WallSignBlock;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Clocks, nets and signs: the great clock stands whole or not at all and costs one item, signs fall with their wall, and all turn with what carries them. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OrnamentGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final BlockPos MIDDLE = new BlockPos(2, 2, 2);
    /** What hangs on a wall and falls with it. */
    private static final List<Block> SIGNS = List.of(BuildingBlocks.CHALK_MARKS.get(), BuildingBlocks.TOOL_BOARD.get(), BuildingBlocks.WOOD_CARVING.get(), BuildingBlocks.CREW_CLOTH.get());
    private static final GreatClockBlock GREAT = BuildingBlocks.GREAT_CLOCK_FACE.get();

    private OrnamentGameTests() {}

    private static Vec3 way(Direction direction) {
        return Vec3.atLowerCornerOf(direction.getNormal());
    }

    private static Direction top(BlockState clock) {
        return clock.getValue(ClockFaceBlock.FACING).getAxis() == Direction.Axis.Y ? Direction.NORTH : Direction.UP;
    }

    /** The parts of a clock around its middle, by a rule of this test's own. */
    private static Map<BlockPos, BlockState> clock(BlockPos middle, BlockState state) {
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        Vec3 up = way(top(state)), right = up.cross(way(state.getValue(ClockFaceBlock.FACING)));
        for (int row = 1; row >= -1; row--) {
            for (int column = -1; column <= 1; column++) {
                Vec3 step = right.scale(column).add(up.scale(row));
                out.put(middle.offset((int) Math.round(step.x), (int) Math.round(step.y), (int) Math.round(step.z)), state.setValue(GreatClockBlock.PART, out.size()));
            }
        }
        return out;
    }

    private static BlockState facing(Direction side) {
        return GREAT.defaultBlockState().setValue(ClockFaceBlock.FACING, side);
    }

    private static void put(ServerLevel level, Map<BlockPos, BlockState> blocks) {
        blocks.forEach((at, state) -> level.setBlock(at, state, QUIET));
    }

    private static void check(GameTestHelper helper, Map<BlockPos, BlockState> wanted, String when) {
        wanted.forEach((at, state) -> helper.assertTrue(helper.getLevel().getBlockState(at).equals(state), when + ": wanted " + state + ", got " + helper.getLevel().getBlockState(at)));
    }

    private static void checkGone(GameTestHelper helper, Set<BlockPos> cells, String when) {
        cells.forEach(at -> helper.assertTrue(!(helper.getLevel().getBlockState(at).getBlock() instanceof OrnamentBlock), when + ": left " + helper.getLevel().getBlockState(at)));
    }

    /** Counts the items of a block lying around, and takes them away. */
    private static int drops(ServerLevel level, BlockPos around, Block block) {
        List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, new AABB(around).inflate(8, 64, 8), i -> i.getItem().is(block.asItem()));
        int count = items.stream().mapToInt(i -> i.getItem().getCount()).sum();
        items.forEach(ItemEntity::discard);
        return count;
    }

    private static void clear(GameTestHelper helper) {
        BlockPos.betweenClosed(0, 0, 0, 5, 5, 5).forEach(p -> helper.getLevel().setBlock(helper.absolutePos(p), Blocks.AIR.defaultBlockState(), QUIET));
    }

    private static FakePlayer builder(ServerLevel level, GameType mode, ItemStack held) {
        FakePlayer player = FakePlayerFactory.getMinecraft(level);
        player.gameMode.changeGameModeForPlayer(mode);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        return player;
    }

    // --- The great clock ---------------------------------------------------------------------------------

    @GameTest(template = "empty", batch = "great_clock")
    public static void aGreatClockFillsNineSpaces(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = helper.absolutePos(MIDDLE);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            clear(helper);
            BlockPos wall = middle.relative(side.getOpposite());
            level.setBlock(wall, Blocks.STONE.defaultBlockState(), QUIET);
            BlockPos wet = middle.above().relative(side.getClockWise());
            level.setBlock(wet, Blocks.WATER.defaultBlockState(), QUIET);
            ItemStack stack = new ItemStack(GREAT, 2);
            FakePlayer player = builder(level, GameType.SURVIVAL, stack);
            stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(wall).add(way(side).scale(0.5)), side, wall, false)));
            Map<BlockPos, BlockState> wanted = clock(middle, facing(side));
            wanted.computeIfPresent(wet, (at, state) -> state.setValue(OrnamentBlock.WATERLOGGED, true));
            check(helper, wanted, "put on a wall that looks " + side);
            helper.assertTrue(stack.getCount() == 1, "a clock costs one item, left " + stack);
            Set<AABB> outlines = new HashSet<>();
            wanted.forEach((at, state) -> {
                AABB box = state.getShape(level, at).bounds();
                helper.assertTrue(box.minX >= 0 && box.minY >= 0 && box.minZ >= 0 && box.maxX <= 1 && box.maxY <= 1 && box.maxZ <= 1, state + " reaches out of its space: " + box);
                outlines.add(box.move(at));
                helper.assertTrue(state.getLightEmission() == (at.equals(middle) ? 9 : 0), state + " gives the wrong light");
            });
            AABB whole = outlines.stream().reduce(AABB::minmax).orElseThrow();
            helper.assertTrue(outlines.size() == 9 && Math.abs(whole.getYsize() - 47 / 16.0) < 1e-6, "the outline must be that of the face, got " + whole);
            for (int i = 1; i <= 48; i++) {   // any part sets them all
                BlockPos touched = new ArrayList<>(wanted.keySet()).get(i % 9);
                Player hand = helper.makeMockPlayer(GameType.CREATIVE);
                level.getBlockState(touched).useWithoutItem(level, hand, new BlockHitResult(Vec3.atCenterOf(touched), side, touched, false));
                int n = i;
                wanted.replaceAll((at, state) -> state.setValue(ClockFaceBlock.HOUR, n / 4 % 12).setValue(ClockFaceBlock.QUARTER, n % 4));
                check(helper, wanted, "set " + i + " times");
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** One space that is taken, or lies outside the world, and nothing is placed. */
    @GameTest(template = "empty", batch = "great_clock")
    public static void aGreatClockNeedsAllItsSpace(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = helper.absolutePos(MIDDLE);
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        for (Direction click : Direction.values()) {
            clear(helper);
            BlockPos center = click.getAxis().isHorizontal() ? middle : middle.relative(click);
            BlockState placed = placing(player, middle, click);
            helper.assertTrue(placed != null && GreatClockBlock.at(middle, placed, GreatClockBlock.MIDDLE).equals(center), "clicked " + click + ", the middle must be at " + center + ", got " + placed);
            for (BlockPos cell : clock(center, placed).keySet()) {
                level.setBlock(cell, Blocks.STONE.defaultBlockState(), QUIET);
                helper.assertTrue(placing(player, middle, click) == null, "clicked " + click + ": a stone at " + cell.subtract(center) + " must be in the way");
                level.setBlock(cell, Blocks.SHORT_GRASS.defaultBlockState(), QUIET);
                helper.assertTrue(placing(player, middle, click) != null, "clicked " + click + ": grass at " + cell.subtract(center) + " must give way");
                level.setBlock(cell, Blocks.AIR.defaultBlockState(), QUIET);
            }
        }
        int highest = level.getMaxBuildHeight() - 1, lowest = level.getMinBuildHeight();
        helper.assertTrue(placing(player, middle.atY(highest), Direction.SOUTH) == null && placing(player, middle.atY(highest - 1), Direction.SOUTH) != null, "a clock must stay below the top of the world");
        for (BlockPos cell : clock(middle.atY(lowest + 1), facing(Direction.SOUTH)).keySet()) {
            level.setBlock(cell, Blocks.AIR.defaultBlockState(), QUIET);
        }
        helper.assertTrue(placing(player, middle.atY(lowest), Direction.SOUTH) == null, "a clock must stay above the bottom of the world");
        WorldBorder border = level.getWorldBorder();
        double x = border.getCenterX(), z = border.getCenterZ(), size = border.getSize();
        try {
            border.setCenter(middle.getX(), middle.getZ());
            border.setSize(2);
            helper.assertTrue(placing(player, middle, Direction.SOUTH) == null, "a clock must stay inside the border of the world");
        } finally {
            border.setCenter(x, z);
            border.setSize(size);
        }
        helper.succeed();
    }

    private static BlockState placing(Player player, BlockPos pos, Direction side) {
        return GREAT.getStateForPlacement(new BlockPlaceContext(player.level(), player, InteractionHand.MAIN_HAND, new ItemStack(GREAT), new BlockHitResult(Vec3.atCenterOf(pos), side, pos, false)) {
            @Override
            public BlockPos getClickedPos() {
                return pos;
            }
        });
    }

    /** Whatever part goes and however, all go; whoever may take the item gets one, and nobody gets two. */
    @GameTest(template = "empty", batch = "great_clock_breaks")
    public static void breakingAnyPartTakesTheWholeClock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = helper.absolutePos(MIDDLE);
        for (Direction side : Direction.values()) {
            Map<BlockPos, BlockState> parts = clock(middle, facing(side));
            for (BlockPos hit : parts.keySet()) {
                String where = side + " part " + parts.get(hit).getValue(GreatClockBlock.PART);
                for (String how : List.of("pickaxe", "bare hand", "creative", "command", "destroyed", "explosion")) {
                    clear(helper);
                    drops(level, middle, GREAT);
                    put(level, parts);
                    int least = 1, most = 1;
                    switch (how) {
                        case "pickaxe" -> builder(level, GameType.SURVIVAL, new ItemStack(Items.IRON_PICKAXE)).gameMode.destroyBlock(hit);
                        case "bare hand" -> {
                            builder(level, GameType.SURVIVAL, ItemStack.EMPTY).gameMode.destroyBlock(hit);
                            least = most = 0;
                        }
                        case "creative" -> {
                            builder(level, GameType.CREATIVE, ItemStack.EMPTY).gameMode.destroyBlock(hit);
                            least = most = 0;
                        }
                        case "command" -> {
                            level.setBlock(hit, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                            least = hit.equals(middle) ? 0 : 1;   // the middle that is replaced takes its item with it, as any block does
                            most = least;
                        }
                        case "destroyed" -> level.destroyBlock(hit, true);
                        default -> {
                            level.explode(null, hit.getX() + 0.5, hit.getY() + 0.5, hit.getZ() + 0.5, 1.5f, Level.ExplosionInteraction.TNT);
                            least = 0;
                        }
                    }
                    checkGone(helper, parts.keySet(), how + ", " + where);
                    int count = drops(level, middle, GREAT);
                    helper.assertTrue(count >= least && count <= most, how + ", " + where + ": " + count + " items, wanted " + least + " to " + most);
                }
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** A piston next to a part stays in; one that would push the wall behind may do so. */
    @GameTest(template = "empty", batch = "great_clock_pushed", timeoutTicks = 60)
    public static void pistonsDoNotMoveAGreatClock(GameTestHelper helper) {
        GREAT.getStateDefinition().getPossibleStates().forEach(state -> helper.assertTrue(state.getPistonPushReaction() == PushReaction.BLOCK, state + " must not be pushed"));
        clear(helper);
        Map<BlockPos, BlockState> parts = clock(helper.absolutePos(new BlockPos(2, 2, 2)), facing(Direction.SOUTH));
        put(helper.getLevel(), parts);
        BlockPos piston = new BlockPos(0, 1, 2);
        helper.setBlock(piston, Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST));
        helper.setBlock(piston.north(), Blocks.REDSTONE_BLOCK);
        helper.runAtTickTime(20, () -> {
            check(helper, parts, "pushed");
            helper.assertTrue(!helper.getBlockState(piston).getValue(BlockStateProperties.EXTENDED), "the piston must stay in");
            clear(helper);
            helper.succeed();
        });
    }

    /** A structure that brings only some parts leaves no clock behind, and one item if the middle was among them. */
    @GameTest(template = "empty", batch = "great_clock_partial", timeoutTicks = 60)
    public static void anIncompleteClockGoesByItself(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(MIDDLE);
        drops(level, base, GREAT);
        List<Set<BlockPos>> cells = new ArrayList<>();
        for (int missing = 0; missing < 9; missing++) {
            Map<BlockPos, BlockState> parts = clock(base.above(6 + 4 * missing), facing(Direction.values()[2 + missing % 4]));
            int gap = missing;
            parts.values().removeIf(state -> state.getValue(GreatClockBlock.PART) == gap);
            put(level, parts);
            cells.add(parts.keySet());
        }
        BlockPos alone = base.above(44);
        level.setBlock(alone, GREAT.defaultBlockState(), QUIET);
        Map<BlockPos, BlockState> whole = clock(base.above(50), facing(Direction.EAST));
        put(level, whole);
        helper.runAtTickTime(10, () -> {
            for (int missing = 0; missing < 9; missing++) {
                checkGone(helper, cells.get(missing), "without part " + missing);
            }
            checkGone(helper, Set.of(alone), "only the middle");
            check(helper, whole, "a whole one stays");
            int count = drops(level, base, GREAT);
            helper.assertTrue(count == 9, "nine of ten had their middle, got " + count + " items");
            whole.keySet().forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), QUIET));
            drops(level, base, GREAT);
            helper.assertTrue(ItemRequirement.of(GREAT.defaultBlockState(), null).isInvalid(), "a schematic cannon must leave clocks out, not pay nine for one");
            helper.succeed();
        });
    }

    // --- Turning and riding along ------------------------------------------------------------------------

    /** Where a hand points in space, for a clock with this front, this head and this angle. */
    private static Vec3 hand(Vec3 front, Vec3 head, double degrees) {
        double a = Math.toRadians(degrees);
        return head.cross(front).scale(Math.sin(a)).add(head.scale(Math.cos(a)));
    }

    private static Vec3 place(BlockState state) {
        Vec3 up = way(top(state));
        int part = state.hasProperty(GreatClockBlock.PART) ? state.getValue(GreatClockBlock.PART) : GreatClockBlock.MIDDLE;
        return up.cross(way(state.getValue(ClockFaceBlock.FACING))).scale(part % 3 - 1).add(up.scale(1 - part / 3));
    }

    /** After every turn and mirror Create knows, front, place in the clock and both hands are where the blocks around them went. */
    @GameTest(template = "empty", batch = "ornaments_turn")
    public static void ornamentsTurnAboutEveryAxis(GameTestHelper helper) {
        List<BlockState> clocks = new ArrayList<>(BuildingBlocks.CLOCK_FACE.get().getStateDefinition().getPossibleStates());
        clocks.addAll(GREAT.getStateDefinition().getPossibleStates());
        for (Direction.Axis axis : Direction.Axis.values()) {
            for (Rotation rotation : Rotation.values()) {
                for (Mirror mirror : Mirror.values()) {
                    StructureTransform transform = new StructureTransform(BlockPos.ZERO, axis, rotation, mirror);
                    UnaryOperator<Vec3> turn = v -> Vec3.atLowerCornerOf(transform.applyWithoutOffset(BlockPos.containing(v.x + 0.5, v.y + 0.5, v.z + 0.5)));
                    String how = " turned by " + rotation + " about " + axis + ", " + mirror;
                    for (BlockState state : clocks) {
                        BlockState got = transform.apply(state);
                        Vec3 front = turn.apply(way(state.getValue(ClockFaceBlock.FACING))), head = turn.apply(way(top(state)));
                        helper.assertTrue(near(front, way(got.getValue(ClockFaceBlock.FACING))) && near(turn.apply(place(state)), place(got)), state + how + " is in the wrong place: " + got);
                        Vec3 newFront = way(got.getValue(ClockFaceBlock.FACING)), newHead = way(top(got));
                        helper.assertTrue(near(hand(front, head, 30 * state.getValue(ClockFaceBlock.HOUR)), hand(newFront, newHead, 30 * got.getValue(ClockFaceBlock.HOUR)))
                            && near(hand(front, head, 90 * state.getValue(ClockFaceBlock.QUARTER)), hand(newFront, newHead, 90 * got.getValue(ClockFaceBlock.QUARTER))), state + how + " points elsewhere: " + got);
                        helper.assertTrue(got.is(state.getBlock()) && got.getValue(OrnamentBlock.WATERLOGGED) == state.getValue(OrnamentBlock.WATERLOGGED), state + how + " became " + got);
                    }
                    for (BlockState state : BuildingBlocks.FISHING_NET.get().getStateDefinition().getPossibleStates()) {
                        BlockState got = transform.apply(state);
                        if (near(turn.apply(way(Direction.UP)), way(Direction.UP))) {
                            helper.assertTrue(near(turn.apply(way(state.getValue(FishingNetBlock.FACING))), way(got.getValue(FishingNetBlock.FACING))) && got.getValue(FishingNetBlock.LOOSE) == state.getValue(FishingNetBlock.LOOSE), state + how + " became " + got);
                        } else {
                            helper.assertTrue(got.getValue(FishingNetBlock.LOOSE), state + how + " must come loose, got " + got);
                        }
                        helper.assertTrue(got.getValue(FishingNetBlock.FORM) == state.getValue(FishingNetBlock.FORM), state + how + " became " + got);
                    }
                }
            }
        }
        helper.succeed();
    }

    // --- Signs on a wall ---------------------------------------------------------------------------------

    private static BlockState sign(int kind, Direction side) {
        return SIGNS.get(kind).defaultBlockState().setValue(WallSignBlock.FACING, side);
    }

    private static int signs(ServerLevel level, BlockPos around) {
        return SIGNS.stream().mapToInt(sign -> drops(level, around, sign)).sum();
    }

    /** Whatever is there and cannot be replaced holds a sign; nothing else does, whether a player puts it up or its wall changes. When the wall goes, it drops once. */
    @GameTest(template = "empty", batch = "signs_fall", timeoutTicks = 200)
    public static void aSignFallsWithItsWall(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos wall = helper.absolutePos(MIDDLE);
        List<BlockState> holds = Stream.of(Blocks.STONE, Blocks.OAK_STAIRS, Blocks.STONE_SLAB, Blocks.GLASS, Blocks.GLASS_PANE, Blocks.OAK_FENCE, Blocks.OAK_LEAVES).map(Block::defaultBlockState).toList();
        GameTestSequence steps = helper.startSequence();
        for (BlockState behind : holds) {
            steps.thenExecute(() -> {
                clear(helper);
                signs(level, wall);
                level.setBlock(wall, behind, Block.UPDATE_ALL);
                for (int kind = 0; kind < 4; kind++) {
                    Direction side = Direction.from2DDataValue(kind);
                    ItemStack stack = new ItemStack(SIGNS.get(kind));
                    stack.useOn(new UseOnContext(builder(level, GameType.SURVIVAL, stack), InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(wall).add(way(side).scale(0.5)), side, wall, false)));
                    helper.assertTrue(level.getBlockState(wall.relative(side)).equals(sign(kind, side)) && stack.isEmpty(), SIGNS.get(kind) + " on " + behind + ": " + level.getBlockState(wall.relative(side)));
                }
                level.setBlock(wall, Blocks.BRICKS.defaultBlockState(), Block.UPDATE_ALL);   // another wall is a wall
            }).thenIdle(6).thenExecute(() -> {
                for (int kind = 0; kind < 4; kind++) {
                    helper.assertTrue(level.getBlockState(wall.relative(Direction.from2DDataValue(kind))).equals(sign(kind, Direction.from2DDataValue(kind))), SIGNS.get(kind) + " must stay when its wall is replaced");
                }
                level.setBlock(wall, behind == holds.getFirst() ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }).thenIdle(6).thenExecute(() -> {
                checkGone(helper, Direction.Plane.HORIZONTAL.stream().map(wall::relative).collect(Collectors.toSet()), "without " + behind);
                for (Block sign : SIGNS) {
                    int fell = drops(level, wall, sign);
                    helper.assertTrue(fell == 1, sign + " dropped " + fell + " times without " + behind);
                }
            });
        }
        steps.thenExecute(() -> {   // on a floor with no wall about, and on one with a wall in front of the player
            clear(helper);
            level.setBlock(wall.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            for (boolean walled : new boolean[] {false, true}) {
                if (walled) {
                    level.setBlock(wall.north(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                }
                ItemStack stack = new ItemStack(SIGNS.getFirst());
                FakePlayer player = builder(level, GameType.SURVIVAL, stack);
                player.setYRot(180);
                player.setYHeadRot(180);
                stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(wall).subtract(0, 0.5, 0), Direction.UP, wall.below(), false)));
                BlockState got = level.getBlockState(wall);
                helper.assertTrue(walled ? got.equals(sign(0, Direction.SOUTH)) : got.isAir() && stack.getCount() == 1, "chalk on a floor, a wall ahead " + walled + ": " + got);
            }
            clear(helper);
        }).thenSucceed();
    }

    /** With its wall in the next chunk nothing changes in the sign's own when that goes; still the look to come must be saved with it, else the sign would hang there for good. */
    @GameTest(template = "empty", batch = "signs_border", timeoutTicks = 60)
    public static void aLookAcrossAChunkBorderIsSaved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos inside = helper.absolutePos(MIDDLE).above(20);
        GameTestSequence steps = helper.startSequence();
        for (Direction side : List.of(Direction.EAST, Direction.SOUTH)) {
            BlockPos at = side == Direction.EAST ? new BlockPos(inside.getX() & ~15, inside.getY(), inside.getZ()) : new BlockPos(inside.getX(), inside.getY(), inside.getZ() & ~15), wall = at.relative(side.getOpposite());
            steps.thenExecute(() -> {
                signs(level, at);
                level.setBlock(wall, Blocks.STONE.defaultBlockState(), QUIET);
                level.setBlock(at, sign(0, side), QUIET);
                LevelChunk own = level.getChunkAt(at);
                helper.assertTrue(own != level.getChunkAt(wall), "both lie in one chunk");
                own.setUnsaved(false);   // as after the game has been saved
                level.setBlock(wall, Blocks.STONE_BRICKS.defaultBlockState(), Block.UPDATE_ALL);
                helper.assertTrue(!own.isUnsaved() && !level.getBlockTicks().hasScheduledTick(at, SIGNS.getFirst()), "another wall is nothing to look at");
                level.setBlock(wall, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                helper.assertTrue(level.getBlockTicks().hasScheduledTick(at, SIGNS.getFirst()) && own.isUnsaved(), "the look to the " + side + " is not saved");
                ListTag kept = ChunkSerializer.write(level, own).getList("block_ticks", Tag.TAG_COMPOUND);
                helper.assertTrue(kept.stream().map(CompoundTag.class::cast).anyMatch(t -> new BlockPos(t.getInt("x"), t.getInt("y"), t.getInt("z")).equals(at)), "the saved chunk has no look at " + at + ": " + kept);
            }).thenIdle(6).thenExecute(() -> {
                int fell = signs(level, at);
                helper.assertTrue(level.getBlockState(at).isAir() && fell == 1, "without its wall in the next chunk: " + level.getBlockState(at) + ", dropped " + fell);
            });
        }
        steps.thenSucceed();
    }

    /** `/fill`, structures and their undoing set blocks in any order and take a wall away for a moment: nothing drops while it comes back in the same tick or the next. */
    @GameTest(template = "empty", batch = "signs_filled", timeoutTicks = 200)
    public static void aWallThatComesBackKeepsItsSigns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos low = helper.absolutePos(new BlockPos(1, 1, 1));
        Map<BlockPos, BlockState> scene = new LinkedHashMap<>();
        for (int kind = 0; kind < 4; kind++) {
            Direction side = Direction.from2DDataValue(kind);
            scene.put(low.offset(1, kind, 1), Blocks.STONE.defaultBlockState());
            scene.put(low.offset(1, kind, 1).relative(side), sign(kind, side));
        }
        List<BlockPos> order = new ArrayList<>(scene.keySet());
        GameTestSequence steps = helper.startSequence();
        steps.thenExecute(() -> {
            clear(helper);
            signs(level, low);
        });
        for (int round = 0; round < 6; round++) {
            boolean later = round % 2 == 1;
            Random random = new Random(round);
            steps.thenExecute(() -> {   // first signs or first walls, with all updates
                Collections.shuffle(order, random);
                order.forEach(at -> level.setBlock(at, scene.get(at), Block.UPDATE_ALL));
            }).thenIdle(6).thenExecute(() -> {
                check(helper, scene, "set in any order");
                scene.keySet().stream().filter(at -> scene.get(at).is(Blocks.STONE)).forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
                if (!later) {
                    scene.keySet().stream().filter(at -> scene.get(at).is(Blocks.STONE)).forEach(at -> level.setBlock(at, scene.get(at), Block.UPDATE_ALL));
                }
            }).thenIdle(1).thenExecute(() -> {
                scene.keySet().stream().filter(at -> scene.get(at).is(Blocks.STONE)).forEach(at -> level.setBlock(at, scene.get(at), Block.UPDATE_ALL));
            }).thenIdle(6).thenExecute(() -> {
                check(helper, scene, "with the walls back " + (later ? "a tick later" : "at once"));
                int fell = signs(level, low);
                helper.assertTrue(fell == 0, fell + " signs dropped");
            });
        }
        String[] corners = {low.getX() + " " + low.getY() + " " + low.getZ(), low.getX() + 2 + " " + (low.getY() + 3) + " " + (low.getZ() + 2)};
        BlockPos copy = low.offset(0, 8, 0);
        StructureTemplate template = new StructureTemplate();
        steps.thenExecute(() -> {
            template.fillFromWorld(level, low, new Vec3i(3, 4, 3), false, Blocks.AIR);
            template.placeInWorld(level, copy, copy, new StructurePlaceSettings(), RandomSource.create(1), Block.UPDATE_ALL);
            level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack().withLevel(level).withSuppressedOutput(), "fill " + corners[0] + " " + corners[1] + " minecraft:bricks replace minecraft:stone");
        }).thenIdle(6).thenExecute(() -> {
            scene.forEach((at, state) -> {
                BlockState wanted = state.is(Blocks.STONE) ? Blocks.BRICKS.defaultBlockState() : state;
                helper.assertTrue(level.getBlockState(at).equals(wanted), "filled: wanted " + wanted + ", got " + level.getBlockState(at));
                helper.assertTrue(level.getBlockState(at.above(8)).equals(state), "as a structure: wanted " + state + ", got " + level.getBlockState(at.above(8)));
            });
            int fell = signs(level, low);
            helper.assertTrue(fell == 0, fell + " signs dropped by a structure or a fill");
            scene.keySet().forEach(at -> {
                level.setBlock(at.above(8), Blocks.AIR.defaultBlockState(), QUIET);
                level.setBlock(at, Blocks.AIR.defaultBlockState(), QUIET);
            });
        }).thenSucceed();
    }

    /** On a bearing signs ride with their wall, however it is turned; one whose wall stays behind drops once where it is set down. */
    @GameTest(template = "empty", batch = "signs_ride", timeoutTicks = 200)
    public static void signsRideOnBearings(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos stone = helper.absolutePos(MIDDLE).above(20);
        GameTestSequence steps = helper.startSequence();
        for (Direction.Axis axis : Direction.Axis.values()) {
            for (int angle = 0; angle < 360; angle += 90) {
                int turn = angle;
                String how = angle + " degrees about " + axis;
                StructureTransform transform = new StructureTransform(stone, axis == Direction.Axis.X ? angle : 0, axis == Direction.Axis.Y ? angle : 0, axis == Direction.Axis.Z ? angle : 0);
                Map<BlockPos, BlockState> scene = new LinkedHashMap<>();
                scene.put(stone, Blocks.STONE.defaultBlockState());
                for (int kind = 0; kind < 4; kind++) {
                    scene.put(stone.relative(Direction.from2DDataValue(kind)), sign(kind, Direction.from2DDataValue(kind)));
                }
                Map<BlockPos, BlockState> wanted = new LinkedHashMap<>();
                scene.forEach((at, state) -> wanted.put(transform.apply(at.subtract(stone)), transform.apply(state)));
                steps.thenExecute(() -> {
                    BlockPos.betweenClosed(stone.offset(-2, -2, -2), stone.offset(2, 2, 2)).forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), QUIET));
                    signs(level, stone);
                    put(level, scene);
                }).thenIdle(3).thenExecute(() -> {
                    BearingContraption load = new BearingContraption(false, Direction.UP);
                    try {
                        helper.assertTrue(load.assemble(level, stone.below()), how + ": nothing to lift");
                    } catch (AssemblyException e) {
                        helper.fail(how + ": " + e.getMessage());
                    }
                    helper.assertTrue(load.getBlocks().size() == 5, how + ": took " + load.getBlocks().size() + " of 5 blocks");
                    load.removeBlocksFromWorld(level, BlockPos.ZERO);
                    load.getStorage().initialize();
                    if (turn == 0) {
                        load.getBlocks().remove(BlockPos.ZERO);   // its wall does not come along
                    }
                    load.addBlocksToWorld(level, transform);
                }).thenIdle(6).thenExecute(() -> {
                    int fell = signs(level, stone);
                    if (turn == 0) {
                        checkGone(helper, scene.keySet(), how + ", without the wall");
                    } else {
                        check(helper, wanted, how);
                    }
                    helper.assertTrue(fell == (turn == 0 ? 4 : 0), how + ": " + fell + " signs dropped");
                });
            }
        }
        steps.thenExecute(() -> BlockPos.betweenClosed(stone.offset(-2, -2, -2), stone.offset(2, 2, 2)).forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), QUIET))).thenSucceed();
    }

    /** Nothing falls off when a wall with its signs becomes a ship, in whatever order it is taken; aboard a sign falls with its wall as on the ground. */
    @GameTest(template = "empty", batch = "signs_aboard", timeoutTicks = 60)
    public static void signsComeAboard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(2, 40, 2));
        Awake.land(helper, dock, 16);
        List<BlockPos> shifts = new ArrayList<>();
        List<ServerSubLevel> ships = new ArrayList<>();
        Map<BlockPos, BlockState> scene = new LinkedHashMap<>();
        for (int kind = 0; kind < 4; kind++) {
            scene.put(dock.relative(Direction.from2DDataValue(kind)), sign(kind, Direction.from2DDataValue(kind)));
            scene.put(dock.relative(Direction.from2DDataValue(kind)).below(), Blocks.STONE.defaultBlockState());   // a keel that stays: a ship without blocks is taken away
        }
        scene.put(dock.below(), Blocks.STONE.defaultBlockState());
        scene.put(dock, Blocks.STONE.defaultBlockState());
        for (boolean wallFirst : new boolean[] {false, true}) {
            scene.forEach((at, state) -> level.setBlock(at, state, QUIET));
            List<BlockPos> blocks = new ArrayList<>(scene.keySet());
            if (wallFirst) {
                Collections.reverse(blocks);
            }
            ServerSubLevel ship = SubLevelAssemblyHelper.assembleBlocks(level, dock, blocks, new BoundingBox3i(dock.getX() - 1, dock.getY() - 1, dock.getZ() - 1, dock.getX() + 1, dock.getY(), dock.getZ() + 1));
            ships.add(ship);
            shifts.add(ship.getPlot().getCenterBlock().subtract(dock));
        }
        helper.runAtTickTime(10, () -> {
            shifts.forEach(shift -> scene.forEach((at, state) -> helper.assertTrue(level.getBlockState(at.offset(shift)).equals(state), "aboard: wanted " + state + ", got " + level.getBlockState(at.offset(shift)))));
            int fell = signs(level, dock);
            helper.assertTrue(fell == 0, fell + " signs fell off");
            shifts.forEach(shift -> level.setBlock(dock.offset(shift), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
        });
        helper.runAtTickTime(20, () -> {
            helper.assertTrue(ships.stream().noneMatch(ServerSubLevel::isRemoved), "the ships must still be there");
            shifts.forEach(shift -> scene.forEach((at, state) -> {
                BlockState left = level.getBlockState(at.offset(shift)), wanted = at.getY() < dock.getY() ? state : Blocks.AIR.defaultBlockState();
                helper.assertTrue(left.equals(wanted), "without its wall aboard: wanted " + wanted + ", got " + left);
            }));
            ships.forEach(ship -> SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.REMOVED));
            helper.succeed();
        });
    }

    private static boolean near(Vec3 a, Vec3 b) {
        return a.distanceToSqr(b) < 1e-6;
    }

    /**
     * A bearing lifts one stone without glue, turns it and sets it down: the great clock on one side of it, the small one on
     * another and the nets ride along. Clocks are whole and unharmed after every turn; nets that would hang askew drop once.
     */
    @GameTest(template = "empty", batch = "ornaments_ride", timeoutTicks = 200)
    public static void ornamentsRideOnBearings(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pivot = helper.absolutePos(MIDDLE).above(20);
        Awake.land(helper, pivot, 8);
        BlockState time = facing(Direction.EAST).setValue(ClockFaceBlock.HOUR, 10).setValue(ClockFaceBlock.QUARTER, 1);
        FishingNetBlock net = BuildingBlocks.FISHING_NET.get();
        GameTestSequence steps = helper.startSequence();
        for (Direction.Axis axis : Direction.Axis.values()) {
            for (int angle = 90; angle < 360; angle += 90) {
                for (boolean blocked : new boolean[] {false, true}) {
                    String how = angle + " degrees about " + axis + (blocked ? ", with a stone in the way" : "");
                    StructureTransform transform = new StructureTransform(pivot, axis == Direction.Axis.X ? angle : 0, axis == Direction.Axis.Y ? angle : 0, axis == Direction.Axis.Z ? angle : 0);
                    BlockPos stone = pivot;
                    Map<BlockPos, BlockState> scene = new LinkedHashMap<>(clock(stone.east(), time));
                    scene.put(stone, Blocks.STONE.defaultBlockState());
                    scene.put(stone.west(), BuildingBlocks.CLOCK_FACE.get().defaultBlockState().setValue(ClockFaceBlock.FACING, Direction.WEST).setValue(ClockFaceBlock.HOUR, 5));
                    scene.put(stone.north(), net.defaultBlockState().setValue(FishingNetBlock.FORM, FishingNetBlock.Form.WALL));
                    scene.put(stone.above(), net.defaultBlockState().setValue(FishingNetBlock.FORM, FishingNetBlock.Form.DRAPED));
                    scene.put(stone.below(), net.defaultBlockState().setValue(FishingNetBlock.FORM, FishingNetBlock.Form.HANGING));
                    Map<BlockPos, BlockState> wanted = new LinkedHashMap<>();
                    scene.forEach((at, state) -> wanted.put(transform.apply(at.subtract(stone)), transform.apply(state)));
                    BlockPos taken = transform.apply(angle == 180 ? BlockPos.ZERO.east() : clock(BlockPos.ZERO.east(), time).keySet().iterator().next());   // the middle of the clock, or a corner
                    steps.thenExecute(() -> {
                        BlockPos.betweenClosed(pivot.offset(-4, -4, -4), pivot.offset(4, 4, 4)).forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), QUIET));
                        for (Block block : List.of(GREAT, BuildingBlocks.CLOCK_FACE.get(), net)) {
                            drops(level, pivot, block);
                        }
                        put(level, scene);
                    }).thenIdle(3).thenExecute(() -> {
                        BearingContraption load = new BearingContraption(false, Direction.NORTH);
                        try {
                            helper.assertTrue(load.assemble(level, stone.south()), how + ": nothing to lift");
                        } catch (AssemblyException e) {
                            helper.fail(how + ": " + e.getMessage());
                        }
                        helper.assertTrue(load.getBlocks().size() == scene.size(), how + ": took " + load.getBlocks().size() + " of " + scene.size() + " blocks");
                        load.removeBlocksFromWorld(level, BlockPos.ZERO);
                        load.getStorage().initialize();   // the moving entity would do this
                        checkGone(helper, scene.keySet(), how + ", lifted");
                        if (blocked) {
                            level.setBlock(taken, Blocks.STONE.defaultBlockState(), QUIET);
                        }
                        load.addBlocksToWorld(level, transform);
                    }).thenIdle(4).thenExecute(() -> {
                        boolean upright = axis == Direction.Axis.Y;
                        wanted.forEach((at, state) -> {
                            boolean stays = state.is(net) ? upright : !blocked || !state.is(GREAT);
                            BlockState got = level.getBlockState(at);
                            helper.assertTrue(stays ? got.equals(state) : !(got.getBlock() instanceof OrnamentBlock), how + ": wanted " + (stays ? state : "nothing") + " at " + at.subtract(pivot) + ", got " + got);
                        });
                        int great = drops(level, pivot, GREAT), small = drops(level, pivot, BuildingBlocks.CLOCK_FACE.get()), nets = drops(level, pivot, net);
                        helper.assertTrue(great == (blocked ? 1 : 0) && small == 0 && nets == (upright ? 0 : 3), how + ": dropped " + great + " great clocks, " + small + " small ones and " + nets + " nets");
                    });
                }
            }
        }
        steps.thenExecute(() -> BlockPos.betweenClosed(pivot.offset(-4, -4, -4), pivot.offset(4, 4, 4)).forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), QUIET))).thenSucceed();
    }

    /** Nothing falls off when blocks become a ship, and the clock is still one clock there. */
    @GameTest(template = "empty", batch = "ornaments_aboard", timeoutTicks = 60)
    public static void ornamentsComeAboardWhole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(2, 40, 2));
        Awake.land(helper, dock, 16);
        Map<BlockPos, BlockState> scene = new LinkedHashMap<>();
        scene.put(dock, Blocks.STONE.defaultBlockState());
        scene.putAll(clock(dock.east(), facing(Direction.EAST)));
        scene.put(dock.north(), BuildingBlocks.FISHING_NET.get().defaultBlockState().setValue(FishingNetBlock.FORM, FishingNetBlock.Form.WALL));
        put(level, scene);
        ServerSubLevel ship = SubLevelAssemblyHelper.assembleBlocks(level, dock, new ArrayList<>(scene.keySet()), new BoundingBox3i(dock.getX() - 1, dock.getY() - 1, dock.getZ() - 1, dock.getX() + 1, dock.getY() + 1, dock.getZ() + 1));
        BlockPos shift = ship.getPlot().getCenterBlock().subtract(dock);
        Map<BlockPos, BlockState> aboard = new LinkedHashMap<>();
        scene.forEach((at, state) -> aboard.put(at.offset(shift), state));
        helper.runAtTickTime(10, () -> {
            check(helper, aboard, "aboard");
            helper.assertTrue(drops(level, dock, GREAT) + drops(level, dock, BuildingBlocks.FISHING_NET.get()) == 0, "something fell off");
            level.setBlock(dock.east().offset(shift).above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            checkGone(helper, clock(dock.east().offset(shift), facing(Direction.EAST)).keySet(), "broken aboard");
            SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
            helper.succeed();
        });
    }
}
