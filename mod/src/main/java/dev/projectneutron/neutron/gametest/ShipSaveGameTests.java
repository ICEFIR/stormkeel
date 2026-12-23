package dev.projectneutron.neutron.gametest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The server saves in the very tick in which a ship ends. Without `SubLevelAdapter.clearLostShips` that throws, and ends the server. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipSaveGameTests {
    private ShipSaveGameTests() {}

    /** A small ship: a deck of nine blocks, a chest with a diamond, and the foot of a machine whose joint stands at 7. */
    private static ServerSubLevel ship(GameTestHelper helper, BlockPos at) {
        ServerLevel level = helper.getLevel();
        Awake.land(helper, at, 16);
        ModuleGameTests.whenOver(helper, () -> {
            BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(3, 8, 3)).forEach(p -> level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState()));
            level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(16), item -> item.getItem().is(Items.DIAMOND)).forEach(ItemEntity::discard);   // the chest's, also from a ship that fell apart
        });
        BlockPos.betweenClosed(at, at.offset(2, 0, 2)).forEach(p -> level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()));
        level.setBlockAndUpdate(at.offset(1, 1, 1), Blocks.CHEST.defaultBlockState());
        ((ChestBlockEntity) level.getBlockEntity(at.offset(1, 1, 1))).setItem(4, new ItemStack(Items.DIAMOND));
        level.setBlockAndUpdate(at.offset(2, 1, 2), NeutronBlocks.MACHINE_FOOT.get().defaultBlockState());
        BlockEntity foot = level.getBlockEntity(at.offset(2, 1, 2));
        CompoundTag tag = foot.saveWithoutMetadata(level.registryAccess()), joint = new CompoundTag();
        joint.putString("name", "wheel");
        joint.putDouble("value", 7);
        tag.getList("joints", 10).add(joint);
        foot.loadCustomOnly(tag, level.registryAccess());
        return ModuleGameTests.launch(helper, at);
    }

    /** Hears each time that this ship is removed. */
    private static List<SubLevelRemovalReason> listen(ServerLevel level, ServerSubLevel ship) {
        List<SubLevelRemovalReason> told = new ArrayList<>();
        SubLevelContainer.getContainer(level).addObserver(new SubLevelObserver() {
            @Override
            public void onSubLevelRemoved(SubLevel one, SubLevelRemovalReason why) {
                if (one == ship) {
                    told.add(why);
                }
            }
        });
        return told;
    }

    private static void byItself(MinecraftServer server) {
        server.saveEverything(true, false, false);   // as the autosave does
    }

    private static void byCommand(MinecraftServer server) {
        try {
            server.getCommands().getDispatcher().execute("save-all", server.createCommandSourceStack().withPermission(4).withSuppressedOutput());
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void breakAll(ServerLevel level, BlockPos middle, int but) {
        List<BlockPos> all = new ArrayList<>();
        BlockPos.betweenClosed(middle.offset(-3, -1, -3), middle.offset(3, 2, 3)).forEach(p -> {
            if (!level.getBlockState(p).isAir()) {
                all.add(p.immutable());
            }
        });
        all.subList(but, all.size()).forEach(p -> level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState()));
    }

    private static void saves(GameTestHelper helper, Consumer<MinecraftServer> save, BiConsumer<ServerLevel, BlockPos> ends) {
        ServerLevel level = helper.getLevel();
        ServerSubLevel ship = ship(helper, helper.absolutePos(new BlockPos(2, 40, 2)));
        List<SubLevelRemovalReason> told = listen(level, ship);
        SubLevelContainer all = SubLevelContainer.getContainer(level);
        helper.startSequence().thenExecuteAfter(10, () -> {
            save.accept(level.getServer());
            helper.assertTrue(!ship.isRemoved() && all.getAllSubLevels().contains(ship), "a save alone must not end a ship");
            ends.accept(level, ship.getPlot().getCenterBlock());
            helper.assertTrue(ship.isRemoved(), "it must be lost now, or this test proves nothing");
            save.accept(level.getServer());
            helper.assertTrue(!all.getAllSubLevels().contains(ship) && told.equals(List.of(SubLevelRemovalReason.REMOVED)), "it must be cleared away and all told once, not " + told);
        }).thenExecuteAfter(5, () -> helper.assertTrue(told.size() == 1, "nobody may be told again later")).thenSucceed();
    }

    @GameTest(template = "empty", batch = "ship_save_broken", timeoutTicks = 100)
    public static void theServerSavesWhenAShipLosesItsLastBlock(GameTestHelper helper) {
        saves(helper, ShipSaveGameTests::byItself, (level, middle) -> breakAll(level, middle, 0));
    }

    @GameTest(template = "empty", batch = "ship_save_landed", timeoutTicks = 100)
    public static void theServerSavesWhenAShipLands(GameTestHelper helper) {
        saves(helper, ShipSaveGameTests::byItself, (level, middle) -> ModuleGameTests.land(level, middle, helper.absolutePos(new BlockPos(2, 44, 2)), Rotation.NONE));
    }

    @GameTest(template = "empty", batch = "ship_save_all_broken", timeoutTicks = 100)
    public static void saveAllWorksWhenAShipLosesItsLastBlock(GameTestHelper helper) {
        saves(helper, ShipSaveGameTests::byCommand, (level, middle) -> breakAll(level, middle, 0));
    }

    @GameTest(template = "empty", batch = "ship_save_all_landed", timeoutTicks = 100)
    public static void saveAllWorksWhenAShipLands(GameTestHelper helper) {
        saves(helper, ShipSaveGameTests::byCommand, (level, middle) -> ModuleGameTests.land(level, middle, helper.absolutePos(new BlockPos(2, 44, 2)), Rotation.NONE));
    }

    /** One that is still being built, or taken apart, is a ship as long as it has a block. */
    @GameTest(template = "empty", batch = "ship_save_last_block", timeoutTicks = 100)
    public static void aShipOfOneBlockStaysAShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerSubLevel ship = ship(helper, helper.absolutePos(new BlockPos(2, 40, 2)));
        List<SubLevelRemovalReason> told = listen(level, ship);
        helper.startSequence().thenExecuteAfter(10, () -> {
            breakAll(level, ship.getPlot().getCenterBlock(), 1);
            byItself(level.getServer());
        }).thenExecuteAfter(5, () -> helper.assertTrue(!ship.isRemoved() && told.isEmpty() && SubLevelContainer.getContainer(level).getAllSubLevels().contains(ship), "it must still fly")).thenSucceed();
    }

    /** What is there some ticks after a landing: every block with its data, where somebody is who stood on the deck, and what was told. */
    private record After(Map<BlockPos, String> blocks, Vec3 passenger, List<SubLevelRemovalReason> told) {}

    private static After after(ServerLevel level, BlockPos from, ArmorStand passenger, List<SubLevelRemovalReason> told) {
        Map<BlockPos, String> blocks = new TreeMap<>();
        BlockPos.betweenClosed(from.offset(-1, -1, -1), from.offset(3, 8, 3)).forEach(p -> {
            BlockEntity data = level.getBlockEntity(p);
            blocks.put(p.subtract(from), level.getBlockState(p) + (data == null ? "" : " " + data.saveWithoutMetadata(level.registryAccess())));
        });
        return new After(blocks, passenger.position().subtract(Vec3.atLowerCornerOf(from)), List.copyOf(told));
    }

    /** The same ship lands twice, once in the tick of a save and once without one. Nothing else may differ. */
    @GameTest(template = "empty", batch = "ship_save_same", timeoutTicks = 200)
    public static void aSaveInTheTickOfALandingChangesNothing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        After[] seen = new After[2];
        var steps = helper.startSequence();
        for (int i = 0; i < 2; i++) {
            int now = i;
            BlockPos at = helper.absolutePos(new BlockPos(2, 40, 2));
            ServerSubLevel[] ship = new ServerSubLevel[1];
            ArmorStand[] passenger = new ArmorStand[1];
            List<List<SubLevelRemovalReason>> told = new ArrayList<>();
            steps = steps.thenExecute(() -> {
                ship[0] = ship(helper, at);
                told.add(listen(level, ship[0]));
                passenger[0] = ModuleGameTests.stand(helper, Vec3.atLowerCornerOf(at).add(0.5, 1, 0.5));
                passenger[0].setNoGravity(false);
            }).thenExecuteAfter(10, () -> {
                ModuleGameTests.land(level, ship[0].getPlot().getCenterBlock(), at.above(4), Rotation.NONE);
                if (now == 1) {
                    byItself(level.getServer());
                }
            }).thenExecuteAfter(10, () -> {
                seen[now] = after(level, at, passenger[0], told.getFirst());
                passenger[0].discard();
                BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(3, 8, 3)).forEach(p -> level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState()));
            });
        }
        steps.thenExecute(() -> {
            After without = seen[0], with = seen[1];
            helper.assertTrue(without.blocks.values().stream().anyMatch(b -> b.contains("diamond")) && without.blocks.values().stream().anyMatch(b -> b.contains("wheel")), "the chest and the machine must land, or this test proves nothing");
            helper.assertTrue(without.blocks.equals(with.blocks), "other blocks: " + without.blocks + " and " + with.blocks);
            helper.assertTrue(without.passenger.distanceTo(with.passenger) < 0.05, "the passenger is at " + with.passenger + ", not at " + without.passenger);
            helper.assertTrue(without.told.equals(with.told) && with.told.size() == 1, "told " + without.told + " and " + with.told);
        }).thenSucceed();
    }
}
