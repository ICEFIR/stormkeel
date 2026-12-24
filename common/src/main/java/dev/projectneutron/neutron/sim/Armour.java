package dev.projectneutron.neutron.sim;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.projectneutron.neutron.Neutron;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;
import org.jetbrains.annotations.Nullable;

/**
 * What a block is to a shell: a material of {@code materials.toml} by its number, and how thick the plate is. Which block is
 * what stands in {@code data/neutron/data_maps/block/armour.json}; every other block is a light hull.
 */
public record Armour(int material, int plate) {
    public static final int LIGHT_HULL = 1;
    public static final int FULL_PLATE = 3;

    /** A block that is not of the same material everywhere, as one that holds what a player has built in it. */
    public interface Varied {
        /**
         * Null if nothing is known of this place; then the block counts as any other.
         *
         * @param level only what is loaded: whoever answers looks nowhere else, or a shell would load the world
         */
        @Nullable Armour armourAt(BlockGetter level, BlockPos pos);
    }

    /** In no table of Rust, so nothing breaks it. */
    private static final int UNBREAKABLE = 255;

    private static final Armour DEFAULT = new Armour(LIGHT_HULL, FULL_PLATE);
    /** Nothing breaks it. */
    static final Armour NEVER = new Armour(UNBREAKABLE, FULL_PLATE);

    private static final Codec<Armour> CODEC = RecordCodecBuilder.create(armour -> armour.group(
        Codec.intRange(1, UNBREAKABLE).fieldOf("material").forGetter(Armour::material),
        Codec.intRange(0, FULL_PLATE).optionalFieldOf("plate", FULL_PLATE).forGetter(Armour::plate)
    ).apply(armour, Armour::new));

    public static final DataMapType<Block, Armour> OF_BLOCK =
        DataMapType.builder(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "armour"), Registries.BLOCK, CODEC).build();

    public static void register(RegisterDataMapTypesEvent event) {
        event.register(OF_BLOCK);
    }

    boolean isBreakable() {
        return material != UNBREAKABLE;
    }

    static Armour of(BlockState state, BlockGetter level, BlockPos pos) {
        if (state.getDestroySpeed(level, pos) < 0.0f) {
            return NEVER;
        }
        return state.getBlock() instanceof Varied varied && varied.armourAt(level, pos) instanceof Armour here ? here : listed(state);
    }

    /** The number of the material that something is made of which looks like this block. What a shell meets in the world, only {@link #of} knows. */
    public static int materialOfLook(BlockState look) {
        return listed(look).material;
    }

    private static Armour listed(BlockState state) {
        Armour known = state.getBlockHolder().getData(OF_BLOCK);
        return known != null ? known : DEFAULT;
    }
}
