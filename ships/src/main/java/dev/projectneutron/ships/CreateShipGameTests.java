package dev.projectneutron.ships;

import com.simibubi.create.AllItems;
import dev.projectneutron.neutron.gametest.Awake;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Machines run, stop, save and stay contained while the ship moves. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CreateShipGameTests {
    private static int launched;
    private static double firstLane;

    private CreateShipGameTests() {}

    static ServerShip launch(GameTestHelper helper) {
        // Each ship has a lane of its own. Tests stand closer together than a ship is wide, and what falls off one ship
        // would land on the next. All lanes are in sight of all tests.
        Vec3 here = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO));
        if (launched == 0) {
            firstLane = here.z - 64;
        }
        Vec3 start = new Vec3(here.x, here.y + 40 + 24 * (launched % 8), firstLane + 32 * (launched / 8));
        launched++;
        Awake.land(helper, BlockPos.containing(start), 80); // the lanes keep their place, wherever this test stands
        return FixedPath.launch(helper.getLevel().dimension(), start, DemoDeck.SIZE);
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void shipMachinesRunWhileMoving(GameTestHelper helper) {
        ServerShip ship = launch(helper);
        DemoDeck deck = DemoDeck.on(ship).build();
        Vec3 from = ship.pose().position();
        long startTick = helper.getTick();
        helper.succeedWhen(() -> {
            helper.assertTrue(Math.abs(deck.speed(DemoDeck.COG)) == DemoDeck.MOTOR_SPEED, "cog speed " + deck.speed(DemoDeck.COG));
            helper.assertTrue(deck.water(DemoDeck.TARGET_TANK) == DemoDeck.WATER, "pumped " + deck.water(DemoDeck.TARGET_TANK));
            helper.assertTrue(deck.water(DemoDeck.SOURCE_TANK) == 0, "source tank must end empty");
            int sheets = deck.count(DemoDeck.OUTPUT_CHEST, AllItems.IRON_SHEET.get());
            helper.assertTrue(sheets == DemoDeck.INGOTS, "sheets " + sheets);
            double moved = ship.pose().position().distanceTo(from);
            double expected = FixedPath.METRES_PER_TICK * (helper.getTick() - startTick);
            helper.assertTrue(Math.abs(moved - expected) < 1, "moved " + moved + " expected " + expected);
        });
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void shipBrokenShaftStopsItsBranchOnly(GameTestHelper helper) {
        ServerShip ship = launch(helper);
        DemoDeck deck = DemoDeck.on(ship).build();
        BlockState shaft = ship.host.getBlockState(deck.at(DemoDeck.SHAFT));
        int[] water = new int[1];
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(deck.water(DemoDeck.TARGET_TANK) > 0, "pump must run first"))
            .thenExecute(() -> {
                ship.host.destroyBlock(deck.at(DemoDeck.SHAFT), false);
            })
            .thenIdle(5)
            .thenExecute(() -> {
                water[0] = deck.water(DemoDeck.TARGET_TANK);
                for (Vec3i part : List.of(DemoDeck.GEARBOX, DemoDeck.COG, DemoDeck.PUMP)) {
                    helper.assertTrue(deck.speed(part) == 0, part + " still turns");
                }
                helper.assertTrue(deck.speed(DemoDeck.MOTOR) != 0, "motor must keep turning");
                helper.assertTrue(deck.speed(DemoDeck.PRESS) != 0, "press has its own motor and must keep turning");
                helper.assertTrue(deck.speed(DemoDeck.BELT_END) != 0, "belt has its own motor and must keep turning");
            })
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(deck.water(DemoDeck.TARGET_TANK) == water[0], "pump moved water without power");
                ship.host.setBlockAndUpdate(deck.at(DemoDeck.SHAFT), shaft);
            })
            .thenWaitUntil(() -> {
                helper.assertTrue(Math.abs(deck.speed(DemoDeck.PUMP)) == DemoDeck.MOTOR_SPEED, "pump must restart");
                helper.assertTrue(deck.water(DemoDeck.TARGET_TANK) > water[0], "water must flow again");
            })
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void shipStateSurvivesUnloadAndReload(GameTestHelper helper) {
        ServerShip ship = launch(helper);
        DemoDeck deck = DemoDeck.on(ship).build();
        CompoundTag[] saved = new CompoundTag[2];
        int[] water = new int[1];
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(deck.water(DemoDeck.TARGET_TANK) > 1000, "pump must run first"))
            .thenExecute(() -> {
                water[0] = deck.water(DemoDeck.TARGET_TANK);
                helper.assertTrue(water[0] > 0 && water[0] < DemoDeck.WATER, "unload must happen mid-pump, had " + water[0]);
                saved[0] = beltItems(ship, deck);
                saved[1] = kinetics(ship, deck);
                ServerShips.get().unload(ship);
            })
            .thenWaitUntil(() -> helper.assertTrue(
                ship.host.getChunkSource().getChunkNow(ship.chunks().getFirst().x, ship.chunks().getFirst().z) == null, "chunk still loaded"
            ))
            .thenIdle(40)
            .thenExecute(() -> {
                ServerShips.get().load(ship);
                helper.assertTrue(deck.water(DemoDeck.TARGET_TANK) >= water[0], "tank lost water");
                helper.assertTrue(deck.water(DemoDeck.TARGET_TANK) + deck.water(DemoDeck.SOURCE_TANK) == DemoDeck.WATER, "water not conserved");
                helper.assertTrue(kinetics(ship, deck).equals(saved[1]), "network changed: " + saved[1] + " -> " + kinetics(ship, deck));
                helper.assertTrue(!beltItems(ship, deck).isEmpty() && !saved[0].isEmpty(), "belt state missing");
            })
            .thenWaitUntil(() -> {
                int sheets = deck.count(DemoDeck.OUTPUT_CHEST, AllItems.IRON_SHEET.get());
                helper.assertTrue(sheets == DemoDeck.INGOTS, "sheets after reload " + sheets);
                helper.assertTrue(deck.water(DemoDeck.TARGET_TANK) == DemoDeck.WATER, "water after reload");
            })
            .thenSucceed();
    }

    private static CompoundTag beltItems(ServerShip ship, DemoDeck deck) {
        return ship.host.getBlockEntity(deck.at(DemoDeck.BELT_START)).saveWithoutMetadata(ship.host.registryAccess()).getCompound("Inventory");
    }

    private static CompoundTag kinetics(ServerShip ship, DemoDeck deck) {
        BlockEntity cog = ship.host.getBlockEntity(deck.at(DemoDeck.COG));
        CompoundTag tag = cog.saveWithoutMetadata(ship.host.registryAccess());
        CompoundTag result = new CompoundTag();
        result.put("Speed", tag.get("Speed"));
        result.put("Source", tag.get("Source"));
        result.putLong("Id", tag.getCompound("Network").getLong("Id"));
        return result;
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void shipDropsStayOnTheDeck(GameTestHelper helper) {
        ServerShip ship = launch(helper);
        DemoDeck.on(ship).build();
        BlockPos chest = ship.at(13, 1, 5); // Away from the belt, which would carry the drops off.
        ship.host.setBlockAndUpdate(chest, Blocks.BARREL.defaultBlockState());
        ((net.minecraft.world.Container) ship.host.getBlockEntity(chest)).setItem(0, new net.minecraft.world.item.ItemStack(Items.IRON_INGOT, 40));
        helper.startSequence()
            .thenIdle(10)
            .thenExecute(() -> ship.host.destroyBlock(chest, true))
            .thenIdle(60)
            .thenExecute(() -> {
                List<ItemEntity> drops = ship.host.getEntitiesOfClass(ItemEntity.class, ship.hostBounds());
                int ingots = drops.stream().filter(e -> e.getItem().is(Items.IRON_INGOT)).mapToInt(e -> e.getItem().getCount()).sum();
                helper.assertTrue(ingots == 40, "all 40 ingots must lie aboard 45 blocks further on, found " + ingots);
                helper.assertTrue(drops.stream().allMatch(ItemEntity::onGround), "drops must rest on the deck");
                helper.assertTrue(helper.getLevel().getBlockState(chest).isAir(), "world must not hold ship blocks");
                BlockPos.betweenClosedStream(ship.hostBounds().inflate(2)).filter(p -> !ship.hostBounds().contains(Vec3.atCenterOf(p)))
                    .forEach(p -> helper.assertTrue(ship.host.getChunkAt(p).getBlockState(p).isAir(), "block outside ship at " + p));
            })
            .thenSucceed();
    }
}
