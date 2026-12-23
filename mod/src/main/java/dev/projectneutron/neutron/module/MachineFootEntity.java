package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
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
 * Carries one {@link Machine} and says where its joints stand. The server alone sets them going and stops them; both sides work out
 * every tick in between from the level's own time, so nothing is sent while it runs.
 */
public final class MachineFootEntity extends BlockEntity {
    private @Nullable ResourceLocation machine;
    /** Ticks a machine waits for somebody without room, and how long it must have gone on before it waits again. */
    private static final int PATIENCE = 20;

    private final Joints joints = new Joints();
    private final MachineBody body = new MachineBody(this);
    private int waited, clear;
    private boolean tries;
    /** From the middle of the foot's underside to that of the machine, everything pointing north. */
    private final Vector3f shift = new Vector3f();

    public MachineFootEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.MACHINE_FOOT_ENTITY.get(), pos, state);
    }

    public @Nullable ResourceLocation machine() {
        return machine;
    }

    public Joints joints() {
        return joints;
    }

    /** Whether the joint that a click sets going is on its way. */
    public boolean runs() {
        return joints.first() != null && joints.goes(joints.first(), level.getGameTime());
    }

    /** Where every part of the machine stands at a tick, counted from the corner of this block. Drawing and touching ask the same. */
    public Matrix4f[] placesAt(Machine of, double tick) {
        return places(of, joints.at(of, tick));
    }

    /** The same for drawing: between the last tick and this one, as the people on it are drawn. */
    public Matrix4f[] placesDrawn(Machine of, float partial) {
        return body.drawn(of, partial);
    }

    Matrix4f[] places(Machine of, Map<Integer, Double> values) {
        Matrix4f frame = frame(of);
        Matrix4f[] places = MachinePose.of(of, values);
        for (Matrix4f place : places) {
            frame.mul(place, place);
        }
        return places;
    }

    /** Server only: sets the first joint going, or stops it. */
    public void run(boolean on) {
        String first = joints.first();
        if (first != null) {
            tell(on ? joints.again(first, level.getGameTime()) : joints.stop(first, level.getGameTime()));
        }
    }

    /** Server only: one joint goes there so fast. False if this machine has no such joint, or another one drives it. */
    public boolean send(Machine of, String joint, double goal, double pace) {
        int part = of.part(joint);
        if (part < 0 || !Joints.leads(of, part)) {
            return false;
        }
        Machine.Part p = of.parts().get(part);
        tell(joints.to(joint, p.endless() ? goal : Math.clamp(goal, p.least(), p.most()), pace, level.getGameTime()));
        return true;
    }

    /** Whether it stands still for somebody who has no room. */
    public boolean waiting() {
        return joints.waiting();
    }

    MachineBody body() {
        return body;
    }

    /** Server only: if it waits, it goes on as far as this tick, to see whether there is room by now. {@link #waits} must follow. */
    void tryOn(long tick) {
        tries = joints.waiting();
        joints.goOn(tick - 1);
    }

    /** Whether it has waited long enough for somebody without room to look for a place where to put them. If there is none it looks again later. */
    boolean outOfPatience() {
        return waited > 0 && waited % PATIENCE == 0;
    }

    /** Server only: stays where it was a tick before, or goes on. `blocked`: there is somebody without room. */
    void waits(boolean waits, boolean blocked, long tick) {
        if (waits) {
            joints.waitAt(tick - 1);
            waited++;
        }
        clear = blocked ? 0 : clear + 1;
        if (clear >= PATIENCE) {
            waited = 0;
        }
        tell(waits != tries);
    }

    private void tell(boolean changed) {
        if (changed) {
            setChanged();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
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
        write(tag, joints.save(level == null ? 0 : level.getGameTime()));
    }

    private void write(CompoundTag tag, ListTag stand) {
        if (machine != null) {
            tag.putString("machine", machine.toString());
        }
        tag.put("joints", stand);
        tag.putFloat("shift_x", shift.x);
        tag.putFloat("shift_y", shift.y);
        tag.putFloat("shift_z", shift.z);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        machine = tag.contains("machine") ? ResourceLocation.tryParse(tag.getString("machine")) : null;
        joints.load(tag.getList("joints", Tag.TAG_COMPOUND));
        if (tag.contains("waits")) {
            joints.waitAt(tag.getLong("waits"));
        }
        if (level != null) {
            joints.wake(level.getGameTime());   // written into one that stands already
        }
        shift.set((float) finite(tag.getFloat("shift_x")), (float) finite(tag.getFloat("shift_y")), (float) finite(tag.getFloat("shift_z")));
    }

    @Override
    public void onLoad() {
        super.onLoad();
        joints.wake(level.getGameTime());
        MachineFeet.add(this);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        MachineFeet.remove(this);
        MachinePeople.forget(body);
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        write(tag, joints.tell());
        if (joints.waiting()) {
            tag.putLong("waits", joints.waits());   // the world does not store it: whoever had no room may be gone
        }
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
