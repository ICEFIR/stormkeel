package dev.projectneutron.neutron.block;

import com.simibubi.create.api.stress.BlockStressValues;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.sim.ShieldTuning;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/** The blocks of gun and shield. */
public final class CombatBlocks {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Neutron.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Neutron.MOD_ID);

    public static final DeferredBlock<ShieldProjectorBlock> SHIELD_PROJECTOR = BLOCKS.register(
        "shield_projector",
        () -> new ShieldProjectorBlock(metalProps(MapColor.COLOR_CYAN, 6.0f, 12.0f).lightLevel(s -> 9))
    );

    public static final DeferredBlock<DeckGunBlock> DECK_GUN = BLOCKS.register(
        "deck_gun",
        () -> new DeckGunBlock(metalProps(MapColor.METAL, 6.0f, 14.0f))
    );

    public static final DeferredBlock<MissileNestBlock> MISSILE_NEST = BLOCKS.register(
        "missile_nest",
        () -> new MissileNestBlock(metalProps(MapColor.QUARTZ, 6.0f, 14.0f))
    );

    public static final Supplier<BlockEntityType<ShieldProjectorBlockEntity>> SHIELD_PROJECTOR_ENTITY =
        BLOCK_ENTITIES.register(
            "shield_projector",
            () -> BlockEntityType.Builder.of(ShieldProjectorBlockEntity::new, SHIELD_PROJECTOR.get()).build(null)
        );

    public static final Supplier<BlockEntityType<DeckGunBlockEntity>> DECK_GUN_ENTITY =
        BLOCK_ENTITIES.register(
            "deck_gun",
            () -> BlockEntityType.Builder.of(DeckGunBlockEntity::new, DECK_GUN.get()).build(null)
        );

    public static final Supplier<BlockEntityType<MissileNestBlockEntity>> MISSILE_NEST_ENTITY =
        BLOCK_ENTITIES.register(
            "missile_nest",
            () -> BlockEntityType.Builder.of(MissileNestBlockEntity::new, MISSILE_NEST.get()).build(null)
        );

    private CombatBlocks() {}

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
    }

    /** What our machines take from a Create shaft, in stress units for each turn per minute. */
    public static void registerStress() {
        BlockStressValues.IMPACTS.register(SHIELD_PROJECTOR.get(), ShieldTuning.SHIPPED::stressPerRpm);
    }

    /** A machine of metal. */
    static BlockBehaviour.Properties metalProps(MapColor color, float destroyTime, float explosionResistance) {
        return BlockBehaviour.Properties.of()
            .mapColor(color)
            .strength(destroyTime, explosionResistance)
            .requiresCorrectToolForDrops()
            .noOcclusion()
            .sound(SoundType.METAL);
    }
}
