package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.MachineLeverBlock;
import dev.projectneutron.neutron.module.MachineLeverBlock.Place;
import dev.projectneutron.neutron.module.Machines;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A lever at a machine with two sequences: one that waits for somebody halfway, and one that brings it back. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MachineLeverGameTests {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_lever");
    private static final String MACHINE = """
        {"foot": [0, 0, 0], "parts": [{"name": "base", "parent": null, "mesh": "box", "hinge": [0, 0, 0]},
          {"name": "ram", "parent": "base", "mesh": "box", "hinge": [0, 1, 0], "axis": [0, 0, 1], "slide": [0, 5]}]}""";
    private static final String MOVES = """
        {"format": 1, "machine": "gametest_lever", "rest": {"ram": 0}, "sequences": {
          "load": {"length": 40, "steps": [
            {"name": "out", "start": 0, "length": 20, "moves": [{"joint": "ram", "from": 0, "to": 2, "start": 0, "length": 20, "curve": "ease"}]},
            {"name": "on", "start": 20, "length": 20, "wait": "word", "moves": [{"joint": "ram", "from": 2, "to": 5, "start": 0, "length": 20, "curve": "ease"}]}]},
          "return": {"after": "load", "length": 10, "steps": [{"name": "back", "start": 0, "length": 10, "moves": [{"joint": "ram", "from": 5, "to": 0, "start": 0, "length": 10, "curve": "ease"}]}]}}}""";

    private MachineLeverGameTests() {}

    private static BlockPos place(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(2, 50, 2));
        whenOver(helper, () -> BlockPos.betweenClosed(at.offset(-6, -1, -6), at.offset(6, 2, 6)).forEach(p -> helper.getLevel().setBlockAndUpdate(p, Blocks.AIR.defaultBlockState())));
        return at;
    }

    private static MachineFootEntity foot(ServerLevel level, BlockPos at) {
        if (!Machines.learn(ID, MACHINE, MOVES, "", true)) {
            throw new IllegalStateException("the file of this test is refused");
        }
        level.setBlockAndUpdate(at, NeutronBlocks.MACHINE_FOOT.get().defaultBlockState());
        MachineFootEntity foot = (MachineFootEntity) level.getBlockEntity(at);
        CompoundTag tag = new CompoundTag();
        tag.putString("machine", ID.toString());
        foot.loadCustomOnly(tag, level.registryAccess());
        return foot;
    }

    private static void lever(ServerLevel level, BlockPos at) {
        level.setBlockAndUpdate(at, NeutronBlocks.MACHINE_LEVER.get().defaultBlockState());
    }

    private static void click(GameTestHelper helper, BlockPos lever, boolean sneaking) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setShiftKeyDown(sneaking);
        helper.getLevel().getBlockState(lever).useWithoutItem(helper.getLevel(), player, new BlockHitResult(Vec3.atCenterOf(lever), Direction.UP, lever, false));
    }

    private static Place shows(GameTestHelper helper, BlockPos lever) {
        return helper.getLevel().getBlockState(lever).getValue(MachineLeverBlock.PLACE);
    }

    /** Pulled it starts; pulled while it runs it changes nothing; pulled while it waits it goes on; and it lies over until the end. */
    @GameTest(template = "empty", batch = "lever_pulled", timeoutTicks = 400)
    public static void aPullStartsASequenceAndLetsItGoOn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), one = at.offset(3, 0, 0), two = at.offset(-3, 0, 0);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 32).thenExecute(() -> {
            foot[0] = foot(level, at);
            lever(level, one);
            lever(level, two);
        }).thenExecuteAfter(8, () -> {
            helper.assertTrue(shows(helper, one) == Place.REST && foot[0].clock().idle(), "it rests");
            click(helper, one, false);
            helper.assertTrue(foot[0].clock().sequence().equals("load") && shows(helper, one) == Place.PULLED, "it runs: " + foot[0].clock());
        }).thenExecuteAfter(8, () -> {
            helper.assertTrue(shows(helper, two) == Place.PULLED, "the other lever shows it too");
            int run = foot[0].clock().run();
            click(helper, two, false);
            helper.assertTrue(foot[0].clock().run() == run && foot[0].clock().released() == 0, "while it runs a pull changes nothing");
        }).thenExecuteAfter(30, () -> {
            helper.assertTrue(foot[0].clock().sequence().equals("load"), "it waits for somebody");
            click(helper, two, false);
            helper.assertTrue(foot[0].clock().released() == 1, "now it goes on");
        }).thenExecuteAfter(30, () -> {
            helper.assertTrue(foot[0].clock().idle() && shows(helper, one) == Place.REST && shows(helper, two) == Place.REST, "it is over");
            click(helper, one, false);
            helper.assertTrue(foot[0].clock().idle(), "the ram stands out, so it cannot start again");
            click(helper, one, true);
            click(helper, one, false);
            helper.assertTrue(foot[0].clock().sequence().equals("return"), "but it can come back, which the lever was set to");
        }).thenExecuteAfter(20, () -> {
            click(helper, two, false);
            helper.assertTrue(foot[0].clock().sequence().equals("load"), "the other lever is still for the first one");
        }).thenSucceed();
    }

    /** Redstone pulls it once each time it comes on, but not because the lever was placed or loaded beside a signal that was there. */
    @GameTest(template = "empty", batch = "lever_redstone", timeoutTicks = 400)
    public static void redstonePullsItOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), one = at.offset(3, 0, 0), signal = one.above();
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 32).thenExecute(() -> {
            foot[0] = foot(level, at);
            level.setBlockAndUpdate(signal, Blocks.REDSTONE_BLOCK.defaultBlockState());
            lever(level, one);
        }).thenExecuteAfter(10, () -> {
            helper.assertTrue(foot[0].clock().idle(), "placed beside a signal it is not pulled");
            level.setBlockAndUpdate(signal, Blocks.AIR.defaultBlockState());
        }).thenExecuteAfter(5, () -> level.setBlockAndUpdate(signal, Blocks.REDSTONE_BLOCK.defaultBlockState())).thenExecuteAfter(5, () -> {
            helper.assertTrue(foot[0].clock().sequence().equals("load"), "the signal pulls it");
            BlockEntity lever = level.getBlockEntity(one);
            CompoundTag saved = lever.saveWithoutMetadata(level.registryAccess());
            lever.loadCustomOnly(saved, level.registryAccess());
        }).thenExecuteAfter(40, () -> {
            helper.assertTrue(foot[0].clock().released() == 0, "a signal that stays pulls once, also after loading");
            level.setBlockAndUpdate(signal, Blocks.AIR.defaultBlockState());
        }).thenExecuteAfter(5, () -> {
            BlockEntity lever = level.getBlockEntity(one);      // saved in the dark, and loaded when the signal is there already
            CompoundTag saved = lever.saveWithoutMetadata(level.registryAccess());
            level.setBlockAndUpdate(signal, Blocks.REDSTONE_BLOCK.defaultBlockState());
            lever.loadCustomOnly(saved, level.registryAccess());
        }).thenExecuteAfter(10, () -> {
            helper.assertTrue(foot[0].clock().sequence().equals("load") && foot[0].clock().released() == 0, "a signal that came while it was not loaded does not pull it");
            level.setBlockAndUpdate(signal, Blocks.AIR.defaultBlockState());
        }).thenExecuteAfter(5, () -> level.setBlockAndUpdate(signal, Blocks.REDSTONE_BLOCK.defaultBlockState())).thenExecuteAfter(5, () -> helper.assertTrue(foot[0].clock().released() == 1, "the next one lets it go on")).thenSucceed();
    }

    /** Its sequence is taken out of the file: then neither redstone nor a hand makes it do another one, until somebody picks that or its own is back. */
    @GameTest(template = "empty", batch = "lever_task_gone", timeoutTicks = 400)
    public static void aLeverWhoseTaskIsGoneDoesNothing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), one = at.offset(3, 0, 0), two = at.offset(-3, 0, 0), signal = one.above();
        String without = MOVES.replace("\"load\"", "\"fire\"");     // the same moves under another name
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 32).thenExecute(() -> {
            foot[0] = foot(level, at);
            lever(level, one);
            lever(level, two);
        }).thenExecuteAfter(8, () -> {
            click(helper, one, false);      // never picked, but pulled once
            helper.assertTrue(foot[0].clock().sequence().equals("load"), "it runs: " + foot[0].clock());
            click(helper, two, true);
            click(helper, two, true);       // through all it can do and back to the first one
            helper.assertTrue(Machines.learn(ID, MACHINE, without, "", true), "the other file is good");
        }).thenExecuteAfter(8, () -> {
            helper.assertTrue(foot[0].clock().idle() && shows(helper, one) == Place.STOP && shows(helper, two) == Place.STOP, "both stand upright: " + foot[0].clock());
            foot[0].loadCustomOnly(idle(), level.registryAccess());
            helper.assertTrue(foot[0].hinders("fire") == null, "the other sequence could start: " + foot[0].hinders("fire"));
            click(helper, one, false);
            click(helper, two, false);
            level.setBlockAndUpdate(signal, Blocks.REDSTONE_BLOCK.defaultBlockState());
        }).thenExecuteAfter(8, () -> {
            helper.assertTrue(foot[0].clock().idle(), "nothing else starts instead: " + foot[0].clock());
            click(helper, two, true);
            click(helper, two, false);
            helper.assertTrue(foot[0].clock().sequence().equals("fire"), "but somebody may pick it");
            foot[0].loadCustomOnly(idle(), level.registryAccess());
            helper.assertTrue(Machines.learn(ID, MACHINE, MOVES, "", true), "the first file again");
            level.setBlockAndUpdate(signal, Blocks.AIR.defaultBlockState());
        }).thenExecuteAfter(8, () -> {
            helper.assertTrue(shows(helper, one) == Place.REST && shows(helper, two) == Place.STOP, "the first one has its task again, the other one's is gone now");
            level.setBlockAndUpdate(signal, Blocks.REDSTONE_BLOCK.defaultBlockState());
        }).thenExecuteAfter(5, () -> helper.assertTrue(foot[0].clock().sequence().equals("load"), "and it works as before")).thenSucceed();
    }

    /** One sequence runs in the wait of another and waits for somebody itself. That word is for its own lever, not for the one of the sequence that waits for it. */
    @GameTest(template = "empty", batch = "lever_nested", timeoutTicks = 400)
    public static void aLeverLetsOnlyItsOwnSequenceGoOn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), one = at.offset(3, 0, 0), two = at.offset(-3, 0, 0);
        String nested = """
            {"format": 1, "machine": "gametest_lever", "rest": {"ram": 0}, "sequences": {
              "all": {"length": 10, "steps": [{"name": "on", "start": 4, "length": 6, "wait": "part", "moves": []}]},
              "part": {"length": 10, "steps": [{"name": "on", "start": 4, "length": 6, "wait": "word", "moves": []}]}}}""";
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 32).thenExecute(() -> {
            foot[0] = foot(level, at);
            helper.assertTrue(Machines.learn(ID, MACHINE, nested, "", true), "the file is good");
            lever(level, one);
            lever(level, two);
        }).thenExecuteAfter(8, () -> {
            click(helper, two, true);       // for the part
            click(helper, one, false);
            helper.assertTrue(foot[0].clock().sequence().equals("all"), "the whole runs: " + foot[0].clock());
        }).thenExecuteAfter(12, () -> {
            click(helper, one, false);
            helper.assertTrue(foot[0].clock().sequence().equals("all") && foot[0].clock().released() == 0, "it waits for the part, not for its lever");
            click(helper, two, false);
            helper.assertTrue(foot[0].clock().sequence().equals("part"), "the part runs: " + foot[0].clock());
        }).thenExecuteAfter(12, () -> {
            helper.assertTrue(shows(helper, one) == Place.PULLED && shows(helper, two) == Place.PULLED, "both run");
            click(helper, one, false);
            helper.assertTrue(foot[0].clock().sequence().equals("part") && foot[0].clock().released() == 0, "the word is not for the lever of the whole");
            click(helper, two, false);
            helper.assertTrue(foot[0].clock().released() == 1, "but for that of the part");
        }).thenExecuteAfter(30, () -> helper.assertTrue(foot[0].clock().idle(), "all is over")).thenSucceed();
    }

    /** Clicked at a machine before it is placed, a lever is for that one, though another one is nearer; looking any way, and after loading. */
    @GameTest(template = "empty", batch = "lever_linked", timeoutTicks = 200)
    public static void aLinkedLeverIsForItsMachine(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), far = at.offset(5, 0, 4);
        MachineFootEntity[] feet = new MachineFootEntity[2];
        ShieldGameTests.ticking(helper, at, 32).thenExecute(() -> {
            feet[0] = foot(level, at);
            feet[1] = foot(level, far);
        }).thenExecuteAfter(3, () -> {
            MachineFootEntity near = feet[0], linked = feet[1];
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            ItemStack stack = new ItemStack(NeutronItems.MACHINE_LEVER.get());
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            stack.useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, stack, new BlockHitResult(Vec3.atCenterOf(far), Direction.UP, far, false)));
            helper.assertTrue(level.getBlockState(far.above()).isAir() && level.getBlockEntity(far) == linked, "the click places nothing");
            for (Direction ahead : Direction.Plane.HORIZONTAL) {
                BlockPos lever = at.offset(ahead.getStepX(), 0, ahead.getStepZ());
                level.setBlockAndUpdate(lever, NeutronBlocks.MACHINE_LEVER.get().defaultBlockState().setValue(MachineLeverBlock.FACING, ahead));
                level.getBlockState(lever).getBlock().setPlacedBy(level, lever, level.getBlockState(lever), player, stack);
                BlockEntity entity = level.getBlockEntity(lever);
                entity.loadCustomOnly(entity.saveWithoutMetadata(level.registryAccess()), level.registryAccess());
                click(helper, lever, false);
                helper.assertTrue(near.clock().idle() && linked.clock().sequence().equals("load"), "looking " + ahead + " it works the one it was linked to");
                linked.loadCustomOnly(idle(), level.registryAccess());
            }
        }).thenSucceed();
    }

    private static CompoundTag idle() {
        CompoundTag tag = new CompoundTag();
        tag.putString("machine", ID.toString());
        return tag;
    }
}
