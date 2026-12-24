package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.VeilSteps;
import dev.projectneutron.neutron.block.VeilglassBlock;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Which sides of the glass one keeps watch through are blue. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class VeilglassGameTests {
    private static final BlockPos FLOOR = new BlockPos(3, 1, 3);

    private VeilglassGameTests() {}

    private static BlockState glass(Direction... outer) {
        BlockState state = BuildingBlocks.VEILGLASS.get().defaultBlockState();
        for (Direction side : Direction.Plane.HORIZONTAL) {
            state = state.setValue(VeilglassBlock.OUTER.get(side), Arrays.asList(outer).contains(side));
        }
        return state;
    }

    private static Set<Direction> outer(BlockState state) {
        return VeilglassBlock.OUTER.keySet().stream().filter(side -> state.getValue(VeilglassBlock.OUTER.get(side))).collect(Collectors.toCollection(() -> EnumSet.noneOf(Direction.class)));
    }

    private static BlockHitResult hit(GameTestHelper helper, BlockPos on, Direction face) {
        BlockPos at = helper.absolutePos(on);
        return new BlockHitResult(Vec3.atCenterOf(at).relative(face, 0.5), face, at, false);
    }

    private static BlockState placed(GameTestHelper helper, Player player, Direction look, boolean sneaks, BlockPos on, Direction face) {
        player.setYRot(look.toYRot());
        player.setShiftKeyDown(sneaks);
        return BuildingBlocks.VEILGLASS.get().getStateForPlacement(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(BuildingBlocks.VEILGLASS.get()), hit(helper, on, face)));
    }

    @GameTest(template = "empty")
    public static void itIsBlueWhereOneLooksOut(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        helper.setBlock(FLOOR, Blocks.STONE);
        for (Direction look : Direction.Plane.HORIZONTAL) {
            helper.assertTrue(placed(helper, player, look, false, FLOOR, Direction.UP) == glass(look), "placed from the room it is not blue to the " + look);
            helper.assertTrue(placed(helper, player, look, true, FLOOR, Direction.UP) == glass(look.getOpposite()), "placed from outside it is not blue to the " + look.getOpposite());
        }
        BlockState corner = glass(Direction.NORTH, Direction.WEST);
        helper.setBlock(FLOOR, corner);
        helper.assertTrue(placed(helper, player, Direction.EAST, false, FLOOR, Direction.EAST) == corner, "it does not carry on the piece it is put against");
        helper.assertTrue(placed(helper, player, Direction.EAST, true, FLOOR, Direction.EAST) == glass(Direction.WEST), "sneaking it still carries on the piece it is put against");
        helper.setBlock(FLOOR, Blocks.AIR);
        helper.succeed();
    }

    private static InteractionResult wrench(GameTestHelper helper, Player player, Direction face) {
        return ((VeilglassBlock) BuildingBlocks.VEILGLASS.get()).onWrenched(helper.getBlockState(FLOOR), new UseOnContext(helper.getLevel(), player, InteractionHand.MAIN_HAND, ItemStack.EMPTY, hit(helper, FLOOR, face)));
    }

    @GameTest(template = "empty")
    public static void aWrenchChangesItsSides(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        helper.setBlock(FLOOR, glass(Direction.NORTH));
        wrench(helper, player, Direction.WEST);
        helper.assertTrue(helper.getBlockState(FLOOR) == glass(Direction.NORTH, Direction.WEST), "a corner has no two outer sides");
        wrench(helper, player, Direction.NORTH);
        helper.assertTrue(helper.getBlockState(FLOOR) == glass(Direction.WEST), "an outer side stays one");
        helper.assertTrue(!wrench(helper, player, Direction.WEST).consumesAction() && helper.getBlockState(FLOOR) == glass(Direction.WEST), "glass without any outer side would be lost to the eye");
        wrench(helper, player, Direction.UP);
        helper.assertTrue(helper.getBlockState(FLOOR) == glass(Direction.NORTH), "struck from above it does not turn");
        helper.setBlock(FLOOR, Blocks.AIR);
        helper.succeed();
    }

    /** A notch between two steps is open above or below unless the side that touches it is a full one. */
    @GameTest(template = "empty")
    public static void aHalfSlabClosesANotchOnlyWithItsFullSide(GameTestHelper helper) {
        BlockPos notch = new BlockPos(3, 3, 3), tread = notch.south();
        helper.setBlock(tread, glass(Direction.NORTH, Direction.WEST));
        helper.setBlock(notch.east(), glass(Direction.NORTH, Direction.WEST));
        BlockState low = Blocks.STONE_SLAB.defaultBlockState(), high = low.setValue(SlabBlock.TYPE, SlabType.TOP);
        lid(helper, notch, tread, Blocks.AIR.defaultBlockState(), true, true);
        lid(helper, notch, tread, Blocks.STONE.defaultBlockState(), false, false);
        lid(helper, notch, tread, BuildingBlocks.CLEARGLASS.get().defaultBlockState(), true, true);
        lid(helper, notch, tread, low, false, true);
        lid(helper, notch, tread, high, true, false);
        BlockPos.betweenClosed(notch.offset(-1, -1, -1), notch.offset(1, 1, 1)).forEach(at -> helper.setBlock(at, Blocks.AIR));
        helper.succeed();
    }

    private static void lid(GameTestHelper helper, BlockPos notch, BlockPos tread, BlockState cover, boolean above, boolean below) {
        helper.setBlock(notch.above(), cover);
        helper.setBlock(notch.below(), cover);
        List<VeilSteps.Slant> slants = Stream.of(tread, notch.east()).flatMap(at -> VeilglassBlock.steps(helper.getLevel(), helper.absolutePos(at)).look().slants().stream()).toList();
        helper.assertTrue(slants.size() == 1 && slants.getFirst().above() == above && slants.getFirst().below() == below, "between two of " + cover + " there is " + slants);
    }

    @GameTest(template = "empty")
    public static void itsSidesGoWithTheShip(GameTestHelper helper) {
        for (BlockState state : BuildingBlocks.VEILGLASS.get().getStateDefinition().getPossibleStates()) {
            for (Rotation rotation : Rotation.values()) {
                helper.assertTrue(outer(state.rotate(rotation)).equals(turned(state, rotation)), state + " turned by " + rotation);
            }
            for (Mirror mirror : Mirror.values()) {
                helper.assertTrue(outer(state.mirror(mirror)).equals(outer(state).stream().map(mirror::mirror).collect(Collectors.toSet())), state + " mirrored by " + mirror);
            }
        }
        helper.succeed();
    }

    private static Set<Direction> turned(BlockState state, Rotation rotation) {
        return outer(state).stream().map(rotation::rotate).collect(Collectors.toSet());
    }
}
