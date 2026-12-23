package dev.projectneutron.neutron.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.simibubi.create.content.contraptions.StructureTransform;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.GunShellBlock;
import dev.projectneutron.neutron.block.GunShellBlock.Part;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GunShellGameTests {
    private static final List<Part> WHOLE = List.of(Part.BASE, Part.BAND, Part.BODY, Part.BODY, Part.NOSE);

    private GunShellGameTests() {}

    /** Puts a quarter where a player clicks `face` of the block behind it, at `in` from the middle of the new block's space. */
    private static BlockState put(GameTestHelper helper, BlockPos at, Direction face, Vec3 in, boolean sneaking, float yaw) {
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        player.setYRot(yaw);
        player.setShiftKeyDown(sneaking);
        BlockPos pos = helper.absolutePos(at);
        BlockPlaceContext context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(BuildingBlocks.GUN_SHELL.get()), new BlockHitResult(Vec3.atCenterOf(pos).add(in), face, pos, false));
        BlockState state = BuildingBlocks.GUN_SHELL.get().getStateForPlacement(context);
        helper.setBlock(at, state);
        state.getBlock().setPlacedBy(helper.getLevel(), pos, state, player, context.getItemInHand());
        return state;
    }

    /** Four quarters around one axis, pointing one way, each in its own corner and of the same part. */
    private static void ring(GameTestHelper helper, List<BlockPos> places, Direction facing, Part part, String when) {
        for (BlockPos a : places) {
            BlockState state = helper.getBlockState(a);
            helper.assertTrue(state.is(BuildingBlocks.GUN_SHELL.get()) && state.getValue(GunShellBlock.FACING) == facing && state.getValue(GunShellBlock.PART) == part, when + ": " + state + " at " + a + ", wanted " + part + " to the " + facing);
            Set<Direction> wanted = new HashSet<>();
            for (BlockPos b : places) {
                if (a.distManhattan(b) == 1) {
                    BlockPos off = a.subtract(b);
                    wanted.add(Direction.fromDelta(off.getX(), off.getY(), off.getZ()));
                }
            }
            helper.assertTrue(GunShellBlock.outward(state).equals(wanted), when + ": " + state + " at " + a + " lies " + GunShellBlock.outward(state) + ", wanted " + wanted);
        }
    }

    private static void clear(GameTestHelper helper) {
        BlockPos.betweenClosed(0, 1, 0, 9, 9, 9).forEach(p -> helper.setBlock(p, Blocks.AIR));
    }

    /** Whatever way it points, whichever corner comes first and from whichever side the others are clicked, four quarters close and the next ones go on to the nose. */
    @GameTest(template = "empty", batch = "gun_shell")
    public static void quartersFitThemselvesTogether(GameTestHelper helper) {
        BlockPos middle = new BlockPos(4, 4, 4);
        for (Direction facing : Direction.values()) {
            Direction[] flat = List.of(Direction.UP, Direction.NORTH, Direction.EAST).stream().filter(d -> d.getAxis() != facing.getAxis()).toArray(Direction[]::new);
            for (int first = 0; first < 4; first++) {
                clear(helper);
                Direction a = first % 2 == 0 ? flat[0] : flat[0].getOpposite(), b = first < 2 ? flat[1] : flat[1].getOpposite();
                BlockPos start = middle.relative(facing, -3);
                Vec3 in = new Vec3(0.3 * (a.getStepX() + b.getStepX()), 0.3 * (a.getStepY() + b.getStepY()), 0.3 * (a.getStepZ() + b.getStepZ())).add(Vec3.atLowerCornerOf(facing.getNormal()).scale(-0.5));
                put(helper, start, facing, in, false, 0);
                List<BlockPos> places = List.of(start, start.relative(a), start.relative(a).relative(b), start.relative(b));   // the way that the click pointed out
                for (int i = 1; i < 4; i++) {   // on from the one before, clicked on its side, or on whatever lies under it
                    Direction from = i == 1 ? a : i == 2 ? b : a.getOpposite();
                    put(helper, places.get(i), i == first ? facing : from, Vec3.ZERO, false, 90);
                }
                ring(helper, places, facing, Part.BASE, facing + ", corner " + first);
                for (int n = 1; n < WHOLE.size(); n++) {
                    int up = n;
                    List<BlockPos> next = places.stream().map(p -> p.relative(facing, up)).toList();
                    next.forEach(p -> put(helper, p, facing, Vec3.ZERO, false, 0));
                    ring(helper, next, facing, WHOLE.get(n), facing + ", corner " + first + ", piece " + n);
                }
                for (int n = 3; n >= 0; n--) {   // and from the nose back to the foot
                    int up = n;
                    List<BlockPos> next = places.stream().map(p -> p.relative(facing, up)).toList();
                    next.forEach(p -> helper.setBlock(p, Blocks.AIR));
                    next.forEach(p -> put(helper, p, facing.getOpposite(), Vec3.ZERO, false, 0));
                    ring(helper, next, facing, WHOLE.get(n), facing + ", corner " + first + ", back at piece " + n);
                }
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** On a floor it stands, and lies down for a sneaking player. */
    @GameTest(template = "empty", batch = "gun_shell_lying")
    public static void sneakingLaysAShellDown(GameTestHelper helper) {
        clear(helper);
        BlockPos at = new BlockPos(3, 2, 3);
        helper.assertTrue(put(helper, at, Direction.UP, new Vec3(0.2, -0.5, 0.2), false, 0).getValue(GunShellBlock.FACING) == Direction.UP, "stands on a floor");
        BlockState lying = put(helper, new BlockPos(6, 2, 6), Direction.UP, new Vec3(0.2, -0.5, 0.2), true, 90);
        helper.assertTrue(lying.getValue(GunShellBlock.FACING) == Direction.WEST && GunShellBlock.outward(lying).contains(Direction.DOWN), "lies with its lower half on the floor, got " + lying + " " + GunShellBlock.outward(lying));
        for (float yaw : new float[] {0, 90, 180, 270}) {   // whatever way it is laid, four clicks on the floor and on what lies there make a ring above the floor
            clear(helper);
            BlockPos first = new BlockPos(5, 2, 5);
            Direction nose = Direction.fromYRot(yaw), beside = nose.getClockWise();
            put(helper, first, Direction.UP, Vec3.atLowerCornerOf(beside.getNormal()).scale(0.3).add(0, -0.5, 0), true, yaw);
            List<BlockPos> places = List.of(first, first.relative(beside), first.relative(beside).above(), first.above());
            places.subList(1, 4).forEach(p -> put(helper, p, Direction.UP, new Vec3(0, -0.5, 0), true, yaw));
            ring(helper, places, nose, Part.BASE, "laid to the " + nose);
        }
        clear(helper);
        helper.succeed();
    }

    /**
     * In every order, wherever in its space each one is clicked, four quarters on a floor make one ring; four more right beside it make a second
     * one and leave the first alone. Then both grow by a layer, first a quarter of each in turn.
     */
    @GameTest(template = "empty", batch = "gun_shell_orders")
    public static void quartersFindEachOtherInAnyOrder(GameTestHelper helper) {
        List<BlockPos> one = List.of(new BlockPos(3, 2, 3), new BlockPos(4, 2, 3), new BlockPos(4, 2, 4), new BlockPos(3, 2, 4));
        Random random = new Random(11);
        for (int order = 0; order < 256; order++) {
            List<Integer> picks = List.of(order % 4, order / 4 % 4, order / 16 % 4, order / 64);
            if (Set.copyOf(picks).size() < 4) {
                continue;
            }
            for (Direction beside : Direction.Plane.HORIZONTAL) {
                clear(helper);
                List<BlockPos> two = one.stream().map(p -> p.relative(beside, 2)).toList();
                for (List<BlockPos> places : List.of(one, two)) {
                    picks.forEach(i -> put(helper, places.get(i), Direction.UP, new Vec3(random.nextDouble() - 0.5, -0.5, random.nextDouble() - 0.5), false, 0));
                    ring(helper, one, Direction.UP, Part.BASE, "the first in the order " + picks + ", the other to the " + beside);
                }
                ring(helper, two, Direction.UP, Part.BASE, "the second in the order " + picks + " to the " + beside);
                for (int i : picks) {
                    put(helper, one.get(i).above(), Direction.UP, new Vec3(0, -0.5, 0), false, 0);
                    put(helper, two.get(i).above(), Direction.UP, new Vec3(0, -0.5, 0), false, 0);
                }
                for (List<BlockPos> places : List.of(one, two)) {
                    ring(helper, places, Direction.UP, Part.BASE, "under a second layer in the order " + picks);
                    ring(helper, places.stream().map(BlockPos::above).toList(), Direction.UP, Part.BAND, "the second layer in the order " + picks + " to the " + beside);
                }
            }
        }
        clear(helper);
        helper.succeed();
    }

    /**
     * The first quarter is changed by hand, the others come as they are, in every order, also first the one across the axis that touches it only
     * at an edge: the ring becomes that one part, and an empty hand on any quarter then changes all four, also where somebody mixed them.
     */
    @GameTest(template = "empty", batch = "gun_shell_parts")
    public static void aRingIsOfOnePart(GameTestHelper helper) {
        List<BlockPos> places = List.of(new BlockPos(3, 2, 3), new BlockPos(4, 2, 3), new BlockPos(4, 2, 4), new BlockPos(3, 2, 4));
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        player.setShiftKeyDown(true);
        for (int order = 0; order < 256; order++) {
            List<Integer> picks = List.of(order % 4, order / 4 % 4, order / 16 % 4, order / 64);
            if (Set.copyOf(picks).size() < 4) {
                continue;
            }
            for (Part part : Part.values()) {
                clear(helper);
                String when = "in the order " + picks + ", the first made a " + part;
                for (int i : picks) {   // clicked toward the middle of the ring to come
                    BlockPos at = places.get(i);
                    put(helper, at, Direction.UP, new Vec3(at.getX() == 3 ? 0.3 : -0.3, -0.5, at.getZ() == 3 ? 0.3 : -0.3), false, 0);
                    for (int n = 0; i == picks.getFirst() && n < part.ordinal(); n++) {
                        change(helper, player, at);
                    }
                }
                ring(helper, places, Direction.UP, part, when);
                BlockPos odd = places.get(picks.get(1)), hand = places.get(picks.get(3));
                helper.setBlock(odd, helper.getBlockState(odd).setValue(GunShellBlock.PART, Part.values()[(part.ordinal() + 2) % 4]));
                change(helper, player, hand);
                ring(helper, places, Direction.UP, Part.values()[(part.ordinal() + 1) % 4], when + ", one mixed in, then changed by hand");
            }
        }
        clear(helper);
        helper.succeed();
    }

    private static void change(GameTestHelper helper, Player player, BlockPos at) {
        BlockPos pos = helper.absolutePos(at);
        helper.getLevel().getBlockState(pos).useWithoutItem(helper.getLevel(), player, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
    }

    /** Turned about any axis, or mirrored, the four of a ring still are a ring around the turned axis. */
    @GameTest(template = "empty")
    public static void shellsTurnAboutEveryAxis(GameTestHelper helper) {
        for (Direction.Axis axis : Direction.Axis.values()) {
            for (Rotation rotation : Rotation.values()) {
                for (Mirror mirror : Mirror.values()) {
                    StructureTransform transform = new StructureTransform(BlockPos.ZERO, axis, rotation, mirror);
                    for (BlockState state : BuildingBlocks.GUN_SHELL.get().getStateDefinition().getPossibleStates()) {
                        BlockState got = transform.apply(state);
                        Set<Direction> wanted = GunShellBlock.outward(state).stream().map(way -> gone(transform, way)).collect(Collectors.toSet());
                        helper.assertTrue(got.getValue(GunShellBlock.FACING) == gone(transform, state.getValue(GunShellBlock.FACING)) && GunShellBlock.outward(got).equals(wanted) && got.getValue(GunShellBlock.PART) == state.getValue(GunShellBlock.PART),
                            state + " turned by " + rotation + " about " + axis + ", " + mirror + ": got " + got + ", wanted " + wanted);
                    }
                }
            }
        }
        helper.succeed();
    }

    private static Direction gone(StructureTransform transform, Direction way) {
        return Direction.getNearest(Vec3.atLowerCornerOf(transform.applyWithoutOffset(new BlockPos(way.getNormal()))));
    }

    /** What stops a body is what is drawn, save for the grooves one pixel deep; and the same in every direction. */
    @GameTest(template = "empty")
    public static void theShapeIsTheDrawnOne(GameTestHelper helper) throws IOException {
        for (Part part : Part.values()) {
            for (int corner = 0; corner < 4; corner++) {
                BlockState state = BuildingBlocks.GUN_SHELL.get().defaultBlockState().setValue(GunShellBlock.PART, part).setValue(GunShellBlock.CORNER, corner);
                VoxelShape shape = state.getShape(helper.getLevel(), BlockPos.ZERO);
                List<VoxelShape> boxes = new ArrayList<>();
                String file = "/assets/neutron/models/block/gun_shell_" + part.getSerializedName() + "_" + corner + ".json";
                try (Reader in = new InputStreamReader(GunShellGameTests.class.getResourceAsStream(file), StandardCharsets.UTF_8)) {
                    for (JsonElement each : JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("elements")) {
                        JsonArray a = each.getAsJsonObject().getAsJsonArray("from"), b = each.getAsJsonObject().getAsJsonArray("to");
                        boxes.add(Block.box(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble(), b.get(0).getAsDouble(), b.get(1).getAsDouble(), b.get(2).getAsDouble()));
                    }
                }
                VoxelShape drawn = boxes.stream().reduce(Shapes.empty(), Shapes::or);
                double free = volume(Shapes.join(shape, drawn, BooleanOp.ONLY_FIRST));
                helper.assertTrue(Shapes.join(drawn, shape, BooleanOp.ONLY_FIRST).isEmpty() && free < 0.02, state + ": " + free + " of a block is solid but not drawn");
                for (Direction facing : Direction.values()) {
                    helper.assertTrue(Math.abs(volume(state.setValue(GunShellBlock.FACING, facing).getShape(helper.getLevel(), BlockPos.ZERO)) - volume(shape)) < 1e-6, state + " pointing " + facing + " has another size");
                }
            }
        }
        helper.succeed();
    }

    private static double volume(VoxelShape shape) {
        return shape.toAabbs().stream().mapToDouble(b -> b.getXsize() * b.getYsize() * b.getZsize()).sum();
    }

    /** An empty hand changes the whole ring at once. */
    @GameTest(template = "empty", batch = "gun_shell_hand")
    public static void anEmptyHandChangesAllFour(GameTestHelper helper) {
        clear(helper);
        BlockPos at = new BlockPos(3, 2, 3);
        put(helper, at, Direction.UP, new Vec3(0.3, -0.5, 0.3), false, 0);
        List<BlockPos> places = List.of(at, at.east(), at.east().south(), at.south());
        places.subList(1, 4).forEach(p -> put(helper, p, Direction.UP, Vec3.ZERO, false, 0));
        ring(helper, places, Direction.UP, Part.BASE, "placed");
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        player.setShiftKeyDown(true);
        for (Part wanted : List.of(Part.BAND, Part.BODY, Part.NOSE, Part.BASE)) {
            change(helper, player, places.get(wanted.ordinal()));
            ring(helper, places, Direction.UP, wanted, "changed by hand");
        }
        clear(helper);
        helper.succeed();
    }
}
