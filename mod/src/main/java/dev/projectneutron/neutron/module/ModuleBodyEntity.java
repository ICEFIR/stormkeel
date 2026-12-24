package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.projectneutron.neutron.sim.Armour;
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
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** What parts of modules have in one space, kept in the world. It is itself the owner of the plates it keeps. */
public final class ModuleBodyEntity extends BlockEntity implements BodyOwner {
    private Fills fills = Fills.NONE;
    private final PlateKeeper plates = new PlateKeeper(this::platesChanged);
    private @Nullable VoxelShape shape;

    public ModuleBodyEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.MODULE_BODY_ENTITY.get(), pos, state);
    }

    public Fills fills() {
        return fills;
    }

    public PlateKeeper plates() {
        return plates;
    }

    private void platesChanged() {
        setChanged();
        if (level != null) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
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
        if (level.isClientSide) {
            drawAgain(plates.all());   // its other sections may have been drawn before it came
        } else {
            BodyWork.of((ServerLevel) level).lookLater(worldPosition, level.getGameTime());
            if (!plates.isEmpty()) {   // what was saved may not be what stands; not all at once after loading
                new LevelSite(level).lookAtPlates(worldPosition, 20 + Math.floorMod(worldPosition.hashCode(), 40));
            }
        }
    }

    /** Every section that a plate reaches into is drawn again. */
    private void drawAgain(List<Plate> of) {
        of.stream().flatMap(plate -> plate.fills().keySet().stream()).map(worldPosition::offset).distinct().filter(level::isLoaded)
            .forEach(at -> level.sendBlockUpdated(at, level.getBlockState(at), level.getBlockState(at), Block.UPDATE_IMMEDIATE));
    }

    // --- As the owner of plates ---------------------------------------------------------------------

    @Override
    public boolean owns(BlockPos space, int part) {
        return plates.fills(part, space.subtract(worldPosition));
    }

    /**
     * Not decided at once: when a ship is put together, all spaces of a plate go one after the other, and it stands aboard by then. If only
     * this one is gone, the plate falls a moment later. Whatever takes the space of the keeper itself takes the plate with it.
     */
    @Override
    public void bodyLost(BlockPos space) {
        new LevelSite(level).lookAtPlates(worldPosition, 2);
    }

    /** A blast takes a whole space, and with it every plate that lies there. Whoever breaks one by hand takes the one that is hit. */
    @Override
    public void bodyBroken(BlockPos space, boolean drops) {
        for (Plate plate : plates.all()) {
            if (owns(space, plate.id)) {
                Plates.takeAway(new LevelSite(level), worldPosition, plates, plate.id, drops);
            }
        }
    }

    @Override
    public ItemInteractionResult bodyUsed(ItemStack stack, Player player, BlockHitResult hit) {
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    public InteractionResult bodyWrenched(UseOnContext context, boolean back) {
        return InteractionResult.PASS;
    }

    @Override
    public ItemStack bodyPicked(BlockPos space) {
        return new ItemStack(NeutronItems.ARMOR_PLATE.get());
    }

    /** What holds a plate is looked at when a block goes, see {@link Plates#changed}. */
    @Override
    public void signalChanged() {}

    /** The owners of what is here, or only of what is solid here: what is merely kept free cannot be hit. */
    public List<BodyOwner> owners(boolean solid) {
        LevelSite site = new LevelSite(level);
        return fills.parts().entrySet().stream().filter(e -> !solid || e.getValue().solid() != 0).map(Map.Entry::getKey).map(part -> site.owner(worldPosition, part)).filter(Objects::nonNull).distinct().toList();
    }

    /** Whom a click here reaches, see {@link Plates#hit}. A ghost asks this as well, so that it shows the wing that would change. */
    public @Nullable BodyOwner struck(Player player, BlockHitResult click) {
        Part part = Plates.hit(player, worldPosition, click);
        return part == null ? null : new LevelSite(level).owner(worldPosition, part);
    }

    /**
     * What a shell meets here: the thickest plate, of the material it shows; of equal ones the one that was set first. Null if none is
     * solid here, or if its keeper is not loaded: then nobody knows what it is made of.
     */
    @Nullable Armour armour(BlockGetter around) {
        Plate thickest = null;
        for (Map.Entry<Part, Fill> e : fills.parts().entrySet()) {
            if (e.getKey().number() < 0 && e.getValue().solid() != 0 && around.getBlockEntity(e.getKey().owner()) instanceof ModuleBodyEntity keeper
                && keeper.plates.get(e.getKey().number()) instanceof Plate plate && (thickest == null || plate.step() > thickest.step())) {
                thickest = plate;
            }
        }
        return thickest == null ? null : new Armour(Armour.materialOfLook(thickest.look), thickest.step());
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
        plates.save(tag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        List<Plate> before = plates.all();
        fills = Fills.load(tag, worldPosition, Lie.of(getBlockState()));
        plates.load(tag, Lie.of(getBlockState()));
        shape = null;
        if (level != null && level.isClientSide) {
            drawAgain(before);
            drawAgain(plates.all());
        }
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
