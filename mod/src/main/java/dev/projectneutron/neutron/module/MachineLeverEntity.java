package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.crane.CraneWork.Order;
import dev.projectneutron.neutron.module.MachineLeverBlock.Place;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * What a lever is for: one machine aboard its own ship, or near it on the ground, and there its crane or one of its sequences. The machine alone knows
 * what it does; the lever asks and shows it, so all levers of one machine agree. Server only.
 */
public final class MachineLeverEntity extends BlockEntity {
    /** Blocks to the bed of the machine. */
    static final int REACH = 96;
    /** Ticks after which it looks what the machine does. */
    private static final int LOOKS = 5;
    /** The crane of the machine; everything else is the name of a sequence. */
    static final String CRANE = "";

    /** The bed of its machine, counted from here as if the lever looked north, so that it holds when a ship is turned or moved. Null: the nearest one. */
    private @Nullable BlockPos link;
    /** What somebody has picked, or what it did when it was first pulled; it is for nothing else then, also if the machine can no longer do that. Null: for the first thing that the machine can do. */
    private @Nullable String task;
    /** Whether redstone reached it at the last look; null if it has not looked since it was placed or loaded. It is pulled only by a signal that it has seen coming, so this is never saved. */
    private @Nullable Boolean powered;

    public MachineLeverEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.MACHINE_LEVER_ENTITY.get(), pos, state);
    }

    private Rotation turned() {
        return switch (getBlockState().getValue(MachineLeverBlock.FACING)) {
            case EAST -> Rotation.CLOCKWISE_90;
            case SOUTH -> Rotation.CLOCKWISE_180;
            case WEST -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    static Rotation back(Rotation turn) {
        return turn == Rotation.CLOCKWISE_90 ? Rotation.COUNTERCLOCKWISE_90 : turn == Rotation.COUNTERCLOCKWISE_90 ? Rotation.CLOCKWISE_90 : turn;
    }

    void link(@Nullable BlockPos machine) {
        link = machine == null ? null : machine.subtract(worldPosition).rotate(back(turned()));
        setChanged();
    }

    private @Nullable MachineFootEntity foot() {
        Ships.Spot here = isRemoved() ? null : Ships.get().spotOf((ServerLevel) level, this);
        BlockPos linked = link == null ? null : worldPosition.offset(link.rotate(turned()));
        MachineFootEntity out = null;
        double least = Double.POSITIVE_INFINITY;
        for (MachineFootEntity foot : here == null ? List.<MachineFootEntity>of() : MachineFeet.of(level)) {
            if (linked == null ? tasks(foot).isEmpty() : !linked.equals(foot.getBlockPos())) {
                continue;
            }
            Ships.Spot there = foot.isRemoved() ? null : Ships.get().spotOf((ServerLevel) level, foot);
            double far = there == null || there.ship() != here.ship() ? Double.POSITIVE_INFINITY : there.block().distSqr(here.block());
            if (far <= REACH * REACH && far < least) {
                least = far;
                out = foot;
            }
        }
        return out;
    }

    /** What a lever can be for at this machine: its crane, then its sequences by name. A loop belongs to the drive of the ship. */
    static List<String> tasks(MachineFootEntity foot) {
        List<String> out = new ArrayList<>(foot.crane() == null ? List.of() : List.of(CRANE));
        out.addAll(foot.sequences());
        return out;
    }

    /** What it does now; null if there is nothing, or if what it is for is gone. */
    private @Nullable String task(@Nullable MachineFootEntity foot) {
        List<String> all = foot == null ? List.of() : tasks(foot);
        return all.isEmpty() || task != null && !all.contains(task) ? null : task != null ? task : all.getFirst();
    }

    /** Somebody picks the next thing that the machine can do. */
    Component next() {
        MachineFootEntity foot = foot();
        List<String> all = foot == null ? List.of() : tasks(foot);
        if (all.isEmpty()) {
            return says("alone");
        }
        task = all.get((all.indexOf(task(foot)) + 1) % all.size());     // the first one if its own is gone
        setChanged();
        look();
        return says("task", name(task));
    }

    private static Component name(String task) {
        return task.equals(CRANE) ? says("crane") : Component.literal(task);
    }

    private static Component says(String what, Object... with) {
        return Component.translatable("neutron.machine_lever." + what, with);
    }

    /** @param place where it was clicked, which counts only for a crane */
    public Component click(Order place, @Nullable Entity who) {
        MachineFootEntity foot = foot();
        String now = task(foot);
        if (now == null) {
            look();
            return foot == null || tasks(foot).isEmpty() ? says("alone") : says("gone", name(task));
        }
        keep(now);
        Component said = now.equals(CRANE) ? order(foot, place) : pull(foot, now, who);
        look();
        return said;
    }

    private void keep(String now) {
        if (task == null) {
            task = now;
            setChanged();
        }
    }

    private Component order(MachineFootEntity foot, Order place) {
        foot.order(place);
        clack(place == Order.STOP);
        return says(Place.of(place).getSerializedName());
    }

    /** Starts the sequence, or lets it go on if it waits for somebody. While it runs a pull changes nothing. */
    private Component pull(MachineFootEntity foot, String sequence, @Nullable Entity who) {
        if (foot.clock().runs(sequence)) {
            boolean goesOn = foot.clock().sequence().equals(sequence) && foot.goOn();      // while another one runs in its wait, that is not for this lever
            clack(!goesOn);
            return says(goesOn ? "goes_on" : "runs", name(sequence));
        }
        String hinders = foot.hinders(sequence);
        boolean started = hinders == null && foot.start(sequence, who);
        clack(!started);
        return started ? says("started", name(sequence)) : says("refused", name(sequence), hinders == null ? "" : hinders);
    }

    private void clack(boolean dull) {
        level.playSound(null, worldPosition, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, .5f, dull ? .5f : .65f);
    }

    void tick() {
        boolean now = SubLevelAdapter.signalAt(level, worldPosition, worldPosition) > 0;
        if (powered == null || now != powered) {
            MachineFootEntity foot = powered == null || !now ? null : foot();
            String what = task(foot);
            powered = now;
            if (what != null && !what.equals(CRANE)) {      // a signal has no place to click at, so it orders no crane
                keep(what);
                pull(foot, what, null);
            }
        }
        if (Math.floorMod(level.getGameTime() + worldPosition.asLong(), LOOKS) == 0) {
            look();
        }
    }

    /** Shows what the machine does. A lever that is for nothing stands upright, as at a crane that has stopped. */
    private void look() {
        MachineFootEntity foot = foot();
        String now = task(foot);
        Place place = now == null ? Place.STOP : now.equals(CRANE) ? Place.of(foot.crane().order()) : foot.clock().runs(now) ? Place.PULLED : Place.REST;
        if (getBlockState().getValue(MachineLeverBlock.PLACE) != place) {
            level.setBlockAndUpdate(worldPosition, getBlockState().setValue(MachineLeverBlock.PLACE, place));
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (link != null) {
            tag.put("link", NbtUtils.writeBlockPos(link));
        }
        if (task != null) {
            tag.putString("task", task);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        link = NbtUtils.readBlockPos(tag, "link").orElse(null);
        task = tag.contains("task") ? tag.getString("task") : null;
        powered = null;
    }
}
