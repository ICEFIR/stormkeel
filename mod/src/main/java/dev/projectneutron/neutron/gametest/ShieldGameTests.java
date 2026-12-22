package dev.projectneutron.neutron.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

/**
 * Shields in the running game: a Create motor feeds a projector, real arrows and explosions hit it, on the ground and on
 * a real Sable ship. What a shield does with a hit is tested in Rust. Each test has a batch and a piece of sky of its own.
 */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShieldGameTests {
    private static final int BALANCED = 0;
    private static final int GOLD = 1;
    private static final int FULL_SPEED = (int) ShieldProjectorBlockEntity.FULL_SPEED;

    private ShieldGameTests() {}

    @GameTest(template = "empty", batch = "shield_arrows", timeoutTicks = 200)
    public static void arrowsAreStoppedOutsideAndFlyOutFromInside(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        ShieldProjectorBlockEntity[] projector = new ShieldProjectorBlockEntity[1];
        Vec3 center = Vec3.atCenterOf(motor.above());
        Arrow[] shot = new Arrow[2];
        float[] seen = new float[1];

        ticking(helper, motor, 32).thenExecute(() -> projector[0] = powered(level, motor, BALANCED, 0.8f, FULL_SPEED)).thenExecuteAfter(3, () -> {
            ShieldProjectorBlockEntity shield = projector[0];
            helper.assertTrue(shield.power() == 1.0f, "the motor must feed the projector, power " + shield.power());
            assertShare(helper, shield, 0.8f, 0.03f, "after loading");
            seen[0] = shield.strength();
            shot[0] = arrow(level, center.add(-12.0, 0.0, 0.0), new Vec3(2.5, 0.0, 0.0));
            shot[0].setBaseDamage(10.0);
            shot[1] = arrow(level, center.add(3.0, 1.0, 0.0), new Vec3(2.5, 0.0, 0.0));
        }).thenExecuteAfter(4, () -> {
            ShieldProjectorBlockEntity shield = projector[0];
            helper.assertTrue(shot[0].isRemoved(), "an arrow from outside must be stopped, it is at " + shot[0].position());
            helper.assertTrue(!shot[1].isRemoved() && shot[1].getX() > center.x + 9.0, "an arrow from inside must fly out, it is at " + shot[1].position());
            helper.assertTrue(shield.strength() < seen[0] - 0.1f, "the arrow must cost strength, it went from " + seen[0] + " to " + shield.strength());
            seen[0] = shield.strength();
            shot[1].discard();
        }).thenExecuteAfter(50, () -> helper.assertTrue(projector[0].strength() == seen[0], "it must wait before it recharges, it went to " + projector[0].strength()))
            .thenExecuteAfter(100, () -> {
                helper.assertTrue(projector[0].strength() > seen[0], "it must recharge, it is " + projector[0].strength());
                clear(level, motor);
            }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "shield_bounce", timeoutTicks = 200)
    public static void goldBouncesAGlancingArrow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        powered(level, motor, GOLD, 1.0f, FULL_SPEED);
        Vec3 center = Vec3.atCenterOf(motor.above());
        Arrow[] shot = new Arrow[1];
        ticking(helper, motor, 32)
            .thenExecuteAfter(3, () -> shot[0] = arrow(level, center.add(-9.0, 6.8, 0.0), new Vec3(2.0, 0.0, 0.0)))
            .thenExecuteAfter(6, () -> {
                helper.assertTrue(!shot[0].isRemoved() && shot[0].getDeltaMovement().y > 0.5, "it must bounce up, it flies " + shot[0].getDeltaMovement());
                shot[0].discard();
                clear(level, motor);
            }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "shield_blast")
    public static void anExplosionOutsideSparesWhatIsBehindTheShield(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        ShieldProjectorBlockEntity shield = powered(level, motor, BALANCED, 1.0f, FULL_SPEED);
        BlockPos inside = motor.above().east(6);
        BlockPos outside = motor.above().east(9);
        level.setBlockAndUpdate(inside, Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(outside, Blocks.GLASS.defaultBlockState());
        Vec3 blast = Vec3.atCenterOf(motor.above()).add(8.0, 0.0, 1.0);
        helper.startSequence().thenExecuteAfter(3, () -> {
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            helper.assertTrue(level.getBlockState(inside).is(Blocks.GLASS), "the block behind the shield must stand");
            helper.assertTrue(level.getBlockState(outside).isAir(), "the block before it must be gone");
            assertShare(helper, shield, 0.65f, 0.08f, "after TNT beside it");
            // From inside it protects nothing and loses nothing.
            float before = shield.strength();
            level.explode(null, inside.getX() + 0.5, inside.getY() + 1.5, inside.getZ() + 0.5, 2.0f, Level.ExplosionInteraction.TNT);
            helper.assertTrue(level.getBlockState(inside).isAir() && shield.strength() == before, "a blast inside must not touch the shield");
            // Two more break it, and the third goes through.
            level.setBlockAndUpdate(inside, Blocks.GLASS.defaultBlockState());
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            helper.assertTrue(shield.isBroken() && level.getBlockState(inside).is(Blocks.GLASS), "it must break and still swallow that blast, strength " + shield.strength());
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            helper.assertTrue(level.getBlockState(inside).isAir(), "a broken shield must protect nothing");
            clear(level, motor);
        }).thenSucceed();
    }

    /** The ship falls on an arrow that hardly moves, and takes its strength along from the ground. */
    @GameTest(template = "empty", batch = "shield_ship", timeoutTicks = 200)
    public static void aFlyingShipCarriesItsShieldAndMeetsAShot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 120, 0));
        ServerSubLevel[] ship = new ServerSubLevel[1];
        Arrow[] shot = new Arrow[2];
        float[] seen = new float[1];
        // So slowly that it hardly recharges on the way.
        ticking(helper, dock, 32).thenExecute(() -> powered(level, dock, BALANCED, 0.6f, 1)).thenExecuteAfter(3, () -> {
            ship[0] = SubLevelAssemblyHelper.assembleBlocks(level, dock, List.of(dock, dock.above()), new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX(), dock.getY() + 1, dock.getZ()));
        }).thenExecuteAfter(10, () -> {
            ShieldProjectorBlockEntity shield = aboard(helper, level, ship[0]);
            assertShare(helper, shield, 0.6f, 0.05f, "after assembly");
            helper.assertTrue(shield.power() > 0.0f, "the motor must feed it aboard as well");
            seen[0] = shield.strength();
            Vec3 center = center(level, ship[0]);
            shot[0] = arrow(level, center.add(0.0, -12.0, 0.0), new Vec3(0.0, 0.02, 0.0));
            shot[0].setBaseDamage(1000.0);
            shot[1] = arrow(level, center.add(0.0, -2.0, 0.0), new Vec3(2.5, 0.0, 0.0));
        }).thenWaitUntil(() -> {
            double gap = center(level, ship[0]).distanceTo(shot[0].position());
            helper.assertTrue(shot[0].isRemoved(), "the arrow must be stopped, it is " + gap + " blocks from the middle");
        }).thenExecute(() -> {
            double gap = center(level, ship[0]).distanceTo(shot[0].position());
            helper.assertTrue(gap > 6.0, "it must be stopped at the shield, not " + gap + " blocks from the middle");
            helper.assertTrue(!shot[1].isRemoved(), "a shot from aboard must leave the ship");
            helper.assertTrue(aboard(helper, level, ship[0]).strength() < seen[0] - 0.05f, "the arrow must cost strength, it is " + aboard(helper, level, ship[0]).strength());
            shot[1].discard();
            SubLevelContainer.getContainer(level).removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "shield_power", timeoutTicks = 300)
    public static void powerAndHelpersDecideHowFastItRecharges(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos plain = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos helped = plain.east(40);
        BlockPos idle = plain.east(80);
        ShieldProjectorBlockEntity[] shields = {
            powered(level, plain, BALANCED, 0.3f, FULL_SPEED), powered(level, helped, BALANCED, 0.3f, FULL_SPEED), powered(level, idle, BALANCED, 0.3f, 0)
        };
        // Any block may help; this one stands beside the second projector.
        BlockPos beside = helped.above(2);
        level.setBlockAndUpdate(beside, Blocks.CHEST.defaultBlockState());
        NeutronSimManager.getInstance().reportShieldBonus(level.getBlockEntity(beside), 50.0f);
        float[] before = new float[2];
        ticking(helper, helped, 64).thenExecuteAfter(3, () -> {
            before[0] = shields[0].strength();
            before[1] = shields[1].strength();
        }).thenExecuteAfter(200, () -> {
            float gained = shields[0].strength() - before[0];
            float gainedMore = shields[1].strength() - before[1];
            NeutronMod.LOGGER.info("Recharged in 200 ticks: {} alone, {} with help; {} is left without power", gained, gainedMore, shields[2].strength());
            helper.assertTrue(gained > 0.25f, "a powered shield must recharge, gained " + gained);
            helper.assertTrue(gainedMore > 1.8f * gained && gainedMore < 2.2f * gained, "help must double it at most, " + gainedMore + " against " + gained);
            helper.assertTrue(shields[2].power() == 0.0f && shields[2].strength() < 0.2f, "without power it must fade, it is " + shields[2].strength());
            NeutronSimManager.getInstance().reportShieldBonus(level.getBlockEntity(beside), 0.0f);
            level.setBlockAndUpdate(beside, Blocks.AIR.defaultBlockState());
            for (BlockPos motor : List.of(plain, helped, idle)) {
                clear(level, motor);
            }
        }).thenSucceed();
    }

    /** A saved projector that is set again goes on as it was; a new one has to charge first. */
    @GameTest(template = "empty", batch = "shield_saved", timeoutTicks = 300)
    public static void aBrokenShieldStaysBrokenWhenItIsLoadedAgain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        ShieldProjectorBlockEntity shield = powered(level, motor, BALANCED, 0.2f, FULL_SPEED);
        helper.startSequence().thenExecuteAfter(3, () -> {
            Vec3 center = Vec3.atCenterOf(motor.above());
            level.explode(null, center.x + 8.5, center.y, center.z, 4.0f, Level.ExplosionInteraction.NONE);
            helper.assertTrue(shield.isBroken() && shield.strengthStep() == NeutronBattleSnapshotPayload.STEP_BROKEN, "it must break");
        }).thenExecuteAfter(40, () -> {
            CompoundTag saved = shield.saveWithoutMetadata(level.registryAccess());
            clear(level, motor);
            motor(level, motor, FULL_SPEED);
            ShieldProjectorBlockEntity again = projector(level, motor.above(), saved);
            helper.assertTrue(again.isBroken() && again.brokenSeconds() > 3.5f && again.brokenSeconds() < 4.5f, "it must still be broken for " + again.brokenSeconds());
        }).thenExecuteAfter(60, () -> helper.assertTrue(((ShieldProjectorBlockEntity) level.getBlockEntity(motor.above())).isBroken(), "five seconds are not enough"))
            .thenExecuteAfter(35, () -> {
                clear(level, motor);
                ShieldProjectorBlockEntity fresh = powered(level, motor, BALANCED, Float.NaN, FULL_SPEED);
                helper.assertTrue(fresh.strength() == 0.0f, "a new shield must be empty");
                clear(level, motor);
            }).thenSucceed();
    }

    /** Arrows and motors stand still where chunks do not tick, and a test's own chunks are few. */
    private static GameTestSequence ticking(GameTestHelper helper, BlockPos around, int reach) {
        ServerLevel level = helper.getLevel();
        BlockPos.betweenClosedStream(-reach / 16, 0, -reach / 16, reach / 16, 0, reach / 16)
            .forEach(at -> level.setChunkForced((around.getX() >> 4) + at.getX(), (around.getZ() >> 4) + at.getZ(), true));
        return helper.startSequence().thenWaitUntil(() -> helper.assertTrue(
            level.isPositionEntityTicking(around.offset(-reach + 16, 0, 0)) && level.isPositionEntityTicking(around.offset(reach - 16, 0, 0)), "the chunks around must tick"
        ));
    }

    private static ShieldProjectorBlockEntity powered(ServerLevel level, BlockPos motor, int type, float strength, int speed) {
        motor(level, motor, speed);
        CompoundTag tag = new CompoundTag();
        tag.putInt("shield_type", type);
        if (!Float.isNaN(strength)) {
            tag.putFloat("shield_strength", strength);
        }
        return projector(level, motor.above(), tag);
    }

    private static void motor(ServerLevel level, BlockPos pos, int speed) {
        level.setBlock(pos, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(CreativeMotorBlock.FACING, Direction.UP), Block.UPDATE_ALL);
        ((CreativeMotorBlockEntity) level.getBlockEntity(pos)).generatedSpeed.setValue(speed);
    }

    private static ShieldProjectorBlockEntity projector(ServerLevel level, BlockPos pos, CompoundTag saved) {
        level.setBlock(pos, NeutronBlocks.SHIELD_PROJECTOR.get().defaultBlockState(), Block.UPDATE_ALL);
        ShieldProjectorBlockEntity projector = (ShieldProjectorBlockEntity) level.getBlockEntity(pos);
        projector.loadCustomOnly(saved, level.registryAccess());
        projector.onLoad();
        return projector;
    }

    private static ShieldProjectorBlockEntity aboard(GameTestHelper helper, ServerLevel level, ServerSubLevel ship) {
        BlockPos pos = ship.getPlot().getCenterBlock().above();
        helper.assertTrue(level.getBlockEntity(pos) instanceof ShieldProjectorBlockEntity, "there must be a projector aboard, not " + level.getBlockState(pos));
        return (ShieldProjectorBlockEntity) level.getBlockEntity(pos);
    }

    private static Vec3 center(ServerLevel level, ServerSubLevel ship) {
        return SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(ship.getPlot().getCenterBlock().above()));
    }

    private static Arrow arrow(ServerLevel level, Vec3 at, Vec3 way) {
        Arrow arrow = new Arrow(level, at.x, at.y, at.z, new ItemStack(Items.ARROW), null);
        arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
        arrow.setNoGravity(true);
        arrow.setDeltaMovement(way);
        level.addFreshEntity(arrow);
        return arrow;
    }

    private static void clear(ServerLevel level, BlockPos motor) {
        level.setBlock(motor.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(motor, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
    }

    private static void assertShare(GameTestHelper helper, ShieldProjectorBlockEntity shield, float expected, float tolerance, String when) {
        helper.assertTrue(Math.abs(shield.strength() - expected) <= tolerance, "strength " + when + " is " + shield.strength() + ", expected " + expected);
    }
}
