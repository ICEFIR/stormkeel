package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.at;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.land;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.launch;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.nothingLeft;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.power;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.side;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.wing;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.ShieldSource;
import dev.projectneutron.neutron.sim.ShieldTuning;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The shield a shut Fiorwing keeps around its foot, on the ground and aboard. */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WardGameTests {
    private static final float RADIUS = ShieldTuning.SHIPPED.radius(ShieldSource.Maker.FIORWING);

    private WardGameTests() {}

    /** Gives the shield this share of its strength, as if it had been saved so. */
    private static void charge(ModuleFootEntity foot, float share) {
        CompoundTag tag = foot.saveWithoutMetadata(foot.getLevel().registryAccess());
        tag.putFloat("shield_strength", share);
        tag.putFloat("shield_full_strength", 1.0f);
        NeutronSimManager.getInstance().removeShield(foot);
        foot.loadCustomOnly(tag, foot.getLevel().registryAccess());
        foot.onLoad();
    }

    /** Shoots an arrow past the front of the wing, five blocks before the foot, and says where the foot then was. */
    private static Vec3 shoot(GameTestHelper helper, ModuleFootEntity foot, Rotation turned, Arrow[] arrow) {
        ServerLevel level = helper.getLevel();
        SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(level, foot.getBlockPos());
        Vec3 middle = SubLevelAdapter.toWorldPos(level, anchor.subLevelId(), Vec3.atCenterOf(anchor.localPos()));
        Vec3 from = middle.add(Vec3.atLowerCornerOf(new BlockPos(13, 0, 5).rotate(turned)));
        arrow[0] = new Arrow(level, from.x, from.y, from.z, new ItemStack(Items.ARROW), null);
        arrow[0].pickup = AbstractArrow.Pickup.DISALLOWED;
        arrow[0].setNoGravity(true);
        arrow[0].setDeltaMovement(Vec3.atLowerCornerOf(new BlockPos(-2, 0, 0).rotate(turned)));
        level.addFreshEntity(arrow[0]);
        ModuleGameTests.whenOver(helper, arrow[0]::discard);
        return middle;
    }

    /** One arrow at a shut wing must end at its shield and cost strength; at an open one it must fly on and cost nothing. */
    private static void shot(GameTestHelper helper, GameTestSequence steps, ModuleFootEntity[] foot, Rotation turned, boolean stops, String when) {
        ServerLevel level = helper.getLevel();
        Arrow[] arrow = new Arrow[1];
        Vec3[] middle = new Vec3[1];
        float[] before = new float[1];
        steps.thenExecuteAfter(2, () -> {
            before[0] = foot[0].chargeNow().share();
            middle[0] = shoot(helper, foot[0], turned, arrow);
        }).thenExecuteAfter(12, () -> {
            float now = foot[0].chargeNow().share();
            double gap = arrow[0].position().distanceTo(middle[0]);
            helper.assertTrue(arrow[0].isRemoved() == stops, when + ": the arrow must " + (stops ? "end at the shield" : "fly on") + ", it is " + gap + " from the foot");
            helper.assertTrue(stops ? now < before[0] - 0.02f && gap > RADIUS - 1.5 && gap < RADIUS + 1.5 : now == before[0] && gap > RADIUS,
                when + ": strength " + before[0] + ", then " + now + ", the arrow " + gap + " from the foot");
        });
    }

    @GameTest(template = "empty", batch = "ward_opens", timeoutTicks = 600)
    public static void shieldGoesWhileTheWingIsOpenAndComesBackAsStrong(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity[] foot = {wing(helper, at, 8)};
        float[] kept = new float[1];
        Arrow[] last = new Arrow[1];
        GameTestSequence steps = helper.startSequence();
        steps.thenWaitUntil(() -> at(helper, foot[0], 0, "grown")).thenExecute(() -> {
            helper.assertTrue(foot[0].isActive() && foot[0].chargeNow().share() < 0.5f, "a new shield must charge first, it has " + foot[0].chargeNow().share());
            charge(foot[0], 0.5f);
        });
        shot(helper, steps, foot, Rotation.NONE, true, "shut");
        steps.thenExecute(() -> power(level, at, true)).thenWaitUntil(() -> at(helper, foot[0], 1, "open")).thenExecute(() -> {
            kept[0] = foot[0].chargeNow().strength();
            helper.assertTrue(!foot[0].isActive() && kept[0] > 0, "open it must have no shield, but know how strong it was");
        });
        shot(helper, steps, foot, Rotation.NONE, false, "open");
        steps.thenExecuteAfter(100, () -> helper.assertTrue(foot[0].chargeNow().strength() == kept[0], "open it must stand still, not go from " + kept[0] + " to " + foot[0].chargeNow().strength()))
            .thenExecute(() -> power(level, at, false)).thenWaitUntil(() -> helper.assertTrue(foot[0].isActive(), "shut it must be up again")).thenExecuteAfter(2, () -> {
                float now = foot[0].chargeNow().strength();
                helper.assertTrue(now >= kept[0] && now < kept[0] + 5, "it must go on from " + kept[0] + ", not from " + now);
            });
        shot(helper, steps, foot, Rotation.NONE, true, "shut again");
        steps.thenExecute(() -> {
            level.destroyBlock(at, false);
            shoot(helper, foot[0], Rotation.NONE, last);
        }).thenExecuteAfter(12, () -> {
            helper.assertTrue(!last[0].isRemoved(), "without the foot nothing may stop an arrow");
        }).thenSucceed();
    }

    /** The whole journey of a ship with a wing: it takes off, opens and shuts on the way, and comes to rest turned by a quarter. */
    @GameTest(template = "empty", batch = "ward_ship", timeoutTicks = 900)
    public static void shieldFliesAlongAndLandsWithItsStrength(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity[] foot = {wing(helper, at, 8)};
        ServerSubLevel[] ship = new ServerSubLevel[1];
        Vec3[] start = new Vec3[1];
        float[] kept = new float[1];
        GameTestSequence steps = helper.startSequence();
        steps.thenWaitUntil(() -> at(helper, foot[0], 0, "grown")).thenExecute(() -> charge(foot[0], 0.8f)).thenExecuteAfter(2, () -> {
            kept[0] = foot[0].chargeNow().strength();
            ship[0] = launch(helper, at);
            foot[0] = (ModuleFootEntity) level.getBlockEntity(ship[0].getPlot().getCenterBlock());
            nothingLeft(helper, at);
            float now = foot[0].chargeNow().strength();
            helper.assertTrue(foot[0].isActive() && now == kept[0], "the shield must come aboard as it was, " + kept[0] + ", not " + now);
        });
        shot(helper, steps, foot, Rotation.NONE, true, "aboard");
        steps.thenExecute(() -> {
            long id = SubLevelAdapter.anchorOf(level, foot[0].getBlockPos()).subLevelId();
            start[0] = SubLevelAdapter.toWorldPos(level, id, Vec3.atCenterOf(ship[0].getPlot().getCenterBlock()));
            double mass = ship[0].getMassTracker().getMass();
            helper.assertTrue(SubLevelAdapter.applyImpulse(level, id, Vec3.ZERO, new Vec3(0, 8 * mass, 0)), "it must fly");
            power(level, foot[0].getBlockPos(), true);
        }).thenWaitUntil(() -> at(helper, foot[0], 1, "open in flight")).thenExecute(() -> {
            helper.assertTrue(!foot[0].isActive(), "open it must have no shield");
            kept[0] = foot[0].chargeNow().strength();
            power(level, foot[0].getBlockPos(), false);
        }).thenWaitUntil(() -> at(helper, foot[0], 0, "shut in flight")).thenExecute(() -> {
            BlockPos there = foot[0].getBlockPos();
            Vec3 now = SubLevelAdapter.toWorldPos(level, SubLevelAdapter.anchorOf(level, there).subLevelId(), Vec3.atCenterOf(there));
            helper.assertTrue(now.distanceTo(start[0]) > 2, "it must have flown, not only " + now.distanceTo(start[0]) + " blocks");
            float strength = foot[0].chargeNow().strength();
            helper.assertTrue(foot[0].isActive() && strength >= kept[0], "the shield must be back, " + kept[0] + ", then " + strength);
            kept[0] = strength;
            land(level, there, at, Rotation.CLOCKWISE_90);
            nothingLeft(helper, there);
            foot[0] = (ModuleFootEntity) level.getBlockEntity(at);
            helper.assertTrue(foot[0].isActive() && foot[0].chargeNow().strength() == kept[0], "it must land as it was, " + kept[0] + ", not " + foot[0].chargeNow().strength());
        }).thenWaitUntil(() -> at(helper, foot[0], 0, "landed"));
        shot(helper, steps, foot, Rotation.CLOCKWISE_90, true, "landed");
        steps.thenExecute(() -> level.destroyBlock(at, false)).thenSucceed();
    }
}
