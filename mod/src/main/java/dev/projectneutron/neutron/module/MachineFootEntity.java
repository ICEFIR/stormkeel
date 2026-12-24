package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.crane.CraneKind;
import dev.projectneutron.neutron.crane.CraneWork;
import dev.projectneutron.neutron.sim.Launch;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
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

    private final MachineRun run = new MachineRun();
    private final MachineBody body = new MachineBody(this);
    private int waited, clear;
    private boolean tries;
    /** From the middle of the foot's underside to that of the machine, everything pointing north. */
    private final Vector3f shift = new Vector3f();
    private final Set<String> loaded = new TreeSet<>();
    /**
     * What runs has passed a mark that could not be carried out, because a file was refused just then. Nothing that it still does counts, even if the
     * file is good again by its next mark: a gun must not get a shell that no tray gave, nor the other way round.
     */
    private boolean spoiled;
    /** Its crane, if it has one, with all shells of the deck. */
    private final CraneSeat seat = new CraneSeat();
    /** Shots that wait for the next tick, by the name of their gun. */
    private final Map<String, Launch> shots = new HashMap<>();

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

    private @Nullable MachineCrane craneFile() {
        return level == null ? null : Machines.crane(level, machine);
    }

    /** Null if this machine has none. For looking only: the server changes it here, and tells everybody. */
    public @Nullable CraneWork crane() {
        return level == null ? null : seat.of(craneFile(), run.time(level.getGameTime()), level.isClientSide);
    }

    /** Whether a joint belongs to the crane, which alone moves it. */
    private boolean ofCrane(String joint) {
        MachineCrane file = craneFile();
        return file != null && file.joints().contains(joint);
    }

    /** Whether the joint that a click sets going is on its way. */
    public boolean runs() {
        return joints().first() != null && joints().goes(joints().first(), run.time(level.getGameTime()));
    }

    /** Where every part of the machine stands at a tick, counted from the corner of this block. Drawing and touching ask the same. */
    public Matrix4f[] placesAt(Machine of, double tick) {
        return places(of, values(of, tick));
    }

    /** The value of every joint that leads, whatever moves it. */
    Map<Integer, Double> values(Machine of, double tick) {
        return withCrane(of, run.at(of, moves(), tick), tick);
    }

    private Map<Integer, Double> withCrane(Machine of, Map<Integer, Double> out, double tick) {
        CraneWork crane = crane();
        if (crane != null) {
            out.putAll(MachineMoves.joints(of, craneFile().values(crane.at(run.time(tick)))));
        }
        return out;
    }

    /** The moment that {@link #placesDrawn} shows; what the machine carries is asked for the same one. */
    public double drawnAt(float partial) {
        return body.drawnAt(partial);
    }

    /** The same for drawing: between the last tick and this one, as the people on it are drawn. */
    public Matrix4f[] placesDrawn(Machine of, float partial) {
        return body.drawn(of, partial);
    }

    /** Whether a part is there to be drawn, see {@link Machine#there}. */
    public boolean shows(Machine of, int part) {
        return body.shows(of, part);
    }

    Matrix4f[] places(Machine of, Map<Integer, Double> values) {
        Matrix4f frame = frame(of);
        Matrix4f[] places = MachinePose.of(of, values);
        for (Matrix4f place : places) {
            frame.mul(place, place);
        }
        return places;
    }

    /** What it carries at a tick, by the index of the thing: the way from the thing's middle to the corner of this block. `places` are those of the same tick. */
    public Map<Integer, Matrix4f> thingsAt(Matrix4f[] places, double tick) {
        Map<Integer, Matrix4f> out = new HashMap<>();
        Machine of = Machines.get(level, machine);
        run.carries(moves(), tick).forEach((thing, hold) -> {
            if (of != null && shows(of, hold.by())) {
                out.put(thing, new Matrix4f(places[hold.by()]).mul(hold.way()));
            }
        });
        return out;
    }

    /** A shell of the crane as one sees it. @param thing the index of the thing it looks like, `place`: as in {@link #thingsAt}, `next`: whether the crane is on its way to fetch it */
    public record Shown(int id, int thing, Matrix4f place, boolean next) {}

    /** Every shell that lies on deck, hangs in the crane or waits in a tray. */
    public List<Shown> shellsAt(Machine of, Matrix4f[] places, double tick) {
        CraneWork crane = crane();
        if (crane == null) {
            return List.of();
        }
        MachineCrane file = craneFile();
        Matrix4f frame = frame(of);
        Set<Integer> next = crane.wanted(run.time(tick));
        return crane.seen(run.time(tick)).stream().filter(one -> {
            int part = one.grab() >= 0 ? of.part(file.grabs().get(one.grab()).lift().joint()) : one.tray() >= 0 ? file.tray() : 0;
            return shows(of, part);
        }).map(one -> {
            Matrix4f place;
            if (one.grab() >= 0) {
                place = new Matrix4f(places[of.part(file.grabs().get(one.grab()).lift().joint())]).translate(file.hangs().get(one.grab()));
            } else if (one.tray() >= 0) {
                CraneKind kind = file.kind();
                place = new Matrix4f(places[file.tray()]).translate(file.shellInMachine(kind.x(), kind.trays().get(one.tray()), kind.tray()).sub(of.parts().get(file.tray()).hinge()));
            } else {
                place = new Matrix4f(frame).translate(file.shellInMachine(one.shell().x(), one.shell().y(), one.shell().z()));
            }
            return new Shown(one.shell().id(), file.thing(), place, next.contains(one.shell().id()));
        }).toList();
    }

    /** Server only: lays a new shell on deck, on whatever stands there. Returns its number; 0 if there is no room, or the crane is just taking hold of another one. */
    public int lay(String kind, double x, double y) {
        CraneWork crane = crane();
        Machine of = Machines.get(level, machine);
        if (crane == null || of == null || !crane.cut(run.time(level.getGameTime()))) {
            return 0;
        }
        CraneKind is = craneFile().kind();
        int id = crane.put(kind, x, y, is.lies(new CraneSeat.Sight(this, of, craneFile()).field(), x, y));
        seat.stirred();
        tell(true);
        return id;
    }

    /** Server only: puts a new shell into the store of the crane. Returns its number; 0 if there is no store or no room in it. */
    public int stock(String kind) {
        CraneWork crane = crane();
        int id = crane == null ? 0 : crane.stock(kind);
        seat.stirred();
        tell(id > 0);
        return id;
    }

    /** Server only: what the lever of the crane says, see {@link MachineLeverBlock}. */
    public boolean order(CraneWork.Order order) {
        CraneWork crane = crane();
        if (crane == null) {
            return false;
        }
        seat.stirred();
        return tell(crane.order(order));
    }

    /** Server only: sets the first joint going, or stops it. Not while a sequence holds it. */
    public void run(boolean on) {
        String first = joints().first();
        if (first != null && run.free(moves(), first) && !ofCrane(first)) {
            long now = run.time(level.getGameTime());
            tell(on ? joints().again(first, now) : joints().stop(first, now));
        }
    }

    /** Server only: one joint goes there so fast. False if this machine has no such joint, or another one or a sequence drives it. */
    public boolean send(Machine of, String joint, double goal, double pace) {
        int part = of.part(joint);
        if (part < 0 || !Joints.leads(of, part) || !run.free(moves(), joint) || ofCrane(joint) || crane() != null && craneFile().needs().containsKey(joint) && crane().inTrays(run.time(level.getGameTime()))) {
            return false;
        }
        Machine.Part p = of.parts().get(part);
        tell(run.to(moves(), joint, p.endless() ? goal : Math.clamp(goal, p.least(), p.most()), pace, level.getGameTime()));
        return true;
    }

    /** Whether it stands still for somebody who has no room. */
    public boolean waiting() {
        return run.waiting();
    }

    MachineBody body() {
        return body;
    }

    /** Server only: if it waits, it goes on as far as this tick, to see whether there is room by now. {@link #waits} must follow. */
    void tryOn(long tick) {
        tries = run.waiting();
        seat.shift(run.goOn(tick - 1));
    }

    /** Whether it has waited long enough for somebody without room to look for a place where to put them. */
    boolean outOfPatience() {
        return waited >= PATIENCE;
    }

    /** Server only: stays where it was a tick before, or goes on. `blocked`: there is somebody without room. */
    void waits(boolean waits, boolean blocked, long tick) {
        if (waits) {
            run.waitAt(tick - 1);
            waited++;
        }
        clear = blocked ? 0 : clear + 1;
        if (clear >= PATIENCE) {
            waited = 0;
        }
        tell(waits != tries);
    }

    /** Whether the world has to hear once more where it is, see {@link MachineFeet}. */
    boolean moved() {
        return run.moved() || crane() != null && crane().busy();
    }

    /**
     * Server only: whether a joint may be thrown to a place now. A gun asks this of its barrel before it fires, for once fired a kick cannot
     * wait. Not if a sequence holds the joint, somebody holds the machine, or the kick would leave somebody without room or push them over an edge.
     */
    public boolean mayKick(String joint, double goal) {
        return !waiting() && run.free(moves(), joint) && MachineManners.mayKick(body, joint, goal);
    }

    /** Server only: runs a sequence of the machine's file, see {@link #hinders} for what may keep it from that. */
    public boolean start(String sequence) {
        return start(sequence, null);
    }

    /** @param who called for it. If a gun goes off in it, that was their shot. */
    public boolean start(String sequence, @Nullable Entity who) {
        MachineMoves moves = moves();
        boolean may = hinders(sequence) == null;
        if (may && clock().idle()) {
            spoiled = false;
        }
        return may && tell(run.start(moves, sequence, who == null ? null : who.getUUID(), level.getGameTime()));
    }

    /** Server only: why this sequence cannot start now, for a log or a player; null if it can. */
    public @Nullable String hinders(String sequence) {
        MachineMoves moves = moves();
        if (moves == null) {
            return "this machine does nothing by itself";
        }
        if (MachineGuns.FILES.refuses(machine)) {
            return "its file in " + MachineGuns.FILES.folder() + " cannot be used";
        }
        if (Machines.refusesCrane(machine)) {
            return "its file in machine_cranes cannot be used";
        }
        MachineGuns guns = MachineGuns.FILES.of(machine);
        MachineMoves.Sequence asked = moves.sequences().get(sequence);
        String why = run.hinders(moves, sequence, level.getGameTime());
        if (why == null) {
            why = guns.hinders(asked, loaded);
        }
        if (why == null) {
            why = craneHinders(asked);
        }
        return why != null || !guns.fires(asked) || aground() ? why : "guns do not fire aboard a flying ship yet";
    }

    /** The guns want full trays, and nothing of theirs moves while a grab is in one. */
    private @Nullable String craneHinders(@Nullable MachineMoves.Sequence asked) {
        CraneWork crane = asked == null ? null : crane();
        if (crane == null) {
            return null;
        }
        MachineCrane file = craneFile();
        if (asked.name().equals(file.run()) && crane.trays().size() < file.kind().trays().size()) {
            return "a tray is empty";
        }
        return asked.moves().keySet().stream().anyMatch(file.needs()::containsKey) && crane.inTrays(run.time(level.getGameTime())) ? "the crane is at the trays" : null;
    }

    /** Whether this very foot stands in the world and not aboard a ship, whose blocks lie elsewhere than one sees them. Rounds start on the ground only, so far. */
    private boolean aground() {
        Ships.Spot spot = isRemoved() ? null : Ships.get().spotOf((ServerLevel) level, this);
        return spot != null && spot.ship() == Ships.GROUND;
    }

    /** The names of the guns that have a shell in them. */
    public Set<String> loaded() {
        return Collections.unmodifiableSet(loaded);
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

    /** Server only: lets go of whatever the sequence waits for just now, except for another sequence. False if it does not wait. */
    boolean goOn() {
        MachineMoves moves = moves();
        String condition = moves == null ? null : run.clock().awaits(moves, run.time(level.getGameTime()));
        return condition != null && release(condition);
    }

    /** What somebody can start, by name. Loops are the business of the drive. */
    List<String> sequences() {
        MachineMoves moves = moves();
        return moves == null ? List.of() : moves.sequences().values().stream().filter(s -> !s.loop()).map(MachineMoves.Sequence::name).sorted().toList();
    }

    /** Server only: ends a loop where it stands. */
    public boolean leave() {
        MachineMoves moves = moves();
        return moves != null && tell(run.leave(moves, level.getGameTime()));
    }

    /** Every tick of the server. A mark that fires may load a gun or let it off, see {@link MachineGuns}, or empty the trays of the crane. */
    List<MachineClock.Fired> tick() {
        long now = level.getGameTime();
        String loop = MachineDrive.FILES.of(machine).loop();
        tell(run.follow(moves(), loop, loop == null ? 0 : Drives.pace((ServerLevel) level, this), now));
        MachineCrane file = craneFile();
        Machine of = Machines.get(level, machine);
        if (file != null && of != null && !run.waiting()) {
            tell(seat.tick(this, of, file, run.time(now), run.rests(moves(), file.needs(), now)));
            boolean open = crane().opensHatch(run.time(now)), in = crane().inHatch(run.time(now));
            file.hatch().forEach((leaf, at) -> hatch(leaf, at, open ? at : 0, in, Math.abs(at) / file.kind().store().opens(), now));
        }
        MachineRun.Ticked ticked = run.tick(moves(), now);
        tell(ticked.told());
        if (!ticked.fires().isEmpty()) {
            level.blockEntityChanged(worldPosition);      // written together with what the mark changed
            ticked.fires().forEach(this::passed);
        }
        return ticked.fires();
    }

    /**
     * A leaf of the hatch opens or shuts. Where a grab is in it already, because a new file has come, it stands open at once, unless that would hit somebody:
     * then it goes there as it always does, and waits for them.
     */
    private void hatch(String leaf, double open, double goal, boolean grabbed, double pace, long now) {
        if (grabbed && !run.stands(leaf, open, now) && mayKick(leaf, open)) {
            tell(run.stand(moves(), leaf, open, now));
        }
        tell(run.to(moves(), leaf, goal, pace, now));
    }

    private void passed(MachineClock.Fired fired) {
        Machine of = Machines.get(level, machine);
        String mark = fired.mark().name();
        if (MachineGuns.FILES.refuses(machine) || Machines.refusesCrane(machine)) {
            spoiled = true;
        }
        if (spoiled) {
            return;
        }
        CraneWork crane = crane();
        if (crane != null && craneFile().mark().equals(mark)) {
            for (int tray = 0; tray < craneFile().kind().trays().size(); tray++) {
                tell(crane.feed(tray) != null);
            }
            seat.stirred();
        }
        for (MachineGuns.Gun gun : of == null ? List.<MachineGuns.Gun>of() : MachineGuns.FILES.of(machine).guns()) {
            boolean loads = gun.loaded().equals(mark) && loaded.add(gun.name()), fires = gun.fired().equals(mark) && loaded.contains(gun.name()) && !shots.containsKey(gun.name());
            if (!loads && !fires) {
                continue;
            }
            Map<Integer, Double> then = withCrane(of, run.at(of, moves(), fired, level.getGameTime()), level.getGameTime());
            MachineGuns.Bore bore = gun.bore(places(of, then));
            if (loads) {
                tell(true);
                NeutronSimManager.getInstance().sound((ServerLevel) level, NativeSimBridge.SOUND_BREECH_LOCK, Ships.get().inWorld((ServerLevel) level, inLevel(bore.start())), 1.0f, 0.8f);
            } else if (aground() && of.there(gun.breech().part(), then)) {
                fire(gun, bore, fired.who());
            }
        }
    }

    private Vec3 inLevel(Vector3f fromCorner) {
        return Vec3.atLowerCornerOf(worldPosition).add(fromCorner.x, fromCorner.y, fromCorner.z);
    }

    /**
     * The shell is in the gun until it has really flown. The barrel runs back in any case: that is the sequence's business. What a round may break is
     * asked in the name of whoever fired it. So if they are no longer in this level, it stays in the gun, rather than fly in nobody's name.
     */
    private void fire(MachineGuns.Gun gun, MachineGuns.Bore bore, @Nullable UUID who) {
        Entity gunner = who == null ? null : ((ServerLevel) level).getEntity(who);
        if (who != null && gunner == null) {
            return;
        }
        Vec3 start = inLevel(bore.start());
        Launch shot = new Launch((ServerLevel) level, start, new Vec3(bore.way()), gun.make(), gun.shell(), at -> false, gunner, () -> aground() && loaded.contains(gun.name()) && (gunner == null || !gunner.isRemoved() && gunner.level() == level), result -> {
            shots.remove(gun.name());
            if (result.flew()) {
                loaded.remove(gun.name());
                tell(true);
            }
        });
        if (NeutronSimManager.getInstance().launch(shot)) {
            shots.put(gun.name(), shot);
        }
    }

    /** Server only: players have other files now, so what they were told may mean something else. */
    void tellAgain() {
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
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
        tag.put("crane", seat.save(level == null ? 0 : run.time(level.getGameTime())));
        if (spoiled) {
            tag.putBoolean("spoiled", true);
        }
    }

    private void write(CompoundTag tag, CompoundTag stand) {
        if (machine != null) {
            tag.putString("machine", machine.toString());
        }
        tag.merge(stand);
        names(tag, "loaded", loaded);
        tag.putFloat("shift_x", shift.x);
        tag.putFloat("shift_y", shift.y);
        tag.putFloat("shift_z", shift.z);
    }

    private static void names(CompoundTag tag, String key, Collection<String> names) {
        if (!names.isEmpty()) {
            ListTag list = new ListTag();
            names.forEach(name -> list.add(StringTag.valueOf(name)));
            tag.put(key, list);
        }
    }

    private static List<String> names(CompoundTag tag, String key) {
        return tag.getList(key, Tag.TAG_STRING).stream().map(Tag::getAsString).toList();
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        machine = tag.contains("machine") ? ResourceLocation.tryParse(tag.getString("machine")) : null;
        run.load(tag);
        loaded.clear();
        loaded.addAll(names(tag, "loaded"));
        seat.read(tag.getCompound("crane"));
        spoiled = tag.getBoolean("spoiled");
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
        if (!shots.isEmpty()) {     // the shells stay in their guns
            shots.values().forEach(NeutronSimManager.getInstance()::cancel);
            shots.clear();
        }
        MachineFeet.remove(this);
        MachinePeople.forget(body);
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        write(tag, run.tell(moves(), level == null ? 0 : level.getGameTime()));
        CraneWork crane = crane();
        if (crane != null) {
            tag.put("crane", crane.tell());
        }
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
