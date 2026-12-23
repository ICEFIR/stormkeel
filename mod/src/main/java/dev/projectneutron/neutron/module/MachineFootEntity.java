package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import java.util.HashMap;
import java.util.List;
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
 * Carries one {@link Machine} and says where its joints stand. The server alone sets them going and stops them; both sides work out
 * every tick in between from the level's own time, so nothing is sent while it runs.
 */
public final class MachineFootEntity extends BlockEntity {
    private @Nullable ResourceLocation machine;
    private final MachineRun run = new MachineRun();
    /** From the middle of the foot's underside to that of the machine, everything pointing north. */
    private final Vector3f shift = new Vector3f();

    public MachineFootEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.MACHINE_FOOT_ENTITY.get(), pos, state);
    }

    public @Nullable ResourceLocation machine() {
        return machine;
    }

    public Joints joints() {
        return run.joints();
    }

    public MachineClock clock() {
        return run.clock();
    }

    private @Nullable MachineMoves moves() {
        return level == null ? null : Machines.moves(level, machine);
    }

    /** Whether the joint that a click sets going is on its way. */
    public boolean runs() {
        return joints().first() != null && joints().goes(joints().first(), level.getGameTime());
    }

    /** Where every part of the machine stands at a tick, counted from the corner of this block. Drawing and touching ask the same. */
    public Matrix4f[] placesAt(Machine of, double tick) {
        Matrix4f frame = frame(of);
        Matrix4f[] places = MachinePose.of(of, run.at(of, moves(), tick));
        for (Matrix4f place : places) {
            frame.mul(place, place);
        }
        return places;
    }

    /** What it carries at a tick, by the index of the thing: the way from the thing's middle to the corner of this block. `places` are those of the same tick. */
    public Map<Integer, Matrix4f> thingsAt(Matrix4f[] places, double tick) {
        Map<Integer, Matrix4f> out = new HashMap<>();
        run.carries(moves(), tick).forEach((thing, hold) -> out.put(thing, new Matrix4f(places[hold.by()]).mul(hold.way())));
        return out;
    }

    /** Server only: sets the first joint going, or stops it. Not while a sequence holds it. */
    public void run(boolean on) {
        String first = joints().first();
        if (first != null && run.free(moves(), first)) {
            tell(on ? joints().again(first, level.getGameTime()) : joints().stop(first, level.getGameTime()));
        }
    }

    /** Server only: one joint goes there so fast. False if this machine has no such joint, or another one or a sequence drives it. */
    public boolean send(Machine of, String joint, double goal, double pace) {
        int part = of.part(joint);
        if (part < 0 || !Joints.leads(of, part) || !run.free(moves(), joint)) {
            return false;
        }
        Machine.Part p = of.parts().get(part);
        tell(run.to(moves(), joint, p.endless() ? goal : Math.clamp(goal, p.least(), p.most()), pace, level.getGameTime()));
        return true;
    }

    /** Whether the world has to hear once more where it is, see {@link MachineFeet}. */
    boolean moved() {
        return run.moved();
    }

    /** Whether a goal may move this joint now. A gun asks this of its barrel before it fires. */
    public boolean free(String joint) {
        return run.free(moves(), joint);
    }

    /** Server only: runs a sequence of the machine's file, see {@link MachineRun#hinders} for what may keep it from that. */
    public boolean start(String sequence) {
        MachineMoves moves = moves();
        return moves != null && tell(run.start(moves, sequence, level.getGameTime()));
    }

    /** Server only: 1 forward, 0 stops, -1 back. */
    public boolean pace(double pace) {
        MachineMoves moves = moves();
        return moves != null && tell(run.pace(moves, pace, level.getGameTime()));
    }

    /** Server only: what the sequence waits for has come. */
    public boolean release(String condition) {
        MachineMoves moves = moves();
        return moves != null && tell(run.release(moves, condition, level.getGameTime()));
    }

    /** Server only: ends a loop where it stands. */
    public boolean leave() {
        MachineMoves moves = moves();
        return moves != null && tell(run.leave(moves, level.getGameTime()));
    }

    /** Every tick of the server. The marks that fire are given back; what one of them does comes with the first machine that has any. */
    List<MachineMoves.Mark> tick() {
        long now = level.getGameTime();
        MachineRun.Ticked ticked = run.tick(moves(), now);
        tell(ticked.told());
        if (!ticked.fires().isEmpty()) {
            level.blockEntityChanged(worldPosition);      // written together with what the mark changed
        }
        return ticked.fires();
    }

    private boolean tell(boolean changed) {
        if (changed) {
            setChanged();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
        return changed;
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
        write(tag, run.save(moves(), level == null ? 0 : level.getGameTime()));
    }

    private void write(CompoundTag tag, CompoundTag stand) {
        if (machine != null) {
            tag.putString("machine", machine.toString());
        }
        tag.merge(stand);
        tag.putFloat("shift_x", shift.x);
        tag.putFloat("shift_y", shift.y);
        tag.putFloat("shift_z", shift.z);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        machine = tag.contains("machine") ? ResourceLocation.tryParse(tag.getString("machine")) : null;
        run.load(tag);
        if (level != null) {
            run.wake(level.getGameTime());   // written into one that stands already
        }
        shift.set((float) finite(tag.getFloat("shift_x")), (float) finite(tag.getFloat("shift_y")), (float) finite(tag.getFloat("shift_z")));
    }

    @Override
    public void onLoad() {
        super.onLoad();
        run.wake(level.getGameTime());
        MachineFeet.add(this);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        MachineFeet.remove(this);
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        write(tag, run.tell(moves(), level == null ? 0 : level.getGameTime()));
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
