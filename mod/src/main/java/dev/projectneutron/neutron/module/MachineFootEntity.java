package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Carries one {@link Machine} and says where its leading joint stands. The server alone sets it going and stops it; both sides work out
 * every tick in between from the level's own time, so nothing is sent while it runs.
 */
public final class MachineFootEntity extends BlockEntity {
    private @Nullable ResourceLocation machine;
    /** The joint that leads; all others follow it or rest. */
    private String joint = "";
    /** Of the leading joint at `since`: degrees or blocks. */
    private double value;
    /** What `value` gains each tick; 0 while it rests. */
    private float pace;
    private float full = 4;
    private long since;
    /** From the middle of the foot's underside to that of the machine, everything pointing north. */
    private final Vector3f shift = new Vector3f();

    public MachineFootEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.MACHINE_FOOT_ENTITY.get(), pos, state);
    }

    public @Nullable ResourceLocation machine() {
        return machine;
    }

    public boolean runs() {
        return pace != 0;
    }

    /** Where the leading joint is, at a tick of the level or between two. */
    public double valueAt(double tick) {
        return pace == 0 ? value : value + pace * Math.max(0, tick - since);
    }

    /** Where every part of the machine stands at a tick, counted from the corner of this block. Drawing and touching ask the same. */
    public Matrix4f[] placesAt(Machine of, double tick) {
        int lead = of.part(joint);
        Matrix4f frame = frame(of);
        Matrix4f[] places = MachinePose.of(of, lead < 0 ? Map.of() : Map.of(lead, valueAt(tick)));
        for (Matrix4f place : places) {
            frame.mul(place, place);
        }
        return places;
    }

    /** Server only. */
    public void run(boolean on) {
        long now = level.getGameTime();
        value = valueAt(now);
        since = now;
        pace = on ? full : 0;
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    /** The way from the machine's origin to the corner of this block. */
    public Matrix4f frame(Machine of) {
        return frame(getBlockState().getValue(MachineFootBlock.FACING), shift, of.foot());
    }

    public static Matrix4f frame(Direction ahead, Vector3f shift, Vector3f foot) {
        return new Matrix4f().translation(0.5f, 0, 0.5f).rotateY((float) Math.toRadians(180 - ahead.toYRot())).translate(shift).translate(new Vector3f(foot).negate());
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (machine != null) {
            tag.putString("machine", machine.toString());
        }
        tag.putString("joint", joint);
        tag.putDouble("value", value);
        tag.putFloat("pace", pace);
        tag.putFloat("full", full);
        tag.putLong("since", since);
        tag.putFloat("shift_x", shift.x);
        tag.putFloat("shift_y", shift.y);
        tag.putFloat("shift_z", shift.z);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        machine = tag.contains("machine") ? ResourceLocation.tryParse(tag.getString("machine")) : null;
        joint = tag.getString("joint");
        value = finite(tag.getDouble("value"));
        pace = (float) finite(tag.getFloat("pace"));
        full = tag.contains("full") ? (float) finite(tag.getFloat("full")) : 4;
        since = tag.getLong("since");
        shift.set((float) finite(tag.getFloat("shift_x")), (float) finite(tag.getFloat("shift_y")), (float) finite(tag.getFloat("shift_z")));
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag, registries);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
