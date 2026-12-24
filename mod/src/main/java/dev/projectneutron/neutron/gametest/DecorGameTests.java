package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.flora.FaeDecor;
import dev.projectneutron.neutron.flora.FaeFlora;
import dev.projectneutron.neutron.flora.HolderBlock;
import dev.projectneutron.neutron.flora.HolderEntity;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

/** Flower holders: what goes in, what comes out, and that no flower is lost or doubled. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DecorGameTests {
    private static final BlockPos POS = new BlockPos(2, 2, 2);

    private DecorGameTests() {}

    private static HolderBlock holder(String id) {
        return FaeDecor.holders().stream().filter(h -> h.getId().getPath().equals(id)).findFirst().orElseThrow().get();
    }

    private static Block plant(String id) {
        return FaeFlora.all().entrySet().stream().filter(e -> e.getKey().id().equals(id)).findFirst().orElseThrow().getValue().get();
    }

    private static HolderEntity entity(GameTestHelper helper) {
        return (HolderEntity) helper.getLevel().getBlockEntity(helper.absolutePos(POS));
    }

    private static BlockHitResult hit(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(POS);
        return new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false);
    }

    /** Clicks with a stack; true if one went in. */
    private static boolean offer(GameTestHelper helper, Player player, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        int before = stack.getCount();
        ItemInteractionResult result = helper.getBlockState(POS).useItemOn(stack, helper.getLevel(), player, InteractionHand.MAIN_HAND, hit(helper));
        helper.assertTrue(result.consumesAction() || stack.getCount() == before, "a refused stack must stay whole");
        return stack.getCount() == before - 1;
    }

    private static int lying(GameTestHelper helper, Block block) {
        List<ItemEntity> items = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(POS)).inflate(4), i -> i.getItem().is(block.asItem()));
        int count = items.stream().mapToInt(i -> i.getItem().getCount()).sum();
        items.forEach(ItemEntity::discard);
        return count;
    }

    /** Puts it where it can hang or stand. */
    private static void set(GameTestHelper helper, HolderBlock holder) {
        helper.setBlock(POS.above(), BuildingBlocks.PEARL.get());
        helper.setBlock(POS.south(), BuildingBlocks.PEARL.get());
        helper.setBlock(POS, holder);
    }

    @GameTest(template = "empty", batch = "decor")
    public static void everyHolderTakesOurFlowersAndTheGames(GameTestHelper helper) {
        for (var deferred : FaeDecor.holders()) {
            HolderBlock holder = deferred.get();
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            set(helper, holder);
            int room = holder.row.slots().size();
            Block[] flowers = {plant("lirabel"), Blocks.POPPY, plant("veralis_lilac")};
            for (int i = 0; i < room; i++) {
                helper.assertTrue(offer(helper, player, new ItemStack(flowers[i], 3)), deferred.getId() + " must take " + flowers[i]);
            }
            helper.assertTrue(!offer(helper, player, new ItemStack(Blocks.DANDELION, 3)), deferred.getId() + " is full");
            helper.assertTrue(!offer(helper, player, new ItemStack(Blocks.STONE, 3)), deferred.getId() + " takes no stone");
            helper.assertTrue(entity(helper).shown().stream().allMatch(s -> s.size() == 1), "every slot shows its flower");
            helper.assertTrue(helper.getLevel().getLightEmission(helper.absolutePos(POS)) > 0, deferred.getId() + " must be as bright as the flower in it");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.getInventory().clearContent();
            helper.getBlockState(POS).useWithoutItem(helper.getLevel(), player, hit(helper));
            helper.assertTrue(player.getInventory().countItem(flowers[room - 1].asItem()) == 1, "an empty hand takes the last flower out");
            helper.assertTrue(entity(helper).flowers().size() == room - 1, "one slot is free again");
            helper.getLevel().destroyBlock(helper.absolutePos(POS), true);
            helper.assertTrue(lying(helper, holder) == 1, deferred.getId() + " gives itself back once");
            for (int i = 0; i < room; i++) {
                int got = lying(helper, flowers[i]);
                helper.assertTrue(got == (i < room - 1 ? 1 : 0), deferred.getId() + " gives back what is still in it, got " + got + " of " + flowers[i]);
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "decor")
    public static void onlyTheLargeOnesTakeTallPlants(GameTestHelper helper) {
        for (var deferred : FaeDecor.holders()) {
            boolean large = List.of("pearl_urn", "pearl_planter").contains(deferred.getId().getPath());
            for (String id : List.of("liraspire", "alenorb_blue")) {
                set(helper, deferred.get());
                helper.assertTrue(offer(helper, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(plant(id))) == large, deferred.getId() + " and " + id);
                if (large) {
                    helper.assertTrue(entity(helper).shown().getFirst().size() == (id.equals("liraspire") ? 2 : 1), id + " is shown whole");
                }
                helper.setBlock(POS, Blocks.AIR);
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "decor")
    public static void aHolderKeepsItsFlowersWhenSaved(GameTestHelper helper) {
        set(helper, holder("window_box"));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        for (Block flower : List.of(Blocks.BLUE_ORCHID, plant("nireve"))) {
            helper.assertTrue(offer(helper, player, new ItemStack(flower)), "goes in: " + flower);
        }
        var registries = helper.getLevel().registryAccess();
        CompoundTag saved = entity(helper).saveWithFullMetadata(registries);
        HolderEntity loaded = (HolderEntity) BlockEntity.loadStatic(helper.absolutePos(POS), helper.getBlockState(POS), saved, registries);
        helper.assertTrue(loaded != null && loaded.shown().equals(entity(helper).shown()) && loaded.flowers().size() == 2, "saved and loaded it must show the same");
        CompoundTag sent = entity(helper).getUpdateTag(registries);
        helper.assertTrue(sent.contains("Items"), "clients are told what is in it, got " + sent);
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "decor")
    public static void aHangingHolderFallsWithEverythingInIt(GameTestHelper helper) {
        for (String id : List.of("hanging_basket", "window_box")) {
            set(helper, holder(id));
            helper.assertTrue(offer(helper, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(Blocks.POPPY)), "a poppy goes in");
            helper.setBlock(id.equals("window_box") ? POS.south() : POS.above(), Blocks.AIR);
            helper.assertBlockPresent(Blocks.AIR, POS);
            helper.assertTrue(lying(helper, holder(id)) == 1 && lying(helper, Blocks.POPPY) == 1, id + " and its flower must both fall");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "decor")
    public static void aMovedHolderLeavesNoFlowerBehind(GameTestHelper helper) {
        set(helper, holder("pearl_pot"));
        helper.assertTrue(offer(helper, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(plant("lirabel"))), "a flower goes in");
        BlockPos from = helper.absolutePos(POS), to = helper.absolutePos(POS.east());
        String at = from.getX() + " " + from.getY() + " " + from.getZ();
        var server = helper.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withLevel(helper.getLevel()).withSuppressedOutput(), "clone " + at + " " + at + " " + to.getX() + " " + to.getY() + " " + to.getZ() + " replace move");
        helper.assertBlockPresent(Blocks.AIR, POS);
        helper.assertTrue(lying(helper, plant("lirabel")) == 0, "the old pot must drop nothing");
        HolderEntity moved = (HolderEntity) helper.getLevel().getBlockEntity(to);
        helper.assertTrue(moved != null && moved.flowers().size() == 1 && moved.flowers().getFirst().is(plant("lirabel").asItem()), "the flower must have moved with its pot");
        helper.assertTrue(helper.getLevel().getLightEmission(to) > 0, "and must shine there");
        helper.succeed();
    }

    /** Along the lowest and the highest flower from the front, on every side. */
    @GameTest(template = "empty", batch = "decor")
    public static void aWreathIsHitWhereverItHasFlowers(GameTestHelper helper) {
        Block wreath = FaeDecor.all().stream().filter(b -> b.getId().getPath().equals("fae_wreath")).findFirst().orElseThrow().get();
        BlockPos at = helper.absolutePos(POS);
        for (Direction out : Direction.Plane.HORIZONTAL) {
            helper.setBlock(POS.relative(out.getOpposite()), BuildingBlocks.PEARL.get());
            helper.setBlock(POS, wreath.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, out));
            for (double high : new double[] {2.2, 14}) {
                Vec3 rose = Vec3.atBottomCenterOf(at).add(0, high / 16, 0), way = Vec3.atLowerCornerOf(out.getNormal());
                BlockHitResult hit = helper.getLevel().clip(new ClipContext(rose.add(way), rose.subtract(way), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
                helper.assertTrue(hit.getBlockPos().equals(at), "a wreath that looks " + out + " must be hit at height " + high + ", got " + helper.getLevel().getBlockState(hit.getBlockPos()));
            }
            helper.setBlock(POS, Blocks.AIR);
            helper.setBlock(POS.relative(out.getOpposite()), Blocks.AIR);
        }
        helper.succeed();
    }

    /** A pot, a basket and a window box, filled at the dock, on a ship that takes off, turns and comes down on a floor. */
    @GameTest(template = "empty", batch = "decor_ship", timeoutTicks = 600)
    public static void flowersStayAboardAShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        BlockState iron = Blocks.IRON_BLOCK.defaultBlockState();
        List<BlockPos> ground = BlockPos.betweenClosedStream(dock.offset(-10, -3, -10), dock.offset(14, -3, 12)).map(BlockPos::immutable).toList();
        ground.forEach(p -> level.setBlockAndUpdate(p, iron));
        ModuleGameTests.whenOver(helper, () -> ground.forEach(p -> level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState())));

        List<BlockPos> hull = new ArrayList<>(BlockPos.betweenClosedStream(dock, dock.offset(4, 0, 2)).map(BlockPos::immutable).toList());
        hull.addAll(List.of(dock.offset(2, 1, 1), dock.offset(2, 2, 1), dock.offset(3, 2, 1)));
        hull.forEach(p -> level.setBlockAndUpdate(p, iron));
        Map<BlockPos, BlockState> holders = new LinkedHashMap<>();
        holders.put(dock.offset(0, 1, 1), holder("pearl_pot").defaultBlockState());
        holders.put(dock.offset(3, 1, 1), holder("hanging_basket").defaultBlockState());
        holders.put(dock.offset(2, 1, 2), holder("window_box").defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH));
        holders.forEach(level::setBlockAndUpdate);
        List<Block> flowers = List.of(plant("lirabel"), Blocks.POPPY, plant("veralis_lilac"));
        Map<BlockPos, List<ItemStack>> filled = new LinkedHashMap<>();
        holders.forEach((at, state) -> {
            HolderBlock holder = (HolderBlock) state.getBlock();
            for (int i = 0; i < holder.row.slots().size(); i++) {
                click(helper, at, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(flowers.get(i)));
            }
            filled.put(at.subtract(dock), flowersAt(helper, at));
            helper.assertTrue(filled.get(at.subtract(dock)).size() == holder.row.slots().size(), holder + " must be full at the dock");
        });

        List<BlockPos> all = new ArrayList<>(hull);
        all.addAll(holders.keySet());
        ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, all, new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX() + 4, dock.getY() + 2, dock.getZ() + 2)));
        BlockPos origin = ship.getPlot().getCenterBlock();
        long id = SubLevelAdapter.anchorOf(level, origin).subLevelId();
        double mass = ship.getMassTracker().getMass();
        Supplier<Vec3> bow = () -> SubLevelAdapter.toWorldPos(level, id, new Vec3(4.5, 0.5, 1.5)), stern = () -> SubLevelAdapter.toWorldPos(level, id, new Vec3(0.5, 0.5, 1.5));
        double docked = bow.get().y;
        Set<Item> own = Stream.concat(flowers.stream(), holders.values().stream().map(BlockState::getBlock)).map(Block::asItem).collect(Collectors.toSet());   // other tests leave things lying near by
        Consumer<String> whole = when -> filled.forEach((at, before) -> {
            List<ItemStack> now = flowersAt(helper, origin.offset(at));
            helper.assertTrue(ItemStack.listMatches(before, now), when + " a holder must keep its flowers: " + before + ", got " + now);
            helper.assertTrue(level.getLightEmission(origin.offset(at)) > 0, when + " its flowers must shine");
            List<ItemEntity> lost = new ArrayList<>();
            for (Vec3 near : List.of(Vec3.atCenterOf(dock), bow.get(), Vec3.atCenterOf(origin))) {
                lost.addAll(level.getEntitiesOfClass(ItemEntity.class, AABB.ofSize(near, 40, 40, 40), item -> own.contains(item.getItem().getItem())));
            }
            helper.assertTrue(lost.isEmpty(), when + " nothing may fall out: " + lost);
        });
        helper.startSequence().thenExecute(() -> whole.accept("assembled,")).thenExecuteAfter(2, () -> {
            Vector3d middle = new Vector3d(ship.getMassTracker().getCenterOfMass());
            Vec3 local = new Vec3(middle.x, middle.y, middle.z).subtract(Vec3.atLowerCornerOf(origin));
            helper.assertTrue(SubLevelAdapter.applyImpulse(level, id, local, new Vec3(0, 7 * mass, 0)), "it takes off");
            SubLevelAdapter.applyImpulse(level, id, local.add(2, 0, 0), new Vec3(0, 0, mass));
            SubLevelAdapter.applyImpulse(level, id, local.add(-2, 0, 0), new Vec3(0, 0, -mass));
        }).thenExecuteAfter(10, () -> {
            helper.assertTrue(bow.get().y > docked + 0.8, "it must be in the air, bow from " + docked + " to " + bow.get().y);
            whole.accept("in the air,");
        }).thenWaitUntil(() -> {
            helper.assertTrue(bow.get().y < docked - 1, "it must come down, bow at " + bow.get().y);
            helper.assertTrue(RigidBodyHandle.of(ship).getLinearVelocity(new Vector3d()).length() < 0.05, "it must lie still");
        }).thenExecute(() -> {
            Vec3 heading = bow.get().subtract(stern.get()).normalize();
            helper.assertTrue(heading.x < 0.9, "it must have turned, heading " + heading);
            whole.accept("landed,");
            filled.forEach((at, before) -> {
                Player player = helper.makeMockPlayer(GameType.SURVIVAL);
                BlockPos on = origin.offset(at);
                click(helper, on, player, ItemStack.EMPTY);
                ItemStack last = before.getLast();
                helper.assertTrue(player.getInventory().countItem(last.getItem()) == 1 && flowersAt(helper, on).size() == before.size() - 1, "aboard, a hand must take out " + last);
                click(helper, on, player, last.copy());
                helper.assertTrue(ItemStack.listMatches(before, flowersAt(helper, on)), "and put it back");
            });
        }).thenSucceed();
    }

    private static List<ItemStack> flowersAt(GameTestHelper helper, BlockPos at) {
        helper.assertTrue(helper.getLevel().getBlockEntity(at) instanceof HolderEntity, "a holder must be at " + at + ", got " + helper.getLevel().getBlockState(at));
        return ((HolderEntity) helper.getLevel().getBlockEntity(at)).flowers().stream().map(ItemStack::copy).toList();
    }

    /** With a flower or, empty, with the bare hand, as the game does it. */
    private static void click(GameTestHelper helper, BlockPos at, Player player, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false);
        BlockState state = helper.getLevel().getBlockState(at);
        if (stack.isEmpty()) {
            state.useWithoutItem(helper.getLevel(), player, hit);
        } else {
            state.useItemOn(stack, helper.getLevel(), player, InteractionHand.MAIN_HAND, hit);
        }
    }

    @GameTest(template = "empty", batch = "decor")
    public static void decorIsPutByHand(GameTestHelper helper) {
        for (var deferred : FaeDecor.all()) {
            helper.setBlock(POS, Blocks.AIR);
            helper.setBlock(POS.above(), BuildingBlocks.PEARL.get());
            helper.setBlock(POS.north(), BuildingBlocks.PEARL.get());
            helper.setBlock(POS.below(), BuildingBlocks.PEARL.get());
            boolean ceiling = deferred.getId().getPath().equals("hanging_basket");
            BlockPos on = helper.absolutePos(ceiling ? POS.above() : POS.north());
            Direction side = ceiling ? Direction.DOWN : Direction.SOUTH;
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            player.setPos(Vec3.atCenterOf(helper.absolutePos(new BlockPos(0, 2, 0))));
            ItemStack stack = new ItemStack(deferred.get());
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(on).add(Vec3.atLowerCornerOf(side.getNormal()).scale(0.5)), side, on, false)));
            BlockState placed = helper.getBlockState(POS);
            helper.assertTrue(stack.isEmpty() && placed.is(deferred.get()), deferred.getId() + " must be placed, got " + placed);
            helper.assertTrue(helper.getLevel().getRecipeManager().byKey(deferred.getId()).isPresent(), "no recipe was loaded for " + deferred.getId());
        }
        helper.setBlock(POS, Blocks.AIR);
        helper.succeed();
    }
}
