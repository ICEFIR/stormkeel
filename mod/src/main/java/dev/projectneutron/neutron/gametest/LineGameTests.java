package dev.projectneutron.neutron.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.line.ConduitBlock;
import dev.projectneutron.neutron.block.line.Joints;
import dev.projectneutron.neutron.block.line.Joints.Arm;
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
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Lines that join by themselves: where they join, that they hold on, and that a ship carries them along whole. */
@GameTestHolder(NeutronMod.MOD_ID)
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

    /** Face, then edge, then climb and wrap, all in order, so two of them can be compared as text. */
    private static String joints(BlockGetter level, BlockPos pos, UnaryOperator<Direction> turn) {
        Map<String, Map<String, String>> out = new TreeMap<>();
        Joints.of(level, pos, level.getBlockState(pos)).forEach(piece -> out.put(turn.apply(piece.strand().face()).getName(),
            piece.arms().entrySet().stream().collect(Collectors.toMap(e -> turn.apply(e.getKey()).getName(), e -> text(e.getValue()), (a, b) -> a, TreeMap::new))));
        return out.toString();
    }

    private static String text(Arm arm) {
        return arm.climb() + (arm.wrap() ? " wrap" : "");
    }

    private static String wanted(JsonObject faces) {
        Map<String, Map<String, String>> out = new TreeMap<>();
        faces.entrySet().forEach(face -> {
            Map<String, String> arms = new TreeMap<>();
            for (Map.Entry<String, JsonElement> arm : face.getValue().getAsJsonObject().entrySet()) {
                JsonArray a = arm.getValue().getAsJsonArray();
                arms.put(arm.getKey(), text(new Arm(a.get(0).getAsInt(), a.get(1).getAsBoolean())));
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
        int count = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(pos)).inflate(2)).stream().filter(i -> i.getItem().is(conduit.asItem())).mapToInt(i -> i.getItem().getCount()).sum();
        helper.assertTrue(count == 2, "two lines must drop two items, got " + count);
        helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(pos)).inflate(2)).forEach(ItemEntity::discard);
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
        helper.assertTrue(helper.getBlockState(space).equals(half.defaultBlockState().setValue(ConduitBlock.Half.FACE, Direction.NORTH).setValue(ConduitBlock.Half.SIDE, Direction.UP)), "high on a wall, got " + helper.getBlockState(space));
        helper.succeed();
    }

    private static void click(GameTestHelper helper, Block block, BlockPos clicked, Direction face, Vec3 at) {
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        ItemStack stack = new ItemStack(block);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos pos = helper.absolutePos(clicked);
        ((BlockItem) stack.getItem()).place(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, new BlockHitResult(Vec3.atLowerCornerOf(pos).add(at), face, pos, false)));
    }
}
