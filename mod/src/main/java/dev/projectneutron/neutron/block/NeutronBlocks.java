package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.module.MachineLeverBlock;
import dev.projectneutron.neutron.module.MachineLeverEntity;
import dev.projectneutron.neutron.module.DriveControlBlock;
import dev.projectneutron.neutron.module.DriveControlEntity;
import dev.projectneutron.neutron.module.MachineFootBlock;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.ModuleBodyBlock;
import dev.projectneutron.neutron.module.ModuleBodyEntity;
import dev.projectneutron.neutron.module.ModuleFootBlock;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.ModulePartBlock;
import dev.projectneutron.neutron.module.StillModelBlock;
import dev.projectneutron.neutron.module.StillModelEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/**
 * The machines and modules of this mod. Its building blocks are in {@link BuildingBlocks}, gun and shield in {@link CombatBlocks}.
 */
public final class NeutronBlocks {
    public static final DeferredRegister.Blocks BLOCKS =
        DeferredRegister.createBlocks(Neutron.MOD_ID);

    public static final DeferredBlock<Block> KINETIC_FLUX_GENERATOR = BLOCKS.register(
        "kinetic_flux_generator",
        () -> new Block(CombatBlocks.metalProps(MapColor.GOLD, 5.0f, 10.0f))
    );

    public static final DeferredBlock<ViscousTurbineBlock> VISCOUS_TURBINE = BLOCKS.register(
        "viscous_turbine",
        () -> new ViscousTurbineBlock(CombatBlocks.metalProps(MapColor.COLOR_ORANGE, 5.0f, 10.0f))
    );

    public static final DeferredBlock<EmpTurretBaseBlock> EMP_TURRET_BASE = BLOCKS.register(
        "emp_turret_base",
        () -> new EmpTurretBaseBlock(CombatBlocks.metalProps(MapColor.METAL, 6.0f, 14.0f))
    );

    public static final DeferredBlock<AcceleratorBreechBlock> ACCELERATOR_BREECH = BLOCKS.register(
        "accelerator_breech",
        () -> new AcceleratorBreechBlock(CombatBlocks.metalProps(MapColor.DEEPSLATE, 8.0f, 18.0f))
    );

    public static final DeferredBlock<Block> ACCELERATOR_COIL = BLOCKS.register(
        "accelerator_coil",
        () -> new Block(CombatBlocks.metalProps(MapColor.COLOR_ORANGE, 7.0f, 16.0f).lightLevel(s -> 5))
    );

    // Modules that players build: a foot, what grows on it, and the invisible body of both.
    public static final DeferredBlock<ModuleFootBlock> FAE_FOOT = BLOCKS.register(
        "fae_foot",
        () -> new ModuleFootBlock(CombatBlocks.metalProps(MapColor.GOLD, 4.0f, 10.0f).pushReaction(PushReaction.BLOCK))
    );

    public static final DeferredBlock<MachineFootBlock> MACHINE_FOOT = BLOCKS.register(
        "machine_foot",
        () -> new MachineFootBlock(CombatBlocks.metalProps(MapColor.GOLD, 4.0f, 10.0f).pushReaction(PushReaction.BLOCK))
    );

    public static final DeferredBlock<DriveControlBlock> DRIVE_CONTROL = BLOCKS.register(
        "drive_control",
        () -> new DriveControlBlock(CombatBlocks.metalProps(MapColor.GOLD, 4.0f, 10.0f))
    );

    public static final DeferredBlock<MachineLeverBlock> MACHINE_LEVER = BLOCKS.register(
        "machine_lever",
        () -> new MachineLeverBlock(CombatBlocks.metalProps(MapColor.COLOR_BLACK, 4.0f, 10.0f).noOcclusion())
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

    public static final DeferredBlock<StillModelBlock> STILL_MODEL = BLOCKS.register(
        "still_model",
        () -> new StillModelBlock(BlockBehaviour.Properties.of().noCollission().noOcclusion().noLootTable().strength(-1, 3600000).pushReaction(PushReaction.BLOCK))
    );

    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Neutron.MOD_ID);

    public static final Supplier<BlockEntityType<ViscousTurbineBlockEntity>> VISCOUS_TURBINE_ENTITY =
        BLOCK_ENTITIES.register(
            "viscous_turbine",
            () -> BlockEntityType.Builder.of(ViscousTurbineBlockEntity::new, VISCOUS_TURBINE.get()).build(null)
        );

    public static final Supplier<BlockEntityType<ModuleFootEntity>> MODULE_FOOT_ENTITY =
        BLOCK_ENTITIES.register(
            "module_foot",
            () -> BlockEntityType.Builder.of(ModuleFootEntity::new, FAE_FOOT.get()).build(null)
        );

    public static final Supplier<BlockEntityType<MachineFootEntity>> MACHINE_FOOT_ENTITY =
        BLOCK_ENTITIES.register(
            "machine_foot",
            () -> BlockEntityType.Builder.of(MachineFootEntity::new, MACHINE_FOOT.get()).build(null)
        );

    public static final Supplier<BlockEntityType<DriveControlEntity>> DRIVE_CONTROL_ENTITY =
        BLOCK_ENTITIES.register(
            "drive_control",
            () -> BlockEntityType.Builder.of(DriveControlEntity::new, DRIVE_CONTROL.get()).build(null)
        );

    public static final Supplier<BlockEntityType<MachineLeverEntity>> MACHINE_LEVER_ENTITY =
        BLOCK_ENTITIES.register(
            "machine_lever",
            () -> BlockEntityType.Builder.of(MachineLeverEntity::new, MACHINE_LEVER.get()).build(null)
        );

    public static final Supplier<BlockEntityType<ModuleBodyEntity>> MODULE_BODY_ENTITY =
        BLOCK_ENTITIES.register(
            "module_body",
            () -> BlockEntityType.Builder.of(ModuleBodyEntity::new, MODULE_BODY.get()).build(null)
        );

    public static final Supplier<BlockEntityType<StillModelEntity>> STILL_MODEL_ENTITY =
        BLOCK_ENTITIES.register(
            "still_model",
            () -> BlockEntityType.Builder.of(StillModelEntity::new, STILL_MODEL.get()).build(null)
        );

    private NeutronBlocks() {}

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
    }

    private static BlockBehaviour.Properties ceramicProps() {
        return BlockBehaviour.Properties.of()
            .mapColor(MapColor.TERRACOTTA_WHITE)
            .strength(2.0f, 8.0f)
            .noOcclusion()
            .sound(SoundType.CALCITE);
    }
}
