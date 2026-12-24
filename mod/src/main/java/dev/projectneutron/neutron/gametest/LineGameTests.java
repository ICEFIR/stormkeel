package dev.projectneutron.neutron.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.line.ConduitBlock;
import dev.projectneutron.neutron.block.line.Joints.Arm;
import dev.projectneutron.neutron.block.line.Joints;
import dev.projectneutron.neutron.block.line.LightBandBlock;
import dev.projectneutron.neutron.block.line.LineBlock;
import dev.projectneutron.neutron.block.line.SurfaceLine;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** Lines that join by themselves: where they join, that they hold on, and that a ship carries them along whole. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LineGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private LineGameTests() {}

    private static JsonArray cases() {
        try (InputStreamReader in = new InputStreamReader(LineGameTests.class.getResourceAsStream("/data/neutron/line_joints.json"), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("cases");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<BlockPos, BlockState> scene(JsonObject blocks) {
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        blocks.entrySet().forEach(e -> {
            try {
                out.put(at(e.getKey()), BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), e.getValue().getAsString(), false).blockState());
            } catch (CommandSyntaxException x) {
                throw new IllegalArgumentException(e.getValue().getAsString(), x);
            }
        });
        return out;
    }

    private static BlockPos at(String text) {
        String[] c = text.split(",");
        return new BlockPos(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]));
    }

    /** Face, then edge, then climb, wrap and the gap to a crystal, all in order, so two of them can be compared as text. */
    private static String joints(BlockGetter level, BlockPos pos, UnaryOperator<Direction> turn) {
        Map<String, Map<String, String>> out = new TreeMap<>();
        Joints.of(level, pos, level.getBlockState(pos)).forEach(piece -> out.put(turn.apply(piece.strand().face()).getName(),
            piece.arms().entrySet().stream().collect(Collectors.toMap(e -> turn.apply(e.getKey()).getName(), e -> text(e.getValue()), (a, b) -> a, TreeMap::new))));
        return out.toString();
    }

    private static String text(Arm arm) {
        return arm.climb() + (arm.wrap() ? " wrap" : "") + (arm.gap() != null ? " crystal " + arm.gap() : "");
    }

    private static String wanted(JsonObject faces) {
        Map<String, Map<String, String>> out = new TreeMap<>();
        faces.entrySet().forEach(face -> {
            Map<String, String> arms = new TreeMap<>();
            for (Map.Entry<String, JsonElement> arm : face.getValue().getAsJsonObject().entrySet()) {
                JsonArray a = arm.getValue().getAsJsonArray();
                arms.put(arm.getKey(), text(new Arm(a.get(0).getAsInt(), a.get(1).getAsBoolean(), a.size() > 2 ? a.get(2).getAsInt() : null)));
            }
            out.put(face.getKey(), arms);
        });
        return out.toString();
    }

    private static void clear(GameTestHelper helper) {
        BlockPos.betweenClosed(0, 0, 0, 5, 5, 5).forEach(p -> helper.getLevel().setBlock(helper.absolutePos(p), Blocks.AIR.defaultBlockState(), QUIET));
    }

    @GameTest(template = "empty", batch = "lines")
    public static void linesJoinAsTheSharedCasesSay(GameTestHelper helper) {
        for (JsonElement each : cases()) {
            JsonObject test = each.getAsJsonObject();
            clear(helper);
            scene(test.getAsJsonObject("blocks")).forEach((p, state) -> helper.getLevel().setBlock(helper.absolutePos(p), state, QUIET));
            test.getAsJsonObject("expect").entrySet().forEach(e -> {
                String got = joints(helper.getLevel(), helper.absolutePos(at(e.getKey())), d -> d), wanted = wanted(e.getValue().getAsJsonObject());
                helper.assertTrue(got.equals(wanted), test.get("name").getAsString() + ", at " + e.getKey() + ": wanted " + wanted + ", got " + got);
            });
        }
        clear(helper);
        helper.succeed();
    }

    /** Yellow dye makes a band gold and blue dye makes it blue again, for one dye each time; its glow, how it lies and its water stay. */
    @GameTest(template = "empty", batch = "lines")
    public static void bandsTakeTheirColorFromDye(GameTestHelper helper) {
        BlockPos space = new BlockPos(2, 2, 2), pos = helper.absolutePos(space);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false);
        BlockState wall = BuildingBlocks.BLUE_LIGHT_BAND.get().defaultBlockState().setValue(SurfaceLine.FACES.get(Direction.DOWN), false).setValue(SurfaceLine.FACES.get(Direction.NORTH), true);
        BlockState half = BuildingBlocks.BLUE_LIGHT_BAND_HALF.get().defaultBlockState().setValue(SurfaceLine.Half.FACE, Direction.NORTH).setValue(SurfaceLine.Half.SIDE, Direction.UP);
        clear(helper);
        helper.setBlock(space.north(), Blocks.STONE);
        for (BlockState placed : List.of(wall, BuildingBlocks.WIDE_BLUE_LIGHT_BAND.get().withPropertiesOf(wall), BuildingBlocks.BARE_BLUE_LIGHT_BAND.get().withPropertiesOf(wall), half)) {
            BlockState blue = placed.setValue(LightBandBlock.GLOW, 3).setValue(SurfaceLine.WATERLOGGED, true), gold = blue.setValue(LightBandBlock.COLOR, LightBandBlock.Tint.GOLD);
            helper.getLevel().setBlock(pos, blue, QUIET);
            ItemStack yellow = new ItemStack(Items.YELLOW_DYE, 3), back = new ItemStack(Items.BLUE_DYE, 3), red = new ItemStack(Items.RED_DYE, 3);
            for (var step : List.of(Map.entry(red, blue), Map.entry(back, blue), Map.entry(yellow, gold), Map.entry(yellow, gold), Map.entry(back, blue))) {
                player.setItemInHand(InteractionHand.MAIN_HAND, step.getKey());
                helper.getBlockState(space).useItemOn(step.getKey(), helper.getLevel(), player, InteractionHand.MAIN_HAND, hit);
                helper.assertTrue(helper.getBlockState(space) == step.getValue(), step.getKey() + " on " + placed + " gave " + helper.getBlockState(space));
            }
            helper.assertTrue(yellow.getCount() == 2 && back.getCount() == 2 && red.getCount() == 3, "one dye for each change, none for nothing: " + yellow + ", " + back + ", " + red);
        }
        clear(helper);
        helper.succeed();
    }

    /** A sneaking player with an empty hand steps a blue band through all its levels and round again; how it lies and its water stay. */
    @GameTest(template = "empty", batch = "lines")
    public static void blueBandsAreSetByHand(GameTestHelper helper) {
        BlockPos space = new BlockPos(2, 2, 2), pos = helper.absolutePos(space);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false);
        BlockState wall = BuildingBlocks.BLUE_LIGHT_BAND.get().defaultBlockState().setValue(SurfaceLine.FACES.get(Direction.DOWN), false).setValue(SurfaceLine.FACES.get(Direction.NORTH), true);
        BlockState half = BuildingBlocks.BLUE_LIGHT_BAND_HALF.get().defaultBlockState().setValue(SurfaceLine.Half.FACE, Direction.NORTH).setValue(SurfaceLine.Half.SIDE, Direction.UP);
        clear(helper);
        helper.setBlock(space.north(), Blocks.STONE);
        for (BlockState placed : List.of(wall, BuildingBlocks.WIDE_BLUE_LIGHT_BAND.get().withPropertiesOf(wall), BuildingBlocks.BARE_BLUE_LIGHT_BAND.get().withPropertiesOf(wall), half)) {
            for (boolean wet : new boolean[] {false, true}) {
                BlockState start = placed.setValue(SurfaceLine.WATERLOGGED, wet);
                helper.getLevel().setBlock(pos, start, QUIET);
                for (int step = 0; step <= 6; step++) {
                    int level = (5 + step) % 6;
                    BlockState now = helper.getBlockState(space);
                    helper.assertTrue(now == start.setValue(LightBandBlock.GLOW, level) && now.getLightEmission() == 2 * level, "after " + step + " clicks wanted level " + level + " of " + start + ", got " + now + " with light " + now.getLightEmission());
                    player.setShiftKeyDown(false);
                    now.useWithoutItem(helper.getLevel(), player, hit);
                    helper.assertTrue(helper.getBlockState(space) == now, "a plain click must change nothing");
                    player.setShiftKeyDown(true);
                    now.useWithoutItem(helper.getLevel(), player, hit);
                }
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** Every case on a ship: no line falls off or changes when the ship is assembled, and all joints stay as they were. */
    @GameTest(template = "empty", batch = "lines_aboard", timeoutTicks = 200)
    public static void assemblingAShipKeepsEveryLine(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        for (JsonElement each : cases()) {
            JsonObject test = each.getAsJsonObject();
            String name = test.get("name").getAsString();
            Map<BlockPos, BlockState> scene = scene(test.getAsJsonObject("blocks"));
            scene.forEach((p, state) -> level.setBlock(dock.offset(p), state, QUIET));
            List<BlockPos> blocks = new ArrayList<>(scene.keySet().stream().map(dock::offset).toList());
            BoundingBox3i bounds = new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX() + 5, dock.getY() + 5, dock.getZ() + 5);
            ServerSubLevel ship = SubLevelAssemblyHelper.assembleBlocks(level, blocks.getFirst(), blocks, bounds);
            BlockPos shift = ship.getPlot().getCenterBlock().subtract(blocks.getFirst());
            scene.forEach((p, state) -> helper.assertTrue(level.getBlockState(dock.offset(p).offset(shift)).equals(state), name + ": " + state + " at " + p + " became " + level.getBlockState(dock.offset(p).offset(shift))));
            test.getAsJsonObject("expect").entrySet().forEach(e -> {
                String got = joints(level, dock.offset(at(e.getKey())).offset(shift), d -> d), wanted = wanted(e.getValue().getAsJsonObject());
                helper.assertTrue(got.equals(wanted), name + " aboard, at " + e.getKey() + ": wanted " + wanted + ", got " + got);
            });
            int dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(dock).inflate(12)).size();
            helper.assertTrue(dropped == 0, name + ": " + dropped + " items fell off");
            SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
        }
        helper.succeed();
    }

    /** Turning or mirroring blocks and their places turns every joint with them. */
    @GameTest(template = "empty", batch = "lines")
    public static void jointsTurnWithTheirShip(GameTestHelper helper) {
        for (JsonElement each : cases()) {
            JsonObject test = each.getAsJsonObject();
            Map<BlockPos, BlockState> scene = scene(test.getAsJsonObject("blocks"));
            for (int k = 0; k < 5; k++) {
                Rotation rotation = k < 3 ? Rotation.values()[k + 1] : Rotation.NONE;
                Mirror mirror = k < 3 ? Mirror.NONE : Mirror.values()[k - 2];
                clear(helper);
                Map<BlockPos, BlockPos> places = new LinkedHashMap<>();
                scene.forEach((p, state) -> {
                    BlockPos moved = turned(p, rotation, mirror);
                    places.put(p, moved);
                    BlockPos to = helper.absolutePos(moved);
                    helper.getLevel().setBlock(to, state.mirror(mirror).rotate(helper.getLevel(), to, rotation), QUIET);
                });
                test.getAsJsonObject("expect").entrySet().forEach(e -> {
                    BlockPos p = at(e.getKey());
                    String got = joints(helper.getLevel(), helper.absolutePos(places.get(p)), d -> back(d, rotation, mirror)), wanted = wanted(e.getValue().getAsJsonObject());
                    helper.assertTrue(strip(got).equals(strip(wanted)), test.get("name").getAsString() + " turned by " + rotation + " and " + mirror + ", at " + e.getKey() + ": wanted " + wanted + ", got " + got);
                });
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** Which of two lines fills the notch of an outer corner may change when they turn; that they meet may not. */
    private static String strip(String joints) {
        return joints.replace(" wrap", "");
    }

    private static BlockPos turned(BlockPos p, Rotation rotation, Mirror mirror) {
        int x = p.getX() - 2, z = p.getZ() - 2;
        if (mirror == Mirror.FRONT_BACK) {
            x = -x;
        } else if (mirror == Mirror.LEFT_RIGHT) {
            z = -z;
        }
        return new BlockPos(x, p.getY(), z).rotate(rotation).offset(2, 0, 2);
    }

    private static Direction back(Direction d, Rotation rotation, Mirror mirror) {
        Rotation undo = rotation == Rotation.CLOCKWISE_90 ? Rotation.COUNTERCLOCKWISE_90 : rotation == Rotation.COUNTERCLOCKWISE_90 ? Rotation.CLOCKWISE_90 : rotation;
        return mirror.mirror(undo.rotate(d));
    }

    /** A line falls when its support goes, and only that one; a slab in place of the block holds it too. */
    @GameTest(template = "empty", batch = "lines")
    public static void aLineFallsWithItsSupport(GameTestHelper helper) {
        BlockPos pos = new BlockPos(2, 2, 2);
        ConduitBlock conduit = BuildingBlocks.CRYSTAL_CONDUIT.get();
        BlockState both = conduit.defaultBlockState().setValue(ConduitBlock.FACES.get(Direction.NORTH), true);
        helper.setBlock(pos.below(), Blocks.STONE);
        helper.setBlock(pos.north(), Blocks.STONE);
        helper.setBlock(pos, both);
        helper.setBlock(pos.below(), Blocks.STONE_SLAB);
        helper.assertTrue(helper.getBlockState(pos).equals(both), "a slab must hold a line, got " + helper.getBlockState(pos));
        helper.setBlock(pos.north(), Blocks.AIR);
        helper.assertTrue(helper.getBlockState(pos).equals(conduit.defaultBlockState()), "only the line on the wall must fall, got " + helper.getBlockState(pos));
        helper.setBlock(pos.below(), Blocks.AIR);
        helper.assertTrue(helper.getBlockState(pos).isAir(), "without any support nothing stays, got " + helper.getBlockState(pos));
        int count = drops(helper, conduit);
        helper.assertTrue(count == 2, "two lines must drop two items, got " + count);
        helper.succeed();
    }

    /** The last line of a space drops one item and leaves its water, whether whole or half, wet or dry. */
    @GameTest(template = "empty", batch = "lines")
    public static void theLastLineDropsAndLeavesItsWater(GameTestHelper helper) {
        BlockPos pos = new BlockPos(2, 2, 2);
        for (Block line : List.of(BuildingBlocks.CRYSTAL_CONDUIT.get(), BuildingBlocks.CRYSTAL_CONDUIT_HALF.get(), BuildingBlocks.GOLD_LINE.get(), BuildingBlocks.GOLD_BORDER.get(), BuildingBlocks.LIGHT_BAND.get(), BuildingBlocks.LIGHT_BAND_HALF.get(), BuildingBlocks.BLUE_LIGHT_BAND.get(), BuildingBlocks.BLUE_LIGHT_BAND_HALF.get(), BuildingBlocks.BARE_BLUE_LIGHT_BAND.get(), BuildingBlocks.WIDE_BLUE_LIGHT_BAND.get())) {
            for (boolean wet : new boolean[] {false, true}) {
                helper.setBlock(pos.below(), Blocks.STONE);
                helper.setBlock(pos, line.defaultBlockState().setValue(ConduitBlock.WATERLOGGED, wet));
                helper.setBlock(pos.below(), Blocks.AIR);
                BlockState left = helper.getBlockState(pos);
                helper.assertTrue(left.is(wet ? Blocks.WATER : Blocks.AIR), (wet ? "wet " : "dry ") + line + " must leave its space, got " + left);
                int count = drops(helper, line);
                helper.assertTrue(count == 1, (wet ? "wet " : "dry ") + line + " must drop one item, got " + count);
                helper.setBlock(pos, Blocks.AIR);
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** Counts the items of a block lying around, and takes them away. */
    private static int drops(GameTestHelper helper, Block block) {
        List<ItemEntity> items = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(new BlockPos(2, 2, 2))).inflate(4), i -> i.getItem().is(block.asItem()));
        int count = items.stream().mapToInt(i -> i.getItem().getCount()).sum();
        items.forEach(ItemEntity::discard);
        return count;
    }

    /**
     * A client draws a chunk section again only when it is told to. So for every block of every case, taken away and put back,
     * and for a slab in its place, each line that joins differently must be within the reach the client redraws.
     */
    @GameTest(template = "empty", batch = "lines_redraw", timeoutTicks = 200)
    public static void aChangeRedrawsEveryLineItJoinsAnew(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        int farthest = 0;
        for (boolean painted : new boolean[] {false, true}) for (JsonElement each : cases()) {   // as they are, and all in gold
            JsonObject test = each.getAsJsonObject();
            Map<BlockPos, BlockState> scene = scene(test.getAsJsonObject("blocks"));
            if (painted) {
                scene.replaceAll((p, state) -> inFamily(state, BuildingBlocks.GOLD_LINE.get(), BuildingBlocks.GOLD_BORDER.get()));
            }
            clear(helper);
            scene.forEach((p, state) -> level.setBlock(helper.absolutePos(p), state, QUIET));
            for (Map.Entry<BlockPos, BlockState> block : scene.entrySet()) {
                BlockPos pos = helper.absolutePos(block.getKey());
                for (BlockState other : List.of(Blocks.AIR.defaultBlockState(), Blocks.STONE_SLAB.defaultBlockState(), Blocks.PISTON_HEAD.defaultBlockState(), inFamily(block.getValue(), BuildingBlocks.VERMILION_LINE.get(), BuildingBlocks.VERMILION_BORDER.get()))) {
                    for (BlockState[] step : new BlockState[][] {{block.getValue(), other}, {other, block.getValue()}}) {
                        Map<BlockPos, String> before = drawn(helper, scene);
                        level.setBlock(pos, step[1], QUIET);
                        boolean told = Joints.moved(level, pos, step[0], step[1]);
                        for (Map.Entry<BlockPos, String> line : drawn(helper, scene).entrySet()) {
                            if (line.getKey().equals(block.getKey()) || line.getValue().equals(before.get(line.getKey()))) {
                                continue;
                            }
                            BlockPos d = line.getKey().subtract(block.getKey());
                            int far = Math.max(Math.abs(d.getX()), Math.max(Math.abs(d.getY()), Math.abs(d.getZ())));
                            farthest = Math.max(farthest, far);
                            helper.assertTrue(far <= 1 || told && far <= Joints.REACH, test.get("name").getAsString() + ": " + step[0] + " to " + step[1] + " at " + block.getKey() + " changes the line at " + line.getKey() + ", which is not redrawn");
                        }
                    }
                }
            }
        }
        helper.assertTrue(farthest > 1, "the cases must hold a joint that reaches over more than one block");
        BlockState lit = BuildingBlocks.CRYSTAL_CONDUIT.get().defaultBlockState();
        helper.assertTrue(!Joints.moved(level, helper.absolutePos(BlockPos.ZERO), lit, lit.setValue(ConduitBlock.GLOW, 0)), "light alone moves no line");
        clear(helper);
        helper.setBlock(new BlockPos(1, 1, 1), BuildingBlocks.CRYSTAL_CONDUIT.get());
        helper.assertTrue(!Joints.moved(level, helper.absolutePos(new BlockPos(3, 1, 1)), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState()), "a block that is neither a line nor its support redraws nothing");
        helper.assertTrue(!Joints.moved(level, helper.absolutePos(new BlockPos(1, 2, 1)), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState()), "nor does one beside a line that does not lie on it");
        clear(helper);
        helper.succeed();
    }

    /** The end that runs up to a crystal can be clicked like the rest of the line, and still nothing bumps into it. */
    @GameTest(template = "empty", batch = "lines")
    public static void theEndAtACrystalCanBeSelected(GameTestHelper helper) {
        BlockPos pos = new BlockPos(2, 2, 2), at = helper.absolutePos(pos);
        ServerLevel level = helper.getLevel();
        for (Block line : List.of(BuildingBlocks.CRYSTAL_CONDUIT.get(), BuildingBlocks.CRYSTAL_CONDUIT_HALF.get())) {
            for (boolean crystal : new boolean[] {true, false}) {
                clear(helper);
                level.setBlock(at.below(), Blocks.STONE.defaultBlockState(), QUIET);
                level.setBlock(at.east(), (crystal ? BuildingBlocks.CRYSTAL_PANEL.get() : Blocks.STONE).defaultBlockState(), QUIET);
                level.setBlock(at, line.defaultBlockState(), QUIET);   // the half one lies against the north side
                double z = line == BuildingBlocks.CRYSTAL_CONDUIT.get() ? 0.5 : 0.2;
                Vec3 above = Vec3.atLowerCornerOf(at).add(15 / 16.0, 0.9, z);
                BlockHitResult hit = level.clip(new ClipContext(above, above.add(0, -1.5, 0), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
                boolean whole = line == BuildingBlocks.CRYSTAL_CONDUIT.get();
                helper.assertTrue(hit.getBlockPos().equals(crystal || !whole ? at : at.below()), line + (crystal ? " at a crystal" : " at a stone") + ": hit " + level.getBlockState(hit.getBlockPos()));
                helper.assertTrue(level.getBlockState(at).getCollisionShape(level, at).isEmpty(), line + " must not be bumped into");
            }
        }
        level.setBlock(at.east(), BuildingBlocks.CUT_CRYSTAL.get().defaultBlockState(), QUIET);
        double end = level.getBlockState(at).getShape(level, at).max(Direction.Axis.X);
        helper.assertTrue(Math.abs(end - 18 / 16.0) < 1e-6, "the outline must reach the foot of a cut crystal, ends at " + end);
        clear(helper);
        helper.succeed();
    }

    /** The same line in another family's block; any other block stays as it is. */
    private static BlockState inFamily(BlockState state, Block whole, Block half) {
        return state.getBlock() instanceof LineBlock ? (state.hasProperty(ConduitBlock.Half.FACE) ? half : whole).withPropertiesOf(state) : state;
    }

    /** All a client sees of the lines of a scene: their surfaces and joints. */
    private static Map<BlockPos, String> drawn(GameTestHelper helper, Map<BlockPos, BlockState> scene) {
        Map<BlockPos, String> out = new LinkedHashMap<>();
        scene.keySet().forEach(p -> out.put(p, Joints.of(helper.getLevel(), helper.absolutePos(p), helper.getBlockState(p)).toString()));
        return out;
    }

    /** A piston never moves a line: one in its way drops. */
    @GameTest(template = "empty", batch = "line_pushed", timeoutTicks = 60)
    public static void aPistonMakesTheLineInItsWayDrop(GameTestHelper helper) {
        BlockPos line = new BlockPos(2, 1, 2);
        helper.setBlock(line.below(), Blocks.STONE);
        push(helper, line, line);
    }

    /** And so does a line on a block that a piston pushes away under it. */
    @GameTest(template = "empty", batch = "line_support_pushed", timeoutTicks = 60)
    public static void aPistonMakesTheLineOnItsBlockDrop(GameTestHelper helper) {
        BlockPos line = new BlockPos(2, 2, 2);
        helper.setBlock(line.below(), Blocks.STONE);
        push(helper, line, line.below());
    }

    /** Pushes the block at `pushed` to the east. The test runs alone in its batch, so every line item in and around its area is from this one line. */
    private static void push(GameTestHelper helper, BlockPos line, BlockPos pushed) {
        Block conduit = BuildingBlocks.CRYSTAL_CONDUIT.get();
        AABB area = new AABB(helper.absolutePos(new BlockPos(2, 2, 2))).inflate(12);
        helper.getLevel().getEntitiesOfClass(ItemEntity.class, area).forEach(ItemEntity::discard);
        helper.setBlock(line, conduit);
        helper.setBlock(pushed.west(), Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST));
        helper.setBlock(pushed.west().north(), Blocks.REDSTONE_BLOCK);
        helper.runAtTickTime(20, () -> {
            helper.assertBlockPresent(Blocks.PISTON_HEAD, pushed);
            if (!pushed.equals(line)) {
                helper.assertBlockPresent(Blocks.STONE, pushed.east());
                helper.assertBlockPresent(Blocks.AIR, line);
            }
            int count = helper.getLevel().getEntitiesOfClass(ItemEntity.class, area, i -> i.getItem().is(conduit.asItem())).stream().mapToInt(i -> i.getItem().getCount()).sum();
            helper.assertTrue(count == 1, "the line must drop exactly one item, got " + count);
            helper.getLevel().getEntitiesOfClass(ItemEntity.class, area).forEach(ItemEntity::discard);
            clear(helper);
            helper.succeed();
        });
    }

    /**
     * A sticky mechanical piston lifts a small step by one block. The lines on it are not glued: they ride along because they lie
     * on what moves, keep their joints on the way, and are whole when they are set down. One also lies on a wall that stays
     * behind; that part of it drops once it is set down.
     */
    @GameTest(template = "empty", batch = "lines_lifted", timeoutTicks = 200)
    public static void aMovingContraptionKeepsEveryLine(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        clear(helper);
        JsonObject parts = JsonParser.parseString("""
            {"2,0,2": "create:piston_extension_pole[facing=up]", "2,1,2": "create:sticky_mechanical_piston[facing=up,axis_along_first=true,state=retracted]",
             "2,2,2": "minecraft:stone", "3,2,2": "minecraft:stone", "4,2,2": "minecraft:stone", "4,3,2": "minecraft:stone",
             "2,3,2": "neutron:crystal_conduit[down=true,north=true]", "3,3,2": "neutron:crystal_conduit[down=true,waterlogged=false]", "4,4,2": "neutron:crystal_conduit[down=true]",
             "3,2,3": "neutron:crystal_conduit_half[face=north,side=up]", "4,2,3": "neutron:crystal_conduit_half[face=north,side=up]",
             "2,3,1": "minecraft:stone"}
            """).getAsJsonObject();
        Map<BlockPos, BlockState> scene = scene(parts);
        scene.forEach((p, state) -> level.setBlock(helper.absolutePos(p), state, QUIET));
        for (BlockPos[] pair : new BlockPos[][] {{new BlockPos(2, 2, 2), new BlockPos(4, 2, 2)}, {new BlockPos(4, 2, 2), new BlockPos(4, 3, 2)}}) {
            level.addFreshEntity(new SuperGlueEntity(level, SuperGlueEntity.span(helper.absolutePos(pair[0]), helper.absolutePos(pair[1]))));
        }
        List<BlockPos> lines = scene.entrySet().stream().filter(e -> e.getValue().getBlock() instanceof LineBlock).map(Map.Entry::getKey).toList();
        Map<BlockPos, String> wanted = new LinkedHashMap<>();
        lines.forEach(p -> wanted.put(p, joints(level, helper.absolutePos(p), d -> d)));
        helper.assertTrue(wanted.get(new BlockPos(3, 3, 2)).contains("east=16"), "the step must be climbed, got " + wanted);
        helper.setBlock(new BlockPos(3, 1, 2), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:creative_motor")).defaultBlockState().setValue(BlockStateProperties.FACING, Direction.WEST));   // from the east it pushes, from the west it would pull
        AABB around = new AABB(helper.absolutePos(new BlockPos(3, 3, 2))).inflate(5);
        boolean[] seen = {false};
        helper.onEachTick(() -> {
            for (AbstractContraptionEntity moving : level.getEntitiesOfClass(AbstractContraptionEntity.class, around)) {
                Contraption load = moving.getContraption();
                if (load == null || moving.getY() == Math.rint(moving.getY())) {
                    continue;
                }
                lines.forEach(p -> {
                    String got = joints(aboard(load), helper.absolutePos(p).subtract(load.anchor), d -> d);
                    helper.assertTrue(got.equals(wanted.get(p)), "on the way, the line at " + p + " joins " + got + ", wanted " + wanted.get(p));
                });
                seen[0] = true;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(seen[0], "nothing moved yet");
            helper.assertBlockPresent(Blocks.STONE, new BlockPos(4, 4, 2));
            lines.forEach(p -> {
                boolean split = p.equals(new BlockPos(2, 3, 2));
                BlockState left = split ? scene.get(p).setValue(ConduitBlock.FACES.get(Direction.NORTH), false) : scene.get(p);
                helper.assertTrue(helper.getBlockState(p.above()).equals(left), "set down, " + scene.get(p) + " became " + helper.getBlockState(p.above()) + ", wanted " + left);
                String got = joints(level, helper.absolutePos(p.above()), d -> d), then = split ? "{down={east=0}}" : wanted.get(p);
                helper.assertTrue(got.equals(then), "set down, the line at " + p.above() + " joins " + got + ", wanted " + then);
            });
            List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class, around);
            helper.assertTrue(dropped.size() == 1 && dropped.getFirst().getItem().is(BuildingBlocks.CRYSTAL_CONDUIT.get().asItem()) && dropped.getFirst().getItem().getCount() == 1, "only the line on the wall must fall, got " + dropped);
        });
    }

    /** The blocks a contraption carries, by their place in it. */
    private static BlockGetter aboard(Contraption load) {
        return new BlockGetter() {
            @Override
            public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
                return null;
            }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                StructureTemplate.StructureBlockInfo block = load.getBlocks().get(pos);
                return block == null ? Blocks.AIR.defaultBlockState() : block.state();
            }

            @Override
            public FluidState getFluidState(BlockPos pos) {
                return getBlockState(pos).getFluidState();
            }

            @Override
            public int getHeight() {
                return load.getBlocks().size();
            }

            @Override
            public int getMinBuildHeight() {
                return 0;
            }
        };
    }

    /** A bearing may turn a ship's part about any axis: each line then lies on the face its support has moved to, and nothing else about it changes. */
    @GameTest(template = "empty", batch = "lines")
    public static void linesTurnWithTheirBlocksAboutEveryAxis(GameTestHelper helper) {
        List<BlockState> states = new ArrayList<>();
        for (Block line : List.of(BuildingBlocks.CRYSTAL_CONDUIT.get(), BuildingBlocks.CRYSTAL_CONDUIT_HALF.get(), BuildingBlocks.GOLD_LINE.get(), BuildingBlocks.GOLD_BORDER.get(), BuildingBlocks.LIGHT_BAND.get(), BuildingBlocks.LIGHT_BAND_HALF.get(), BuildingBlocks.BLUE_LIGHT_BAND.get(), BuildingBlocks.BLUE_LIGHT_BAND_HALF.get(), BuildingBlocks.BARE_BLUE_LIGHT_BAND.get(), BuildingBlocks.WIDE_BLUE_LIGHT_BAND.get())) {
            line.getStateDefinition().getPossibleStates().forEach(states::add);
        }
        for (Direction.Axis axis : Direction.Axis.values()) {
            for (Rotation rotation : Rotation.values()) {
                for (Mirror mirror : Mirror.values()) {
                    StructureTransform transform = new StructureTransform(BlockPos.ZERO, axis, rotation, mirror);
                    UnaryOperator<Direction> turn = way -> Direction.getNearest(Vec3.atLowerCornerOf(transform.applyWithoutOffset(new BlockPos(way.getNormal()))));
                    for (BlockState state : states) {
                        BlockState wanted = state;
                        for (Direction way : Direction.values()) {
                            wanted = state.hasProperty(ConduitBlock.Half.FACE) ? wanted : wanted.setValue(ConduitBlock.FACES.get(turn.apply(way)), state.getValue(ConduitBlock.FACES.get(way)));
                        }
                        if (state.hasProperty(ConduitBlock.Half.FACE)) {
                            BlockState proper = SurfaceLine.Half.proper(state);   // one with its side against its own face turns as what it is taken for
                            Direction face = proper.getValue(ConduitBlock.Half.FACE), side = turn.apply(proper.getValue(ConduitBlock.Half.SIDE)), one = turn.apply(face);
                            Direction other = turn.apply(face.getClockWise(proper.getValue(ConduitBlock.Half.SIDE).getAxis()));
                            boolean swapped = state.getValue(ConduitBlock.Half.CORNER) && one.getClockWise(side.getAxis()) != other;   // the same two walls, counted from the other one
                            wanted = state.setValue(ConduitBlock.Half.FACE, swapped ? other : one).setValue(ConduitBlock.Half.SIDE, side);
                        }
                        BlockState got = transform.apply(state);
                        helper.assertTrue(got.equals(wanted), state + " turned by " + rotation + " about " + axis + ", " + mirror + ": wanted " + wanted + ", got " + got);
                    }
                }
            }
        }
        helper.succeed();
    }

    /** A click puts a line on the surface it hits; a second one in the same space takes the wall. A half lies along the nearest edge. */
    @GameTest(template = "empty", batch = "lines")
    public static void linesLieWhereTheyAreClicked(GameTestHelper helper) {
        BlockPos floor = new BlockPos(2, 1, 2);
        BlockPos space = floor.above();
        helper.setBlock(floor, Blocks.STONE);
        helper.setBlock(space.north(), Blocks.STONE);
        ConduitBlock whole = BuildingBlocks.CRYSTAL_CONDUIT.get();
        click(helper, whole, floor, Direction.UP, new Vec3(0.5, 1, 0.5));
        helper.assertTrue(helper.getBlockState(space).equals(whole.defaultBlockState()), "on the floor, got " + helper.getBlockState(space));
        click(helper, whole, space.north(), Direction.SOUTH, new Vec3(0.5, 0.5, 1));
        helper.assertTrue(helper.getBlockState(space).equals(whole.defaultBlockState().setValue(ConduitBlock.FACES.get(Direction.NORTH), true)), "and on the wall too, got " + helper.getBlockState(space));
        Block half = BuildingBlocks.CRYSTAL_CONDUIT_HALF.get();
        for (Direction side : Direction.Plane.HORIZONTAL) {
            helper.setBlock(space, Blocks.AIR);
            click(helper, half, floor, Direction.UP, new Vec3(0.5 + 0.4 * side.getStepX(), 1, 0.5 + 0.4 * side.getStepZ()));
            helper.assertTrue(helper.getBlockState(space).equals(half.defaultBlockState().setValue(ConduitBlock.Half.SIDE, side)), "along the " + side + " edge, got " + helper.getBlockState(space));
        }
        helper.setBlock(space, Blocks.AIR);
        click(helper, half, space.north(), Direction.SOUTH, new Vec3(0.5, 0.9, 1));
        BlockState high = half.defaultBlockState().setValue(ConduitBlock.Half.FACE, Direction.NORTH).setValue(ConduitBlock.Half.SIDE, Direction.UP);
        helper.assertTrue(helper.getBlockState(space).equals(high), "high on a wall, got " + helper.getBlockState(space));
        for (float pitch : new float[] {-40, 40}) {   // right in the middle the look decides, not chance: up or down on a wall
            helper.setBlock(space, Blocks.AIR);
            click(helper, half, space.north(), Direction.SOUTH, new Vec3(0.5, 0.5, 1), Direction.NORTH.toYRot(), pitch);
            Direction toward = pitch < 0 ? Direction.UP : Direction.DOWN;
            helper.assertTrue(helper.getBlockState(space).equals(high.setValue(ConduitBlock.Half.SIDE, toward)), "in the middle of a wall, looking " + toward + ", got " + helper.getBlockState(space));
        }
        for (Direction look : Direction.Plane.HORIZONTAL) {   // and ahead on a floor
            helper.setBlock(space, Blocks.AIR);
            click(helper, half, floor, Direction.UP, new Vec3(0.5, 1, 0.5), look.toYRot(), 60);
            helper.assertTrue(helper.getBlockState(space).equals(half.defaultBlockState().setValue(ConduitBlock.Half.SIDE, look)), "in the middle of the floor, looking " + look + ", got " + helper.getBlockState(space));
        }
        for (Direction wall : List.of(Direction.EAST, Direction.WEST)) {   // an old one with its side against its own wall goes round the corner along the floor, where it was drawn, not up to the ceiling
            helper.setBlock(space, half.defaultBlockState().setValue(ConduitBlock.Half.FACE, Direction.NORTH).setValue(ConduitBlock.Half.SIDE, Direction.NORTH));
            helper.setBlock(space.relative(wall), Blocks.STONE);
            helper.setBlock(space.above(), Blocks.STONE);
            click(helper, half, space.relative(wall), wall.getOpposite(), new Vec3(wall == Direction.EAST ? 0 : 1, 0.5, 0.5));
            BlockState got = helper.getBlockState(space);
            Set<Direction> faces = Set.copyOf(((SurfaceLine) half).strands(helper.getLevel(), helper.absolutePos(space), got).stream().map(LineBlock.Strand::face).toList());
            helper.assertTrue(faces.equals(Set.of(Direction.NORTH, wall)) && got.getValue(ConduitBlock.Half.SIDE) == Direction.DOWN, "an old one round the corner to the " + wall + ", got " + got + " on " + faces);
            helper.setBlock(space.relative(wall), Blocks.AIR);
            helper.setBlock(space.above(), Blocks.AIR);
            drops(helper, half);
        }
        for (Direction wall : List.of(Direction.EAST, Direction.WEST)) {   // a click on the next wall takes it round the inner corner; it gives both back
            helper.setBlock(space, high);
            helper.setBlock(space.relative(wall), Blocks.STONE);
            click(helper, half, space.relative(wall), wall.getOpposite(), new Vec3(wall == Direction.EAST ? 0 : 1, 0.2, 0.5));
            BlockState corner = high.setValue(ConduitBlock.Half.CORNER, true).setValue(ConduitBlock.Half.FACE, wall == Direction.EAST ? Direction.NORTH : Direction.WEST);
            helper.assertTrue(helper.getBlockState(space).equals(corner), "round the corner to the " + wall + ", got " + helper.getBlockState(space));
            helper.setBlock(space.relative(wall), Blocks.AIR);
            helper.assertTrue(helper.getBlockState(space).equals(high) && drops(helper, half) == 1, "without that wall one half stays and one drops: " + helper.getBlockState(space));
        }
        helper.succeed();
    }

    private static void click(GameTestHelper helper, Block block, BlockPos clicked, Direction face, Vec3 at) {
        click(helper, block, clicked, face, at, 0, 0);
    }

    private static void click(GameTestHelper helper, Block block, BlockPos clicked, Direction face, Vec3 at, float yaw, float pitch) {
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        player.setYRot(yaw);
        player.setYHeadRot(yaw);   // the game asks the head where somebody looks
        player.setXRot(pitch);
        ItemStack stack = new ItemStack(block);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos pos = helper.absolutePos(clicked);
        ((BlockItem) stack.getItem()).place(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, new BlockHitResult(Vec3.atLowerCornerOf(pos).add(at), face, pos, false)));
    }
}
