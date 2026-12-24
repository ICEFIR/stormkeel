package dev.projectneutron.neutron.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.base.DirectionalKineticBlock;
import com.simibubi.create.content.kinetics.base.IRotate;
import com.simibubi.create.content.kinetics.deployer.DeployerBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.LoadedTerrain;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.projectneutron.neutron.module.Fill;
import dev.projectneutron.neutron.module.Fills;
import dev.projectneutron.neutron.module.LevelSite;
import dev.projectneutron.neutron.module.ModuleBodyBlock;
import dev.projectneutron.neutron.module.ModuleBodyEntity;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.Part;
import dev.projectneutron.neutron.module.Plate;
import dev.projectneutron.neutron.module.PlatePlacement;
import dev.projectneutron.neutron.module.WingShape.Pose;
import dev.projectneutron.neutron.module.Plates;
import dev.projectneutron.neutron.sim.Armour;
import dev.projectneutron.neutron.sim.Launch;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelSerializer;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Armor plates between two edges: where they may stand, what holds them, and that they are saved, flown and taken away whole. Each test has its own place, high up. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PlateGameTests {
    private static final int FALLS = 60;   // ticks after which a plate without a hold must be gone

    private PlateGameTests() {}

    private static BlockPos place(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(2, 70, 2));
        clear(helper.getLevel(), at);
        ModuleGameTests.whenOver(helper, () -> clear(helper.getLevel(), at));
        return at;
    }

    private static void clear(ServerLevel level, BlockPos at) {
        BlockPos.betweenClosed(at.offset(-8, -8, -8), at.offset(26, 16, 26)).forEach(p -> {
            if (!level.getBlockState(p).isAir()) {
                level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        });
        level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(30, 90, 30)).forEach(ItemEntity::discard);
    }

    private static void stone(ServerLevel level, BlockPos at) {
        level.setBlock(at, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
    }

    private static Vector3d[] at(BlockPos from, double... numbers) {
        Vector3d[] out = new Vector3d[numbers.length / 3];
        for (int i = 0; i < out.length; i++) {
            out[i] = new Vector3d(from.getX() + numbers[3 * i], from.getY() + numbers[3 * i + 1], from.getZ() + numbers[3 * i + 2]);
        }
        return out;
    }

    private static Plates.Refusal set(ServerLevel level, Vector3d[] corners) {
        return Plates.place(level, BlockPos.containing(corners[2].x, corners[2].y, corners[2].z), corners, Plate.STEPS[Plate.NORMAL], BuildingBlocks.RIVETED_IRON.get().defaultBlockState());
    }

    private static void built(GameTestHelper helper, Plates.Refusal said, String what) {
        helper.assertTrue(said == null, what + ": " + (said == null ? "" : said.why().getString()));
    }

    private static void refused(GameTestHelper helper, Plates.Refusal said, String wanted) {
        String key = said != null && said.why().getContents() instanceof TranslatableContents text ? text.getKey() : "nothing";
        helper.assertTrue(key.equals("neutron.plate." + wanted), "refused for " + wanted + " expected, got " + key);
    }

    private static List<Plates.Kept> all(ServerLevel level, BlockPos at) {
        return List.copyOf(Plates.near(level, new AABB(at).inflate(8).expandTowards(18, 8, 18)));
    }

    private static List<ModuleBodyEntity> bodies(ServerLevel level, BlockPos at) {
        List<ModuleBodyEntity> out = new ArrayList<>();
        BlockPos.betweenClosed(at.offset(-8, -8, -8), at.offset(26, 16, 26)).forEach(p -> {
            if (level.getBlockState(p).is(NeutronBlocks.MODULE_BODY.get())) {
                out.add((ModuleBodyEntity) level.getBlockEntity(p));
            }
        });
        return out;
    }

    private static int dropped(ServerLevel level, BlockPos at) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(30, 90, 30), i -> i.getItem().is(NeutronItems.ARMOR_PLATE.get())).stream().mapToInt(i -> i.getItem().getCount()).sum();
    }

    private static void gone(GameTestHelper helper, BlockPos at, int items) {
        ServerLevel level = helper.getLevel();
        helper.assertTrue(all(level, at).isEmpty() && bodies(level, at).isEmpty() && dropped(level, at) == items,
            all(level, at).size() + " plates and " + bodies(level, at).size() + " spaces left, " + dropped(level, at) + " of " + items + " items");
    }

    /** From the edge of a low block to that of a high one, four wide and five long. */
    private static Vector3d[] ramp(BlockPos at) {
        return at(at, 0, 1, 5, 4, 1, 5, 4, 4, 1, 0, 4, 1);
    }

    private static void ends(ServerLevel level, BlockPos at) {
        stone(level, at.offset(0, 0, 4));
        stone(level, at.offset(0, 3, 0));
    }

    // --- Standing ------------------------------------------------------------------------------------

    @GameTest(template = "empty", batch = "plate_stands", timeoutTicks = 300)
    public static void aPlateStandsBetweenTwoEdgesOrSaysWhyNot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), block = at.offset(1, 2, 3);
        stone(level, at.offset(0, 0, 4));
        refused(helper, set(level, ramp(at)), "no_hold");
        stone(level, at.offset(0, 3, 0));
        refused(helper, set(level, at(at, 0, 1, 5, 4, 1, 5, 4, 14, -9, 0, 14, -9)), "too_large");
        refused(helper, set(level, at(at, 0, 1, 5, Double.NaN, 1, 5, 4, 4, 1, 0, 4, 1)), "too_large");
        refused(helper, set(level, at(at, 0, 1, 5, 0.1, 1, 5, 0.1, 1, 4.9, 0, 1, 4.9)), "too_small");
        stone(level, block);
        refused(helper, set(level, ramp(at)), "in_the_way");
        helper.assertTrue(block.equals(set(level, ramp(at)).at()), "the block in the way is named by its place");
        level.setBlock(block, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        refused(helper, set(level, ramp(at)), "in_the_way");
        level.setBlock(block, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        LevelSite site = new LevelSite(level);
        Part stranger = new Part(at.offset(0, 3, 0), 1);
        helper.assertTrue(site.put(block, stranger, Fill.of(-1), Set.of()), "another module has the space");
        refused(helper, set(level, ramp(at)), "another_module");
        site.take(block, stranger);
        ArmorStand someone = ModuleGameTests.stand(helper, new Vec3(at.getX() + 2, at.getY() + 2.6, at.getZ() + 3));
        refused(helper, set(level, ramp(at)), "somebody");
        someone.discard();
        helper.assertTrue(bodies(level, at).isEmpty(), "a refusal leaves nothing behind");
        built(helper, set(level, ramp(at)), "a plate");
        refused(helper, set(level, at(at, 1, 0.5, 2, 3, 0.5, 2, 3, 4.5, 5, 1, 4.5, 5)), "no_hold");
        helper.assertTrue(all(level, at).size() == 1 && bodies(level, at).stream().anyMatch(b -> b.getBlockState().getValue(ModuleBodyBlock.FILLED) > 1), "one plate, with weight");
        ModuleBodyEntity any = bodies(level, at).stream().filter(b -> b.plates().all().isEmpty()).findFirst().orElseThrow();
        level.setBlock(any.getBlockPos(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);   // as a command does
        helper.runAfterDelay(FALLS, () -> {
            gone(helper, at, 20);
            built(helper, set(level, ramp(at)), "a plate again");
            level.setBlock(all(level, at).getFirst().keeper(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            helper.runAfterDelay(2 * FALLS, () -> {
                gone(helper, at, 20);   // with its keeper the plate itself is gone, and the rest of it goes without a trace
                helper.succeed();
            });
        });
    }

    /** What a client sends when it clicks on the upper block. */
    private static PlatePlacement click(BlockPos at, Vector3d[] corners, int step) {
        return new PlatePlacement(at.offset(0, 3, 0), Direction.UP, corners, step, BlockPos.ZERO, 0);
    }

    private static PlatePlacement grow(Plates.Kept kept, int step, int id) {
        return new PlatePlacement(kept.keeper(), Direction.UP, new Vector3d[0], step, kept.keeper(), id);
    }

    private static int has(Player player) {
        return player.getInventory().countItem(NeutronItems.ARMOR_PLATE.get());
    }

    /** One that stands, as thick as before; else says what is wrong with it. */
    private static void stands(GameTestHelper helper, BlockPos at, Plates.Kept as, double thick, Player player, int items, String after) {
        List<Plates.Kept> now = all(helper.getLevel(), at);
        helper.assertTrue(now.size() == 1 && (as == null || now.getFirst().equals(as)) && now.getFirst().plate().thick == thick && has(player) == items, after + ": " + now.size() + " plates, thick " + now.stream().map(k -> k.plate().thick).toList() + ", " + has(player) + " items left");
    }

    /** Built by a player in survival: paid for by area and thickness, made thicker in place a step at a time, and given back once. */
    @GameTest(template = "empty", batch = "plate_paid")
    public static void aPlateIsPaidForAndGrows(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        ends(level, at);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(at.getX(), at.getY() + 5, at.getZ() + 9);
        PlatePlacement good = click(at, ramp(at), Plate.NORMAL);
        good.handle(player);
        helper.assertTrue(bodies(level, at).isEmpty(), "nothing in the hand, nothing built");
        player.getInventory().setItem(0, new ItemStack(NeutronItems.ARMOR_PLATE.get(), 19));
        good.handle(player);
        helper.assertTrue(bodies(level, at).isEmpty() && has(player) == 19, "19 are not enough for 20");
        player.getInventory().setItem(0, new ItemStack(NeutronItems.ARMOR_PLATE.get(), 64));
        player.moveTo(at.getX() + 90, at.getY(), at.getZ());
        good.handle(player);
        helper.assertTrue(bodies(level, at).isEmpty() && has(player) == 64, "not from ninety blocks away");
        player.moveTo(at.getX(), at.getY() + 5, at.getZ() + 9);
        new PlatePlacement(at.offset(0, 6, 0), Direction.UP, ramp(at), Plate.NORMAL, BlockPos.ZERO, 0).handle(player);
        helper.assertTrue(bodies(level, at).isEmpty() && has(player) == 64, "nobody can click on air");
        BlockPos beside = at.offset(6, 0, 4);   // a block close by, that has nothing to do with it
        stone(level, beside);
        new PlatePlacement(beside, Direction.UP, ramp(at), Plate.NORMAL, BlockPos.ZERO, 0).handle(player);
        helper.assertTrue(bodies(level, at).isEmpty() && has(player) == 64, "the click was on another block");
        good.handle(player);
        stands(helper, at, null, 0.5, player, 44, "20 of 64 are used");
        Plates.Kept kept = all(level, at).getFirst();
        int id = kept.plate().id;
        good.handle(player);
        grow(kept, 1, id).handle(player);
        grow(kept, 3, id).handle(player);
        grow(kept, 2, id + 1).handle(player);
        BlockPos other = bodies(level, at).stream().map(ModuleBodyEntity::getBlockPos).filter(p -> !p.equals(kept.keeper())).findFirst().orElseThrow();
        new PlatePlacement(kept.keeper(), Direction.UP, new Vector3d[0], 2, other, id).handle(player);
        new PlatePlacement(at.offset(0, 3, 0), Direction.UP, new Vector3d[0], 1, BlockPos.ZERO, 0).handle(player);
        new PlatePlacement(at.offset(0, 3, 0), Direction.UP, at(at, 0, 4, 1, 4, 4, 1, 4, 4, -3, 0, 4, -3), 1, kept.keeper(), id + 1).handle(player);
        for (double broken : new double[] {Double.NaN, Double.POSITIVE_INFINITY, 1e300}) {
            click(at, at(at, 0, 1, 5, broken, 1, 5, 4, 4, 1, 0, 4, 1), 1).handle(player);
        }
        stands(helper, at, kept, 0.5, player, 44, "the same again, no step, two steps, another number, the wrong keeper, no corners, a click on a plate that is not there and damaged corners change nothing");
        grow(kept, 2, id).handle(player);
        stands(helper, at, kept, 0.75, player, 34, "a step for 10");
        stone(level, at.offset(0, 3, -4));
        new PlatePlacement(kept.keeper(), Direction.UP, at(at, 0, 4, 1, 1, 4, 1, 1, 4, -3, 0, 4, -3), 1, kept.keeper(), id).handle(player);
        helper.assertTrue(all(level, at).size() == 2 && has(player) == 30, "a deck set by a click on the plate it leans on: " + all(level, at).size() + " plates, " + has(player) + " items");
        Plates.takeAway(level, all(level, at).stream().filter(k -> !k.equals(kept)).findFirst().orElseThrow(), false);
        player.getInventory().add(new ItemStack(NeutronItems.ARMOR_PLATE.get(), 4));
        grow(kept, 3, id).handle(player);
        stands(helper, at, kept, 1, player, 24, "another");
        grow(kept, 3, id).handle(player);
        stands(helper, at, kept, 1, player, 24, "it is as thick as can be");
        helper.assertTrue(Plates.takeAway(level, kept, true) && !Plates.takeAway(level, kept, true), "it goes once");
        gone(helper, at, 40);
        helper.succeed();
    }

    /** Another mod that protects one of the spaces, also one far from the click, is asked for all; then everything is as it was. */
    @GameTest(template = "empty", batch = "plate_protected")
    public static void aProtectedSpaceKeepsAPlateOut(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        ends(level, at);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(at.getX(), at.getY() + 5, at.getZ() + 9);
        player.getInventory().setItem(0, new ItemStack(NeutronItems.ARMOR_PLATE.get(), 64));
        BlockPos[] guarded = {at.offset(3, 1, 4)};
        Consumer<BlockEvent.EntityMultiPlaceEvent> guard = event -> event.setCanceled(event.isCanceled() || event.getReplacedBlockSnapshots().stream().anyMatch(space -> space.getPos().equals(guarded[0])));
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityMultiPlaceEvent.class, guard);
        try {
            click(at, ramp(at), 1).handle(player);
            helper.assertTrue(bodies(level, at).isEmpty() && has(player) == 64 && dropped(level, at) == 0, "it was built all the same");
            guarded[0] = BlockPos.ZERO;
            click(at, ramp(at), 1).handle(player);
            stands(helper, at, null, 0.5, player, 44, "nothing is protected here");
            Plates.Kept kept = all(level, at).getFirst();
            List<Fills> before = bodies(level, at).stream().map(ModuleBodyEntity::fills).toList();
            guarded[0] = kept.keeper();
            grow(kept, 2, kept.plate().id).handle(player);
            stands(helper, at, kept, 0.5, player, 44, "it grew all the same");
            helper.assertTrue(bodies(level, at).stream().map(ModuleBodyEntity::fills).toList().equals(before), "its cells are as before");
        } finally {
            NeoForge.EVENT_BUS.unregister(guard);
        }
        helper.succeed();
    }

    /** What stops people are the cells, which stand out over the true side; so those are asked. */
    /** To a shell a plate is what it is made of, and as thick as it is: massive iron holds a deck gun, thinner iron and massive ceramic do not. */
    @GameTest(template = "empty", batch = "plate_shot", timeoutTicks = 1200)
    public static void aPlateHoldsAsItsMaterialAndThickness(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos at = place(helper);
        record Shot(Block look, int step, int material, boolean holds) {}
        GameTestSequence steps = ShieldGameTests.ticking(helper, at, 32);
        for (Shot shot : List.of(
            new Shot(BuildingBlocks.RIVETED_IRON.get(), 3, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, true),
            new Shot(BuildingBlocks.RIVETED_IRON.get(), Plate.NORMAL, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, false),
            new Shot(BuildingBlocks.WHITE_CERAMIC.get(), 3, NativeSimBridge.MATERIAL_ABLATIVE_CRYSTAL_CERAMIC, false)
        )) {
            steps.thenExecute(() -> {
                for (int x = 7; x <= 8; x++) {
                    stone(level, at.offset(x, 0, 0));
                    stone(level, at.offset(x, 5, 0));
                }
                built(helper, Plates.place(level, at.offset(8, 5, 0), at(at, 8, 1, 0, 8, 1, 4, 8, 5, 4, 8, 5, 0), Plate.STEPS[shot.step], shot.look.defaultBlockState()), "an upright plate, " + shot);
                Set<Armour> armour = bodies(level, at).stream().map(body -> NeutronBlocks.MODULE_BODY.get().armourAt(level, body.getBlockPos())).collect(Collectors.toSet());
                helper.assertTrue(armour.equals(Set.of(new Armour(shot.material, shot.step))), shot + ", but a shell finds " + armour);
                manager.launch(new Launch(level, Vec3.atCenterOf(at.offset(-6, 2, 2)), new Vec3(1.0, 0.0, 0.0), 1, 1, own -> false, null, () -> true, result -> {}));
            }).thenExecuteAfter(1, () -> helper.assertTrue(manager.roundsInTheAir() == 1, "it must fly")).thenWaitUntil(() -> {
                helper.assertTrue(manager.roundsInTheAir() == 0 && !manager.isBreakingBlocks(), "it must have hit");
            }).thenExecuteAfter(FALLS, () -> {
                int left = all(level, at).size();
                clear(level, at);
                helper.assertTrue(left == (shot.holds ? 1 : 0), shot + ", but " + left + " plates stand");
            });
        }
        steps.thenSucceed();
    }

    /** Where two plates side by side share a space the thicker one counts, and of equal ones the one that was set first. */
    @GameTest(template = "empty", batch = "plate_shared_armour")
    public static void aSharedSpaceIsAsItsThickerPlate(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        Block iron = BuildingBlocks.RIVETED_IRON.get();
        Block ceramic = BuildingBlocks.WHITE_CERAMIC.get();
        record Pair(Block one, int oneStep, Block other, int otherStep, int material, int step) {}
        for (Pair pair : List.of(
            new Pair(iron, 1, ceramic, 1, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, 1), new Pair(ceramic, 1, iron, 1, NativeSimBridge.MATERIAL_ABLATIVE_CRYSTAL_CERAMIC, 1),
            new Pair(iron, 0, ceramic, 2, NativeSimBridge.MATERIAL_ABLATIVE_CRYSTAL_CERAMIC, 2), new Pair(iron, 2, ceramic, 0, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, 2)
        )) {
            // They meet in the middle of a block.
            BlockPos.betweenClosed(at.offset(0, 0, 4), at.offset(7, 0, 4)).forEach(p -> stone(level, p));
            BlockPos.betweenClosed(at.offset(0, 3, 0), at.offset(7, 3, 0)).forEach(p -> stone(level, p));
            built(helper, Plates.place(level, at.offset(3, 3, 0), at(at, 0, 1, 5, 3.5, 1, 5, 3.5, 4, 1, 0, 4, 1), Plate.STEPS[pair.oneStep], pair.one.defaultBlockState()), "one, " + pair);
            built(helper, Plates.place(level, at.offset(7, 3, 0), at(at, 3.5, 1, 5, 7, 1, 5, 7, 4, 1, 3.5, 4, 1), Plate.STEPS[pair.otherStep], pair.other.defaultBlockState()), "the other, " + pair);
            List<Armour> shared = bodies(level, at).stream().filter(body -> body.fills().parts().values().stream().filter(fill -> fill.solid() != 0).count() > 1)
                .map(body -> NeutronBlocks.MODULE_BODY.get().armourAt(level, body.getBlockPos())).distinct().toList();
            helper.assertTrue(shared.equals(List.of(new Armour(pair.material, pair.step))), pair + ", but in the spaces they share a shell finds " + shared);
            clear(level, at);
        }
        helper.succeed();
    }

    /** A plate whose keeper lies in a chunk that is not loaded is a light hull, for a shell and for the hole of a great gun, and neither loads that chunk. */
    @GameTest(template = "empty", batch = "plate_keeper_away", timeoutTicks = 1200)
    public static void aShellLoadsNoKeeper(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0)).north(6000);
        BlockPos keeper = at.east(400);
        Supplier<Boolean> loaded = () -> level.getChunkSource().getChunkNow(keeper.getX() >> 4, keeper.getZ() >> 4) != null;
        GameTestSequence steps = ShieldGameTests.ticking(helper, at, 32);
        for (int gun = 1; gun <= 2; gun++) {
            int which = gun;
            // The great shell gets stuck in bedrock beside it, so only its hole reaches the plate.
            BlockPos space = at.offset(12, 0, which == 1 ? 0 : 1);
            BlockPos bedrock = at.offset(12, 0, 0);
            steps.thenExecute(() -> {
                helper.assertTrue(!loaded.get(), "the keeper's chunk may not be loaded yet");
                if (which == 2) {
                    level.setBlock(bedrock, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
                level.setBlock(space, NeutronBlocks.MODULE_BODY.get().defaultBlockState(), Block.UPDATE_CLIENTS);
                BlockEntity body = level.getBlockEntity(space);
                CompoundTag tag = body.saveWithoutMetadata(level.registryAccess());
                tag.putLongArray("owners", new long[] {keeper.subtract(space).asLong()});
                tag.putIntArray("numbers", new int[] {-1});
                tag.putLongArray("solid", new long[] {-1L});
                tag.putIntArray("weights", new int[] {4});
                tag.putLongArray("claimed", new long[] {0L});
                body.loadWithComponents(tag, level.registryAccess());
                helper.assertTrue(NeutronBlocks.MODULE_BODY.get().armourAt(new LoadedTerrain(level), space) == null && !loaded.get(), "nobody can know what it is made of");
                manager.launch(new Launch(level, Vec3.atCenterOf(at), new Vec3(1.0, 0.0, 0.0), which, 1, own -> false, null, () -> true, result -> {}));
            }).thenExecuteAfter(1, () -> helper.assertTrue(manager.roundsInTheAir() == 1, "it must fly")).thenWaitUntil(() -> {
                helper.assertTrue(manager.roundsInTheAir() == 0 && !manager.isBreakingBlocks(), "it must have hit");
            }).thenExecute(() -> {
                boolean stands = !level.getBlockState(space).isAir();
                level.setBlock(space, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(bedrock, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                helper.assertTrue(!loaded.get(), "gun " + which + " has loaded the keeper's chunk");
                helper.assertTrue(!stands, "a light hull must have gone, gun " + which);
            });
        }
        steps.thenSucceed();
    }

    @GameTest(template = "empty", batch = "plate_people")
    public static void nobodyIsWalledIn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        stone(level, at.offset(0, 0, 4));
        stone(level, at.offset(0, 1, 0));
        ArmorStand someone = ModuleGameTests.stand(helper, new Vec3(at.getX() + 2, at.getY() + 1.98, at.getZ() + 3.05));
        double[] low = {0, 1, 4, 4, 1, 4, 4, 2, 1, 0, 2, 1};
        refused(helper, set(level, at(at, low)), "somebody");
        someone.moveTo(at.getX() + 2, at.getY() + 2.01, at.getZ() + 3.05);
        built(helper, set(level, at(at, low)), "two pixels higher nothing touches them");
        someone.discard();
        helper.succeed();
    }

    /** Of two plates with cells in the same space a player breaks the one they look at; where the look meets neither, none. */
    @GameTest(template = "empty", batch = "plate_aimed")
    public static void aSharedSpaceGivesUpOnePlate(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        BlockPos.betweenClosed(at.offset(0, 0, 4), at.offset(7, 0, 4)).forEach(p -> stone(level, p));
        BlockPos.betweenClosed(at.offset(0, 3, 0), at.offset(7, 3, 0)).forEach(p -> stone(level, p));
        built(helper, set(level, at(at, 0, 1, 5, 3.5, 1, 5, 3.5, 4, 1, 0, 4, 1)), "one");
        built(helper, set(level, at(at, 3.5, 1, 5, 7, 1, 5, 7, 4, 1, 3.5, 4, 1)), "the other");
        BlockPos shared = at.offset(3, 2, 3), under = shared.below();   // the look below meets the upper one and passes over the other
        helper.assertTrue(bodies(level, at).stream().filter(b -> b.fills().parts().size() == 2).map(ModuleBodyEntity::getBlockPos).toList().containsAll(List.of(shared, under)), "both plates have cells in " + shared + " and under it");
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(at.getX() + 3.75, at.getY() + 9, at.getZ() + 9);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(at.getX() + 3.75, at.getY() + 30, at.getZ() + 9));
        level.getBlockState(shared).onDestroyedByPlayer(level, shared, player, true, Fluids.EMPTY.defaultFluidState());
        helper.assertTrue(all(level, at).size() == 2, "a look at the sky breaks none");
        player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(shared.getX() + 0.75, at.getY() + 2.5, at.getZ() + 3));
        level.getBlockState(under).onDestroyedByPlayer(level, under, player, true, Fluids.EMPTY.defaultFluidState());
        helper.assertTrue(all(level, at).size() == 2, "a space that the look does not meet gives up none");
        level.getBlockState(shared).onDestroyedByPlayer(level, shared, player, true, Fluids.EMPTY.defaultFluidState());
        List<Plates.Kept> left = all(level, at);
        helper.assertTrue(left.size() == 1 && left.getFirst().plate().around().maxX < at.getX() + 4 && dropped(level, at) == 18, left.size() + " left, " + dropped(level, at) + " items");
        helper.succeed();
    }

    /** Two plates over a ridge close at their shared edge, and a third fills a gap twisted. */
    @GameTest(template = "empty", batch = "plate_meets")
    public static void platesCloseAtSharedEdges(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        for (int[] p : new int[][] {{0, 0, 4}, {0, 3, 0}, {0, 0, -4}, {7, 0, 4}, {7, 0, 0}}) {
            stone(level, at.offset(p[0], p[1], p[2]));
        }
        built(helper, set(level, at(at, -1, 1, 5, 3, 1, 5, 3, 4, 1, -1, 4, 1)), "one side");
        built(helper, set(level, at(at, -1, 4, 1, 3, 4, 1, 3, 1, -4, -1, 1, -4)), "the other");
        List<Plates.Kept> pair = all(level, at);
        int shared = 0;
        for (int i = 0; i < 4; i++) {
            for (int k = 0; k < 4; k++) {
                if (pair.get(0).plate().inner[i].distance(pair.get(1).plate().inner[k]) < 1e-3) {
                    helper.assertTrue(pair.get(0).plate().outer[i].distance(pair.get(1).plate().outer[k]) < 1e-3, "the outer corners at the ridge part");
                    shared++;
                }
            }
        }
        helper.assertTrue(shared == 2, shared + " shared corners");
        built(helper, set(level, at(at, 3, 1, 5, 7, 1, 5, 7, 1, 1, 3, 4, 1)), "twisted into the gap");
        helper.assertTrue(all(level, at).stream().anyMatch(k -> k.plate().faces().size() == 2 && k.plate().fold() > 20), "it folds along its diagonal");
        helper.succeed();
    }

    // --- Holding -------------------------------------------------------------------------------------

    /** It falls when an end has lost its hold, also if the block that goes is one it ran into; not when a block goes that it only touched. */
    @GameTest(template = "empty", batch = "plate_holds", timeoutTicks = 300)
    public static void aPlateFallsWithoutAHold(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), more = at.offset(3, 3, 0);
        ends(level, at);
        stone(level, more);
        built(helper, set(level, ramp(at)), "a plate");
        helper.startSequence().thenExecuteAfter(FALLS, () -> {
            helper.assertTrue(all(level, at).size() == 1, "it stands");
            level.destroyBlock(more, false);
        }).thenExecuteAfter(FALLS, () -> {
            helper.assertTrue(all(level, at).size() == 1 && dropped(level, at) == 0, "one of two holds of an end is enough");
            level.destroyBlock(at.offset(0, 3, 0), false);
        }).thenExecuteAfter(FALLS, () -> {
            gone(helper, at, 20);
        }).thenSucceed();
    }

    /** A block that an end touches only by its corner is replaced by water, pushed away or blown up: the plate falls each time, and not before. */
    @GameTest(template = "empty", batch = "plate_corner_hold", timeoutTicks = 500)
    public static void aHoldAtACornerIsLostInEveryWay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), hold = at.offset(-1, 3, 0), power = hold.offset(1, 0, -1);
        Vector3d[] ramp = at(at, 0, 1, 5, 4, 1, 5, 4, 3, 1, 0, 3, 1);
        Runnable build = () -> {
            stone(level, hold);
            built(helper, set(level, ramp), "a plate that touches a corner");
        };
        stone(level, at.offset(0, 0, 4));
        build.run();
        helper.startSequence().thenExecuteAfter(FALLS, () -> {
            helper.assertTrue(all(level, at).size() == 1, "it stands");
            level.setBlock(hold, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
        }).thenExecuteAfter(FALLS, () -> {
            helper.assertTrue(all(level, at).isEmpty(), "water holds nothing");
            for (int i = 0; i < 2; i++) {   // it has run down
                BlockPos.betweenClosed(at.offset(-8, -8, -8), at.offset(12, 8, 12)).forEach(p -> {
                    if (level.getBlockState(p).is(Blocks.WATER)) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                    }
                });
            }
            build.run();
            level.setBlock(hold.south(), Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.NORTH), Block.UPDATE_ALL);
        }).thenExecuteAfter(FALLS, () -> {
            helper.assertTrue(all(level, at).size() == 1, "it stands again");
            level.setBlock(hold.south(2), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
        }).thenExecuteAfter(FALLS, () -> {
            helper.assertTrue(level.getBlockState(hold.north()).is(Blocks.STONE) && all(level, at).isEmpty(), "pushed away: " + level.getBlockState(hold.north()) + ", " + all(level, at).size() + " plates");
            level.setBlock(hold.south(2), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(hold.south(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }).thenExecuteAfter(10, () -> {
            level.setBlock(hold, Blocks.DIRT.defaultBlockState(), Block.UPDATE_ALL);   // softer than the plate
            built(helper, set(level, ramp), "a plate that touches a corner of dirt");
        }).thenExecuteAfter(FALLS, () -> {
            helper.assertTrue(all(level, at).size() == 1, "it stands a third time");
            level.explode(null, hold.getX() - 0.5, hold.getY() + 0.5, hold.getZ() - 0.5, 0.9f, Level.ExplosionInteraction.TNT);
        }).thenExecuteAfter(FALLS, () -> {
            helper.assertTrue(level.getBlockState(hold).isAir() && all(level, at).isEmpty() && bodies(level, at).isEmpty(), "blown up: " + level.getBlockState(hold));
        }).thenSucceed();
    }

    /** With another module in the same space, a hit counts for the one whose own cells it meets, and for nobody where that is not clear. */
    @GameTest(template = "empty", batch = "plate_beside_module")
    public static void aHitBesideAnotherModuleFindsItsOwner(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        ends(level, at);
        built(helper, set(level, ramp(at)), "a plate");
        ModuleBodyEntity body = bodies(level, at).stream().filter(b -> b.getBlockPos().equals(at.offset(1, 2, 3))).findFirst().orElseThrow();
        BlockPos space = body.getBlockPos();
        Part plate = body.fills().parts().keySet().iterator().next(), wing = new Part(at.offset(0, 3, 0), 1);
        long low = 0xF;   // a strip along the lowest northern edge, under the plate
        helper.assertTrue((body.fills().of(plate).solid() & low) == 0 && new LevelSite(level).put(space, wing, Fill.of(low), Set.of()), "there is room under the plate");
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        record Look(Vec3 from, Vec3 to, Part wanted, String what) {}
        Vec3 corner = Vec3.atLowerCornerOf(space);
        for (Look look : List.of(
            new Look(corner.add(0.5, 6, 4), corner.add(0.5, 0.6, 0.5), plate, "from above on the plate"),
            new Look(corner.add(0.5, -3, -1.5), corner.add(0.5, 0.1, 0.12), wing, "from below on the other"),
            new Look(corner.add(0.5, 6, 4), corner.add(0.5, 30, 4), null, "at the sky"))) {
            player.moveTo(look.from.x, look.from.y - player.getEyeHeight(), look.from.z);
            player.lookAt(EntityAnchorArgument.Anchor.EYES, look.to);
            Part hit = Plates.hit(player, space);
            helper.assertTrue(java.util.Objects.equals(hit, look.wanted), look.what + ": hit " + hit + ", wanted " + look.wanted);
        }
        level.getBlockState(space).onDestroyedByPlayer(level, space, player, true, Fluids.EMPTY.defaultFluidState());
        helper.assertTrue(all(level, at).size() == 1 && body.fills().of(wing) != null, "a look at the sky breaks neither");
        helper.succeed();
    }

    /**
     * A plate and the drum of a wing stand in one space, each in cells of its own. Whichever was there first, ghost, use, wrench, pick and
     * breaking all reach the one that is seen.
     */
    @GameTest(template = "empty", batch = "plate_beside_drum", timeoutTicks = 600)
    public static void aClickReachesWhatIsSeenOfPlateAndDrum(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), space = at.offset(2, 2, 3);
        Vector3d[] corners = at(at, 3, 3, 0, 3, 2, 0, 3, 2, 4, 3, 3, 4);
        ModuleFootEntity[] foot = new ModuleFootEntity[1];
        int[] shut = new int[1];
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Vec3 low = Vec3.atLowerCornerOf(at), fromAbove = low.add(2.5, 8, 3.5), onDrum = low.add(2.5, 2.4, 3.5),   // right on the border of the drum's cells, where a machine aims
             fromEast = low.add(8, 2.5, 3.5), onPlate = low.add(2.9, 2.5, 3.5);
        var steps = helper.startSequence();
        for (boolean plateFirst : new boolean[] {true, false}) {
            for (boolean breakPlate : new boolean[] {true, false}) {
                String what = (plateFirst ? "plate" : "drum") + " first, ";
                Runnable plate = () -> built(helper, Plates.place(level, at.offset(2, 2, 2), corners, Plate.STEPS[0], BuildingBlocks.RIVETED_IRON.get().defaultBlockState()), what + "the plate");
                steps.thenExecute(() -> {
                    clear(level, at);
                    stone(level, at.offset(2, 2, -1));
                    stone(level, at.offset(2, 2, 4));
                    stone(level, at.north());
                    if (plateFirst) {
                        plate.run();
                    }
                    foot[0] = ModuleGameTests.foot(level, at, Direction.SOUTH);
                }).thenWaitUntil(() -> ModuleGameTests.at(helper, foot[0], 0, what + "the drum")).thenExecute(() -> {
                    if (!plateFirst) {
                        plate.run();
                    }
                }).thenExecuteAfter(2, () -> {
                    ModuleBodyEntity body = (ModuleBodyEntity) level.getBlockEntity(space);
                    List<Part> parts = List.copyOf(body.fills().parts().keySet());
                    helper.assertTrue(parts.size() == 2 && (parts.getFirst().number() < 0) == plateFirst, what + "both must be here in this order: " + parts);
                    BlockState state = level.getBlockState(space);
                    ItemStack row = new ItemStack(NeutronBlocks.FIORWING_ROW.get(), 3), plates = new ItemStack(NeutronItems.ARMOR_PLATE.get());

                    BlockHitResult click = look(level, player, fromEast, onPlate, space);
                    helper.assertTrue(body.struck(player, click) == level.getBlockEntity(parts.get(plateFirst ? 0 : 1).owner()), what + "a ghost must not show the wing behind a plate");
                    helper.assertTrue(!state.useItemOn(row, level, player, InteractionHand.MAIN_HAND, click).consumesAction() && foot[0].wing().rows(false) == 0, what + "a row on the plate must build nothing");
                    helper.assertTrue(wrenched(level, player, click) == InteractionResult.PASS, what + "a wrench on the plate must not turn the wing");
                    helper.assertTrue(state.getCloneItemStack(click, level, space, player).is(NeutronItems.ARMOR_PLATE.get()), what + "the plate must be picked");

                    click = look(level, player, fromAbove, onDrum, space);
                    helper.assertTrue(body.struck(player, click) == foot[0], what + "a ghost must show the wing whose drum is seen");
                    BlockHitResult close = new BlockHitResult(click.getLocation().with(Direction.Axis.X, space.getX() + 0.49999999), click.getDirection(), space, false);
                    helper.assertTrue(body.struck(player, close) == foot[0] && body.struck(player, sent(close)) == foot[0], what + "just beside the border ghost and server must agree");
                    helper.assertTrue(state.getCloneItemStack(click, level, space, player).is(NeutronBlocks.FAE_FOOT.get().asItem()), what + "the drum must be picked");
                    shut[0] = foot[0].wing().pose().shut();
                    helper.assertTrue(wrenched(level, player, click).consumesAction(), what + "a wrench must reach the drum");
                }).thenWaitUntil(() -> {
                    ModuleGameTests.at(helper, foot[0], 0, what + "turned by the wrench");
                    helper.assertTrue(foot[0].wing().pose().shut() == shut[0] + Pose.STEP, what + "the wrench must have turned it, from " + shut[0] + " to " + foot[0].wing().pose().shut());
                }).thenExecute(() -> {
                    BlockHitResult click = look(level, player, fromAbove, onDrum, space);
                    ItemStack row = new ItemStack(NeutronBlocks.FIORWING_ROW.get(), 3);
                    helper.assertTrue(level.getBlockState(space).useItemOn(row, level, player, InteractionHand.MAIN_HAND, click).consumesAction() && foot[0].wing().rows(false) == 1 && row.getCount() == 2, what + "a row on the drum must be built");

                    look(level, player, breakPlate ? fromEast : fromAbove, breakPlate ? onPlate : onDrum, space);
                    level.getBlockState(space).onDestroyedByPlayer(level, space, player, true, Fluids.EMPTY.defaultFluidState());
                    boolean drum = level.getBlockEntity(at) instanceof ModuleFootEntity;
                    helper.assertTrue(all(level, at).isEmpty() == breakPlate && drum == breakPlate, what + "only the " + (breakPlate ? "plate" : "drum") + " must break, plates left " + all(level, at).size() + ", drum left " + drum);
                });
            }
        }
        steps.thenSucceed();
    }

    /** A deployer has no eyes: it aims down the middle of the block, where the cells of the drum just end. */
    @GameTest(template = "empty", batch = "plate_drum_deployer", timeoutTicks = 1200)
    public static void aDeployerReachesTheDrumBesideAPlate(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), space = at.offset(2, 2, 3), machine = space.above(2);
        for (int x = -16; x <= 16; x += 16) {
            for (int z = -16; z <= 16; z += 16) {
                level.setChunkForced(at.getX() + x >> 4, at.getZ() + z >> 4, true);   // machines stand still elsewhere
            }
        }
        stone(level, at.offset(2, 2, -1));
        stone(level, at.offset(2, 2, 4));
        stone(level, at.north());
        built(helper, Plates.place(level, at.offset(2, 2, 2), at(at, 3, 3, 0, 3, 2, 0, 3, 2, 4, 3, 3, 4), Plate.STEPS[0], BuildingBlocks.RIVETED_IRON.get().defaultBlockState()), "the plate");
        ModuleFootEntity foot = ModuleGameTests.foot(level, at, Direction.SOUTH);
        int[] shut = new int[1];
        helper.startSequence().thenWaitUntil(() -> ModuleGameTests.at(helper, foot, 0, "the drum")).thenExecute(() -> {
            BlockState deployer = AllBlocks.DEPLOYER.getDefaultState().setValue(DirectionalKineticBlock.FACING, Direction.DOWN);
            level.setBlock(machine, deployer, Block.UPDATE_ALL);
            Direction shaft = Direction.stream().filter(side -> ((IRotate) deployer.getBlock()).hasShaftTowards(level, machine, deployer, side)).findFirst().orElseThrow();
            level.setBlock(machine.relative(shaft), AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(CreativeMotorBlock.FACING, shaft.getOpposite()), Block.UPDATE_ALL);
            ((CreativeMotorBlockEntity) level.getBlockEntity(machine.relative(shaft))).generatedSpeed.setValue(128);
        }).thenWaitUntil(() -> helper.assertTrue(((DeployerBlockEntity) level.getBlockEntity(machine)).getPlayer() != null, "the machine must have its hand")).thenExecute(() ->
            give(level, machine, new ItemStack(NeutronBlocks.FIORWING_ROW.get()))
        ).thenWaitUntil(() -> helper.assertTrue(foot.wing().rows(false) == 1, "the deployer must build the row, it holds " + hand(level, machine))).thenWaitUntil(() -> ModuleGameTests.at(helper, foot, 0, "with a row")).thenExecute(() -> {
            helper.assertTrue(hand(level, machine).isEmpty(), "the row must be used up");
            shut[0] = foot.wing().pose().shut();
            give(level, machine, AllItems.WRENCH.asStack());
        }).thenWaitUntil(() -> helper.assertTrue(foot.wing().pose().shut() > shut[0], "the deployer must turn the wing, it stays at " + shut[0])).thenExecute(() -> {
            helper.assertTrue(all(level, at).size() == 1 && level.getBlockEntity(space) instanceof ModuleBodyEntity, "and leave the plate alone");
        }).thenSucceed();
    }

    private static ItemStack hand(ServerLevel level, BlockPos machine) {
        return ((DeployerBlockEntity) level.getBlockEntity(machine)).getPlayer().getMainHandItem();
    }

    private static void give(ServerLevel level, BlockPos machine, ItemStack what) {
        ((DeployerBlockEntity) level.getBlockEntity(machine)).getPlayer().setItemInHand(InteractionHand.MAIN_HAND, what);
    }

    /** As the packet of a click brings it to the server. */
    private static BlockHitResult sent(BlockHitResult click) {
        FriendlyByteBuf packet = new FriendlyByteBuf(Unpooled.buffer());
        packet.writeBlockHitResult(click);
        return packet.readBlockHitResult();
    }

    /** Lets a player look from one place at another and says what they would click in this space. */
    private static BlockHitResult look(ServerLevel level, Player player, Vec3 from, Vec3 to, BlockPos space) {
        player.moveTo(from.x, from.y - player.getEyeHeight(), from.z);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, to);
        return level.getBlockState(space).getShape(level, space).clip(from, from.add(to.subtract(from).scale(2)), space);
    }

    private static InteractionResult wrenched(ServerLevel level, Player player, BlockHitResult click) {
        BlockState state = level.getBlockState(click.getBlockPos());
        return ((ModuleBodyBlock) state.getBlock()).onWrenched(state, new UseOnContext(level, player, InteractionHand.MAIN_HAND, ItemStack.EMPTY, click));
    }

    /** Ten plates in a row that lose all blocks but the first, and a ring that leads to no block: none of them holds another up. */
    @GameTest(template = "empty", batch = "plate_rows", timeoutTicks = 300)
    public static void rowsAndRingsHoldNothing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), ring = at.offset(12, 0, 0);
        BlockPos.betweenClosed(at, at.offset(0, 0, 20)).forEach(p -> stone(level, p));
        for (int i = 0; i < 10; i++) {   // lying one behind the other on a beam
            built(helper, set(level, at(at, 0, 1, 2 * i + 2, 3, 1, 2 * i + 2, 3, 1, 2 * i, 0, 1, 2 * i)), "plate " + i + " of the row");
        }
        double[][] corner = {{0, 0}, {4, 0}, {4, 4}, {0, 4}};
        for (double[] c : corner) {
            stone(level, ring.offset((int) c[0] - (c[0] > 0 ? 1 : 0), 0, (int) c[1] - (c[1] > 0 ? 1 : 0)));
        }
        for (int i = 0; i < 4; i++) {
            double[] a = corner[i], b = corner[(i + 1) % 4];
            built(helper, set(level, at(ring, a[0], 3, a[1], a[0], 0, a[1], b[0], 0, b[1], b[0], 3, b[1])), "side " + i + " of the ring");
        }
        helper.assertTrue(all(level, at).size() == 14, "standing: " + all(level, at).size());
        BlockPos.betweenClosed(at.offset(0, 0, 1), at.offset(0, 0, 20)).forEach(p -> level.removeBlock(p, false));
        for (double[] c : corner) {
            level.removeBlock(ring.offset((int) c[0] - (c[0] > 0 ? 1 : 0), 0, (int) c[1] - (c[1] > 0 ? 1 : 0)), false);
        }
        helper.runAfterDelay(120, () -> {
            helper.assertTrue(all(level, at).isEmpty() && bodies(level, at).isEmpty(), all(level, at).size() + " plates still stand");
            helper.succeed();
        });
    }

    // --- Saving --------------------------------------------------------------------------------------

    private static int bytes(BlockEntity entity, ServerLevel level) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            NbtIo.write(entity.saveWithFullMetadata(level.registryAccess()), new DataOutputStream(out));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.size();
    }

    /** Every space saves its own cells, so people never fall through while the rest is not loaded; what is read is what was saved. */
    @GameTest(template = "empty", batch = "plate_saved")
    public static void aPlateIsSavedSmallAndWhole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        ends(level, at);
        built(helper, set(level, ramp(at)), "a plate");
        Plates.Kept kept = all(level, at).getFirst();
        List<ModuleBodyEntity> bodies = bodies(level, at);
        int all = bodies.stream().mapToInt(b -> bytes(b, level)).sum(), keeper = bytes(level.getBlockEntity(kept.keeper()), level);
        int each = (all - keeper) / (bodies.size() - 1);
        Neutron.LOGGER.info("A plate of {} spaces saves {} bytes: {} where it is kept, {} in each other space", bodies.size(), all, keeper, each);
        helper.assertTrue(each < 260 && keeper < 600, "each space saves " + each + " bytes, the keeper " + keeper);
        for (ModuleBodyEntity body : bodies) {
            ModuleBodyEntity again = new ModuleBodyEntity(body.getBlockPos(), body.getBlockState());
            again.loadWithComponents(body.saveWithoutMetadata(level.registryAccess()), level.registryAccess());
            again.setLevel(level);
            helper.assertTrue(again.fills().equals(body.fills()) && again.getBlockState().equals(body.getBlockState()), "read again at " + body.getBlockPos());
            for (int i = 0; body.getBlockPos().equals(kept.keeper()) && i < 4; i++) {
                Plate read = again.plates().get(kept.plate().id), was = body.plates().get(kept.plate().id);
                helper.assertTrue(read.look == was.look && read.inner[i].distance(was.inner[i]) + read.outer[i].distance(was.outer[i]) < 1e-3, "corner " + i + " read again");
            }
        }
        helper.succeed();
    }

    /** A look whose mod or data pack is gone shows riveted iron, but its name stays: also when a neighbour comes and when the plate grows. */
    @GameTest(template = "empty", batch = "plate_missing_look")
    public static void aLookThatIsMissingKeepsItsName(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        ends(level, at);
        built(helper, set(level, ramp(at)), "a plate");
        ModuleBodyEntity home = (ModuleBodyEntity) level.getBlockEntity(all(level, at).getFirst().keeper());
        CompoundTag tag = home.saveWithoutMetadata(level.registryAccess());
        tag.getList("plates", Tag.TAG_COMPOUND).getCompound(0).putString("look", "gone:marble[polished=true]");
        home.loadWithComponents(tag, level.registryAccess());
        Runnable check = () -> {
            Plates.Kept kept = all(level, at).stream().filter(k -> k.keeper().equals(home.getBlockPos())).findFirst().orElseThrow();
            String saved = home.saveWithoutMetadata(level.registryAccess()).getList("plates", Tag.TAG_COMPOUND).getCompound(0).getString("look");
            helper.assertTrue(kept.plate().look.is(BuildingBlocks.RIVETED_IRON.get()) && saved.equals("gone:marble[polished=true]"), kept.plate().look + " stands in, and saved is " + saved);
        };
        check.run();
        built(helper, Plates.thicken(level, all(level, at).getFirst(), 2), "a thicker one");
        check.run();
        Vector3d[] ramp = ramp(at);
        stone(level, BlockPos.containing(ramp[2].x - 2, ramp[2].y - 0.5, ramp[2].z - 3.5));
        built(helper, set(level, new Vector3d[] {ramp[3], ramp[2], new Vector3d(ramp[2]).add(0, 0, -3), new Vector3d(ramp[3]).add(0, 0, -3)}), "a deck behind it");
        check.run();
        helper.succeed();
    }

    /** A copy of a single space, as a structure block or another mod makes it, belongs to nobody and goes; the plate beside it stays. */
    @GameTest(template = "empty", batch = "plate_copied", timeoutTicks = 200)
    public static void aLooseCopyGoes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), loose = at.offset(12, 0, 12);
        ends(level, at);
        built(helper, set(level, ramp(at)), "a plate");
        ModuleBodyEntity body = bodies(level, at).stream().filter(b -> b.plates().all().isEmpty()).findFirst().orElseThrow();
        int spaces = bodies(level, at).size();
        level.setBlock(loose, body.getBlockState(), Block.UPDATE_ALL);
        level.getBlockEntity(loose).loadWithComponents(body.saveWithoutMetadata(level.registryAccess()), level.registryAccess());
        helper.runAfterDelay(100, () -> {
            helper.assertTrue(level.getBlockState(loose).isAir(), "the copy is still there");
            helper.assertTrue(all(level, at).size() == 1 && bodies(level, at).size() == spaces && dropped(level, at) == 0, "the plate itself stays");
            helper.succeed();
        });
    }

    /** Turned or mirrored by a structure, plates and their cells lie as the blocks round them do, and stand. */
    @GameTest(template = "empty", batch = "plate_turned", timeoutTicks = 300)
    public static void platesTurnWithWhatTheyStandOn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), there = at.offset(12, 0, 12);
        ends(level, at);
        stone(level, at.offset(7, 0, 4));
        built(helper, set(level, ramp(at)), "a plate");
        built(helper, set(level, at(at, 4, 1, 5, 7.5, 1, 4.5, 7, 2, 1, 4, 4, 1)), "a twisted one beside it");
        int bodies = bodies(level, at).size(), items = all(level, at).stream().mapToInt(k -> k.plate().items()).sum();
        StructureTemplate copy = new StructureTemplate();
        copy.fillFromWorld(level, at, new Vec3i(9, 7, 7), false, null);
        clear(level, at);
        List<Runnable> steps = new ArrayList<>();
        for (Mirror mirror : List.of(Mirror.NONE, Mirror.LEFT_RIGHT, Mirror.FRONT_BACK)) {
            for (Rotation rotation : Rotation.values()) {
                String how = mirror + ", " + rotation;
                steps.add(() -> {
                    clear(level, at);
                    copy.placeInWorld(level, there, there, new StructurePlaceSettings().setMirror(mirror).setRotation(rotation), level.random, Block.UPDATE_ALL);
                });
                steps.add(() -> {
                    List<Plates.Kept> now = all(level, at);
                    helper.assertTrue(now.size() == 2 && bodies(level, at).size() == bodies && now.stream().mapToInt(k -> k.plate().items()).sum() == items, how + ": " + now.size() + " plates, " + bodies(level, at).size() + " of " + bodies + " spaces");
                    for (Plates.Kept kept : now) {
                        kept.plate().fills().forEach((space, fill) -> {
                            Fill saved = level.getBlockEntity(space) instanceof ModuleBodyEntity body ? body.fills().of(new Part(kept.keeper(), kept.plate().id)) : null;
                            helper.assertTrue(level.getBlockState(space).is(Blocks.STONE) || fill.equals(saved), how + ": the cells at " + space + " are not those of the plate: " + saved + ", not " + fill);
                        });
                    }
                });
            }
        }
        GameTestSequence sequence = helper.startSequence();
        for (int i = 0; i < steps.size(); i++) {
            sequence.thenExecuteAfter(i % 2 == 0 ? 1 : 12, steps.get(i));
        }
        sequence.thenSucceed();
    }

    // --- Aboard --------------------------------------------------------------------------------------

    /** Two plates on a hull go along with their ship, come back after it was away, and fall there when a hold is lost. */
    @GameTest(template = "empty", batch = "plate_ship", timeoutTicks = 400)
    public static void platesGoAlongWithAShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        BlockPos.betweenClosed(at, at.offset(7, 0, 6)).forEach(p -> stone(level, p));
        BlockPos.betweenClosed(at.offset(0, 1, 0), at.offset(7, 3, 0)).forEach(p -> stone(level, p));
        built(helper, set(level, at(at, 0, 1, 5, 4, 1, 5, 4, 4, 1, 0, 4, 1)), "one plate");
        built(helper, set(level, at(at, 4, 1, 5, 8, 1, 5, 8, 4, 1, 4, 4, 1)), "the plate beside it");
        List<Plate> before = sorted(level, at);
        int spaces = bodies(level, at).size();
        List<BlockPos> blocks = BlockPos.betweenClosedStream(at.offset(-1, -1, -1), at.offset(9, 6, 8)).map(BlockPos::immutable).filter(p -> !level.getBlockState(p).isAir()).toList();
        ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, at, blocks, new BoundingBox3i(at.getX() - 1, at.getY() - 1, at.getZ() - 1, at.getX() + 9, at.getY() + 6, at.getZ() + 8)));
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        ServerSubLevel[] back = new ServerSubLevel[1];
        helper.startSequence().thenExecuteAfter(FALLS, () -> {
            gone(helper, at, 0);
            same(helper, before, spaces, ship.getPlot().getCenterBlock(), "after assembly");
            SubLevelData saved = SubLevelSerializer.toData(ship, List.of());
            container.removeSubLevel(ship, SubLevelRemovalReason.UNLOADED);
            back[0] = ModuleGameTests.ship(helper, SubLevelSerializer.fullyLoad(level, SubLevelSerializer.fromData(saved.fullTag())));
        }).thenExecuteAfter(FALLS + 40, () -> {
            BlockPos hold = back[0].getPlot().getCenterBlock();
            same(helper, before, spaces, hold, "after it was away");
            BlockPos.betweenClosed(hold.offset(0, 1, 0), hold.offset(7, 3, 0)).forEach(p -> level.destroyBlock(p, false));
        }).thenExecuteAfter(FALLS, () -> {
            helper.assertTrue(all(level, back[0].getPlot().getCenterBlock()).isEmpty(), "aboard too they fall without a hold");
        }).thenSucceed();
    }

    private static List<Plate> sorted(ServerLevel level, BlockPos at) {
        return all(level, at).stream().map(k -> k.plate().moved(BlockPos.ZERO, at)).sorted(Comparator.comparingInt(p -> p.id)).toList();
    }

    private static void same(GameTestHelper helper, List<Plate> before, int spaces, BlockPos plot, String when) {
        ServerLevel level = helper.getLevel();
        List<Plate> now = sorted(level, plot);
        helper.assertTrue(now.size() == before.size() && bodies(level, plot).size() == spaces, now.size() + " of " + before.size() + " plates and " + bodies(level, plot).size() + " of " + spaces + " spaces " + when);
        for (int i = 0; i < now.size(); i++) {
            for (int k = 0; k < 4; k++) {
                helper.assertTrue(now.get(i).inner[k].distance(before.get(i).inner[k]) + now.get(i).outer[k].distance(before.get(i).outer[k]) < 1e-3, "corner " + k + " of plate " + i + " " + when);
            }
        }
        helper.assertTrue(bodies(level, plot).stream().allMatch(b -> b.fills().parts().values().stream().allMatch(f -> f.solid() != 0)), "every space knows what is in it " + when);
    }
}
