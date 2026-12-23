package dev.projectneutron.neutron.block;

import com.simibubi.create.api.stress.BlockStressValues;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.sim.ShieldTuning;
import dev.projectneutron.neutron.module.ModuleBodyBlock;
import dev.projectneutron.neutron.module.ModuleBodyEntity;
import dev.projectneutron.neutron.module.ModuleFootBlock;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.ModulePartBlock;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.function.Supplier;

/**
 * Playable NeoForge 1.21.1 block registry matching `assets/neutron/blockstates/*.json` 1:1.
 */
public final class NeutronBlocks {
    public static final DeferredRegister.Blocks BLOCKS =
        DeferredRegister.createBlocks(NeutronMod.MOD_ID);

    public static final DeferredBlock<ShieldProjectorBlock> SHIELD_PROJECTOR = BLOCKS.register(
        "shield_projector",
        () -> new ShieldProjectorBlock(metalProps(MapColor.COLOR_CYAN, 6.0f, 12.0f).lightLevel(s -> 9))
    );

    public static final DeferredBlock<Block> KINETIC_FLUX_GENERATOR = BLOCKS.register(
        "kinetic_flux_generator",
        () -> new Block(metalProps(MapColor.GOLD, 5.0f, 10.0f))
    );

    public static final DeferredBlock<ViscousTurbineBlock> VISCOUS_TURBINE = BLOCKS.register(
        "viscous_turbine",
        () -> new ViscousTurbineBlock(metalProps(MapColor.COLOR_ORANGE, 5.0f, 10.0f))
    );

    public static final DeferredBlock<EmpTurretBaseBlock> EMP_TURRET_BASE = BLOCKS.register(
        "emp_turret_base",
        () -> new EmpTurretBaseBlock(metalProps(MapColor.METAL, 6.0f, 14.0f))
    );

    public static final DeferredBlock<DeckGunBlock> DECK_GUN = BLOCKS.register(
        "deck_gun",
        () -> new DeckGunBlock(metalProps(MapColor.METAL, 6.0f, 14.0f))
    );

    public static final DeferredBlock<AcceleratorBreechBlock> ACCELERATOR_BREECH = BLOCKS.register(
        "accelerator_breech",
        () -> new AcceleratorBreechBlock(metalProps(MapColor.DEEPSLATE, 8.0f, 18.0f))
    );

    public static final DeferredBlock<Block> ACCELERATOR_COIL = BLOCKS.register(
        "accelerator_coil",
        () -> new Block(metalProps(MapColor.COLOR_ORANGE, 7.0f, 16.0f).lightLevel(s -> 5))
    );

    public static final DeferredBlock<Block> NEUTRON_CRYSTAL_BLOCK = BLOCKS.register(
        "neutron_crystal_block",
        () -> new Block(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_LIGHT_BLUE)
            .strength(4.5f, 8.0f)
            .requiresCorrectToolForDrops()
            .sound(SoundType.AMETHYST)
            .lightLevel(s -> 12))
    );

    // Modules that players build: a foot, what grows on it, and the invisible body of both.
    public static final DeferredBlock<ModuleFootBlock> FAE_FOOT = BLOCKS.register(
        "fae_foot",
        () -> new ModuleFootBlock(metalProps(MapColor.GOLD, 4.0f, 10.0f).pushReaction(PushReaction.BLOCK))
    );

    public static final DeferredBlock<ModulePartBlock> FIORWING_ROW = BLOCKS.register(
        "fiorwing_row",
        () -> new ModulePartBlock(ceramicProps())
    );

    public static final DeferredBlock<ModulePartBlock> FIORWING_TIP = BLOCKS.register(
        "fiorwing_tip",
        () -> new ModulePartBlock(ceramicProps())
    );

    public static final DeferredBlock<ModuleBodyBlock> MODULE_BODY = BLOCKS.register(
        "module_body",
        () -> new ModuleBodyBlock(ceramicProps().dynamicShape().noLootTable().pushReaction(PushReaction.BLOCK))
    );

    private static final DeferredRegister<FluidType> FLUID_TYPES = DeferredRegister.create(NeoForgeRegistries.Keys.FLUID_TYPES, NeutronMod.MOD_ID);
    private static final DeferredRegister<Fluid> FLUIDS = DeferredRegister.create(Registries.FLUID, NeutronMod.MOD_ID);

    // A pond that never flows: the liquid, its kind, and the block that holds it. A bucket carries it, so there is no block item.
    public static final Supplier<FluidType> STILL_WATER_TYPE = FLUID_TYPES.register("still_water", StillWater::type);
    public static final Supplier<StillWater> STILL_WATER_FLUID = FLUIDS.register("still_water", StillWater::new);
    public static final DeferredBlock<StillWaterBlock> STILL_WATER = BLOCKS.register(
        "still_water",
        () -> new StillWaterBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WATER).replaceable().noCollission().strength(100).pushReaction(PushReaction.DESTROY).noLootTable().liquid().sound(SoundType.EMPTY))
    );

    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, NeutronMod.MOD_ID);

    public static final Supplier<BlockEntityType<ShieldProjectorBlockEntity>> SHIELD_PROJECTOR_ENTITY =
        BLOCK_ENTITIES.register(
            "shield_projector",
            () -> BlockEntityType.Builder.of(ShieldProjectorBlockEntity::new, SHIELD_PROJECTOR.get()).build(null)
        );

    public static final Supplier<BlockEntityType<ViscousTurbineBlockEntity>> VISCOUS_TURBINE_ENTITY =
        BLOCK_ENTITIES.register(
            "viscous_turbine",
            () -> BlockEntityType.Builder.of(ViscousTurbineBlockEntity::new, VISCOUS_TURBINE.get()).build(null)
        );

    public static final Supplier<BlockEntityType<DeckGunBlockEntity>> DECK_GUN_ENTITY =
        BLOCK_ENTITIES.register(
            "deck_gun",
            () -> BlockEntityType.Builder.of(DeckGunBlockEntity::new, DECK_GUN.get()).build(null)
        );

    public static final Supplier<BlockEntityType<ModuleFootEntity>> MODULE_FOOT_ENTITY =
        BLOCK_ENTITIES.register(
            "module_foot",
            () -> BlockEntityType.Builder.of(ModuleFootEntity::new, FAE_FOOT.get()).build(null)
        );

    public static final Supplier<BlockEntityType<ModuleBodyEntity>> MODULE_BODY_ENTITY =
        BLOCK_ENTITIES.register(
            "module_body",
            () -> BlockEntityType.Builder.of(ModuleBodyEntity::new, MODULE_BODY.get()).build(null)
        );

    private NeutronBlocks() {}

    public static void register(IEventBus modEventBus) {
        BuildingBlocks.load();
        FLUID_TYPES.register(modEventBus);
        FLUIDS.register(modEventBus);
        BLOCKS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
    }

    /** What our machines take from a Create shaft, in stress units for each turn per minute. */
    public static void registerStress() {
        BlockStressValues.IMPACTS.register(SHIELD_PROJECTOR.get(), ShieldTuning.SHIPPED::stressPerRpm);
    }

    private static BlockBehaviour.Properties ceramicProps() {
        return BlockBehaviour.Properties.of()
            .mapColor(MapColor.TERRACOTTA_WHITE)
            .strength(2.0f, 8.0f)
            .noOcclusion()
            .sound(SoundType.CALCITE);
    }

    private static BlockBehaviour.Properties metalProps(MapColor color, float destroyTime, float explosionResistance) {
        return BlockBehaviour.Properties.of()
            .mapColor(color)
            .strength(destroyTime, explosionResistance)
            .requiresCorrectToolForDrops()
            .noOcclusion()
            .sound(SoundType.METAL);
    }
}
