package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.flora.FaeDecor;
import dev.projectneutron.neutron.flora.FaeFlora;
import dev.projectneutron.neutron.flora.HolderBlock;
import dev.projectneutron.neutron.flora.HolderEntity;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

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
