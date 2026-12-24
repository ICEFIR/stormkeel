package dev.projectneutron.neutron.gametest;

import com.mojang.authlib.GameProfile;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.DeckGunBlock;
import dev.projectneutron.neutron.block.DeckGunBlockEntity;
import dev.projectneutron.neutron.block.GunAim;
import dev.projectneutron.neutron.block.CombatBlocks;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.item.CombatItems;
import dev.projectneutron.neutron.net.NeutronCloudsPayload;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.sim.Armour;
import dev.projectneutron.neutron.sim.GunTuning;
import dev.projectneutron.neutron.sim.Launch;
import dev.projectneutron.neutron.sim.FlightWork;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.ServerTickRateManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Shells in the running game: they are launched without a gun and meet real blocks, bodies and shields. How they fly and
 * what armour does is tested in Rust. Each test has a batch of its own, so all rounds in the air are its own.
 */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FlightGameTests {
    private static final int DECK_GUN = 1;
    private static final int GREAT_GUN = 2;
    /** So many blocks a way of one tick leads through at most. */
    private static final int MOST_BLOCKS = 32;
    private static final int ARMOUR_PIERCING = 1;
    private static final BlockState GLASS = Blocks.GLASS.defaultBlockState();
    private static final BlockState IRON = Blocks.IRON_BLOCK.defaultBlockState();

    private FlightGameTests() {}

    /** It gets through two light blocks and not through the third. */
    @GameTest(template = "empty", batch = "flight_wall", timeoutTicks = 1200)
    public static void aShellBreaksWhatItGetsThrough(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = List.of(muzzle.east(12), muzzle.east(13), muzzle.east(14));
        List<Launch.Result> results = new ArrayList<>();
        ticking(helper, muzzle).thenExecute(() -> {
            wall.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, results);
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(results.size() == 1 && results.getFirst().flew() && results.getFirst().push() > 0.0f, "it must fly and push its gun: " + results);
            helper.assertTrue(inTheAir() == 1 && level.getBlockState(wall.getFirst()).is(Blocks.GLASS), "it is on its way");
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(wall.get(0)).isAir() && level.getBlockState(wall.get(1)).isAir(), "two blocks must break");
            helper.assertTrue(level.getBlockState(wall.get(2)).is(Blocks.GLASS), "the third must stop it");
            clear(level, wall);
        }).thenSucceed();
    }

    /** The skin of each people's ships stops a deck gun's shell as its material does, and what is no armour does not. */
    @GameTest(template = "empty", batch = "flight_skins", timeoutTicks = 1200)
    public static void eachSkinHoldsAsItsMaterial(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = List.of(muzzle.east(12), muzzle.east(13), muzzle.east(14));
        record Skin(String block, int breaks) {}
        GameTestSequence steps = ticking(helper, muzzle);
        for (Skin skin : List.of(
            new Skin("neutron:dark_iron", 0), new Skin("neutron:umber_bronze", 0), new Skin("neutron:white_ceramic", 1), new Skin("neutron:dusk_plate", 1),
            new Skin("neutron:steel_strake", 1), new Skin("neutron:holdstone_bricks", 1), new Skin("minecraft:polished_blackstone_bricks", 1),
            new Skin("neutron:brass_strake", 2), new Skin("neutron:red_canvas", 2), new Skin("minecraft:tuff", 2)
        )) {
            steps.thenExecute(() -> {
                Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(skin.block));
                helper.assertTrue(block != Blocks.AIR, "there must be such a block: " + skin);
                wall.forEach(at -> level.setBlock(at, block.defaultBlockState(), Block.UPDATE_CLIENTS));
                fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
            }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
                int broke = gone(level, wall);
                wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
                helper.assertTrue(broke == skin.breaks, skin + ", but " + broke + " broke");
            });
        }
        steps.thenSucceed();
    }

    /** Iron stops it if it comes straight on, and throws it off if it comes flat. */
    @GameTest(template = "empty", batch = "flight_iron", timeoutTicks = 1200)
    public static void ironStopsAShellOrThrowsItOff(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> plate = List.of(muzzle.east(10));
        List<BlockPos> floor = BlockPos.betweenClosedStream(muzzle.offset(4, -2, 0), muzzle.offset(16, -2, 0)).map(BlockPos::immutable).toList();
        List<BlockPos> behind = BlockPos.betweenClosedStream(muzzle.offset(20, -4, 0), muzzle.offset(20, 8, 0)).map(BlockPos::immutable).toList();
        ticking(helper, muzzle).thenExecute(() -> {
            plate.forEach(at -> level.setBlockAndUpdate(at, IRON));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(2, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(plate.getFirst()).is(Blocks.IRON_BLOCK), "iron must stand");
            clear(level, plate);
            floor.forEach(at -> level.setBlockAndUpdate(at, IRON));
            behind.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            fire(level, muzzle, new Vec3(1.0, -0.15, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(2, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(floor.stream().allMatch(at -> level.getBlockState(at).is(Blocks.IRON_BLOCK)), "the floor must stand");
            List<BlockPos> hit = behind.stream().filter(at -> level.getBlockState(at).isAir()).toList();
            // Straight on it would have come out below the floor.
            helper.assertTrue(hit.size() == 1 && hit.getFirst().getY() > floor.getFirst().getY(), "it must bounce into the glass above the floor, which broke at " + hit);
            clear(level, floor);
            clear(level, behind);
        }).thenSucceed();
    }

    /** The glass of a bridge is armour, and what one looks through elsewhere is a light hull. */
    @GameTest(template = "empty", batch = "flight_veilglass", timeoutTicks = 1200)
    public static void veilglassHoldsWhereClearglassBreaks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockState veil = BuildingBlocks.VEILGLASS.get().defaultBlockState(), clear = BuildingBlocks.CLEARGLASS.get().defaultBlockState();
        helper.assertTrue(new Armour(4, Armour.FULL_PLATE).equals(veil.getBlockHolder().getData(Armour.OF_BLOCK)), "it must be a full plate of the fae's armour, not " + veil.getBlockHolder().getData(Armour.OF_BLOCK));
        helper.assertTrue(veil.getBlockHolder().getData(Armour.OF_BLOCK).equals(BuildingBlocks.WHITE_CERAMIC.get().defaultBlockState().getBlockHolder().getData(Armour.OF_BLOCK)), "it must hold as much as the white plates beside it");
        helper.assertTrue(new Armour(1, Armour.FULL_PLATE).equals(clear.getBlockHolder().getData(Armour.OF_BLOCK)), "other glass is a light hull");
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = List.of(muzzle.east(12), muzzle.east(13), muzzle.east(14));
        ticking(helper, muzzle).thenExecute(() -> {
            wall.forEach(at -> level.setBlockAndUpdate(at, clear));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(wall.stream().filter(at -> level.getBlockState(at).isAir()).count() == 2, "two blocks of clearglass must break");
            wall.forEach(at -> level.setBlockAndUpdate(at, veil));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            long broken = wall.stream().filter(at -> level.getBlockState(at).isAir()).count();
            Neutron.LOGGER.info("The shell that breaks two blocks of clearglass breaks {} of veilglass", broken);
            helper.assertTrue(broken < 2 && level.getBlockState(wall.get(1)).is(veil.getBlock()), "veilglass must hold more, but " + broken + " broke");
            clear(level, wall);
        }).thenSucceed();
    }

    /** Whatever stands before a shield is hit first, and what stands behind it is not hit at all. */
    @GameTest(template = "empty", batch = "flight_shield", timeoutTicks = 1200)
    public static void aShieldStopsAShell(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos motor = muzzle.offset(20, -1, 0);
        BlockPos inside = muzzle.east(16);
        BlockPos outside = muzzle.east(8);
        float[] before = new float[1];
        ticking(helper, muzzle).thenExecute(() -> {
            ShieldGameTests.powered(level, motor, 0, 0.8f, 1);
            level.setBlockAndUpdate(inside, GLASS);
            level.setBlockAndUpdate(outside, IRON);
        }).thenExecuteAfter(3, () -> {
            before[0] = strength(level, motor);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(strength(level, motor) > before[0] - 0.02f, "the shield must not pay for a shell that iron stopped before it: " + strength(level, motor));
            level.setBlockAndUpdate(outside, Blocks.AIR.defaultBlockState());
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(level.getBlockState(inside).is(Blocks.GLASS), "the block behind the shield must stand");
            helper.assertTrue(strength(level, motor) < before[0] - 0.05f, "the shell must cost the shield strength: " + strength(level, motor));
            clear(level, List.of(inside, motor.above(), motor));
        }).thenSucceed();
    }

    /** Two rounds at the same place in the same tick: the second finds the hole that the first one made. */
    @GameTest(template = "empty", batch = "flight_two", timeoutTicks = 1200)
    public static void theSecondShellGoesThroughTheHole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = List.of(muzzle.east(12), muzzle.east(13), muzzle.east(14), muzzle.east(15), muzzle.east(16));
        ticking(helper, muzzle).thenExecute(() -> {
            wall.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 2)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(wall.stream().limit(4).allMatch(at -> level.getBlockState(at).isAir()), "each must break two blocks");
            helper.assertTrue(level.getBlockState(wall.get(4)).is(Blocks.GLASS), "neither gets farther");
            clear(level, wall);
        }).thenSucceed();
    }

    /** Somebody in the way is hit once, however many ticks the shell takes, and does not stop it. */
    @GameTest(template = "empty", batch = "flight_body", timeoutTicks = 1200)
    public static void aShellHitsABodyOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> glass = List.of(muzzle.east(24));
        List<IronGolem> golems = new ArrayList<>();
        ticking(helper, muzzle).thenExecute(() -> {
            glass.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            // So close to each other that the shell is inside one of them when a tick ends.
            for (int x = 6; x <= 20; x += 2) {
                IronGolem golem = new IronGolem(EntityType.IRON_GOLEM, level);
                golem.setPos(Vec3.atCenterOf(muzzle).add(x, -1.3, 0.0));
                golem.setNoGravity(true);
                golem.setNoAi(true);
                level.addFreshEntity(golem);
                golems.add(golem);
            }
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            for (IronGolem golem : golems) {
                helper.assertTrue(golem.getHealth() == 40.0f, "each of 100 must be left with 40, not " + golem.getHealth() + " at " + golem.position());
                golem.discard();
            }
            helper.assertTrue(level.getBlockState(glass.getFirst()).isAir(), "it must fly on");
        }).thenSucceed();
    }

    /** A round that starts inside its gun leaves it whole. The same block, if it is not the gun's, is hit. */
    @GameTest(template = "empty", batch = "flight_gun", timeoutTicks = 1200)
    public static void aShellLeavesItsOwnGunWhole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> glass = List.of(muzzle, muzzle.east(1), muzzle.east(12));
        ticking(helper, muzzle).thenExecute(() -> {
            glass.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, ARMOUR_PIERCING, at -> at.getX() <= muzzle.getX() + 1, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(glass.get(0)).is(Blocks.GLASS) && level.getBlockState(glass.get(1)).is(Blocks.GLASS), "its gun must stand");
            helper.assertTrue(level.getBlockState(glass.get(2)).isAir(), "it must get to the glass");
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(glass.get(0)).isAir(), "without a gun it breaks what it starts in");
            clear(level, glass);
        }).thenSucceed();
    }

    /** No such gun, bedrock, and the end of the loaded world. */
    @GameTest(template = "empty", batch = "flight_ends", timeoutTicks = 1200)
    public static void someShellsGetNowhere(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> rock = List.of(muzzle.east(9));
        List<Launch.Result> results = new ArrayList<>();
        ticking(helper, muzzle).thenExecute(() -> {
            rock.forEach(at -> level.setBlockAndUpdate(at, Blocks.BEDROCK.defaultBlockState()));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), 99, results);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(results.size() == 1 && !results.getFirst().flew(), "there is no such gun: " + results);
            landed(helper, 1);
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(rock.getFirst()).is(Blocks.BEDROCK), "bedrock must stand");
            clear(level, rock);
            fire(level, muzzle, new Vec3(0.0, 1.0, -3.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenSucceed();
    }

    /**
     * A great gun drills a wide hole and tears a rough ball of blocks where it gets stuck, a little more in every tick. Iron
     * holds better, and what nobody may break stays in the middle of it.
     */
    @GameTest(template = "empty", batch = "flight_great", timeoutTicks = 1200)
    public static void aGreatGunTearsAHole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos near = muzzle.offset(16, -6, -6);
        List<BlockPos> wall = BlockPos.betweenClosedStream(near, near.offset(15, 12, 12)).map(BlockPos::immutable).toList();
        BlockPos bedrock = muzzle.offset(18, 1, 0);
        List<Integer> glass = new ArrayList<>();
        List<Integer> iron = new ArrayList<>();
        ticking(helper, muzzle).thenExecute(() -> {
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
            level.setBlock(bedrock, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> {
            glass.add(gone(level, wall));
            landed(helper);
        }).thenExecute(() -> {
            int[] layers = IntStream.range(0, 16).map(x -> (int) wall.stream().filter(at -> at.getX() == near.getX() + x && level.getBlockState(at).isAir()).count()).toArray();
            Neutron.LOGGER.info("a great shell in glass: {} blocks gone by tick, {} by layer", glass, Arrays.toString(layers));
            helper.assertTrue(layers[0] >= 4 && layers[0] <= 9, "it goes in through a hole three blocks wide, not of " + layers[0]);
            helper.assertTrue(Arrays.stream(layers).max().orElse(0) >= 20, "and tears a ball: " + Arrays.toString(layers));
            helper.assertTrue(layers[15] == 0 && glass.getLast() > 100 && glass.getLast() < 350, "but not everything: " + Arrays.toString(layers));
            helper.assertTrue(glass.stream().filter(n -> n > 0).distinct().count() >= 3, "it must grow: " + glass);
            helper.assertTrue(level.getBlockState(bedrock).is(Blocks.BEDROCK), "bedrock stays");
            helper.assertTrue(wall.stream().filter(at -> at.getY() == near.getY() || at.getZ() == near.getZ()).noneMatch(at -> level.getBlockState(at).isAir()), "the rim stands");
            wall.forEach(at -> level.setBlock(at, IRON, Block.UPDATE_CLIENTS));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> {
            iron.add(gone(level, wall));
            landed(helper);
        }).thenExecute(() -> {
            Neutron.LOGGER.info("a great shell in iron: {} blocks gone by tick", iron);
            helper.assertTrue(iron.getLast() > 0 && 2 * iron.getLast() < glass.getLast(), "iron holds better: " + iron + ", " + glass);
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
        }).thenSucceed();
    }

    /** Glass 13 wide and high and 16 deep, 16 blocks before the muzzle: a great shell gets stuck in the middle of it. It goes when the test does. */
    private static List<BlockPos> glassBefore(GameTestHelper helper, BlockPos muzzle) {
        ServerLevel level = helper.getLevel();
        BlockPos near = muzzle.offset(16, -6, -6);
        List<BlockPos> wall = BlockPos.betweenClosedStream(near, near.offset(15, 12, 12)).map(BlockPos::immutable).toList();
        Awake.whenOver(helper, () -> clear(level, wall));
        wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
        return wall;
    }

    /**
     * A hole grows for a few ticks. What is decided at the hit goes later only if nothing has changed: not if somebody has put
     * another block there, even the same kind, not if nobody may break it any more, and not if its chunk was away.
     */
    @GameTest(template = "empty", batch = "flight_late", timeoutTicks = 1200)
    public static void whatChangesBeforeItsTurnStays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = new ArrayList<>();
        Consumer<BlockEvent.BreakEvent> protection = event -> event.setCanceled(true);
        Consumer<BlockEvent.BreakEvent> swap = event -> swapGlass(level, event.getPos());
        List<Consumer<List<BlockPos>>> changes = List.of(
            stands -> { },
            stands -> wall.forEach(at -> swapGlass(level, at)),
            stands -> NeoForge.EVENT_BUS.addListener(protection),
            stands -> NeoForge.EVENT_BUS.addListener(swap), // just when it is asked, down to the last block
            stands -> wall.stream().map(ChunkPos::new).distinct().forEach(chunk -> NeutronSimManager.getInstance().onChunkUnload(new ChunkEvent.Unload(level.getChunk(chunk.x, chunk.z))))
        );
        Awake.whenOver(helper, () -> { // also if it fails, or nobody could break a block in all tests after it
            NeoForge.EVENT_BUS.unregister(protection);
            NeoForge.EVENT_BUS.unregister(swap);
        });
        GameTestSequence steps = ticking(helper, muzzle);
        for (int i = 0; i < changes.size(); i++) {
            int change = i;
            List<BlockPos> stands = new ArrayList<>();
            int[] waits = new int[1];
            steps.thenExecute(() -> {
                wall.clear();
                wall.addAll(glassBefore(helper, muzzle));
                fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null);
            }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> {
                helper.assertTrue(inTheAir() == 0 && NeutronSimManager.getInstance().isBreakingBlocks(), "its hole must grow");
            }).thenExecute(() -> {
                waits[0] = NeutronSimManager.getInstance().blocksStillToBreak(); // how many hangs on the place: the edge of a hole is rough
                changes.get(change).accept(stands);
                wall.stream().filter(at -> level.getBlockState(at).is(Blocks.GLASS)).forEach(stands::add);
            }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
                NeoForge.EVENT_BUS.unregister(protection);
                NeoForge.EVENT_BUS.unregister(swap);
                int later = gone(level, stands);
                wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
                helper.assertTrue(waits[0] > 0 && later == (change == 0 ? waits[0] : 0), "change " + change + ": " + later + " blocks went after it, of " + waits[0] + " that waited");
            });
        }
        steps.thenSucceed();
    }

    /** Another block of the same kind. */
    private static void swapGlass(ServerLevel level, BlockPos at) {
        level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(at, GLASS, Block.UPDATE_CLIENTS);
    }

    /**
     * Whoever is asked about a block may put another one there without saying no. That one has been asked about by nobody, so it
     * stands: also if that happens when the next block on the same way is asked about.
     */
    @GameTest(template = "empty", batch = "flight_swapped", timeoutTicks = 1200)
    public static void aBlockThatIsSwappedWhileSomebodyIsAskedStands(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = List.of(muzzle.east(12), muzzle.east(13), muzzle.east(14));
        GameTestSequence steps = ticking(helper, muzzle);
        for (int asked = 0; asked < 2; asked++) {
            BlockPos about = wall.get(asked);
            int[] times = new int[1];
            Consumer<BlockEvent.BreakEvent> swap = event -> {
                if (event.getPos().equals(about)) {
                    times[0]++;
                    swapGlass(level, wall.getFirst());
                }
            };
            steps.thenExecute(() -> {
                wall.forEach(at -> level.setBlockAndUpdate(at, GLASS));
                NeoForge.EVENT_BUS.addListener(swap);
                Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(swap));
                fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
            }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
                NeoForge.EVENT_BUS.unregister(swap);
                boolean stands = level.getBlockState(wall.getFirst()).is(Blocks.GLASS);
                clear(level, wall);
                helper.assertTrue(times[0] == 1, "it must be asked about once, not " + times[0] + " times");
                helper.assertTrue(stands, "swapped when " + about + " was asked about, it must stand");
            });
        }
        steps.thenSucceed();
    }

    /** While the game is frozen a hole does not grow, and afterwards it goes on. */
    @GameTest(template = "empty", batch = "flight_frozen", timeoutTicks = 1200)
    public static void aHoleWaitsWhileTheGameIsFrozen(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerTickRateManager time = level.getServer().tickRateManager();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = new ArrayList<>();
        List<Integer> frozen = new ArrayList<>();
        int[] waits = new int[1];
        // Tests do not run in a frozen game, so this looks for them.
        Consumer<ServerTickEvent.Post> look = event -> {
            if (time.isFrozen()) {
                frozen.add(gone(level, wall));
                time.setFrozen(frozen.size() < 6);
            }
        };
        ticking(helper, muzzle).thenExecute(() -> {
            wall.addAll(glassBefore(helper, muzzle));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> {
            helper.assertTrue(inTheAir() == 0 && NeutronSimManager.getInstance().isBreakingBlocks(), "its hole must grow");
        }).thenExecute(() -> {
            waits[0] = NeutronSimManager.getInstance().blocksStillToBreak();
            NeoForge.EVENT_BUS.addListener(look);
            Awake.whenOver(helper, () -> {
                NeoForge.EVENT_BUS.unregister(look);
                time.setFrozen(false); // nobody else would thaw it, and no test runs in a frozen game
            });
            time.setFrozen(true);
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            NeoForge.EVENT_BUS.unregister(look);
            int all = gone(level, wall);
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            helper.assertTrue(frozen.size() == 6 && frozen.stream().distinct().count() == 1, "nothing may go in a frozen game: " + frozen);
            helper.assertTrue(waits[0] > 0 && all == frozen.getLast() + waits[0], "then all that waited must go, " + waits[0] + ": " + frozen + ", " + all);
        }).thenSucceed();
    }

    /**
     * Neither the ball before a shield nor the wide hole of a round that flies past reaches behind it, and that costs the
     * shield nothing. A round that hits it is one hit, and there is no ball.
     */
    @GameTest(template = "empty", batch = "flight_great_shield", timeoutTicks = 1200)
    public static void aGreatHoleEndsAtAShield(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = helper.absolutePos(new BlockPos(24, 60, 0));
        BlockPos motor = middle.below();
        double radius = 7.5;
        List<BlockPos> wall = new ArrayList<>();
        BlockPos bedrock = middle.west(8);
        BlockPos end = middle.offset(16, 0, 8);
        float[] before = new float[1];
        Consumer<String> check = what -> {
            List<BlockPos> hit = wall.stream().filter(at -> level.getBlockState(at).isAir()).toList();
            Neutron.LOGGER.info("a great shell {}: {} blocks gone, the shield has {} of {}", what, hit.size(), strength(level, motor), before[0]);
            helper.assertTrue(hit.stream().noneMatch(at -> at.closerThan(middle, radius)), what + ": behind the shield went " + hit.stream().filter(at -> at.closerThan(middle, radius)).toList());
        };
        ticking(helper, middle).thenExecute(() -> {
            ShieldGameTests.powered(level, motor, 0, 0.8f, 1);
            // Right before the shield it meets something that stops it. Glass stands around that on both sides of the surface.
            BlockPos.betweenClosedStream(middle.offset(-10, -5, -5), middle.offset(-4, 5, 5)).map(BlockPos::immutable).forEach(wall::add);
            wall.remove(bedrock);
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
            level.setBlock(bedrock, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        }).thenExecuteAfter(3, () -> {
            before[0] = strength(level, motor);
            fire(level, middle.west(24), new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            check.accept("before the shield");
            helper.assertTrue(gone(level, wall) > 30, "outside there must be a ball, not " + gone(level, wall));
            helper.assertTrue(strength(level, motor) > before[0] - 0.02f, "that is no hit on the shield: " + strength(level, motor));
            clear(level, List.of(bedrock));
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            wall.clear();
            // Past it, half a block away, through a wall that goes on inside.
            BlockPos.betweenClosedStream(middle.offset(0, -3, 5), middle.offset(0, 3, 12)).map(BlockPos::immutable).forEach(wall::add);
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
            level.setBlock(end, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            fire(level, middle.offset(-24, 0, 8), new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            check.accept("past the shield");
            helper.assertTrue(level.getBlockState(middle.south(8)).isAir() && level.getBlockState(middle.south(9)).isAir(), "it must have gone through beside it");
            helper.assertTrue(strength(level, motor) > before[0] - 0.02f, "that is no hit on the shield either: " + strength(level, motor));
            clear(level, List.of(end));
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            wall.clear();
            BlockPos.betweenClosedStream(middle.offset(-6, -3, -3), middle.offset(-4, 3, 3)).map(BlockPos::immutable).forEach(wall::add);
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
            before[0] = strength(level, motor);
            fire(level, middle.west(24), new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            check.accept("into the shield");
            helper.assertTrue(strength(level, motor) < before[0] - 0.05f, "it must cost the shield strength: " + strength(level, motor));
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            clear(level, List.of(motor.above(), motor));
        }).thenSucceed();
    }

    /** Two great shells in one tick: the first bursts right before the shield, and only then does the second break it. The first hole still ends there. */
    @GameTest(template = "empty", batch = "flight_shield_breaks", timeoutTicks = 1200)
    public static void aShieldThatBreaksLaterHasSheltered(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = helper.absolutePos(new BlockPos(24, 60, 0));
        BlockPos motor = middle.below();
        BlockPos bedrock = middle.west(8);
        List<BlockPos> wall = BlockPos.betweenClosedStream(middle.offset(-10, -5, -5), middle.offset(-4, 5, 5)).map(BlockPos::immutable).filter(at -> !at.equals(bedrock)).toList();
        ticking(helper, middle).thenExecute(() -> {
            ShieldGameTests.powered(level, motor, 0, 0.8f, 1);
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
            level.setBlock(bedrock, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        }).thenExecuteAfter(3, () -> {
            helper.assertTrue(strength(level, motor) > 0.0f, "the shield must stand");
            fire(level, middle.west(24), new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null); // 15.5 blocks to the bedrock
            fire(level, middle.above(24), new Vec3(0.0, -1.0, 0.0), GREAT_GUN, null); // 16.5 blocks to the shield, and it flies 9 in a tick
        }).thenExecuteAfter(1, () -> landed(helper, 2)).thenWaitUntil(() -> helper.assertTrue(inTheAir() < 2, "both still fly")).thenExecute(() -> {
            helper.assertTrue(inTheAir() == 0, "both must have hit in the same tick, or this proves nothing");
            helper.assertTrue(strength(level, motor) == 0.0f, "the second must have broken the shield, but it has " + strength(level, motor));
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            List<BlockPos> hit = wall.stream().filter(at -> level.getBlockState(at).isAir()).toList();
            clear(level, List.of(bedrock, motor.above(), motor));
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            helper.assertTrue(hit.size() > 30, "outside there must be a ball, not " + hit.size());
            helper.assertTrue(hit.stream().noneMatch(at -> at.closerThan(middle, 7.5)), "behind the shield went " + hit.stream().filter(at -> at.closerThan(middle, 7.5)).toList());
        }).thenSucceed();
    }

    /** A shield without power has a last bit of strength when the shell bursts before it, and loses that in the same tick. The hit came first, so the hole ends there. */
    @GameTest(template = "empty", batch = "flight_shield_fades", timeoutTicks = 1200)
    public static void aShieldThatFadesAfterTheHitHasSheltered(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = helper.absolutePos(new BlockPos(24, 60, 0));
        BlockPos bedrock = middle.west(8);
        float fades = 0.001f; // of its full strength in a tick, see shields.toml
        List<BlockPos> wall = BlockPos.betweenClosedStream(middle.offset(-10, -5, -5), middle.offset(-4, 5, 5)).map(BlockPos::immutable).filter(at -> !at.equals(bedrock)).toList();
        Runnable shot = () -> {
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
            level.setBlock(bedrock, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            fire(level, middle.west(24), new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null);
        };
        int[] flies = new int[1];
        float[] before = new float[1];
        ticking(helper, middle).thenExecute(shot).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> {
            flies[0]++; // so many ticks after the shot it is over
            helper.assertTrue(inTheAir() == 0, "it still flies");
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(wall.stream().anyMatch(at -> level.getBlockState(at).isAir() && at.closerThan(middle, 7.5)), "without a shield it reaches in there, or this proves nothing");
            CompoundTag charge = new CompoundTag();
            charge.putInt("shield_type", 0);
            charge.putFloat("shield_strength", (flies[0] + 9.5f) * fades);
            ShieldGameTests.projector(level, middle, charge);
        }).thenWaitUntil(() -> {
            float left = strength(level, middle.below());
            helper.assertTrue(left > 0.0f && left < flies[0] * fades, "it has to fade first, and has " + left);
        }).thenExecute(shot).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> {
            float left = strength(level, middle.below());
            if (inTheAir() > 0) {
                before[0] = left;
            }
            helper.assertTrue(inTheAir() == 0, "it still flies");
            helper.assertTrue(before[0] > 0.0f && left == 0.0f, "it must fade to nothing in the tick of the hit, or this proves nothing: " + before[0] + ", then " + left);
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            List<BlockPos> hit = wall.stream().filter(at -> level.getBlockState(at).isAir()).toList();
            clear(level, List.of(bedrock, middle));
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            helper.assertTrue(hit.size() > 30, "outside there must be a ball, not " + hit.size());
            helper.assertTrue(hit.stream().noneMatch(at -> at.closerThan(middle, 7.5)), "behind the shield went " + hit.stream().filter(at -> at.closerThan(middle, 7.5)).toList());
        }).thenSucceed();
    }

    /** The surface of the shield runs through a pane of glass, and the tick ends between its face and that surface. The round has not come in yet, so its wide bore takes nothing in there. */
    @GameTest(template = "empty", batch = "flight_shield_ahead", timeoutTicks = 1200)
    public static void aWideBoreEndsAtAShieldThatIsStillAhead(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = helper.absolutePos(new BlockPos(24, 60, 0));
        BlockPos motor = middle.below();
        BlockPos hit = middle.offset(-7, 2, 0);
        List<BlockPos> wall = BlockPos.betweenClosedStream(hit.offset(0, -1, -1), hit.offset(0, 1, 1)).map(BlockPos::immutable).toList();
        ticking(helper, middle).thenExecute(() -> {
            ShieldGameTests.powered(level, motor, 0, 0.8f, 1);
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
        }).thenExecuteAfter(3, () -> {
            // 9 blocks in a tick: 8.9 to the glass, and 0.27 from there to the shield.
            Vec3 muzzle = Vec3.atCenterOf(hit).subtract(0.5 + 8.9, 0.0, 0.0);
            NeutronSimManager.getInstance().launch(new Launch(level, muzzle, new Vec3(1.0, 0.0, 0.0), GREAT_GUN, ARMOUR_PIERCING, at -> false, null, () -> true, result -> {}));
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> helper.assertTrue(level.getBlockState(hit).isAir(), "it must break the glass before the shield")).thenExecute(() -> {
            List<BlockPos> gone = wall.stream().filter(at -> level.getBlockState(at).isAir()).toList();
            boolean flies = inTheAir() == 1;
            float left = strength(level, motor);
            clear(level, List.of(motor.above(), motor));
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            helper.assertTrue(flies && left > 0.0f, "it must be between the glass and the shield, or this proves nothing: " + inTheAir() + " fly, the shield has " + left);
            helper.assertTrue(gone.contains(hit.above()), "outside the bore must be wide: " + gone);
            helper.assertTrue(gone.stream().noneMatch(at -> !at.equals(hit) && at.closerThan(middle, 7.5)), "behind the shield went " + gone);
        }).thenWaitUntil(() -> landed(helper)).thenSucceed();
    }

    /**
     * Twenty-five great shells at once tear more than goes in a tick. A shield that comes up meanwhile saves what has not gone
     * yet behind it.
     */
    @GameTest(template = "empty", batch = "flight_barrage", timeoutTicks = 1200)
    public static void aShieldThatComesUpSavesWhatStillStands(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = BlockPos.betweenClosedStream(muzzle.offset(16, -17, -17), muzzle.offset(31, 17, 17)).map(BlockPos::immutable).toList();
        BlockPos motor = muzzle.offset(26, -1, 0);
        List<BlockPos> inside = new ArrayList<>();
        List<BlockPos> outside = new ArrayList<>();
        List<Integer> standing = new ArrayList<>();
        ticking(helper, muzzle).thenExecute(() -> {
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
            for (int y = -14; y <= 14; y += 7) {
                for (int z = -14; z <= 14; z += 7) {
                    fire(level, muzzle.offset(0, y, z), new Vec3(1.0, 0.0, 0.0), GREAT_GUN, null);
                }
            }
        }).thenExecuteAfter(1, () -> landed(helper, 25)).thenWaitUntil(() -> {
            helper.assertTrue(inTheAir() == 0, "all must have hit");
        }).thenExecute(() -> ShieldGameTests.powered(level, motor, 0, 0.8f, 1)).thenExecuteAfter(3, () -> {
            helper.assertTrue(NeutronSimManager.getInstance().isBreakingBlocks(), "there must be blocks left to break");
            wall.stream().filter(at -> level.getBlockState(at).is(Blocks.GLASS)).forEach(at -> (at.closerThan(motor.above(), 7.4) ? inside : outside).add(at));
            standing.add(inside.size() + outside.size());
        }).thenWaitUntil(() -> {
            standing.add((int) wall.stream().filter(at -> level.getBlockState(at).is(Blocks.GLASS)).count());
            landed(helper);
        }).thenExecute(() -> {
            int saved = gone(level, inside);
            int torn = gone(level, outside);
            Neutron.LOGGER.info("a shield came up in a barrage: of {} blocks in it {} went, of {} outside {}; standing by tick: {}", inside.size(), saved, outside.size(), torn, standing);
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            clear(level, List.of(motor.above(), motor));
            helper.assertTrue(saved == 0 && torn > 100, "of those in it " + saved + " went, and " + torn + " outside");
            for (int i = 1; i < standing.size(); i++) {
                helper.assertTrue(standing.get(i - 1) - standing.get(i) <= NeutronSimManager.MOST_BROKEN, "too many in one tick: " + standing);
            }
        }).thenSucceed();
    }

    private static int gone(ServerLevel level, List<BlockPos> blocks) {
        return (int) blocks.stream().filter(at -> level.getBlockState(at).isAir()).count();
    }

    /**
     * As many as there may be, all at a wall at once. Each is searched for once in a tick, along its own way and no more. The time
     * is only told, as that of a busy machine proves nothing. What they break goes over several ticks, so many blocks in each.
     */
    @GameTest(template = "empty", batch = "flight_many", timeoutTicks = 1200)
    public static void aFullSkyOfShells(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = BlockPos.betweenClosedStream(muzzle.offset(40, -16, -16), muzzle.offset(42, 15, 15)).map(BlockPos::immutable).toList();
        List<Launch.Result> results = new ArrayList<>();
        List<Long> micros = new ArrayList<>();
        List<FlightWork> work = new ArrayList<>();
        List<Integer> standing = new ArrayList<>(List.of(wall.size()));
        ticking(helper, muzzle).thenExecute(() -> {
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
            for (int y = -16; y < 16; y++) {
                for (int z = -16; z < 16; z++) {
                    fire(level, muzzle.offset(0, y, z), new Vec3(1.0, 0.0, 0.0), DECK_GUN, results);
                }
            }
            helper.assertTrue(!fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, results), "no more may wait");
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(results.stream().filter(Launch.Result::flew).count() == 1024 && results.size() == 1024, "all must fly, of " + results.size());
            helper.assertTrue(fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, results), "now one may wait again");
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(results.size() == 1025 && !results.getLast().flew(), "but there is no room for it in the air");
        }).thenWaitUntil(() -> {
            micros.add(NeutronSimManager.getInstance().lastFlightMicros());
            work.add(NeutronSimManager.getInstance().lastFlightWork());
            standing.add((int) wall.stream().filter(at -> level.getBlockState(at).is(Blocks.GLASS)).count());
            landed(helper);
        }).thenExecute(() -> {
            long left = standing.getLast();
            List<Integer> gone = IntStream.range(1, standing.size()).mapToObj(i -> standing.get(i - 1) - standing.get(i)).filter(n -> n > 0).toList();
            Neutron.LOGGER.info("blocks that went in each tick: {}", gone);
            helper.assertTrue(gone.stream().allMatch(n -> n <= NeutronSimManager.MOST_BROKEN), "too many in one tick: " + gone);
            helper.assertTrue(gone.contains(NeutronSimManager.MOST_BROKEN), "that many must have been too many for one tick: " + gone);
            Neutron.LOGGER.info("1024 shells in the air took, in us for each tick: {}, for {}; {} blocks of glass are left", micros, work, left);
            // A shell falls by half a block on its way, so a few meet a hole that another one made.
            helper.assertTrue(left > 900 && left < 1124, "each must break about two blocks, " + left + " of 3072 are left");
            assertNoWorkTwice(helper, work, 1024);
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
        }).thenSucceed();
    }

    /** Also that anything was counted at all: a counter that nobody feeds proves nothing. */
    private static void assertNoWorkTwice(GameTestHelper helper, List<FlightWork> work, int shells) {
        int ways = work.stream().mapToInt(FlightWork::ways).sum();
        helper.assertTrue(ways >= 2 * shells && work.stream().mapToInt(FlightWork::blocks).sum() >= ways && work.stream().mapToInt(FlightWork::asked).sum() > 0, "what " + shells + " shells did must be counted: " + work);
        helper.assertTrue(work.stream().allMatch(done -> done.ways() <= shells), "each shell must be searched for once in a tick: " + work);
        helper.assertTrue(work.stream().allMatch(done -> done.blocks() <= MOST_BLOCKS * done.ways()), "each only along its own way: " + work);
        helper.assertTrue(work.stream().allMatch(done -> done.asked() <= 64), "bodies must be asked for once in each section and not for each shell: " + work);
    }

    /** Players are told what a shell hit, where, and what it did there. */
    @GameTest(template = "empty", batch = "flight_told", timeoutTicks = 1200)
    public static void playersAreToldOfHits(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = List.of(muzzle.east(10), muzzle.east(11), muzzle.east(12));
        List<NeutronFlightsPayload.Hit> hits = hitsSeenFrom(helper, muzzle);
        ticking(helper, muzzle).thenExecute(() -> {
            level.setBlockAndUpdate(wall.get(0), GLASS);
            level.setBlockAndUpdate(wall.get(1), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(wall.get(2), IRON);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(hits.stream().map(NeutronFlightsPayload.Hit::how).toList().equals(List.of(NeutronFlightsPayload.BROKE, NeutronFlightsPayload.BROKE, NeutronFlightsPayload.STUCK)), "two break and one stops it: " + hits);
            helper.assertTrue(hits.stream().map(hit -> Block.stateById(hit.block())).toList().equals(List.of(GLASS, Blocks.STONE.defaultBlockState(), IRON)), "each names its block: " + hits);
            for (int i = 0; i < 3; i++) {
                double off = hits.get(i).at().x - wall.get(i).getX();
                helper.assertTrue(Math.abs(off) < 0.02 && hits.get(i).way().x > 0.99, "it is hit on its face, not " + off + " beside it");
            }
            clear(level, wall);
        }).thenSucceed();
    }

    /** A shell that meets a block right at its corner, on its way to the next one, has hit the first. */
    @GameTest(template = "empty", batch = "flight_corner", timeoutTicks = 1200)
    public static void aHitAtACornerNamesTheBlockThatWasHit(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos iron = muzzle.offset(8, 0, 6);
        List<NeutronFlightsPayload.Hit> hits = hitsSeenFrom(helper, muzzle);
        ticking(helper, muzzle).thenExecute(() -> {
            level.setBlockAndUpdate(iron, IRON);
            level.setBlockAndUpdate(iron.east(), GLASS);
            fire(level, muzzle, new Vec3(iron.getX() + 0.98, muzzle.getY() + 0.5, iron.getZ()).subtract(Vec3.atCenterOf(muzzle)), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(!hits.isEmpty(), "it must hit");
            Vec3 at = hits.getFirst().at().subtract(Vec3.atLowerCornerOf(iron));
            helper.assertTrue(Block.stateById(hits.getFirst().block()).equals(IRON) && at.x > 0.95 && at.x < 1.0 && Math.abs(at.z) < 0.01, "the iron is hit, at its corner: " + hits + ", there at " + at);
            clear(level, List.of(iron, iron.east()));
        }).thenSucceed();
    }

    /** Fills up while the test runs. */
    private static List<NeutronFlightsPayload.Hit> hitsSeenFrom(GameTestHelper helper, BlockPos eye) {
        List<NeutronFlightsPayload.Hit> hits = new ArrayList<>();
        helper.onEachTick(() -> hits.addAll(NeutronSimManager.getInstance().flightNews(helper.getLevel().dimension(), Vec3.atCenterOf(eye)).hits()));
        return hits;
    }

    /** The whole way of a player: load, man, look, fire, reload, leave. */
    @GameTest(template = "empty", batch = "deck_gun", timeoutTicks = 1200)
    public static void aPlayerLoadsAimsAndFires(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = BlockPos.betweenClosedStream(at.offset(20, -1, -6), at.offset(20, 6, 6)).map(BlockPos::immutable).toList();
        BlockPos target = at.offset(20, 4, -4);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Player other = helper.makeMockPlayer(GameType.SURVIVAL);
        ItemStack shells = new ItemStack(CombatItems.ARMOUR_PIERCING_SHELL.get(), 3);
        ticking(helper, at).thenExecute(() -> {
            wall.forEach(block -> level.setBlockAndUpdate(block, GLASS));
            level.setBlockAndUpdate(at, CombatBlocks.DECK_GUN.get().defaultBlockState().setValue(DeckGunBlock.FACING, Direction.EAST));
            player.setPos(at.getX() - 1.0, at.getY(), at.getZ() + 0.5);
            DeckGunBlockEntity.pullTrigger(player);
            use(level, at, player, shells);
            helper.assertTrue(gun(level, at).isLoaded() && shells.getCount() == 2, "it must take one shell, " + shells.getCount() + " are left");
            use(level, at, player, shells);
            helper.assertTrue(shells.getCount() == 2, "it holds only one");
            use(level, at, player, ItemStack.EMPTY);
            use(level, at, other, ItemStack.EMPTY);
            helper.assertTrue(gun(level, at).gunner() == player, "only the first may man it");
            player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(target));
        }).thenExecuteAfter(15, () -> {
            helper.assertTrue(gun(level, at).isLoaded() && inTheAir() == 0, "nobody at the gun has pulled the trigger yet");
            DeckGunBlockEntity.pullTrigger(other);
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(gun(level, at).isLoaded() && inTheAir() == 0, "who does not man it cannot fire it");
            DeckGunBlockEntity.pullTrigger(player);
            DeckGunBlockEntity.pullTrigger(player);
            helper.assertTrue(gun(level, at).isLoaded(), "until it flies the shell is in the gun");
        }).thenExecuteAfter(1, () -> {
            landed(helper, 1);
            helper.assertTrue(!gun(level, at).isLoaded(), "now it is not");
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            List<BlockPos> hit = wall.stream().filter(block -> level.getBlockState(block).isAir()).toList();
            helper.assertTrue(hit.equals(List.of(target)), "it must hit what the player looks at, " + target + ", not " + hit);
            helper.assertTrue(level.getBlockState(at).is(CombatBlocks.DECK_GUN.get()), "the gun must stand");
            use(level, at, player, shells);
            helper.assertTrue(!gun(level, at).isLoaded() && shells.getCount() == 2, "it takes its time before it can be loaded again");
        }).thenExecuteAfter(GunTuning.DECK_GUN.reloadTicks(), () -> {
            use(level, at, player, shells);
            helper.assertTrue(gun(level, at).isLoaded(), "now it can be loaded");
            player.setShiftKeyDown(true);
        }).thenExecuteAfter(2, () -> {
            DeckGunBlockEntity.pullTrigger(player);
            helper.assertTrue(gun(level, at).gunner() == null && gun(level, at).isLoaded(), "who sneaks leaves the gun");
            clear(level, wall);
            clear(level, List.of(at));
        }).thenSucceed();
    }

    /** It turns no faster and no farther than its table says. */
    @GameTest(template = "empty", batch = "deck_gun_limits", timeoutTicks = 1200)
    public static void aGunTurnsWithinItsLimits(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0));
        GunTuning gun = GunTuning.DECK_GUN;
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        int turning = (int) Math.ceil(gun.traverse() / gun.turnPerTick());
        ticking(helper, at).thenExecute(() -> {
            level.setBlockAndUpdate(at, CombatBlocks.DECK_GUN.get().defaultBlockState().setValue(DeckGunBlock.FACING, Direction.SOUTH));
            player.setPos(at.getX() + 0.5, at.getY() + 1.0, at.getZ() + 0.5);
            use(level, at, player, ItemStack.EMPTY);
            player.setYHeadRot(175.0f);
            player.setXRot(-85.0f);
        }).thenExecuteAfter(10, () -> {
            float side = gun(level, at).aim().side();
            helper.assertTrue(side > 0.0f && side <= 11 * gun.turnPerTick(), "in ten ticks it cannot have turned by " + side);
        }).thenExecuteAfter(turning, () -> {
            GunAim aim = gun(level, at).aim();
            helper.assertTrue(aim.side() == gun.traverse() && aim.up() == gun.highest(), "it must stop at its limits, not at " + aim);
            player.setYHeadRot(0.0f);
            player.setXRot(85.0f);
        }).thenExecuteAfter(turning, () -> {
            GunAim aim = gun(level, at).aim();
            helper.assertTrue(Math.abs(aim.side()) < 1.0f && aim.up() == gun.lowest(), "it must come back and stop at its lowest, not at " + aim);
            player.setPos(at.getX() + 0.5, at.getY() + 9.0, at.getZ() + 0.5);
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(gun(level, at).gunner() == null, "who goes away leaves the gun");
            clear(level, List.of(at));
        }).thenSucceed();
    }

    /** Where nobody may break anything, two shells at once make no hole, and what stands behind is safe. */
    @GameTest(template = "empty", batch = "flight_protected", timeoutTicks = 1200)
    public static void aProtectedWallStandsAndShelters(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos wall = muzzle.east(12);
        BlockPos behind = muzzle.east(14);
        int[] asked = new int[1];
        Consumer<BlockEvent.BreakEvent> protection = event -> {
            if (event.getPos().equals(wall)) {
                asked[0]++;
                event.setCanceled(true);
            }
        };
        ticking(helper, muzzle).thenExecute(() -> {
            NeoForge.EVENT_BUS.addListener(protection);
            Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(protection));
            level.setBlockAndUpdate(wall, GLASS);
            level.setBlockAndUpdate(behind, GLASS);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 2)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            NeoForge.EVENT_BUS.unregister(protection);
            helper.assertTrue(asked[0] == 2, "each shell must ask once, not " + asked[0] + " times");
            helper.assertTrue(level.getBlockState(wall).is(Blocks.GLASS) && level.getBlockState(behind).is(Blocks.GLASS), "both must stand");
            clear(level, List.of(wall, behind));
        }).thenSucceed();
    }

    /** Whoever cannot fight any more cannot fire either, not even in the tick in which that happens. */
    @GameTest(template = "empty", batch = "deck_gun_rights", timeoutTicks = 1200)
    public static void whoMayNotServeTheGunCannotFireIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0));
        List<Consumer<TestPlayer>> faults = List.of(
            player -> player.spectates = true, player -> player.setHealth(0.0f), player -> player.setShiftKeyDown(true),
            player -> player.setPos(at.getX() + 9.0, at.getY(), at.getZ()), Entity::discard
        );
        GameTestSequence steps = ticking(helper, at).thenExecute(() -> {
            level.setBlockAndUpdate(at, CombatBlocks.DECK_GUN.get().defaultBlockState());
            use(level, at, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(CombatItems.ARMOUR_PIERCING_SHELL.get()));
        });
        for (int i = 0; i < faults.size(); i++) {
            int fault = i;
            steps.thenExecute(() -> {
                TestPlayer player = new TestPlayer(level);
                player.setPos(at.getX() + 0.5, at.getY() + 1.0, at.getZ() + 0.5);
                use(level, at, player, ItemStack.EMPTY);
                helper.assertTrue(gun(level, at).gunner() == player, "fault " + fault + ": the player must get the gun first");
                faults.get(fault).accept(player);
                DeckGunBlockEntity.pullTrigger(player);
                helper.assertTrue(gun(level, at).gunner() == null, "fault " + fault + ": the gun must be free");
                use(level, at, player, ItemStack.EMPTY);
                helper.assertTrue(gun(level, at).gunner() == null, "fault " + fault + ": the player must not get it again");
            }).thenExecuteAfter(2, () -> helper.assertTrue(inTheAir() == 0 && gun(level, at).isLoaded(), "fault " + fault + ": it must not fire"));
        }
        steps.thenExecute(() -> clear(level, List.of(at))).thenSucceed();
    }

    /** Between the pull and the shot the gun is broken, or unloaded and loaded again. The shell is there once in any case. */
    @GameTest(template = "empty", batch = "deck_gun_gone", timeoutTicks = 1200)
    public static void aGunThatGoesDoesNotFire(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0));
        AABB around = new AABB(at).inflate(4.0);
        TestPlayer player = new TestPlayer(level);
        player.setPos(at.getX() + 0.5, at.getY() + 1.0, at.getZ() + 0.5);
        Runnable pull = () -> {
            level.setBlockAndUpdate(at, CombatBlocks.DECK_GUN.get().defaultBlockState());
            use(level, at, player, new ItemStack(CombatItems.ARMOUR_PIERCING_SHELL.get()));
            use(level, at, player, ItemStack.EMPTY);
            DeckGunBlockEntity.pullTrigger(player);
        };
        ticking(helper, at).thenExecute(() -> {
            pull.run();
            level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        }).thenExecuteAfter(2, () -> {
            List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class, around);
            helper.assertTrue(inTheAir() == 0, "a gun that is gone must not fire");
            helper.assertTrue(dropped.size() == 1 && dropped.getFirst().getItem().getCount() == 1, "its shell must lie there once, not " + dropped);
            dropped.forEach(Entity::discard);
            pull.run();
            CompoundTag saved = gun(level, at).saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(at);
            level.setBlockEntity(BlockEntity.loadStatic(at, level.getBlockState(at), saved, level.registryAccess()));
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(inTheAir() == 0 && gun(level, at).isLoaded() && gun(level, at).gunner() == null, "the loaded gun has its shell, and nobody fired it");
            // The same with the wait after a shot.
            use(level, at, player, ItemStack.EMPTY);
            DeckGunBlockEntity.pullTrigger(player);
        }).thenExecuteAfter(1, () -> {
            landed(helper, 1);
            CompoundTag saved = gun(level, at).saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(at);
            level.setBlockEntity(BlockEntity.loadStatic(at, level.getBlockState(at), saved, level.registryAccess()));
        }).thenExecuteAfter(GunTuning.DECK_GUN.reloadTicks() / 2, () -> {
            use(level, at, player, new ItemStack(CombatItems.ARMOUR_PIERCING_SHELL.get()));
            helper.assertTrue(!gun(level, at).isLoaded(), "it must still be reloading");
        }).thenExecuteAfter(GunTuning.DECK_GUN.reloadTicks() / 2, () -> {
            use(level, at, player, new ItemStack(CombatItems.ARMOUR_PIERCING_SHELL.get()));
            helper.assertTrue(gun(level, at).isLoaded(), "no time may be lost by loading the world");
            clear(level, List.of(at));
            level.getEntitiesOfClass(ItemEntity.class, around).forEach(Entity::discard);
        }).thenWaitUntil(() -> landed(helper)).thenSucceed();
    }

    /**
     * Looking and shooting out of the loaded world loads nothing. The place is far from all other tests, and the chunks that
     * are watched lie within the gunner's sight but farther out than anything the test itself keeps loaded.
     */
    @GameTest(template = "empty", batch = "flight_edge", timeoutTicks = 1200)
    public static void nothingIsLoadedForAShot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0)).north(3000);
        TestPlayer player = new TestPlayer(level);
        Supplier<List<Integer>> loaded = () -> IntStream.rangeClosed(8, 11)
            .filter(away -> level.getChunkSource().getChunkNow((at.getX() >> 4) + away, at.getZ() >> 4) != null).boxed().toList();
        ticking(helper, at).thenExecute(() -> {
            helper.assertTrue(loaded.get().isEmpty(), "nothing may be loaded there yet: " + loaded.get());
            level.setBlockAndUpdate(at, CombatBlocks.DECK_GUN.get().defaultBlockState().setValue(DeckGunBlock.FACING, Direction.EAST));
            player.setPos(at.getX() + 0.5, at.getY() + 1.0, at.getZ() + 0.5);
            player.setYHeadRot(-90.0f);
            use(level, at, player, new ItemStack(CombatItems.ARMOUR_PIERCING_SHELL.get()));
            use(level, at, player, ItemStack.EMPTY);
        }).thenExecuteAfter(20, () -> {
            helper.assertTrue(gun(level, at).gunner() == player && loaded.get().isEmpty(), "aiming must load nothing: " + loaded.get());
            DeckGunBlockEntity.pullTrigger(player);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(loaded.get().isEmpty(), "the shell must load nothing: " + loaded.get());
            clear(level, List.of(at));
        }).thenSucceed();
    }

    /** A way with more shields than anybody can look at in a tick holds nobody else up, and its shell still stops at one. */
    @GameTest(template = "empty", batch = "flight_many_shields", timeoutTicks = 1200)
    public static void aCrowdOfShieldsHoldsNobodyUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos free = muzzle.south(30);
        List<BlockPos> projectors = BlockPos.betweenClosedStream(muzzle.offset(12, -4, -4), muzzle.offset(18, 5, 4)).filter(at -> (at.getX() + at.getZ()) % 2 == 0)
            .map(BlockPos::immutable).toList();
        List<BlockPos> glass = List.of(free.east(8));
        ticking(helper, muzzle).thenExecute(() -> {
            CompoundTag tag = new CompoundTag();
            tag.putInt("shield_type", 0);
            tag.putFloat("shield_strength", 1.0f);
            projectors.forEach(at -> ShieldGameTests.projector(level, at, tag));
            glass.forEach(at -> level.setBlockAndUpdate(at, GLASS));
        }).thenExecuteAfter(3, () -> {
            helper.assertTrue(projectors.size() > 300, "that is no crowd: " + projectors.size());
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
            fire(level, free, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 2)).thenExecuteAfter(4, () -> {
            helper.assertTrue(level.getBlockState(glass.getFirst()).isAir(), "the other shell must not have waited");
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(projectors.stream().allMatch(at -> level.getBlockState(at).is(CombatBlocks.SHIELD_PROJECTOR.get())), "every projector must stand");
            clear(level, projectors);
        }).thenSucceed();
    }

    /**
     * A dense crowd in the way of a full sky of shells: each body is hit once by each, and no tick takes too long. What makes it
     * long is a search of the crowd for every shell, so searches and looks are counted. The time is only told, see {@link #aFullSkyOfShells}.
     */
    @GameTest(template = "empty", batch = "flight_crowd", timeoutTicks = 1200)
    public static void aDenseCrowdIsHitWholeAndInTime(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<CountingPig> crowd = new ArrayList<>();
        List<Long> micros = new ArrayList<>();
        List<FlightWork> work = new ArrayList<>();
        int shells = 256;
        ticking(helper, muzzle).thenExecute(() -> {
            for (int i = 0; i < 200; i++) {
                // Forty at each of five places, right behind each other.
                crowd.add(CountingPig.at(level, Vec3.atCenterOf(muzzle).add(10.0 + i % 5 * 0.4, -0.5, 0.0)));
            }
            for (int i = 0; i < shells; i++) {
                // Each has a gunner of its own, so that a pig knows whose shell it was.
                Entity gunner = new Marker(EntityType.MARKER, level);
                NeutronSimManager.getInstance().launch(new Launch(
                    level, Vec3.atCenterOf(muzzle), new Vec3(1.0, 0.0, 0.0), DECK_GUN, ARMOUR_PIERCING, at -> false, gunner, () -> true, result -> {}
                ));
            }
        }).thenExecuteAfter(1, () -> landed(helper, shells)).thenWaitUntil(() -> {
            micros.add(NeutronSimManager.getInstance().lastFlightMicros());
            work.add(NeutronSimManager.getInstance().lastFlightWork());
            landed(helper);
        }).thenExecute(() -> {
            Neutron.LOGGER.info("{} shells through a crowd of {} took, in us for each tick: {}, for {}", shells, crowd.size(), micros, work);
            List<String> wrong = crowd.stream().filter(pig -> pig.by.size() != shells || pig.hits != shells).map(pig -> pig.hits + " hits by " + pig.by.size()).toList();
            crowd.forEach(Entity::discard);
            helper.assertTrue(wrong.isEmpty(), "each of the " + shells + " shells must hit each body once, but " + wrong.size() + " bodies had: " + wrong);
            helper.assertTrue(work.stream().mapToInt(FlightWork::lookedAt).sum() >= shells * crowd.size(), "each shell must have looked at each body: " + work);
            // Once for each section with a shell in it, of which there are a handful at most. One way may go over the 40,000 looks that all have.
            helper.assertTrue(work.stream().allMatch(done -> done.asked() <= 8 && done.lookedAt() <= 40_000 + 2 * crowd.size()), "the crowd must not be searched anew for every shell: " + work);
            assertNoWorkTwice(helper, work, shells);
        }).thenSucceed();
    }

    /**
     * All hits of a tick are decided before the first of them does anything. Whoever that first one takes away is not hit,
     * whoever it only moves is hit once, and running along with the shell does not make it twice.
     */
    @GameTest(template = "empty", batch = "flight_moving", timeoutTicks = 1200)
    public static void whoMovesIsHitOnceOrNotAtAll(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerLevel elsewhere = level.getServer().getLevel(Level.NETHER);
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        Vec3 line = Vec3.atCenterOf(muzzle).add(0.0, -0.5, 0.0);
        List<CountingPig> pigs = new ArrayList<>();
        Entity[] gone = new Entity[1];
        ticking(helper, muzzle).thenExecute(() -> {
            // The shell passes all five in its second tick, which ends inside the last one.
            for (double x : new double[] {8.0, 9.5, 11.0, 12.5, 13.8}) {
                pigs.add(CountingPig.at(level, line.add(x, 0.0, 0.0)));
            }
            pigs.get(0).whenHit = () -> {
                pigs.get(1).discard();
                pigs.get(2).teleportTo(line.x, line.y + 30.0, line.z);
                gone[0] = pigs.get(3).changeDimension(new DimensionTransition(elsewhere, new Vec3(line.x, 100.0, line.z), Vec3.ZERO, 0.0f, 0.0f, DimensionTransition.DO_NOTHING));
            };
            CountingPig runner = pigs.get(4);
            runner.whenHit = () -> runner.setPos(runner.position().add(5.0, 0.0, 0.0));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenExecuteAfter(6, () -> {
            List<Integer> hits = pigs.stream().map(pig -> pig.hits).toList();
            helper.assertTrue(hits.equals(List.of(1, 0, 1, 0, 1)), "the first, the moved and the runner are hit once, the other two not at all: " + hits);
            helper.assertTrue(gone[0] instanceof Pig other && other.level() == elsewhere && other.getHealth() == other.getMaxHealth(), "in the other dimension nothing hits it");
            pigs.forEach(Entity::discard);
            gone[0].discard();
        }).thenWaitUntil(() -> landed(helper)).thenSucceed();
    }

    /** Stays where it is, whatever hits it, and counts. */
    private static final class CountingPig extends Pig {
        final Set<Entity> by = new HashSet<>();
        int hits;
        Runnable whenHit = () -> {};

        CountingPig(ServerLevel level) {
            super(EntityType.PIG, level);
        }

        /** Hangs in the air there and waits. */
        static CountingPig at(ServerLevel level, Vec3 place) {
            CountingPig pig = new CountingPig(level);
            pig.setPos(place);
            pig.setNoGravity(true);
            pig.setNoAi(true);
            level.addFreshEntity(pig);
            return pig;
        }

        @Override
        public boolean hurt(DamageSource source, float amount) {
            hits++;
            by.add(source.getEntity());
            whenHit.run();
            return false;
        }

        @Override
        public boolean isPushable() {
            return false;
        }

        @Override
        protected void doPush(Entity other) {}
    }

    /** A player whose way of playing can change. */
    private static final class TestPlayer extends Player {
        boolean spectates;

        TestPlayer(ServerLevel level) {
            super(level, BlockPos.ZERO, 0.0f, new GameProfile(UUID.randomUUID(), "gunner"));
        }

        @Override
        public boolean isSpectator() {
            return spectates;
        }

        @Override
        public boolean isCreative() {
            return false;
        }
    }

    private static DeckGunBlockEntity gun(ServerLevel level, BlockPos at) {
        return (DeckGunBlockEntity) level.getBlockEntity(at);
    }

    private static void use(ServerLevel level, BlockPos at, Player player, ItemStack inHand) {
        player.setItemInHand(InteractionHand.MAIN_HAND, inHand);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false);
        ItemInteractionResult taken = level.getBlockState(at).useItemOn(inHand, level, player, InteractionHand.MAIN_HAND, hit);
        if (taken == ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION) {
            level.getBlockState(at).useWithoutItem(level, player, hit);
        }
    }

    /** Whoever is there sees the shot, and whoever comes a second later is told once of the smoke that still hangs there, and how old it is. */
    @GameTest(template = "empty", batch = "flight_smoke", timeoutTicks = 1200)
    public static void whoComesLateHearsOfTheSmoke(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        ServerPlayer witness = watching(helper, muzzle);
        List<Integer> shots = new ArrayList<>();
        ServerPlayer[] late = new ServerPlayer[1];
        ticking(helper, muzzle).thenExecuteAfter(2, () -> {
            told(witness);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(20, () -> {
            for (CustomPacketPayload news : told(witness)) {
                helper.assertTrue(!(news instanceof NeutronCloudsPayload), "who saw the shot is not told of its smoke");
                if (news instanceof NeutronFlightsPayload flights) {
                    flights.rounds().stream().filter(round -> round.reason() == NeutronFlightsPayload.LAUNCHED).forEach(round -> shots.add(round.id()));
                }
            }
            helper.assertTrue(shots.size() == 1, "the shot is seen: " + shots);
            late[0] = watching(helper, muzzle);
        }).thenExecuteAfter(10, () -> {
            List<NeutronCloudsPayload.Cloud> clouds = told(late[0]).stream().filter(NeutronCloudsPayload.class::isInstance)
                .flatMap(news -> ((NeutronCloudsPayload) news).clouds().stream()).filter(cloud -> cloud.seed() == shots.getFirst()).toList(); // other tests have fired as well
            helper.assertTrue(clouds.size() == 1, "told once: " + clouds);
            NeutronCloudsPayload.Cloud cloud = clouds.getFirst();
            helper.assertTrue(cloud.gun() == DECK_GUN && cloud.age() >= 15 && cloud.age() <= 30 && cloud.at().closerThan(Vec3.atCenterOf(muzzle), 2.0), "the smoke of this shot: " + cloud);
        }).thenSucceed();
    }

    /** A player whose messages are kept, until the test is over. */
    private static ServerPlayer watching(GameTestHelper helper, BlockPos at) {
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(helper.getLevel());
        ModuleGameTests.whenOver(helper, () -> helper.getLevel().getServer().getPlayerList().remove(player));
        player.setGameMode(GameType.SPECTATOR);
        player.teleportTo(at.getX() + 0.5, at.getY() + 3.0, at.getZ() + 0.5);
        return player;
    }

    /** Which of our messages have gone to this player since the last look. */
    private static List<CustomPacketPayload> told(ServerPlayer player) {
        EmbeddedChannel wire = (EmbeddedChannel) player.connection.getConnection().channel();
        wire.flushOutbound();
        List<CustomPacketPayload> all = new ArrayList<>();
        for (Object sent = wire.readOutbound(); sent != null; sent = wire.readOutbound()) {
            for (Object packet : sent instanceof ClientboundBundlePacket bundle ? bundle.subPackets() : List.of(sent)) {
                if (packet instanceof ClientboundCustomPayloadPacket ours) {
                    all.add(ours.payload());
                }
            }
        }
        return all;
    }

    private static boolean fire(ServerLevel level, BlockPos muzzle, Vec3 bore, int gun, List<Launch.Result> results) {
        return fire(level, muzzle, bore, gun, ARMOUR_PIERCING, at -> false, results);
    }

    private static boolean fire(ServerLevel level, BlockPos muzzle, Vec3 bore, int gun, int shell, Predicate<BlockPos> own, List<Launch.Result> results) {
        return NeutronSimManager.getInstance().launch(new Launch(level, Vec3.atCenterOf(muzzle), bore, gun, shell, own, null, () -> true, result -> {
            if (results != null) {
                results.add(result);
            }
        }));
    }

    private static int inTheAir() {
        return NeutronSimManager.getInstance().roundsInTheAir();
    }

    private static void landed(GameTestHelper helper) {
        landed(helper, 0);
    }

    private static void landed(GameTestHelper helper, int left) {
        helper.assertTrue(inTheAir() == left, inTheAir() + " are in the air, not " + left);
        helper.assertTrue(left > 0 || !NeutronSimManager.getInstance().isBreakingBlocks(), "blocks still break");
    }

    private static float strength(ServerLevel level, BlockPos motor) {
        return ((ShieldProjectorBlockEntity) level.getBlockEntity(motor.above())).strength();
    }

    private static GameTestSequence ticking(GameTestHelper helper, BlockPos muzzle) {
        return ShieldGameTests.ticking(helper, muzzle, 48);
    }

    private static void clear(ServerLevel level, List<BlockPos> blocks) {
        blocks.forEach(at -> level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState()));
    }
}
