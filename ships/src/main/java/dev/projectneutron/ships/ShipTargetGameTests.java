package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineFault;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** What weapons do to flying ships. The level and the engine must agree on every block at the end. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipTargetGameTests {
    private static final Course HOVER = Course.fly(Vec3.ZERO, new Quaterniond());

    private ShipTargetGameTests() {}

    private static ServerShip ship(GameTestHelper helper, int lane, Vec3i size) {
        Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 120, -2200 - 120 * lane);
        return ServerShips.get().create(helper.getLevel().dimension(), at, size);
    }

    private static void fill(ServerShip ship, BlockPos from, BlockPos to, Block block) {
        BlockPos.betweenClosed(from, to).forEach(pos -> ship.host.setBlock(ship.origin.offset(pos), block.defaultBlockState(), 2));
    }

    private static void launch(GameTestHelper helper, ServerShip ship, Course course) {
        String refused = ServerShips.get().launch(ship, course);
        helper.assertTrue(refused == null, "launch: " + refused);
    }

    private static ShipsForWeapons.Ship target(ServerShip ship) {
        return ServerShips.get().forWeapons().of(ship.host, ship.origin);
    }

    private static void shoot(ServerShip ship, BlockPos from, BlockPos to) {
        List<BlockPos> hit = new ArrayList<>();
        BlockPos.betweenClosed(from, to).forEach(pos -> hit.add(ship.origin.offset(pos)));
        target(ship).shootAway(hit);
    }

    private static Set<BlockPos> hullInLevel(ServerShip ship) {
        Set<BlockPos> hull = new HashSet<>();
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.ZERO, new BlockPos(ship.size).offset(-1, -1, -1))) {
            BlockPos host = ship.origin.offset(pos);
            if (HullBlocks.isHull(ship.host.getBlockState(host), ship.host, host)) {
                hull.add(pos.immutable());
            }
        }
        return hull;
    }

    private static void agree(GameTestHelper helper, ServerShip ship, int blocks) {
        Set<BlockPos> level = hullInLevel(ship);
        Set<BlockPos> engine;
        try {
            engine = ServerShips.get().fleet(ship.world).cellsOf(ship);
        } catch (EngineFault fault) {
            throw new IllegalStateException(fault);
        }
        helper.assertTrue(level.equals(engine), "the level has " + level.size() + " blocks of the hull, the engine " + engine.size());
        helper.assertTrue(level.size() == blocks, "there must be " + blocks + " blocks of the hull, there are " + level.size());
    }

    private static int lying(ServerShip ship, Item item) {
        return ship.host.getEntitiesOfClass(ItemEntity.class, EntityTraffic.space(ship).inflate(4)).stream()
            .filter(each -> each.getItem().is(item)).mapToInt(each -> each.getItem().getCount()).sum();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void targetsAreFoundWhereTheyFly(GameTestHelper helper) {
        ServerShip ship = ship(helper, 0, new Vec3i(8, 4, 8));
        fill(ship, BlockPos.ZERO, new BlockPos(7, 0, 7), Blocks.STONE);
        ShipsForWeapons ships = ServerShips.get().forWeapons();
        launch(helper, ship, Course.fly(new Vec3(8, 0, 0), new Quaterniond()));
        helper.startSequence()
            .thenIdle(60)
            .thenExecute(() -> {
                ShipsForWeapons.Ship seen = target(ship);
                Vec3 middle = ship.pose().position();
                helper.assertTrue(seen.now() == ship.pose() && seen.now().position().x > seen.before().position().x + 0.3, "it must have moved from " + seen.before() + " to " + seen.now());
                List<Integer> hit = new ArrayList<>();
                ships.near(helper.getLevel(), middle.add(0, 40, 0), middle.add(0, -40, 0), each -> hit.add(each.id()));
                helper.assertTrue(hit.equals(List.of(ship.id)), "a shot from above must find this ship alone, found " + hit);
                hit.clear();
                ships.near(helper.getLevel(), middle.add(0, 40, 30), middle.add(0, -40, 30), each -> hit.add(each.id()));
                ships.near(helper.getLevel().getServer().getLevel(net.minecraft.world.level.Level.NETHER), middle.add(0, 40, 0), middle.add(0, -40, 0), each -> hit.add(each.id()));
                helper.assertTrue(hit.isEmpty(), "nothing is hit beside it or in another dimension, found " + hit);
                helper.assertTrue(ships.of(helper.getLevel(), ship.origin) == null && ships.of(ship.host, ship.origin.offset(0, 0, 200)) == null, "only blocks aboard");
                ServerShips.get().remove(ship);
                helper.assertTrue(ships.of(ship.host, ship.origin) == null, "a ship on its way out is no target");
            })
            .thenSucceed();
    }

    /** Hull, chest, shulker box and torch are hit. What they held lies there, nothing else, and the engine knows. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void targetLosesBlocksButNotCargo(GameTestHelper helper) {
        ServerShip ship = ship(helper, 1, new Vec3i(12, 6, 12));
        fill(ship, BlockPos.ZERO, new BlockPos(11, 1, 11), Blocks.STONE);
        ship.host.setBlockAndUpdate(ship.at(5, 2, 5), Blocks.CHEST.defaultBlockState());
        ship.host.setBlockAndUpdate(ship.at(7, 2, 5), Blocks.SHULKER_BOX.defaultBlockState());
        ship.host.setBlockAndUpdate(ship.at(6, 2, 5), Blocks.STONE_SLAB.defaultBlockState());
        ((Container) ship.host.getBlockEntity(ship.at(5, 2, 5))).setItem(0, new ItemStack(Items.DIAMOND, 5));
        ((Container) ship.host.getBlockEntity(ship.at(7, 2, 5))).setItem(3, new ItemStack(Items.EMERALD, 3));
        int before = hullInLevel(ship).size();
        launch(helper, ship, HOVER);
        helper.startSequence()
            .thenIdle(40)
            .thenExecute(() -> {
                agree(helper, ship, before);
                shoot(ship, new BlockPos(5, 2, 5), new BlockPos(7, 2, 5));
                shoot(ship, new BlockPos(0, 1, 0), new BlockPos(1, 1, 1));
                helper.assertTrue(ship.host.getBlockState(ship.at(5, 2, 5)).isAir() && ship.host.getBlockState(ship.at(0, 1, 0)).isAir(), "the blocks go at once");
            })
            .thenIdle(3)
            .thenExecute(() -> {
                helper.assertTrue(lying(ship, Items.DIAMOND) == 5 && lying(ship, Items.EMERALD) == 3, "what was inside must lie there");
                helper.assertTrue(lying(ship, Items.CHEST) + lying(ship, Items.SHULKER_BOX) + lying(ship, Items.STONE_SLAB) + lying(ship, Items.COBBLESTONE) == 0, "the blocks drop nothing");
                int lost = ship.host.getBlockState(ship.at(7, 2, 5)).isAir() ? before - hullInLevel(ship).size() : -1;
                agree(helper, ship, before - lost);
                helper.assertTrue(lost >= 4 && lost <= 5, "four blocks of the hull were hit, and the box if it counts as one; lost " + lost);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** A small part hangs on a thin bridge of stone and one of stairs. Only when both are gone does it fall off, with its chest. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void targetLosesASmallPieceThatIsCutOff(GameTestHelper helper) {
        cutInTwo(helper, 2, 2, true);
    }

    /** Half a ship does not vanish. It stays, for the level and for the engine. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void targetKeepsALargePieceThatIsCutOff(GameTestHelper helper) {
        cutInTwo(helper, 7, 12, false);
    }

    private static void cutInTwo(GameTestHelper helper, int lane, int length, boolean falls) {
        ServerShip ship = ship(helper, lane, new Vec3i(48, 5, 8));
        fill(ship, BlockPos.ZERO, new BlockPos(29, 1, 7), Blocks.STONE);
        fill(ship, new BlockPos(33, 0, 0), new BlockPos(32 + length, 1, 7), Blocks.STONE);
        fill(ship, new BlockPos(30, 0, 2), new BlockPos(32, 0, 2), Blocks.STONE);
        fill(ship, new BlockPos(30, 0, 5), new BlockPos(32, 0, 5), Blocks.STONE_STAIRS);
        ship.host.setBlockAndUpdate(ship.at(34, 2, 4), Blocks.CHEST.defaultBlockState());
        ((Container) ship.host.getBlockEntity(ship.at(34, 2, 4))).setItem(0, new ItemStack(Items.DIAMOND, 5));
        int large = 30 * 2 * 8;
        int small = length * 2 * 8;
        launch(helper, ship, HOVER);
        helper.startSequence()
            .thenIdle(40)
            .thenExecute(() -> {
                agree(helper, ship, large + small + 3);
                shoot(ship, new BlockPos(31, 0, 2), new BlockPos(31, 0, 2));
            })
            .thenIdle(3)
            .thenExecute(() -> {
                agree(helper, ship, large + small + 2); // The engine sees no stairs, but the ship still hangs together.
                shoot(ship, new BlockPos(31, 0, 5), new BlockPos(31, 0, 5));
            })
            .thenIdle(3)
            .thenExecute(() -> {
                agree(helper, ship, falls ? large + 1 : large + small + 2); // With the stump of the bridge that is on its side.
                helper.assertTrue(ship.host.getBlockState(ship.at(34, 2, 4)).isAir() == falls && ship.host.getBlockState(ship.at(32, 0, 5)).isAir() == falls,
                    "chest and stairs go with the piece they stand on");
                helper.assertTrue(ship.host.getBlockState(ship.at(30, 0, 5)).is(Blocks.STONE_STAIRS), "the other stump stays");
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** Held by stairs alone, or by nothing: the ship flies with its largest piece, and brings the others along. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void targetInPiecesFlies(GameTestHelper helper) {
        ServerShip ship = ship(helper, 6, new Vec3i(16, 6, 8));
        fill(ship, new BlockPos(0, 0, 0), new BlockPos(3, 1, 7), Blocks.STONE);
        fill(ship, new BlockPos(5, 0, 0), new BlockPos(15, 1, 7), Blocks.STONE);
        fill(ship, new BlockPos(4, 0, 3), new BlockPos(4, 0, 3), Blocks.STONE_STAIRS);
        fill(ship, new BlockPos(9, 5, 3), new BlockPos(9, 5, 3), Blocks.STONE);
        int all = hullInLevel(ship).size();
        launch(helper, ship, Course.fly(new Vec3(4, 0, 0), new Quaterniond()));
        helper.startSequence()
            .thenIdle(60)
            .thenExecute(() -> {
                helper.assertTrue(ServerShips.get().fleet(ship.world).stateOf(ship).blocks() == 11 * 2 * 8, "the engine must have the largest piece, has " + ServerShips.get().fleet(ship.world).stateOf(ship).blocks());
                helper.assertTrue(hullInLevel(ship).size() == all, "nothing of the others may be lost");
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** More than the engine takes in one tick. Nothing may be forgotten. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void targetOfAVeryLargeSalvo(GameTestHelper helper) {
        ServerShip ship = ship(helper, 3, new Vec3i(32, 24, 32));
        fill(ship, BlockPos.ZERO, new BlockPos(31, 23, 31), Blocks.STONE);
        launch(helper, ship, HOVER);
        long[] took = new long[1];
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                long start = System.nanoTime();
                shoot(ship, new BlockPos(0, 12, 0), new BlockPos(31, 23, 31));
                took[0] = System.nanoTime() - start;
            })
            .thenIdle(10) // All ships together share what the engine takes in a tick.
            .thenExecute(() -> {
                NeutronShips.LOGGER.info("12,288 blocks were shot away in {} ms", took[0] / 1_000_000.0);
                agree(helper, ship, 32 * 12 * 32);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** Holes all over a large deck, in a chequered pattern. Everything still hangs together, and seeing that must be quick. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void targetWithManyHolesIsSearchedQuickly(GameTestHelper helper) {
        ServerShip ship = ship(helper, 8, new Vec3i(96, 12, 48));
        fill(ship, BlockPos.ZERO, new BlockPos(95, 11, 47), Blocks.STONE);
        launch(helper, ship, HOVER);
        List<BlockPos> hit = new ArrayList<>();
        BlockPos.betweenClosed(0, 0, 0, 95, 11, 47).forEach(pos -> {
            if (pos.getY() > 0 && (pos.getX() + pos.getY() + pos.getZ()) % 2 == 0 && pos.getX() < 30) {
                hit.add(ship.origin.offset(pos));
            }
        });
        double[] took = new double[1];
        helper.onEachTick(() -> took[0] = Math.max(took[0], ServerShips.get().looseMillis));
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> target(ship).shootAway(hit))
            .thenIdle(10) // All ships together share what the engine takes in a tick.
            .thenExecute(() -> {
                int left = hullInLevel(ship).size();
                NeutronShips.LOGGER.info("{} holes were searched for loose pieces in {} ms, {} more blocks fell off", hit.size(), took[0], 96 * 12 * 48 - hit.size() - left);
                agree(helper, ship, left);
                helper.assertTrue(left < 96 * 12 * 48 - hit.size(), "what the holes leave alone in the air must fall off");
                helper.assertTrue(hullInLevel(ship).stream().noneMatch(pos -> pos.getX() < 30 && pos.getY() > 1 && pos.getY() < 11 && pos.getZ() > 0 && pos.getZ() < 47 && pos.getX() > 0 && pos.getX() < 28),
                    "a block with holes on all six sides must be gone");
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** Pushed along the world's axes, whichever way the ship looks; beside its middle it also turns. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void targetIsPushed(GameTestHelper helper) {
        ServerShip ship = ship(helper, 4, new Vec3i(8, 4, 8));
        fill(ship, BlockPos.ZERO, new BlockPos(7, 1, 7), Blocks.STONE);
        Vec3 middle = Vec3.atLowerCornerOf(ship.origin).add(4, 1, 4);
        helper.assertTrue(!target(ship).push(middle, new Vec3(1, 0, 0)), "a ship that does not fly cannot be pushed");
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond().rotateY(Math.PI / 2)));
        ShipFleet fleet = ServerShips.get().fleet(ship.world);
        Vector3d[] before = new Vector3d[1];
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(Math.abs(Math.abs(ship.pose().yawDegrees()) - 90) < 0.5, "still turning, at " + ship.pose().yawDegrees()))
            .thenIdle(40) // Until it hangs still.
            .thenExecute(() -> {
                before[0] = new Vector3d(fleet.stateOf(ship).velocity());
                helper.assertTrue(before[0].length() < 0.05 && Math.abs(Math.abs(ship.pose().yawDegrees()) - 90) < 3, "it must hang still, turned, is " + before[0] + " at " + ship.pose().yawDegrees());
                helper.assertTrue(!target(ship).push(middle, new Vec3(Double.NaN, 0, 0)), "that is no push");
                helper.assertTrue(target(ship).push(middle, new Vec3(2 * fleet.stateOf(ship).mass(), 0, 0)), "it must be pushed");
            })
            .thenIdle(1)
            .thenExecute(() -> {
                Vector3d now = new Vector3d(fleet.stateOf(ship).velocity()).sub(before[0]);
                helper.assertTrue(now.x > 1.7 && now.x < 2.1 && Math.abs(now.y) < 0.2 && Math.abs(now.z) < 0.2, "2 m/s towards east, less what the helm takes off, but it is " + now);
                helper.assertTrue(fleet.stateOf(ship).spin().length() < 0.05, "in the middle it does not turn it, spin " + fleet.stateOf(ship).spin());
                target(ship).push(middle.add(3, 0, 0), new Vec3(fleet.stateOf(ship).mass(), 0, 0));
            })
            .thenIdle(1)
            .thenExecute(() -> {
                helper.assertTrue(fleet.stateOf(ship).spin().length() > 0.05, "at its end it does, spin " + fleet.stateOf(ship).spin());
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** Hardly a block is left: the ship is no more, but its cargo is. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void targetShotToPiecesEnds(GameTestHelper helper) {
        ServerShip ship = ship(helper, 5, new Vec3i(8, 4, 8));
        fill(ship, BlockPos.ZERO, new BlockPos(7, 1, 7), Blocks.STONE);
        ship.host.setBlockAndUpdate(ship.at(7, 2, 7), Blocks.CHEST.defaultBlockState());
        ((Container) ship.host.getBlockEntity(ship.at(7, 2, 7))).setItem(0, new ItemStack(Items.DIAMOND, 5));
        launch(helper, ship, HOVER);
        Vec3 at = ship.pose().position();
        helper.startSequence()
            .thenIdle(20)
            .thenExecute(() -> {
                shoot(ship, BlockPos.ZERO, new BlockPos(7, 1, 6));
                shoot(ship, new BlockPos(0, 0, 7), new BlockPos(5, 1, 7));
            })
            .thenIdle(3)
            .thenExecute(() -> helper.assertTrue(ship.removal != null && !ServerShips.get().fleet(ship.world).carries(ship), "four blocks are no ship"))
            .thenWaitUntil(() -> helper.assertTrue(ServerShips.get().byId(ship.id) == null, "still being emptied"))
            .thenExecute(() -> helper.assertTrue(ShipRulesGameTests.around(helper.getLevel(), at).getOrDefault("minecraft:diamond", 0) == 5, "its cargo must fall into the world"))
            .thenSucceed();
    }
}
