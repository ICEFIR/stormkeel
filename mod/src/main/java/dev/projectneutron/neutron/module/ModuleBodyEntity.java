package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** What parts of modules have in one space, kept in the world. */
public final class ModuleBodyEntity extends BlockEntity {
    private Fills fills = Fills.NONE;
    private @Nullable VoxelShape shape;

    public ModuleBodyEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.MODULE_BODY_ENTITY.get(), pos, state);
    }

    public Fills fills() {
        return fills;
    }

    /** Only for {@link LevelSite}. */
    void set(Fills next, BlockState before) {
        fills = next;
        shape = null;
        BlockState state = getBlockState().setValue(ModuleBodyBlock.FILLED, next.weight());
        level.setBlock(worldPosition, state, Block.UPDATE_KNOWN_SHAPE);
        setChanged();
        level.sendBlockUpdated(worldPosition, before, state, Block.UPDATE_CLIENTS);
    }

    /** Placed, copied or loaded: a while later somebody looks whether it still has an owner. */
    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) {
            BodyWork.of(server).lookLater(worldPosition, level.getGameTime());
        }
    }

    /** The owners of what is here, or only of what is solid here: what is merely kept free cannot be hit. */
    public List<BodyOwner> owners(boolean solid) {
        LevelSite site = new LevelSite(level);
        return fills.parts().entrySet().stream().filter(e -> !solid || e.getValue().solid() != 0).map(Map.Entry::getKey).map(part -> site.owner(worldPosition, part)).filter(Objects::nonNull).distinct().toList();
    }

    /** Whose solid cells a click here reaches first. A ghost asks this as well, so that it shows the wing that would change. */
    public @Nullable BodyOwner struck() {
        List<BodyOwner> solid = owners(true);
        return solid.isEmpty() ? null : solid.getFirst();
    }

    /** Whether nothing solid is here and nobody keeps it free. */
    boolean abandoned() {
        return fills.solid(null) == 0 && owners(false).isEmpty();
    }

    VoxelShape shape() {
        if (shape == null) {
            shape = Fill.shape(fills.solid(null));
        }
        return shape;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        fills.save(tag, worldPosition, Lie.of(getBlockState()));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        fills = Fills.load(tag, worldPosition, Lie.of(getBlockState()));
        shape = null;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
