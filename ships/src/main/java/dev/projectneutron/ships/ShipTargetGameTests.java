package dev.projectneutron.ships;

import dev.projectneutron.neutron.gametest.Awake;
import dev.projectneutron.neutron.ship.EngineFault;
import dev.projectneutron.neutron.ship.EngineWorld;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Bee;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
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

    static ServerShip ship(GameTestHelper helper, int lane, Vec3i size) {
        Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 120, -2200 - 120 * lane);
        loadLand(helper, at, Math.max(size.getX(), size.getZ()) / 2 + 40);
        return ServerShips.get().create(helper.getLevel().dimension(), at, size);
    }

    /** A ship waits for land that is not loaded yet, and that takes as long as it takes. What counts ticks needs it at once. It goes with the test. */
    static void loadLand(GameTestHelper helper, Vec3 around, int reach) {
        Awake.land(helper, BlockPos.containing(around), reach);
    }

    static void fill(ServerShip ship, BlockPos from, BlockPos to, Block block) {
        BlockPos.betweenClosed(from, to).forEach(pos -> ship.host.setBlock(ship.origin.offset(pos), block.defaultBlockState(), 2));
    }

    static void launch(GameTestHelper helper, ServerShip ship, Course course) {
        String refused = ServerShips.get().launch(ship, course);
        helper.assertTrue(refused == null, "launch: " + refused);
    }

    /** A large one is read first. */
    private static void flies(GameTestHelper helper, ServerShip ship) {
        helper.assertTrue(ServerShips.get().fleet(ship.world).carries(ship), "still being read");
    }

    static ShipsForWeapons.Ship target(ServerShip ship) {
        return ServerShips.get().forWeapons().of(ship.host, ship.origin);
    }

    private static void shoot(ServerShip ship, BlockPos from, BlockPos to) {
        List<BlockPos> hit = new ArrayList<>();
        BlockPos.betweenClosed(from, to).forEach(pos -> hit.add(ship.origin.offset(pos)));
        target(ship).shootAway(hit);
    }

    static Set<BlockPos> hullInLevel(ServerShip ship) {
        Set<BlockPos> hull = new HashSet<>();
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.ZERO, new BlockPos(ship.size).offset(-1, -1, -1))) {
            BlockPos host = ship.origin.offset(pos);
            if (HullBlocks.isHull(ship.host.getBlockState(host), ship.host, host)) {
                hull.add(pos.immutable());
            }
        }
        return hull;
    }

    static void agree(GameTestHelper helper, ServerShip ship, int blocks) {
        flies(helper, ship);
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

    static int lying(ServerShip ship, Item item) {
        return ship.host.getEntitiesOfClass(ItemEntity.class, EntityTraffic.space(ship).inflate(4)).stream()
            .filter(each -> each.getItem().is(item)).mapToInt(each -> each.getItem().getCount()).sum();
    }

    /** Aboard, on the way out of the ship, or in the world below: what lies on a part that is gone falls, sooner or later. */
    static int everywhere(ServerShip ship, Item item) {
        return aboardOrWaiting(ship, item) + ship.worldLevel().getEntitiesOfClass(ItemEntity.class, AABB.ofSize(ship.pose().position(), 80, 400, 80)).stream()
            .filter(each -> each.getItem().is(item)).mapToInt(each -> each.getItem().getCount()).sum();
    }

    static int aboardOrWaiting(ServerShip ship, Item item) {
        return lying(ship, item) + ship.cargo.save().stream().map(entry -> ((CompoundTag) entry).getCompound("Entity").getCompound("Item"))
            .filter(stack -> stack.getString("id").equals(BuiltInRegistries.ITEM.getKey(item).toString())).mapToInt(stack -> stack.getInt("count")).sum();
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
                helper.assertTrue(everywhere(ship, Items.DIAMOND) == 5 && everywhere(ship, Items.EMERALD) == 3, "what was inside must lie there");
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
        cutInTwo(helper, 2, 2, true, false);
    }

    /** Half a ship does not vanish. It stays, for the level and for the engine. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void targetKeepsALargePieceThatIsCutOff(GameTestHelper helper) {
        cutInTwo(helper, 7, 12, false, false);
    }

    /** The last stair leaves its water behind, and that is no bridge. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void targetIsNotHeldTogetherByWater(GameTestHelper helper) {
        cutInTwo(helper, 50, 2, true, true);
    }

    /** Thirty long, then three blocks of stone and three stairs side by side, then a small part with a chest of diamonds. */
    private static ServerShip onTwoBridges(GameTestHelper helper, int lane, int length) {
        ServerShip ship = ship(helper, lane, new Vec3i(48, 5, 8));
        fill(ship, BlockPos.ZERO, new BlockPos(29, 1, 7), Blocks.STONE);
        fill(ship, new BlockPos(33, 0, 0), new BlockPos(32 + length, 1, 7), Blocks.STONE);
        fill(ship, new BlockPos(30, 0, 2), new BlockPos(32, 0, 2), Blocks.STONE);
        fill(ship, new BlockPos(30, 0, 5), new BlockPos(32, 0, 5), Blocks.STONE_STAIRS);
        ship.host.setBlockAndUpdate(ship.at(34, 2, 4), Blocks.CHEST.defaultBlockState());
        ((Container) ship.host.getBlockEntity(ship.at(34, 2, 4))).setItem(0, new ItemStack(Items.DIAMOND, 5));
        return ship;
    }

    private static void cutInTwo(GameTestHelper helper, int lane, int length, boolean falls, boolean flooded) {
        ServerShip ship = onTwoBridges(helper, lane, length);
        if (flooded) {
            ship.host.setBlockAndUpdate(ship.at(31, 0, 5), Blocks.STONE_STAIRS.defaultBlockState().setValue(StairBlock.WATERLOGGED, true));
        }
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
                helper.assertTrue(everywhere(ship, Items.DIAMOND) == (falls ? 5 : 0), "five diamonds must fall out with the chest, or stay in it, there are " + everywhere(ship, Items.DIAMOND));
                helper.assertTrue(ship.host.getFluidState(ship.at(31, 0, 5)).isEmpty() != flooded, "the water stays");
                helper.assertTrue(ship.host.getBlockState(ship.at(30, 0, 5)).is(Blocks.STONE_STAIRS), "the other stump stays");
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** The ship is unloaded, and then the server stops, before anyone has looked what the last shot cut off. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void targetLosesWhatWasCutOffBeforeAStop(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip unloaded = onTwoBridges(helper, 41, 2);
        ServerShip stopped = onTwoBridges(helper, 42, 2);
        ServerShip[] again = new ServerShip[1];
        ServerShips.Saved[] saved = new ServerShips.Saved[1];
        for (ServerShip ship : List.of(unloaded, stopped)) {
            shoot(ship, new BlockPos(31, 0, 2), new BlockPos(31, 0, 2));
            shoot(ship, new BlockPos(31, 0, 5), new BlockPos(31, 0, 5));
        }
        saved[0] = ships.saveAndRead().stream().filter(each -> each.id() == stopped.id).findAny().orElseThrow();
        stopped.host.getChunkSource().save(true);
        ships.drop(stopped);
        ships.unload(unloaded);
        helper.startSequence()
            .thenIdle(3)
            .thenWaitUntil(() -> helper.assertTrue(stopped.host.getChunkSource().getChunkNow(stopped.chunks().getFirst().x, stopped.chunks().getFirst().z) == null, "chunk still loaded"))
            .thenExecute(() -> {
                ships.load(unloaded);
                again[0] = ships.restore(saved[0]);
            })
            .thenIdle(3)
            // What lies there is seen only once the entities of its chunk are loaded, on another thread.
            .thenWaitUntil(() -> helper.assertTrue(everywhere(unloaded, Items.DIAMOND) > 0 && everywhere(again[0], Items.DIAMOND) > 0, "diamonds must have fallen out of both"))
            .thenIdle(5)
            .thenExecute(() -> {
                for (ServerShip ship : List.of(unloaded, again[0])) {
                    helper.assertTrue(ship.host.getBlockState(ship.at(34, 2, 4)).isAir() && ship.host.getBlockState(ship.at(33, 0, 0)).isAir(), "the part must be gone");
                    helper.assertTrue(hullInLevel(ship).size() == 30 * 2 * 8 + 1, "the rest must be there");
                    helper.assertTrue(everywhere(ship, Items.DIAMOND) == 5, "its five diamonds must be somewhere, there are " + everywhere(ship, Items.DIAMOND) + ", of them " + lying(ship, Items.DIAMOND) + " aboard, on the way out " + ship.cargo.save());
                    ships.remove(ship);
                }
            })
            .thenSucceed();
    }

    /** Exactly a hundred blocks are left with the piece, ten of them stairs in water, so one of eleven is too large to be lost. */
    private static ServerShip wet(GameTestHelper helper, int lane) {
        ServerShip ship = ship(helper, lane, new Vec3i(20, 4, 10));
        fill(ship, BlockPos.ZERO, new BlockPos(7, 0, 9), Blocks.STONE);
        ship.host.removeBlock(ship.at(0, 0, 0), false);
        fill(ship, new BlockPos(8, 0, 5), new BlockPos(19, 0, 5), Blocks.STONE);
        BlockPos.betweenClosed(2, 1, 4, 6, 1, 5).forEach(pos ->
            ship.host.setBlockAndUpdate(ship.origin.offset(pos), Blocks.STONE_STAIRS.defaultBlockState().setValue(StairBlock.WATERLOGGED, true)));
        return ship;
    }

    /** All water goes, and so many kinds of blocks come that the section forgets there ever was any. The number of blocks stays the same. */
    private static void dry(ServerShip ship) {
        BlockPos.betweenClosed(ship.origin, ship.at(19, 3, 9)).forEach(pos -> {
            if (ship.host.getBlockState(pos).hasProperty(StairBlock.WATERLOGGED)) {
                ship.host.setBlock(pos, ship.host.getBlockState(pos).setValue(StairBlock.WATERLOGGED, false), Block.UPDATE_CLIENTS);
            }
        });
        BlockPos.betweenClosed(ship.origin, ship.at(19, 3, 9)).forEach(pos -> {
            if (!ship.host.getFluidState(pos).isEmpty()) {
                ship.host.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        });
        for (DyeColor color : DyeColor.values()) {
            for (String kind : List.of("_wool", "_concrete")) {
                Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.withDefaultNamespace(color.getName() + kind));
                int place = 10 + 2 * color.getId() + (kind.equals("_wool") ? 0 : 1);
                ship.host.setBlock(ship.at(place % 8, 0, place / 8), block.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }

    /** What counts as a tenth of a ship is the same before and after it is loaded again, and also when its water has gone since. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void targetWithWaterCountsTheSameOnceLoadedAgain(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        BlockPos bridge = new BlockPos(8, 0, 5);
        ServerShip fresh = wet(helper, 54);
        ServerShip whole = wet(helper, 56);
        ServerShip cut = wet(helper, 58);
        ServerShip dried = wet(helper, 52);
        shoot(fresh, bridge, bridge);
        shoot(cut, bridge, bridge); // Saved before anyone has looked what that cut off.
        List<ServerShips.Saved> saved = ships.saveAndRead().stream().filter(each -> each.id() == whole.id || each.id() == cut.id || each.id() == dried.id).toList();
        List<ServerShip> again = new ArrayList<>();
        fresh.host.getChunkSource().save(true);
        ships.drop(whole);
        ships.drop(cut);
        ships.drop(dried);
        helper.startSequence()
            .thenIdle(3)
            .thenWaitUntil(() -> helper.assertTrue(List.of(whole, cut, dried).stream().flatMap(ship -> ship.chunks().stream())
                .allMatch(chunk -> fresh.host.getChunkSource().getChunkNow(chunk.x, chunk.z) == null), "chunk still loaded"))
            .thenExecute(() -> {
                saved.forEach(each -> again.add(ships.restore(each)));
                again.stream().filter(ship -> ship.id == whole.id).forEach(ship -> shoot(ship, bridge, bridge));
                again.stream().filter(ship -> ship.id == dried.id).forEach(ship -> {
                    dry(ship);
                    shoot(ship, bridge, bridge);
                });
            })
            .thenIdle(3)
            .thenExecute(() -> {
                helper.assertTrue(again.size() == 3, "all must come back");
                again.add(fresh);
                for (ServerShip ship : again) {
                    helper.assertTrue(ship.host.getBlockState(ship.at(8, 0, 5)).isAir() && ship.host.getBlockState(ship.at(19, 0, 5)).is(Blocks.STONE), "the bridge goes and the piece of eleven stays, ship " + ship.id);
                    helper.assertTrue(ship.host.getBlockState(ship.at(2, 1, 4)).getValue(StairBlock.WATERLOGGED) == (ship.id != dried.id), "the stairs stand in water, but for the ship that was dried");
                    ships.remove(ship);
                }
            })
            .thenSucceed();
    }

    /** A closed box is a full block for the engine, an open one is not. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void targetLosesABoxThatWasOpenedInFlight(GameTestHelper helper) {
        ServerShip ship = ship(helper, 43, new Vec3i(8, 4, 8));
        BlockPos at = new BlockPos(3, 1, 3);
        fill(ship, BlockPos.ZERO, new BlockPos(7, 0, 7), Blocks.STONE);
        fill(ship, at, at, Blocks.SHULKER_BOX);
        Awake.until(helper, ship.host, ship.chunks()); // A box whose land does not run yet never opens.
        ((Container) ship.host.getBlockEntity(ship.origin.offset(at))).setItem(3, new ItemStack(Items.EMERALD, 3));
        launch(helper, ship, HOVER);
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                agree(helper, ship, 65);
                ship.host.getBlockEntity(ship.origin.offset(at)).triggerEvent(1, 1); // Somebody looks into it.
            })
            .thenIdle(15)
            .thenExecute(() -> {
                helper.assertTrue(hullInLevel(ship).size() == 64, "it must be open now");
                shoot(ship, at, at);
            })
            .thenIdle(3)
            .thenExecute(() -> {
                agree(helper, ship, 64);
                helper.assertTrue(everywhere(ship, Items.EMERALD) == 3, "what was inside must be somewhere");
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** Three bees live in the hive. Another mod wants no emeralds aboard, so they have to go to the world. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void targetLosesNeitherBeesNorWhatIsRefused(GameTestHelper helper) {
        ServerShip ship = ship(helper, 44, new Vec3i(8, 6, 8));
        fill(ship, BlockPos.ZERO, new BlockPos(7, 0, 7), Blocks.STONE);
        fill(ship, new BlockPos(3, 1, 3), new BlockPos(3, 1, 3), Blocks.BEEHIVE);
        fill(ship, new BlockPos(5, 1, 3), new BlockPos(5, 1, 3), Blocks.BARREL);
        BeehiveBlockEntity hive = (BeehiveBlockEntity) ship.host.getBlockEntity(ship.at(3, 1, 3));
        for (int i = 0; i < 3; i++) {
            hive.addOccupant(EntityType.BEE.create(ship.host));
        }
        ((Container) ship.host.getBlockEntity(ship.at(5, 1, 3))).setItem(0, new ItemStack(Items.EMERALD, 3));
        Consumer<EntityJoinLevelEvent> refusal = event -> {
            if (event.getLevel() == ship.host && event.getEntity() instanceof ItemEntity item && item.getItem().is(Items.EMERALD) && ship.contains(item.blockPosition())) {
                event.setCanceled(true);
            }
        };
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(ship.chunks().stream().allMatch(chunk -> ship.host.areEntitiesLoaded(chunk.toLong())), "the level does not show yet who is there"))
            .thenExecute(() -> {
                helper.assertTrue(hive.getOccupantCount() == 3 && ship.cargo.isEmpty(), "three must be in it");
                NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, refusal);
                Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(refusal));
                try {
                    shoot(ship, new BlockPos(3, 1, 3), new BlockPos(5, 1, 3));
                } finally {
                    NeoForge.EVENT_BUS.unregister(refusal);
                }
                int bees = ship.host.getEntitiesOfClass(Bee.class, EntityTraffic.space(ship).inflate(4)).size();
                helper.assertTrue(bees == 3, "three bees must be out, there are " + bees);
                helper.assertTrue(lying(ship, Items.EMERALD) == 0, "no emerald may be aboard");
                ListTag waiting = ship.cargo.save();
                helper.assertTrue(waiting.size() == 1 && waiting.toString().contains("minecraft:emerald") && waiting.toString().contains("count:3"), "three emeralds must be on their way to the world: " + waiting);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** One ship is under such fire that its pushes alone fill every tick. The other must feel its own all the same. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void targetIsPushedThoughAnotherIsPushedAllTheTime(GameTestHelper helper) {
        ServerShip busy = ship(helper, 45, new Vec3i(8, 2, 8));
        ServerShip other = ship(helper, 46, new Vec3i(8, 2, 8));
        for (ServerShip ship : List.of(busy, other)) {
            fill(ship, BlockPos.ZERO, new BlockPos(7, 1, 7), Blocks.STONE);
            launch(helper, ship, HOVER);
        }
        Vec3 before = other.pose().position();
        helper.startSequence()
            .thenWaitUntil(() -> flies(helper, busy))
            .thenWaitUntil(() -> flies(helper, other))
            .thenExecute(() -> {
                for (int i = 0; i < 40 * EngineWorld.MAX_COMMANDS; i++) {
                    target(busy).push(Vec3.atLowerCornerOf(busy.origin).add(4, 1, 4), new Vec3(0, i % 2 == 0 ? 1 : -1, 0));
                }
                helper.assertTrue(target(other).push(Vec3.atLowerCornerOf(other.origin).add(4, 1, 4), new Vec3(5.0E6, 0, 0)), "push");
            })
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(other.pose().position().x > before.x + 0.5, "it must have been pushed, is at " + other.pose().position() + " and was at " + before);
                ServerShips.get().remove(busy);
                ServerShips.get().remove(other);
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
            .thenWaitUntil(() -> flies(helper, ship))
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
        helper.onEachTick(() -> took[0] = Math.max(took[0], ServerShips.get().spent.loose() / 1.0E6));
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> target(ship).shootAway(hit))
            .thenWaitUntil(() -> flies(helper, ship))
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
