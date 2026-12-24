package dev.projectneutron.neutron.gametest;

import net.minecraft.world.item.crafting.RecipeType;
import dev.projectneutron.neutron.item.CombatItems;
import dev.projectneutron.neutron.block.ShieldPeople;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.CombatBlocks;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.net.PlayerSyncState;
import dev.projectneutron.neutron.sim.ExplosionMeter;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.ShieldBody;
import dev.projectneutron.neutron.sim.ShieldTuning;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Shields in the running game: a Create motor feeds a projector, real arrows and explosions hit it, on the ground and on
 * a real Sable ship. What a shield does with a hit is tested in Rust. Each test has a batch and a piece of sky of its own.
 */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShieldGameTests {
    /**
     * So many ticks a short test may take. Most of them are for its chunks: a server that is behind, as after a thousand
     * explosions, runs through hundreds of ticks in a second or two, while other threads still load them.
     */
    private static final int ROOM = 1200;
    private static final int BALANCED = 0;
    private static final int GOLD = 1;
    private static final int FULL_SPEED = (int) ShieldTuning.SHIPPED.fullSpeedRpm();

    private ShieldGameTests() {}

    @GameTest(template = "empty")
    public static void aProjectorKeepsItsPeople(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        for (ShieldPeople people : ShieldPeople.values()) {
            level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(at, CombatBlocks.SHIELD_PROJECTOR.get().defaultBlockState());
            ShieldProjectorBlockEntity placed = (ShieldProjectorBlockEntity) level.getBlockEntity(at);
            ItemStack item = new ItemStack(CombatItems.SHIELD_PROJECTOR.get());
            if (people != ShieldPeople.PLAIN) {
                item.set(CombatItems.SHIELD_PEOPLE, people);
            }
            placed.applyComponentsFromItemStack(item);
            placed.setShieldType(GOLD);
            ShieldProjectorBlockEntity loaded = new ShieldProjectorBlockEntity(at, placed.getBlockState());
            loaded.loadCustomOnly(placed.saveCustomOnly(level.registryAccess()), level.registryAccess());
            helper.assertTrue(loaded.people() == people, people + " must be saved, not " + loaded.people());
            ItemStack drop = Block.getDrops(placed.getBlockState(), level, at, placed).getFirst();
            helper.assertTrue(ItemStack.isSameItemSameComponents(item, drop), people + " must drop as it was made, not " + drop.getComponentsPatch());
        }
        level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        long recipes = level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING).stream().map(r -> r.value().getResultItem(level.registryAccess()))
            .filter(made -> made.is(CombatItems.SHIELD_PROJECTOR.get())).map(made -> made.getOrDefault(CombatItems.SHIELD_PEOPLE, ShieldPeople.PLAIN)).distinct().count();
        helper.assertTrue(recipes == ShieldPeople.values().length, "each people needs a recipe, there are " + recipes);
        helper.succeed();
    }

    /** Two players far apart are told of the shield near them only, and of others when they move, though no projector changes. */
    @GameTest(template = "empty", batch = "shield_told", timeoutTicks = ROOM)
    public static void playersAreToldOfShieldsAndHitsNearThem(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos west = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos east = west.east(40);
        NeutronSimManager manager = NeutronSimManager.getInstance();
        PlayerSyncState one = new PlayerSyncState();
        PlayerSyncState two = new PlayerSyncState();
        // One stands so far west that only the western shield is near enough, the other as far east.
        Vec3 farWest = Vec3.atCenterOf(west.above()).add(-280.0, 0.0, 0.0);
        Vec3 farEast = Vec3.atCenterOf(east.above()).add(280.0, 0.0, 0.0);
        Vec3 between = Vec3.atCenterOf(west.above()).add(14.0, 0.0, 0.0);
        ticking(helper, west, 64).thenExecute(() -> {
            powered(level, west, BALANCED, 1.0f, FULL_SPEED);
            powered(level, east, BALANCED, 1.0f, FULL_SPEED);
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(told(manager, one, level, farWest).placed().stream().map(NeutronShieldsPayload.Dome::block).filter(List.of(west.above(), east.above())::contains).toList()
                .equals(List.of(west.above())), "who stands far west must be told of the western shield only");
            helper.assertTrue(told(manager, two, level, farEast).placed().stream().map(NeutronShieldsPayload.Dome::block).filter(List.of(west.above(), east.above())::contains).toList()
                .equals(List.of(east.above())), "who stands far east must be told of the eastern shield only");
            NeutronShieldsPayload crossed = told(manager, one, level, farEast);
            helper.assertTrue(crossed.reset() && crossed.placed().stream().anyMatch(dome -> dome.block().equals(east.above())), "who jumps far begins anew: " + crossed);
            NeutronShieldsPayload entered = told(manager, one, level, farEast.add(-30.0, 0.0, 0.0));
            helper.assertTrue(!entered.reset() && entered.placed().stream().anyMatch(dome -> dome.block().equals(west.above())), "who comes nearer must be told of the western shield: " + entered);
            NeutronShieldsPayload left = told(manager, one, level, farEast);
            helper.assertTrue(left.gone().size() == entered.placed().size(), "who goes away must be told that it is gone: " + left);

            told(manager, one, level, between);
            told(manager, two, level, between.add(12.0, 0.0, 0.0));
            // The far one first, so that the order in which they were hit does not help.
            for (BlockPos hit : List.of(east, west)) {
                Vec3 at = Vec3.atCenterOf(hit.above()).add(0.0, 0.0, 10.0);
                level.explode(null, at.x, at.y, at.z, 2.0f, Level.ExplosionInteraction.NONE);
            }
            List<Integer> nearWest = told(manager, one, level, between).hits().stream().map(NeutronShieldsPayload.Hit::id).toList();
            List<Integer> nearEast = told(manager, two, level, between.add(12.0, 0.0, 0.0)).hits().stream().map(NeutronShieldsPayload.Hit::id).toList();
            helper.assertTrue(nearWest.size() == 2 && nearEast.equals(nearWest.reversed()), "each is told first of the hit near them: " + nearWest + " and " + nearEast);
            clear(level, west);
            clear(level, east);
        }).thenSucceed();
    }

    private static NeutronShieldsPayload told(NeutronSimManager manager, PlayerSyncState player, ServerLevel level, Vec3 eye) {
        player.beginTick(1 << 20);
        NeutronShieldsPayload news = manager.shieldNews(player, level.dimension(), eye);
        return news == null ? new NeutronShieldsPayload(false, List.of(), List.of(), List.of(), List.of(), List.of()) : news;
    }

    @GameTest(template = "empty", batch = "shield_arrows", timeoutTicks = ROOM)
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

    @GameTest(template = "empty", batch = "shield_bounce", timeoutTicks = ROOM)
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

    /**
     * A long ship falls and turns, with the shield at its far end. It meets an arrow that hardly moves and takes its
     * strength along from the ground.
     */
    @GameTest(template = "empty", batch = "shield_ship", timeoutTicks = ROOM)
    public static void aFallingTurningShipMeetsAShotAtItsShield(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        ServerSubLevel[] ship = new ServerSubLevel[1];
        List<Arrow> below = new ArrayList<>();
        Arrow[] aboard = new Arrow[1];
        float[] seen = new float[1];
        // So slowly that it hardly recharges on the way.
        ticking(helper, dock, 48).thenExecute(() -> powered(level, dock, BALANCED, 0.6f, 1)).thenExecuteAfter(3, () -> {
            List<BlockPos> blocks = new ArrayList<>(List.of(dock, dock.above()));
            for (int i = 1; i < 12; i++) {
                level.setBlock(dock.west(i), Blocks.IRON_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
                blocks.add(dock.west(i));
            }
            ship[0] = SubLevelAssemblyHelper.assembleBlocks(level, dock, blocks, new BoundingBox3i(dock.getX() - 11, dock.getY(), dock.getZ(), dock.getX(), dock.getY() + 1, dock.getZ()));
        }).thenExecuteAfter(3, () -> {
            long id = SubLevelAdapter.anchorOf(level, ship[0].getPlot().getCenterBlock()).subLevelId();
            helper.assertTrue(SubLevelAdapter.applyImpulse(level, id, Vec3.ZERO, new Vec3(0.0, 0.0, 5.0 * ship[0].getMassTracker().getMass())), "it must turn");
        }).thenExecuteAfter(8, () -> {
            ShieldProjectorBlockEntity shield = aboard(helper, level, ship[0]);
            assertShare(helper, shield, 0.6f, 0.05f, "after assembly");
            helper.assertTrue(shield.power() > 0.0f, "the motor must feed it aboard as well");
            seen[0] = shield.strength();
            Vec3 center = center(level, ship[0]);
            // It drifts while it falls, so they hang all around its way.
            for (int x = -16; x <= 16; x += 4) {
                for (int z = -16; z <= 16; z += 4) {
                    Arrow arrow = arrow(level, center.add(x, -14.0, z), new Vec3(0.0, 0.02, 0.0));
                    arrow.setBaseDamage(500.0);
                    below.add(arrow);
                }
            }
            aboard[0] = arrow(level, center.add(0.0, -2.0, 0.0), new Vec3(2.5, 0.0, 0.0));
        }).thenWaitUntil(() -> helper.assertTrue(below.stream().anyMatch(Arrow::isRemoved), "an arrow must be stopped"))
            .thenExecute(() -> {
                // The ship moves on after the shield was hit, by less than a block in this tick.
                BlockPos projector = ship[0].getPlot().getCenterBlock().above();
                // As players are told of it, along her own axes: in the world she has moved on since shots were looked at.
                long own = SubLevelAdapter.anchorOf(level, ship[0].getPlot().getCenterBlock()).subLevelId();
                ShieldBody body = NeutronSimManager.getInstance().shieldDomes(level.dimension(), id -> true).stream()
                    .filter(dome -> dome.subLevelId() == own).findFirst().orElseThrow(() -> new GameTestAssertException("the ship must have a shield")).body();
                // Worked out by hand for 12 blocks in a row with one on top of the last, so that no wrong oval is taken as the measure.
                helper.assertTrue(body.middle().distanceTo(new Vec3(-5.5, -0.5, 0.0)) < 0.5 && body.half().distanceTo(new Vec3(12.5, 6.9, 6.9)) < 0.5, "it must fit the ship, not be " + body);
                for (Arrow arrow : below) {
                    double gap = body.gap(SubLevelAdapter.asSeenFrom(level, projector, arrow.position()).subtract(Vec3.atCenterOf(projector)));
                    if (arrow.isRemoved()) {
                        Neutron.LOGGER.info("A turning ship's shield stopped an arrow {} blocks outside of it", gap);
                    }
                    helper.assertTrue(gap > -1.1 && (gap < 1.1 || !arrow.isRemoved()), "it must be stopped at the shield, not " + gap + " blocks outside of it");
                    arrow.discard();
                }
                helper.assertTrue(!aboard[0].isRemoved(), "a shot from aboard must leave the ship");
                helper.assertTrue(aboard(helper, level, ship[0]).strength() < seen[0] - 0.05f, "the arrow must cost strength, it is " + aboard(helper, level, ship[0]).strength());
                aboard[0].discard();
                SubLevelContainer.getContainer(level).removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
            }).thenSucceed();
    }

    /** One arrow flies through where the shield of a ship and that of the ground overlap. */
    @GameTest(template = "empty", batch = "shield_once", timeoutTicks = ROOM)
    public static void anArrowPaysAtOneShieldOnly(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(0, 120, 0));
        BlockPos dock = ground.east(4);
        ShieldProjectorBlockEntity[] onGround = new ShieldProjectorBlockEntity[1];
        float[] before = new float[1];
        ServerSubLevel[] ship = new ServerSubLevel[1];
        Arrow[] shot = new Arrow[1];
        ticking(helper, ground, 32).thenExecute(() -> {
            onGround[0] = powered(level, ground, BALANCED, 0.9f, 1);
            powered(level, dock, BALANCED, 0.9f, 1);
        }).thenExecuteAfter(3, () -> {
            ship[0] = SubLevelAssemblyHelper.assembleBlocks(level, dock, List.of(dock, dock.above()), new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX(), dock.getY() + 1, dock.getZ()));
        }).thenExecuteAfter(2, () -> {
            // From the west it meets the ground's shield first, and both within one tick.
            shot[0] = arrow(level, Vec3.atCenterOf(ground.above()).add(-9.0, 0.0, 0.0), new Vec3(8.0, 0.0, 0.0));
        }).thenExecuteAfter(2, () -> {
            float left = onGround[0].strength();
            float aboard = aboard(helper, level, ship[0]).strength();
            helper.assertTrue(shot[0].isRemoved(), "the arrow must be stopped");
            helper.assertTrue(left < 0.85f && aboard > 0.88f, "only the first shield must pay: the ground's has " + left + ", the ship's " + aboard);
            // From the east it is the ship's, though the ground's was there before it.
            before[0] = left;
            shot[0] = arrow(level, center(level, ship[0]).add(9.0, 0.0, 0.0), new Vec3(-8.0, 0.0, 0.0));
        }).thenExecuteAfter(2, () -> {
            float left = onGround[0].strength();
            float aboard = aboard(helper, level, ship[0]).strength();
            helper.assertTrue(shot[0].isRemoved(), "the second arrow must be stopped");
            helper.assertTrue(left > before[0] - 0.02f && aboard < 0.85f, "only the first shield must pay: the ground's had " + before[0] + " and has " + left + ", the ship's " + aboard);
            SubLevelContainer.getContainer(level).removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
            clear(level, ground);
        }).thenSucceed();
    }

    /** The blocks of a ship lie in a plot far away, and the explosion is in the world. */
    @GameTest(template = "empty", batch = "shield_ship_blast", timeoutTicks = ROOM)
    public static void anExplosionSparesWhatIsBehindTheShieldOfAShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 120, 0));
        ServerSubLevel[] built = new ServerSubLevel[1];
        ticking(helper, dock, 32).thenExecute(() -> {
            powered(level, dock, BALANCED, 0.9f, FULL_SPEED);
            for (int i = 1; i <= 9; i++) {
                level.setBlockAndUpdate(dock.above().east(i), Blocks.GLASS.defaultBlockState());
            }
        }).thenExecuteAfter(3, () -> {
            List<BlockPos> blocks = new ArrayList<>(List.of(dock));
            for (int i = 0; i <= 9; i++) {
                blocks.add(dock.above().east(i));
            }
            built[0] = SubLevelAssemblyHelper.assembleBlocks(level, dock, blocks, new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX() + 9, dock.getY() + 1, dock.getZ()));
        }).thenExecuteAfter(2, () -> { // in the tick that assembles it, no explosion finds its blocks
            ServerSubLevel ship = built[0];
            BlockPos projector = ship.getPlot().getCenterBlock().above();
            Vec3 middle = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(projector));
            ShieldBody[] body = new ShieldBody[1];
            NeutronSimManager.getInstance().shieldsNear(level, middle, middle, (id, found, seen) -> body[0] = new ShieldBody(found.middle().subtract(seen[0]), found.half()));
            // Beside the glass at the middle of the ship, one block outside of her shield.
            Vec3 blast = middle.add(body[0].middle()).add(0.0, 0.0, body[0].half().z + 1.0);
            BlockPos before = BlockPos.containing(blast.add(0.0, 0.0, 2.0));
            level.setBlockAndUpdate(before, Blocks.GLASS.defaultBlockState());
            // How far an explosion reaches is partly chance. With this power it always comes to the glass, unless the shield holds.
            Runnable explode = () -> level.explode(null, blast.x, blast.y, blast.z, 10.0f, Level.ExplosionInteraction.TNT);
            ShieldProjectorBlockEntity shield = aboard(helper, level, ship);
            explode.run();
            helper.assertTrue(!shield.isBroken() && level.getBlockState(projector.east(5)).is(Blocks.GLASS), "the block behind the ship's shield must stand, strength " + shield.strength());
            helper.assertTrue(level.getBlockState(before).isAir(), "the block before it must be gone");
            explode.run();
            helper.assertTrue(shield.isBroken() && level.getBlockState(projector.east(5)).is(Blocks.GLASS), "it must break and still swallow that blast, strength " + shield.strength());
            explode.run();
            helper.assertTrue(level.getBlockState(projector.east(5)).isAir(), "once it is broken it must protect nothing");
            SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
        }).thenSucceed();
    }

    /** What our own rounds ask before they fly: the shields on their way, on the ground and aboard, seen from their middles. */
    @GameTest(template = "empty", batch = "shield_near", timeoutTicks = ROOM)
    public static void aWayFindsTheShieldsOnTheGroundAndAboard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos ground = helper.absolutePos(new BlockPos(0, 120, 0));
        BlockPos dock = ground.east(30);
        ServerSubLevel[] ship = new ServerSubLevel[1];
        ticking(helper, ground, 48).thenExecute(() -> {
            powered(level, ground, BALANCED, 0.9f, 1);
            powered(level, dock, BALANCED, 0.9f, 1);
        }).thenExecuteAfter(3, () -> {
            ship[0] = SubLevelAssemblyHelper.assembleBlocks(level, dock, List.of(dock, dock.above()), new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX(), dock.getY() + 1, dock.getZ()));
        }).thenExecuteAfter(3, () -> {
            Vec3 start = Vec3.atCenterOf(ground.above()).add(-20.0, 0.0, 0.0);
            List<Vec3[]> found = new ArrayList<>();
            manager.shieldsNear(level, start, start.add(80.0, 0.0, 0.0), (shield, body, seen) -> found.add(seen));
            helper.assertTrue(found.size() == 2, "both must be found, not " + found.size());
            found.sort(Comparator.comparingDouble(seen -> -seen[0].x));
            Vec3[] first = found.getFirst();
            helper.assertTrue(first[0].distanceTo(new Vec3(-20.0, 0.0, 0.0)) < 1.0e-6 && first[first.length - 1].distanceTo(new Vec3(60.0, 0.0, 0.0)) < 1.0e-6, "the ground does not move: " + first[0]);
            // The ship falls: the way begins where it is seen from the middle of her two blocks as she lies now, and rises from there.
            Vec3[] second = found.getLast();
            Vec3 expected = start.subtract(center(level, ship[0]).add(0.0, -0.5, 0.0));
            helper.assertTrue(second[0].distanceTo(expected) < 1.0e-6, "seen from aboard it begins at " + second[0] + ", not " + expected);
            helper.assertTrue(second[second.length - 1].y > second[0].y, "the ship falls: " + second[0] + " to " + second[second.length - 1]);
            found.clear();
            manager.shieldsNear(level, start.add(0.0, 30.0, 0.0), start.add(80.0, 30.0, 0.0), (shield, body, seen) -> found.add(seen));
            helper.assertTrue(found.isEmpty(), "far above there is none");
            SubLevelContainer.getContainer(level).removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
            clear(level, ground);
        }).thenSucceed();
    }

    /** Whatever stands before a shield is hit first, and an arrow that already sticks in it is no shot. */
    @GameTest(template = "empty", batch = "shield_wall", timeoutTicks = ROOM)
    public static void aWallBeforeTheShieldTakesTheArrow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        Vec3 center = Vec3.atCenterOf(motor.above());
        BlockPos wall = motor.above().west(9);
        ShieldProjectorBlockEntity[] shield = new ShieldProjectorBlockEntity[1];
        Arrow[] shot = new Arrow[1];
        Pig[] pig = new Pig[1];
        float[] before = new float[1];
        ticking(helper, motor, 32).thenExecute(() -> {
            shield[0] = powered(level, motor, BALANCED, 0.5f, 0);
            level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
        }).thenExecuteAfter(2, () -> shot[0] = arrow(level, center.add(-10.5, 0.0, 0.0), new Vec3(4.0, 0.0, 0.0))).thenExecuteAfter(5, () -> {
            helper.assertTrue(!shot[0].isRemoved() && shot[0].getX() < wall.getX() + 0.1, "it must stick in the wall, it is at " + shot[0].position());
            helper.assertTrue(shield[0].quietSeconds() == 0.0f, "the shield must not have been hit");
            shot[0].discard();
            level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
            // The same with somebody in the way.
            pig[0] = pig(level, center.add(-9.5, -0.5, 0.0));
            before[0] = pig[0].getHealth();
            shot[0] = arrow(level, center.add(-11.5, 0.0, 0.0), new Vec3(4.0, 0.0, 0.0));
        }).thenExecuteAfter(3, () -> {
            helper.assertTrue(pig[0].getHealth() < before[0] && shield[0].quietSeconds() == 0.0f, "the pig must be hit and not the shield, health " + pig[0].getHealth());
            pig[0].discard();
            clear(level, motor);
        }).thenSucceed();
    }

    /**
     * An arrow that pierces flies on after the first it hits, within the same tick. The shield is the end of its way: who
     * stands before it is hit, who stands behind it is not. Once the shield is down both are.
     */
    @GameTest(template = "empty", batch = "shield_pierce", timeoutTicks = ROOM)
    public static void aPiercingArrowEndsAtTheShieldToo(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        Vec3 center = Vec3.atCenterOf(motor.above());
        ItemStack crossbow = piercing(level);
        ShieldProjectorBlockEntity[] shield = new ShieldProjectorBlockEntity[1];
        Arrow[] shot = new Arrow[1];
        Pig[] pigs = new Pig[2];
        float health = 10.0f;
        Runnable fire = () -> {
            pigs[0] = pig(level, center.add(-9.0, -0.5, 0.0));
            pigs[1] = pig(level, center.add(-6.0, -0.5, 0.0));
            shot[0] = new Arrow(level, center.x - 11.0, center.y, center.z, new ItemStack(Items.ARROW), crossbow);
            shot[0].setNoGravity(true);
            shot[0].setDeltaMovement(6.0, 0.0, 0.0);
            helper.assertTrue(shot[0].getPierceLevel() == 1, "it must pierce");
            level.addFreshEntity(shot[0]);
        };
        ticking(helper, motor, 32).thenExecute(() -> shield[0] = powered(level, motor, BALANCED, 0.9f, FULL_SPEED)).thenExecuteAfter(3, fire)
            .thenWaitUntil(() -> helper.assertTrue(pigs[0].getHealth() < health, "the one before the shield must be hit"))
            .thenExecute(() -> {
                double gap = shot[0].position().distanceTo(center);
                helper.assertTrue(!shot[0].isRemoved() && gap > 7.5 && gap < 7.6, "it must wait right before the shield, not " + gap + " from its middle");
                helper.assertTrue(pigs[1].getHealth() == health, "the one behind it must be spared, it has " + pigs[1].getHealth());
            }).thenExecuteAfter(2, () -> {
                helper.assertTrue(shot[0].isRemoved() && pigs[1].getHealth() == health, "the shield must stop it, and the one behind it has " + pigs[1].getHealth());
                helper.assertTrue(shield[0].strength() < 0.88f, "and pay for it, it has " + shield[0].strength());
                for (Pig pig : pigs) {
                    pig.discard();
                }
                // An empty one is no shield, though another one far away on the same ground is full.
                clear(level, motor);
                CompoundTag tuned = new CompoundTag();
                tuned.putInt("shield_type", BALANCED);
                projector(level, motor.above(), tuned);
                powered(level, motor.south(25), BALANCED, 0.9f, FULL_SPEED);
            }).thenExecuteAfter(3, fire).thenWaitUntil(() -> helper.assertTrue(pigs[1].getHealth() < health, "without a shield it must go through both"))
            .thenExecute(() -> {
                helper.assertTrue(pigs[0].getHealth() < health, "without a shield it must go through both");
                shot[0].discard();
                clear(level, motor);
                clear(level, motor.south(25));
                for (Pig pig : pigs) {
                    pig.discard();
                }
            }).thenSucceed();
    }

    /**
     * This one only grazes the shield: a hundredth of a block farther out it would pass. Who stands behind that place on its way is
     * spared, and the shield pays for it, though the arrow had to wait there for a tick.
     */
    @GameTest(template = "empty", batch = "shield_graze", timeoutTicks = ROOM)
    public static void aPiercingArrowThatGrazesTheShieldIsPaidForToo(GameTestHelper helper) {
        graze(helper, helper.absolutePos(new BlockPos(0, 60, 0)));
    }

    /** Where a float cannot tell the halves of a block apart, and where chunks end between the arrow's start, the pigs and the shield. */
    @GameTest(template = "empty", batch = "shield_graze_far", timeoutTicks = ROOM)
    public static void aPiercingArrowGrazesAShieldFarFromTheMiddleOfTheWorld(GameTestHelper helper) {
        graze(helper, new BlockPos(3_423_876, helper.absolutePos(BlockPos.ZERO).getY() + 60, -6_024_294));
    }

    /** Close to the border of the world. */
    @GameTest(template = "empty", batch = "shield_graze_edge", timeoutTicks = ROOM)
    public static void aPiercingArrowGrazesAShieldAtTheEdgeOfTheWorld(GameTestHelper helper) {
        graze(helper, new BlockPos(-29_900_003, helper.absolutePos(BlockPos.ZERO).getY() + 60, 29_900_009));
    }

    private static void graze(GameTestHelper helper, BlockPos motor) {
        ServerLevel level = helper.getLevel();
        Vec3 graze = Vec3.atCenterOf(motor.above()).add(0.0, 0.0, 7.49);
        ItemStack crossbow = piercing(level);
        ShieldProjectorBlockEntity[] shield = new ShieldProjectorBlockEntity[1];
        Arrow[] shot = new Arrow[1];
        Pig[] pigs = new Pig[2];
        float[] before = new float[1];
        ticking(helper, motor, 32).thenExecute(() -> shield[0] = powered(level, motor, BALANCED, 0.9f, FULL_SPEED)).thenExecuteAfter(3, () -> {
            pigs[0] = pig(level, graze.add(-3.0, -0.5, 0.0));
            pigs[1] = pig(level, graze.add(2.5, -0.5, 0.0));
            shot[0] = new Arrow(level, graze.x - 5.0, graze.y, graze.z, new ItemStack(Items.ARROW), crossbow);
            shot[0].setNoGravity(true);
            shot[0].setDeltaMovement(8.0, 0.0, 0.0);
            before[0] = shield[0].strength();
            level.addFreshEntity(shot[0]);
        }).thenWaitUntil(() -> helper.assertTrue(pigs[0].getHealth() < 10.0f, "the one before the shield must be hit")).thenExecuteAfter(2, () -> {
            helper.assertTrue(pigs[1].getHealth() == 10.0f, "the one behind it must be spared, it has " + pigs[1].getHealth());
            helper.assertTrue(shot[0].isRemoved(), "the shield must stop it, it is at " + shot[0].position().subtract(graze));
            helper.assertTrue(shield[0].quietSeconds() > 2.0f && shield[0].strength() < before[0], "and pay for it: it had " + before[0] + " and has " + shield[0].strength());
            for (Pig pig : pigs) {
                pig.discard();
            }
            clear(level, motor);
        }).thenSucceed();
    }

    private static ItemStack piercing(ServerLevel level) {
        ItemStack crossbow = new ItemStack(Items.CROSSBOW);
        crossbow.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PIERCING), 1);
        return crossbow;
    }

    /** With all places taken a projector waits. When one goes it gets the place, and who stands there already sees it. */
    @GameTest(template = "empty", batch = "shield_full", timeoutTicks = 1200)
    public static void aShieldThatGetsAPlaceLaterIsSeen(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos corner = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> all = new ArrayList<>();
        int[] newest = new int[1];
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(level);
        player.setNoGravity(true);
        player.setPos(Vec3.atCenterOf(corner));
        PUT_BACK.add(() -> level.getServer().getPlayerList().remove(player));
        SubLevelGameTests.ClientReplay client = new SubLevelGameTests.ClientReplay(helper, player);
        ticking(helper, corner, 48).thenExecute(() -> fill(level, corner, all, NeutronShieldsPayload.MAX_SHIELDS - manager.trackedShieldCount() + 2)).thenWaitUntil(() -> {
            client.replay();
            helper.assertTrue(client.domes.size() == NeutronShieldsPayload.MAX_SHIELDS, "all that have a place must be seen, not " + client.domes.size());
        }).thenExecute(() -> {
            ShieldProjectorBlockEntity last = (ShieldProjectorBlockEntity) level.getBlockEntity(all.getLast());
            helper.assertTrue(manager.isShieldRefused(last) && manager.isShieldRefused((ShieldProjectorBlockEntity) level.getBlockEntity(all.get(all.size() - 2))), "the last two must wait");
            newest[0] = client.domes.stream().mapToInt(NeutronShieldsPayload.Dome::id).max().orElseThrow();
            last.setShieldType(BALANCED); // who has something to tell does not come before who waited longer
            level.setBlock(all.getFirst(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }).thenExecuteAfter(5, () -> {
            client.replay();
            helper.assertTrue(!manager.isShieldRefused((ShieldProjectorBlockEntity) level.getBlockEntity(all.get(all.size() - 2))), "the first that waits must get the free place");
            helper.assertTrue(manager.isShieldRefused((ShieldProjectorBlockEntity) level.getBlockEntity(all.getLast())), "the last one must still wait");
            // Numbers go up, and neither of the two ever had a place before.
            helper.assertTrue(client.domes.stream().anyMatch(dome -> dome.id() > newest[0]), "and be seen by who is there");
            helper.assertTrue(client.domes.size() == NeutronShieldsPayload.MAX_SHIELDS, "the removed one must be gone: " + client.domes.size());
            level.setBlock(all.get(1), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }).thenExecuteAfter(5, () -> {
            client.replay();
            helper.assertTrue(!manager.isShieldRefused((ShieldProjectorBlockEntity) level.getBlockEntity(all.getLast())), "then it is the turn of the last one");
            helper.assertTrue(client.domes.size() == NeutronShieldsPayload.MAX_SHIELDS, "and it must be seen: " + client.domes.size());
        }).thenSucceed();
    }

    /** What the tests that take all places leave behind. It goes when their batch ends, also when they fail, or every later shield would wait. */
    private static final List<Runnable> PUT_BACK = new ArrayList<>();

    @AfterBatch(batch = "shield_full")
    public static void putBack(ServerLevel level) {
        PUT_BACK.forEach(Runnable::run);
        PUT_BACK.clear();
    }

    @AfterBatch(batch = "shield_full_ship")
    public static void putBackTheShip(ServerLevel level) {
        putBack(level);
    }

    private static void fill(ServerLevel level, BlockPos corner, List<BlockPos> all, int count) {
        PUT_BACK.add(() -> all.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
        CompoundTag tuned = new CompoundTag();
        tuned.putInt("shield_type", BALANCED);
        while (all.size() < count) {
            BlockPos at = corner.offset(all.size() % 32, 2 * (all.size() / 1024), all.size() / 32 % 32);
            projector(level, at, tuned);
            all.add(at);
        }
    }

    /** The first projector of a ship gets its crystal when no place is left. Until that is known and after it the second one holds. */
    @GameTest(template = "empty", batch = "shield_full_ship", timeoutTicks = 1200)
    public static void aProjectorWithoutAPlaceDoesNotHideOneThatStands(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos corner = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos dock = corner.above(60);
        List<BlockPos> all = new ArrayList<>();
        ServerSubLevel[] ship = new ServerSubLevel[1];
        ticking(helper, corner, 48).thenExecute(() -> {
            projector(level, dock, new CompoundTag());
            powered(level, dock.offset(3, -1, 0), BALANCED, 0.9f, 1);
            level.setBlockAndUpdate(dock.east(), Blocks.IRON_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(dock.east(2), Blocks.IRON_BLOCK.defaultBlockState());
            ship[0] = SubLevelAssemblyHelper.assembleBlocks(level, dock, List.of(dock, dock.east(), dock.east(2), dock.offset(3, -1, 0), dock.east(3)),
                new BoundingBox3i(dock.getX(), dock.getY() - 1, dock.getZ(), dock.getX() + 3, dock.getY(), dock.getZ()));
            PUT_BACK.add(() -> SubLevelContainer.getContainer(level).removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED));
        }).thenExecuteAfter(3, () -> { // by now her projectors are known
            // The untuned one is not counted and takes no place yet, and one of these has to wait.
            fill(level, corner, all, NeutronShieldsPayload.MAX_SHIELDS - manager.trackedShieldCount() + 1);
        }).thenExecuteAfter(5, () -> {
            BlockPos first = ship[0].getPlot().getCenterBlock();
            ShieldProjectorBlockEntity second = (ShieldProjectorBlockEntity) level.getBlockEntity(first.east(3));
            helper.assertTrue(manager.isShieldRefused((ShieldProjectorBlockEntity) level.getBlockEntity(all.getLast())) && !manager.isShieldRefused(second), "no place must be left, and the second must have one");
            Vec3 middle = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(first));
            charge(level, first);
            ShieldBody[] body = new ShieldBody[1];
            int[] asked = new int[1];
            manager.shieldsNear(level, middle, middle, (id, found, seen) -> {
                asked[0]++;
                body[0] = new ShieldBody(found.middle().subtract(seen[0]), found.half());
            });
            helper.assertTrue(asked[0] == 1, "one of them must be asked, not " + asked[0]);
            Vec3 blast = middle.add(body[0].middle()).add(0.0, 0.0, body[0].half().z + 1.0);
            float before = second.strength();
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            float after = second.strength();
            helper.assertTrue(after < before - 0.05f, "it must hold before the first is refused: " + before + ", then " + after);
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            helper.assertTrue(second.strength() < after - 0.05f, "and after that: " + after + ", then " + second.strength());
            // Two places become free, for the one that waited longer and for the first projector. It holds from that moment on.
            ShieldProjectorBlockEntity alone = (ShieldProjectorBlockEntity) level.getBlockEntity(first);
            helper.assertTrue(manager.isShieldRefused(alone) && alone.strength() > 0.8f, "the first must wait, charged with " + alone.strength());
            level.removeBlock(first.east(3), false);
            level.removeBlock(all.getFirst(), false);
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            helper.assertTrue(alone.strength() < 0.85f, "it must hold as soon as there is a place: " + alone.strength());
        }).thenSucceed();
    }

    /** Gives a projector without a crystal a charge and then the crystal. */
    private static void charge(ServerLevel level, BlockPos at) {
        CompoundTag charged = new CompoundTag();
        charged.putFloat("shield_strength", 0.9f);
        ShieldProjectorBlockEntity projector = (ShieldProjectorBlockEntity) level.getBlockEntity(at);
        projector.loadCustomOnly(charged, level.registryAccess());
        projector.setShieldType(BALANCED);
    }

    /** A ship 19 blocks long, with a projector on its middle that has no crystal yet. */
    private static ServerSubLevel untuned(ServerLevel level, BlockPos dock) {
        projector(level, dock, new CompoundTag());
        List<BlockPos> blocks = new ArrayList<>(List.of(dock));
        for (int x = -9; x <= 9; x++) {
            level.setBlock(dock.offset(x, -1, 0), Blocks.IRON_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
            blocks.add(dock.offset(x, -1, 0));
        }
        return SubLevelAssemblyHelper.assembleBlocks(level, dock, blocks, new BoundingBox3i(dock.getX() - 9, dock.getY() - 1, dock.getZ(), dock.getX() + 9, dock.getY(), dock.getZ()));
    }

    /** What happens between a ship's first crystal and the next look at her already meets the oval round her, whoever else is asked first. */
    @GameTest(template = "empty", batch = "shield_first_tick", timeoutTicks = ROOM)
    public static void aShipHasHerShieldFromTheFirstMoment(GameTestHelper helper) {
        firstMoment(helper, true);
    }

    @GameTest(template = "empty", batch = "shield_first_tick_after", timeoutTicks = ROOM)
    public static void aShipHasHerShieldFromTheFirstMomentAfterAnother(GameTestHelper helper) {
        firstMoment(helper, false);
    }

    /** @param groundFirst whether the shield on the ground was there before the ship */
    private static void firstMoment(GameTestHelper helper, boolean groundFirst) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 120, 0));
        BlockPos ground = dock.offset(27, -1, 0);
        ServerSubLevel[] ship = new ServerSubLevel[1];
        ticking(helper, dock, 48).thenExecute(() -> {
            if (groundFirst) {
                powered(level, ground, BALANCED, 0.9f, 1);
            }
            ship[0] = untuned(level, dock);
        }).thenExecuteAfter(3, () -> {
            ShieldProjectorBlockEntity other = groundFirst ? (ShieldProjectorBlockEntity) level.getBlockEntity(ground.above()) : powered(level, ground, BALANCED, 0.9f, 1);
            BlockPos first = ship[0].getPlot().getCenterBlock();
            Vec3 middle = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(first));
            charge(level, first);
            // Too far away for the ball that a projector makes on the ground, and near the oval round her.
            Vec3 blast = middle.add(18.0, 0.0, 0.0);
            float before = other.strength();
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.NONE);
            ShieldProjectorBlockEntity hers = (ShieldProjectorBlockEntity) level.getBlockEntity(first);
            helper.assertTrue(hers.strength() < 0.88f && other.strength() < before - 0.02f, "both must pay, she has " + hers.strength() + " and the other " + other.strength() + " of " + before);
            SubLevelContainer.getContainer(level).removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
            clear(level, ground);
        }).thenSucceed();
    }

    /** An arrow that is shot before the next look at a new ship does not get in on its first bit of way. */
    @GameTest(template = "empty", batch = "shield_first_arrow", timeoutTicks = ROOM)
    public static void anArrowWaitsForTheShieldOfANewShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 120, 0));
        ServerSubLevel[] ship = new ServerSubLevel[1];
        ticking(helper, dock, 48).thenExecute(() -> {
            ship[0] = untuned(level, dock);
        }).thenExecuteAfter(3, () -> {
            BlockPos first = ship[0].getPlot().getCenterBlock();
            Vec3 middle = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(first));
            Arrow early = arrow(level, middle.add(16.0, 0.0, 0.0), new Vec3(-4.0, 0.0, 0.0));
            EntityTickEvent.Pre without = new EntityTickEvent.Pre(early);
            NeutronSimManager.getInstance().onEntityTickPre(without);
            helper.assertTrue(!without.isCanceled(), "nothing holds it while there is no shield");
            charge(level, first);
            EntityTickEvent.Pre with = new EntityTickEvent.Pre(early);
            NeutronSimManager.getInstance().onEntityTickPre(with);
            helper.assertTrue(with.isCanceled(), "it must wait for the next look");
            early.discard();
            SubLevelContainer.getContainer(level).removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
        }).thenSucceed();
    }

    /** A dispenser fires after this tick's look at what flies, right before the shield. */
    @GameTest(template = "empty", batch = "shield_dispenser", timeoutTicks = ROOM)
    public static void theFirstBitOfAFlightCountsToo(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos dispenser = motor.above().west(9);
        ShieldProjectorBlockEntity[] shield = new ShieldProjectorBlockEntity[1];
        ticking(helper, motor, 32).thenExecute(() -> shield[0] = powered(level, motor, BALANCED, 0.9f, 0)).thenExecuteAfter(2, () -> {
            level.setBlockAndUpdate(dispenser, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST));
            ((DispenserBlockEntity) level.getBlockEntity(dispenser)).setItem(0, new ItemStack(Items.ARROW));
            level.setBlockAndUpdate(dispenser.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        }).thenExecuteAfter(10, () -> {
            helper.assertTrue(((DispenserBlockEntity) level.getBlockEntity(dispenser)).isEmpty(), "it must have fired");
            helper.assertTrue(level.getEntitiesOfClass(AbstractArrow.class, new AABB(motor).inflate(12.0)).isEmpty(), "the arrow must be stopped");
            helper.assertTrue(shield[0].quietSeconds() > 2.0f, "the shield must have been hit");
            level.setBlockAndUpdate(dispenser.west(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(dispenser, Blocks.AIR.defaultBlockState());
            clear(level, motor);
        }).thenSucceed();
    }

    /** What happened to projectors counts for the very next hit, without a tick between them. */
    @GameTest(template = "empty", batch = "shield_order", timeoutTicks = ROOM)
    public static void aProjectorCountsFromTheMomentItIsThereUntilItIsGone(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        Vec3 blast = Vec3.atCenterOf(motor.above()).add(8.5, 0.0, 0.0);
        BlockPos glass = motor.above().east(6);
        ticking(helper, motor, 32).thenExecuteAfter(1, () -> {
            for (int round = 0; round < 3; round++) {
                level.setBlockAndUpdate(glass, Blocks.GLASS.defaultBlockState());
                ShieldProjectorBlockEntity shield = powered(level, motor, BALANCED, 1.0f, FULL_SPEED);
                level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
                helper.assertTrue(level.getBlockState(glass).is(Blocks.GLASS) && shield.strength() < 0.8f, "a loaded shield must stop the first blast, it has " + shield.strength());
                clear(level, motor);
                level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
                helper.assertTrue(level.getBlockState(glass).isAir(), "a removed one must stop nothing");
            }
        }).thenSucceed();
    }

    /** A hit too weak to be seen still costs its strength and its wait, however soon the block is saved. */
    @GameTest(template = "empty", batch = "shield_exact", timeoutTicks = ROOM)
    public static void aHitNobodySeesIsSaved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        Vec3 center = Vec3.atCenterOf(motor.above());
        ShieldProjectorBlockEntity[] shield = new ShieldProjectorBlockEntity[1];
        float[] left = new float[1];
        ticking(helper, motor, 32).thenExecute(() -> shield[0] = powered(level, motor, BALANCED, 1.0f, FULL_SPEED)).thenExecuteAfter(5, () -> {
            level.explode(null, center.x + 8.0, center.y, center.z, 0.4f, Level.ExplosionInteraction.NONE);
            // Saved before anybody asks for its strength, or that would do the work.
            CompoundTag saved = shield[0].saveWithoutMetadata(level.registryAccess());
            left[0] = shield[0].strength();
            helper.assertTrue(left[0] < 1.0f && left[0] > 0.97f, "less than a step, it has " + left[0]);
            helper.assertTrue(saved.getFloat("shield_strength") == shield[0].strengthPoints() && saved.getFloat("shield_full_strength") == 600.0f && saved.getFloat("shield_quiet_seconds") == 3.0f, "the save must hold it exactly: " + saved);
            clear(level, motor);
            motor(level, motor, FULL_SPEED);
            shield[0] = projector(level, motor.above(), saved);
        }).thenExecuteAfter(30, () -> {
            // It may fade for a moment until the motor turns.
            helper.assertTrue(shield[0].strength() <= left[0] && shield[0].strength() > left[0] - 0.01f, "it must still wait, it went from " + left[0] + " to " + shield[0].strength());
            helper.assertTrue(Math.abs(shield[0].quietSeconds() - 1.5f) < 0.11f, "half of the wait is over, not " + shield[0].quietSeconds());
            clear(level, motor);
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "shield_fireball", timeoutTicks = ROOM)
    public static void aFireballDoesNotReachWhoIsBehindTheShield(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        Vec3 center = Vec3.atCenterOf(motor.above());
        ShieldProjectorBlockEntity[] shield = new ShieldProjectorBlockEntity[1];
        Pig[] pig = new Pig[1];
        ticking(helper, motor, 32).thenExecute(() -> {
            shield[0] = powered(level, motor, BALANCED, 1.0f, 1);
            pig[0] = pig(level, center.add(-6.0, 0.0, 0.0));
        }).thenExecuteAfter(2, () -> {
            LargeFireball ball = new LargeFireball(EntityType.FIREBALL, level);
            ball.setPos(center.add(-11.0, 0.3, 0.0));
            ball.setDeltaMovement(new Vec3(1.5, 0.0, 0.0));
            level.addFreshEntity(ball);
        }).thenExecuteAfter(6, () -> {
            helper.assertTrue(level.getEntitiesOfClass(LargeFireball.class, new AABB(motor).inflate(16.0)).isEmpty(), "the fireball must be gone");
            helper.assertTrue(pig[0].isAlive() && pig[0].getHealth() == pig[0].getMaxHealth(), "nobody behind the shield must be hurt");
            assertShare(helper, shield[0], 1.0f - 21.0f * 4.0f * 0.95f / 600.0f, 0.01f, "after a fireball and its explosion");
            // A blast beside the shield spares the pig as well, but not one outside.
            Pig outside = pig(level, center.add(-10.5, 0.0, 0.0));
            level.explode(null, center.x - 8.6, center.y, center.z, 3.0f, Level.ExplosionInteraction.NONE);
            helper.assertTrue(pig[0].getHealth() == pig[0].getMaxHealth() && outside.getHealth() < outside.getMaxHealth(), "only who is outside must be hurt");
            pig[0].discard();
            outside.discard();
            clear(level, motor);
        }).thenSucceed();
    }

    /**
     * {@code just shield-timing} sets this, with the machine to itself: then the milliseconds of D-062 count too. Every other
     * run only goes by what shields take beside Minecraft's own work.
     */
    private static final boolean TIMING = Boolean.getBoolean("neutron.shieldTiming");
    private static final int WARM_UP = 3;
    private static final int RUNS = 15;
    /** For what shields do at a thousand explosions, D-062: in the middle of the runs, and in the worst. */
    private static final long MIDDLE_MICROS = 5_000L;
    private static final long WORST_MICROS = 10_000L;
    private static final int MOST_EXCLUDED = 3;

    /**
     * What shields took at a thousand explosions, every explosion at which they alone took over a millisecond, by its number, and
     * what Minecraft took for the same explosions. All of it is the processor time of the server's thread, which does all this work.
     */
    record Timing(long micros, Map<Integer, Long> slow, long minecraft) {
        /** What shields took for every thousand microseconds that Minecraft took for the same explosions. */
        double share() {
            return 1000.0 * micros / minecraft;
        }
    }

    /**
     * The runs over the limit that do not count, because of single outliers: without its slow explosions the run is within the
     * limit, and each of them is at a place in the row where none of the other runs had a slow one. What is slow by our own
     * work is slow there again, and then no other outlier beside it excuses the run.
     */
    static List<Timing> excluded(List<Timing> runs) {
        return runs.stream().filter(run -> run.micros > WORST_MICROS
            && run.micros - run.slow.values().stream().mapToLong(Long::longValue).sum() <= WORST_MICROS
            && run.slow.keySet().stream().allMatch(number -> runs.stream().filter(other -> other.slow.containsKey(number)).count() == 1)).toList();
    }

    /** What is wrong with these times, or null. */
    static @Nullable String tooSlow(List<Timing> runs) {
        long middle = runs.stream().mapToLong(Timing::micros).sorted().toArray()[runs.size() / 2];
        List<Timing> excluded = excluded(runs);
        long worst = runs.stream().filter(run -> !excluded.contains(run)).mapToLong(Timing::micros).max().orElse(0L);
        if (middle > MIDDLE_MICROS) {
            return "the middle is " + middle + " us";
        }
        if (worst > WORST_MICROS) {
            return "the worst that counts is " + worst + " us";
        }
        return excluded.size() > MOST_EXCLUDED ? excluded.size() + " runs with single outliers are too many to exclude" : null;
    }

    /** What shields take for every thousand microseconds of Minecraft's, in the middle of the runs. */
    static double middleShare(List<Timing> runs) {
        return runs.stream().mapToDouble(Timing::share).sorted().toArray()[runs.size() / 2];
    }

    private static String shares(List<Timing> runs) {
        return runs.stream().map(Timing::share).sorted().map(share -> String.format("%.2f", share)).collect(Collectors.joining(" "));
    }

    private static String describe(List<Timing> runs) {
        return runs.isEmpty() ? "none" : runs.stream().map(run -> run.micros + (run.slow.isEmpty() ? "" : " (slow: " + new TreeMap<>(run.slow) + ")")).collect(Collectors.joining(", "));
    }

    /**
     * So many microseconds shields may take for every thousand of Minecraft's, see {@link #middleShare}: one percent. Measured on
     * 2026-12-22: 0.7 to 3.2, the most on a machine that was full, where the same code takes up to twice as long. Whether shields
     * do more than before is not a question of time, but of {@link ExplosionMeter.Work}.
     */
    private static final double MOST_SHARE = 10.0;

    /**
     * Where a thousand explosions go off, and what shields do there: exactly that, but for blocks, which Minecraft picks by
     * chance. In 18 runs their number was less than one in a hundred off, and three are allowed.
     */
    private record Chain(String where, Vec3 fromMiddle, boolean four, ExplosionMeter.Work work) {
        boolean isAsPlanned(ExplosionMeter.Work done) {
            return done.looks() == work.looks() && done.asked() == work.asked() && done.calls() == work.calls()
                && Math.abs(done.blocks() - work.blocks()) <= work.blocks() * 3 / 100;
        }
    }

    /** So far from a shield that it is still asked each time, and holds. */
    private static final Vec3 EDGE = new Vec3(-7.5 - 7.99, 0.0, 0.0);
    private static final ExplosionMeter.Work AT_THE_EDGE = new ExplosionMeter.Work(1000, 1000, 1000, 0);

    /**
     * What shields cost at a thousand explosions in one tick, those that had nothing to ask included: beside four shields
     * that soon break; in the middle of four; so far off that the shield holds and nearly every one asks; and a little
     * nearer, where it lasts longest while every explosion still reaches blocks behind it.
     *
     * <p>An explosion looks at every shield that is loaded, and blocks of other tests may be loaded anywhere in the world. So only
     * looks at the test's own shields count, and one that is none of them stands by all the time.
     */
    @GameTest(template = "empty", batch = "shield_tnt", timeoutTicks = 2600)
    public static void aThousandExplosionsInOneTick(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> motors = List.of(motor, motor.east(3), motor.south(3), motor.east(3).south(3));
        BlockPos stranger = motor.east(28);
        NeutronSimManager manager = NeutronSimManager.getInstance();
        GameTestSequence steps = ticking(helper, motor, 32).thenExecute(() -> powered(level, stranger, BALANCED, 1.0f, FULL_SPEED));
        List<String> slow = new ArrayList<>();
        for (Chain chain : List.of(
            new Chain("beside four", new Vec3(-9.0, 0.0, 0.0), true, new ExplosionMeter.Work(4000, 23, 8, 9040)),
            new Chain("in the middle of four", new Vec3(1.5, 1.5, 1.5), true, new ExplosionMeter.Work(4000, 0, 0, 0)),
            new Chain("at the edge of its reach", EDGE, false, AT_THE_EDGE),
            new Chain("just near enough to reach behind it", new Vec3(-7.5 - 7.79, 0.0, 0.0), false, new ExplosionMeter.Work(1000, 106, 106, 121_000))
        )) {
            List<Timing> runs = new ArrayList<>();
            List<ExplosionMeter.Work> done = new ArrayList<>();
            for (int run = -WARM_UP; run < RUNS; run++) {
                int at = run;
                steps.thenExecute(() -> {
                    for (BlockPos one : chain.four ? motors : List.of(motor)) {
                        powered(level, one, BALANCED, 1.0f, FULL_SPEED);
                    }
                }).thenExecuteAfter(2, () -> {
                    Vec3 middle = Vec3.atCenterOf(motor.above()).add(chain.fromMiddle);
                    ExplosionMeter.Result took = manager.measureExplosions(() -> {
                        for (int i = 0; i < 1000; i++) {
                            level.explode(null, middle.x, middle.y, middle.z, 4.0f, Level.ExplosionInteraction.NONE);
                        }
                    });
                    done.add(ownWork(level, motors, middle, took.work()));
                    if (at >= 0) {
                        runs.add(new Timing(took.shields(), took.slow(), took.all() - took.shields()));
                    }
                }).thenIdle(1);
            }
            steps.thenExecute(() -> {
                String all = describe(runs);
                Neutron.LOGGER.info("1000 explosions {}: {}; for 1000 us of Minecraft shields took {} us in the middle, of {}; the limit is {}",
                    chain.where, done.getLast(), String.format("%.2f", middleShare(runs)), shares(runs), MOST_SHARE);
                Neutron.LOGGER.info("1000 explosions {}: shields took, in us: {}; excluded single outliers: {}; Minecraft took, in ms: {}",
                    chain.where, all, describe(excluded(runs)), runs.stream().map(run -> run.minecraft / 1000L).sorted().toList());
                IntSummaryStatistics blocks = done.stream().mapToInt(ExplosionMeter.Work::blocks).summaryStatistics();
                Neutron.LOGGER.info("1000 explosions {}: {} to {} blocks compared in {} runs", chain.where, blocks.getMin(), blocks.getMax(), blocks.getCount());
                done.stream().filter(work -> !chain.isAsPlanned(work)).findFirst().ifPresent(work ->
                    slow.add(chain.where + ": shields did " + work + ", planned are " + chain.work));
                if (middleShare(runs) > MOST_SHARE) {
                    slow.add(chain.where + ": more than " + MOST_SHARE + " us for 1000 us of Minecraft: " + shares(runs));
                }
                if (TIMING && tooSlow(runs) instanceof String why) {
                    slow.add(chain.where + ": " + why + ": " + all);
                }
            });
        }
        // Work that is done twice has to be noticed, although it changes nothing. One shield is enough for that.
        Vec3 there = Vec3.atCenterOf(motor.above()).add(EDGE);
        Map<String, Runnable> faults = new TreeMap<>(Map.of(
            "nothing", () -> {},
            "the search for shields", () -> manager.shieldsNear(level, there, there, (shield, body, seen) -> {}),
            "the call into Rust", () -> manager.bridge().sendShieldsNow() // with no question in it
        ));
        faults.forEach((fault, twice) -> steps.thenExecute(() -> powered(level, motor, BALANCED, 1.0f, FULL_SPEED)).thenExecuteAfter(2, () -> {
            ExplosionMeter.Work done = ownWork(level, motors, there, manager.measureExplosions(() -> {
                for (int i = 0; i < 1000; i++) {
                    level.explode(null, there.x, there.y, there.z, 4.0f, Level.ExplosionInteraction.NONE);
                    twice.run();
                }
            }).work());
            if (new Chain(fault, EDGE, false, AT_THE_EDGE).isAsPlanned(done) != fault.equals("nothing")) {
                slow.add("done twice: " + fault + ", and counted: " + done);
            }
        }).thenIdle(1));
        steps.thenExecute(() -> clear(level, stranger)).thenExecute(() -> helper.assertTrue(slow.isEmpty(), "shields do too much or take too long: " + slow)).thenSucceed();
    }

    /**
     * What a thousand explosions made shields do, without the looks at shields of others. Those are counted in the same tick, after
     * the test's own are gone, so none can come or go in between.
     */
    private static ExplosionMeter.Work ownWork(ServerLevel level, List<BlockPos> own, Vec3 at, ExplosionMeter.Work all) {
        own.forEach(motor -> clear(level, motor));
        int others = NeutronSimManager.getInstance().measureExplosions(() -> level.explode(null, at.x, at.y, at.z, 4.0f, Level.ExplosionInteraction.NONE)).work().looks();
        return new ExplosionMeter.Work(all.looks() - 1000 * others, all.asked(), all.calls(), all.blocks());
    }

    @GameTest(template = "empty", batch = "shield_power", timeoutTicks = ROOM)
    public static void powerAndHelpersDecideHowFastItRecharges(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos plain = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos helped = plain.east(40);
        BlockPos idle = plain.east(80);
        ShieldProjectorBlockEntity[] shields = new ShieldProjectorBlockEntity[3];
        BlockPos beside = helped.above(2);
        float[] before = new float[2];
        ticking(helper, helped, 64).thenExecute(() -> { // not before, or one of them may be full before the end
            shields[0] = powered(level, plain, BALANCED, 0.3f, FULL_SPEED);
            shields[1] = powered(level, helped, BALANCED, 0.3f, FULL_SPEED);
            shields[2] = powered(level, idle, BALANCED, 0.3f, 0);
            // Any block may help; this one stands beside the second projector.
            level.setBlockAndUpdate(beside, Blocks.CHEST.defaultBlockState());
            NeutronSimManager.getInstance().reportShieldBonus(level.getBlockEntity(beside), 50.0f);
        }).thenExecuteAfter(3, () -> {
            before[0] = shields[0].strength();
            before[1] = shields[1].strength();
        }).thenExecuteAfter(200, () -> {
            float gained = shields[0].strength() - before[0];
            float gainedMore = shields[1].strength() - before[1];
            Neutron.LOGGER.info("Recharged in 200 ticks: {} alone, {} with help; {} is left without power", gained, gainedMore, shields[2].strength());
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
    @GameTest(template = "empty", batch = "shield_saved", timeoutTicks = ROOM)
    public static void aBrokenShieldStaysBrokenWhenItIsLoadedAgain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos motor = helper.absolutePos(new BlockPos(0, 60, 0));
        ShieldProjectorBlockEntity shield = powered(level, motor, BALANCED, 0.2f, FULL_SPEED);
        helper.startSequence().thenExecuteAfter(3, () -> {
            Vec3 center = Vec3.atCenterOf(motor.above());
            level.explode(null, center.x + 8.5, center.y, center.z, 4.0f, Level.ExplosionInteraction.NONE);
            helper.assertTrue(shield.isBroken() && shield.charge().step() == NeutronShieldsPayload.STEP_BROKEN, "it must break");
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

    /**
     * Arrows and motors stand still where chunks do not tick, and a test's own chunks are few. All that are asked for here must
     * tick before the test goes on, as each comes when it is loaded.
     */
    static GameTestSequence ticking(GameTestHelper helper, BlockPos around, int reach) {
        ServerLevel level = helper.getLevel();
        ChunkPos middle = new ChunkPos(around);
        List<ChunkPos> chunks = ChunkPos.rangeClosed(middle, reach / 16).toList();
        chunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, true));
        return helper.startSequence().thenWaitUntil(() -> {
            for (ChunkPos chunk : chunks) {
                helper.assertTrue(level.isPositionEntityTicking(chunk.getMiddleBlockPosition(around.getY())), "chunk " + chunk + " must tick");
            }
        });
    }

    static ShieldProjectorBlockEntity powered(ServerLevel level, BlockPos motor, int type, float strength, int speed) {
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

    static ShieldProjectorBlockEntity projector(ServerLevel level, BlockPos pos, CompoundTag saved) {
        level.setBlock(pos, CombatBlocks.SHIELD_PROJECTOR.get().defaultBlockState(), Block.UPDATE_ALL);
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

    private static Pig pig(ServerLevel level, Vec3 at) {
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setPos(at);
        pig.setNoGravity(true);
        pig.setNoAi(true);
        level.addFreshEntity(pig);
        return pig;
    }

    private static void clear(ServerLevel level, BlockPos motor) {
        level.setBlock(motor.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(motor, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
    }

    private static void assertShare(GameTestHelper helper, ShieldProjectorBlockEntity shield, float expected, float tolerance, String when) {
        helper.assertTrue(Math.abs(shield.strength() - expected) <= tolerance, "strength " + when + " is " + shield.strength() + ", expected " + expected);
    }
}
