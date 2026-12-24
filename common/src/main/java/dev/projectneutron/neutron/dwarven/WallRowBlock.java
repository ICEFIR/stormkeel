package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.reading.RowBlock;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Decoration along a wall, of any length, with several looks. */
public abstract class WallRowBlock extends RowBlock {
    protected WallRowBlock(Properties properties) {
        super(properties);
    }

    /** Asked for before the block is made, so it must not hang on the block. */
    abstract Property<?> look();

    /** The space it takes when its front is north. */
    abstract VoxelShape north();

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(look());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return Looks.next(state, look(), level, pos, player);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return turned(north(), state.getValue(FACING));
    }

    /** A box drawn for a front to the north, turned to another one. */
    static VoxelShape turned(VoxelShape north, Direction way) {
        double x0 = 16 * north.min(Direction.Axis.X), x1 = 16 * north.max(Direction.Axis.X), y0 = 16 * north.min(Direction.Axis.Y), y1 = 16 * north.max(Direction.Axis.Y), z0 = 16 * north.min(Direction.Axis.Z), z1 = 16 * north.max(Direction.Axis.Z);
        return switch (way) {
            case EAST -> box(16 - z1, y0, x0, 16 - z0, y1, x1);
            case SOUTH -> box(16 - x1, y0, 16 - z1, 16 - x0, y1, 16 - z0);
            case WEST -> box(z0, y0, 16 - x1, z1, y1, 16 - x0);
            default -> north;
        };
    }

    /** A board with two hooks to a block, and what the crew has hung there. */
    public static final class Hooks extends WallRowBlock {
        public enum Hung implements StringRepresentable {
            RED_GREEN, OCHRE_VIOLET, GREEN, TOWEL, BARE;

            @Override
            public String getSerializedName() {
                return name().toLowerCase(Locale.ROOT);
            }
        }

        public static final EnumProperty<Hung> HUNG = EnumProperty.create("hung", Hung.class);
        private static final VoxelShape NORTH = box(0, 1.5, 12.5, 16, 14.5, 16);

        Hooks(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(HUNG, Hung.RED_GREEN));
        }

        @Override
        protected MapCodec<Hooks> codec() {
            return simpleCodec(Hooks::new);
        }

        @Override
        Property<?> look() {
            return HUNG;
        }

        @Override
        VoxelShape north() {
            return NORTH;
        }
    }

    /** A board on iron brackets. What stands on it is for show and gives nothing. */
    public static final class Shelf extends WallRowBlock {
        public enum Kept implements StringRepresentable {
            JARS, BOOKS, TOOLS, BARE;

            @Override
            public String getSerializedName() {
                return name().toLowerCase(Locale.ROOT);
            }
        }

        public static final EnumProperty<Kept> KEPT = EnumProperty.create("kept", Kept.class);
        private static final VoxelShape NORTH = box(0, 5, 7, 16, 7.5, 16);

        Shelf(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(KEPT, Kept.JARS));
        }

        @Override
        protected MapCodec<Shelf> codec() {
            return simpleCodec(Shelf::new);
        }

        @Override
        Property<?> look() {
            return KEPT;
        }

        @Override
        VoxelShape north() {
            return NORTH;
        }
    }
}
