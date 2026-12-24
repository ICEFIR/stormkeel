package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.StillLimits;
import dev.projectneutron.neutron.module.StillModelEntity;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3f;

/** The unseen block that says which still models stand round it. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StillModelGameTests {
    private static final String TWO = "{models:[{file:\"neutron:raft\",shape:\"bell\",at:[1.5f,2f,-3f],turn:[0f,0.70710677f,0f,0.70710677f]},{file:\"neutron:raft\",shape:\"pipe\",at:[0f,0f,4f]}]}";

    private StillModelGameTests() {}

    private static StillModelEntity keeper(GameTestHelper helper, BlockPos at, String data) {
        ServerLevel level = helper.getLevel();
        whenOver(helper, () -> level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState()));
        level.setBlockAndUpdate(at, NeutronBlocks.STILL_MODEL.get().defaultBlockState());
        StillModelEntity keeper = (StillModelEntity) level.getBlockEntity(at);
        try {
            keeper.loadCustomOnly(TagParser.parseTag(data), level.registryAccess());
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalStateException(e);
        }
        return keeper;
    }

    private static void same(GameTestHelper helper, StillModelEntity want, StillModelEntity have, String how) {
        helper.assertTrue(have != null && have.models().size() == 2 && have.models().equals(want.models()), how + ": " + (have == null ? "no such block" : have.models()));
    }

    @GameTest(template = "empty")
    public static void modelsAreSavedAndSent(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        StillModelEntity keeper = keeper(helper, at, TWO), other = new StillModelEntity(at, keeper.getBlockState());
        other.loadCustomOnly(keeper.saveWithoutMetadata(level.registryAccess()), level.registryAccess());
        same(helper, keeper, other, "saved");
        other = new StillModelEntity(at, keeper.getBlockState());
        other.loadCustomOnly(keeper.getUpdateTag(level.registryAccess()), level.registryAccess());
        same(helper, keeper, other, "sent");
        helper.succeed();
    }

    /** What cannot be read is left out, and the rest stays. */
    @GameTest(template = "empty")
    public static void damagedModelsAreLeftOut(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        StillModelEntity keeper = keeper(helper, at, "{models:[{file:\"not a name\",shape:\"a\",at:[0f,0f,0f]},{file:\"neutron:raft\",shape:\"b\",at:[0f,0f]},{file:\"neutron:raft\",shape:\"c\"},"
            + "{file:\"neutron:raft\",shape:\"d\",at:[0f,0f,0f],turn:[0f,0f,0f,0f]},{file:\"neutron:raft\",shape:\"e\",at:[0f,1f,0f]},{file:\"neutron:raft\",shape:\"f\",at:[0f,0f,0f],turn:[0f,1f]},"
            + "{file:\"neutron:raft\",shape:\"g\",at:[0f,0f,0f],turn:[1e30f,0f,0f,1f]},{file:\"neutron:raft\",shape:\"h\",at:[0f,2000f,0f]},{file:\"neutron:raft\",shape:\"i\",at:[0f,0f,0f],turn:[0f,0f,0f,2f]}]}");
        helper.assertTrue(keeper.models().stream().map(StillModelEntity.Placed::shape).toList().equals(List.of("e", "i")), "read: " + keeper.models());
        helper.succeed();
    }

    /** As many as are allowed, and one more. */
    @GameTest(template = "empty")
    public static void tooManyModelsAreRefusedAltogether(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        for (int count : new int[] {StillLimits.MODELS, StillLimits.MODELS + 1}) {
            String all = String.join(",", Collections.nCopies(count, "{file:\"neutron:raft\",shape:\"a\",at:[0f,0f,0f]}"));
            int read = keeper(helper, at, "{models:[" + all + "]}").models().size();
            helper.assertTrue(read == (count > StillLimits.MODELS ? 0 : count), read + " of " + count + " were taken");
        }
        helper.succeed();
    }

    /** Nobody bumps into it or can point at it, and light goes through. */
    @GameTest(template = "empty")
    public static void theBlockIsInNobodysWay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        var state = keeper(helper, at, TWO).getBlockState();
        helper.assertTrue(state.getCollisionShape(level, at).isEmpty() && state.getShape(level, at).isEmpty() && state.getLightBlock(level, at) == 0, "it has a shape or takes light");
        helper.succeed();
    }

    /** A structure that is placed a quarter turn round has its models a quarter turn round the same block. */
    @GameTest(template = "empty")
    public static void modelsTurnWithAStructure(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1)), there = at.above(2);
        StillModelEntity keeper = keeper(helper, at, TWO);
        StructureTemplate one = new StructureTemplate();
        one.fillFromWorld(level, at, new Vec3i(1, 1, 1), false, null);
        whenOver(helper, () -> level.setBlockAndUpdate(there, Blocks.AIR.defaultBlockState()));
        one.placeInWorld(level, there, there, new StructurePlaceSettings().setRotation(Rotation.CLOCKWISE_90), level.random, Block.UPDATE_ALL);
        StillModelEntity turned = (StillModelEntity) level.getBlockEntity(there);
        same(helper, keeper, turned, "placed again");
        for (StillModelEntity.Placed model : keeper.models()) {
            Vector3f was = keeper.way(model).transformPosition(new Vector3f(1, 2, 3)), is = turned.way(model).transformPosition(new Vector3f(1, 2, 3));
            Vector3f want = new Vector3f(1 - was.z, was.y, was.x);   // clockwise from above, about the middle of the block
            helper.assertTrue(is.distance(want) < 1e-4, model.shape() + " stands at " + is + " and not at " + want);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "still_models_aboard")
    public static void aShipTakesItsModelsAlong(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(1, 40, 1));
        level.setBlockAndUpdate(dock, Blocks.OAK_PLANKS.defaultBlockState());
        StillModelEntity keeper = keeper(helper, dock.above(), TWO);
        CompoundTag was = keeper.saveWithoutMetadata(level.registryAccess());
        ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, List.of(dock, dock.above()), new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX(), dock.getY() + 1, dock.getZ())));
        helper.assertTrue(level.getBlockState(dock.above()).isAir(), "one stayed behind");
        helper.assertTrue(level.getBlockEntity(ship.getPlot().getCenterBlock().above()) instanceof StillModelEntity aboard && aboard.saveWithoutMetadata(level.registryAccess()).equals(was), "the ship has not got its models");
        helper.succeed();
    }
}
