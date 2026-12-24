package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A bed of the game in every respect but its look: it is lower, so that two fit over each other, and an ordinary model without a block entity. */
public final class BunkBedBlock extends BedBlock {
    /** How much lower one lies in it than in a bed of the game, in blocks. */
    public static final double LOWER = (9 - 6.3) / 16;
    private static final VoxelShape SHAPE = box(0, 0, 0, 16, 6.5, 16);
    private static final MapCodec<BunkBedBlock> OWN_CODEC = RecordCodecBuilder.mapCodec(own -> own.group(DyeColor.CODEC.fieldOf("color").forGetter(BedBlock::getColor), propertiesCodec()).apply(own, BunkBedBlock::new));

    BunkBedBlock(DyeColor color, Properties properties) {
        super(color, properties);
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public MapCodec<BedBlock> codec() {
        return (MapCodec) OWN_CODEC;
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return null;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }
}
