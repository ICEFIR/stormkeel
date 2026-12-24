package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.sim.SheetWay;
import dev.projectneutron.neutron.sim.ShieldBody;
import dev.projectneutron.neutron.sim.ShieldSheets;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * What changed about the shields a player can see: all of it, or as much as fits into this tick. A player who joins
 * gets the shields around in several of these.
 *
 * @param reset  forget every shield first
 * @param gone   ids that are no more
 * @param placed new ones, and known ones with another crystal
 * @param told   new strength of known ones
 * @param hits   where shields were hit since the last message; only for the eye, so any may be missing
 * @param pushes where sheets of light are to go
 */
public record NeutronShieldsPayload(boolean reset, List<Integer> gone, List<Dome> placed, List<Strength> told, List<Hit> hits, List<Push> pushes) implements CustomPacketPayload {
    /** More shields than this a server cannot hold. */
    public static final int MAX_SHIELDS = 4096;
    /** Steps between an empty shield and a full one. */
    public static final int STRENGTH_STEPS = 32;
    /** The step of a broken shield. */
    public static final int STEP_BROKEN = 255;

    public static final int HEADER_BYTES = 12;
    public static final int GONE_BYTES = 4;
    /** Without what its body takes. */
    private static final int DOME_BYTES = 27;
    public static final int STRENGTH_BYTES = 5;
    public static final int HIT_BYTES = 8;
    public static final int PUSH_BYTES = 9;
    /** More hits than this in one tick nobody can tell apart; also the most sheets told at once. */
    public static final int MAX_HITS = 64;

    /** No ship is longer than twice this, as in Rust. */
    private static final float MOST_HALF = 2048.0f;
    private static final float MOST_BALL = 64.0f;
    private static final int OVAL = 0;
    private static final int BALL = 1;
    private static final int SHEETS = 2;

    /** From farther away nobody sees a shield. */
    public static final double SEEN_FROM = 256.0;

    /** @param block its projector, along the axes of its ship. In whole numbers, as a float cannot tell halves apart far from the origin. */
    public record Dome(int id, long subLevelId, BlockPos block, ShieldBody body, int shieldType, ShieldPeople people, int step) {
        /** Of its body, not of its block. */
        public Vec3 middle() {
            return Vec3.atCenterOf(block).add(body.middle());
        }

        public int wireBytes() {
            return DOME_BYTES + (body.isBall() ? 4 : 24);
        }

        public Dome withStep(int newStep) {
            return new Dome(id, subLevelId, block, body, shieldType, people, newStep);
        }
    }

    public record Strength(int id, int step) {}

    /** Where a sheet is to be, from its place, along its width and height, where it is now, and whether it hurries there. */
    public record Push(int id, int sheet, float right, float up, float nowRight, float nowUp, boolean hurries) {
        private static final float STEPS = 15.0f; // a byte takes the farthest

        private static final int HURRIES = 0x80;

        public static Push of(int id, int sheet, SheetWay way) {
            return new Push(id, sheet, rough(way.goal().x), rough(way.goal().y), rough(way.now().x), rough(way.now().y), way.hurries());
        }

        public SheetWay way() {
            return new SheetWay(new Vec2(nowRight, nowUp), new Vec2(right, up), hurries);
        }

        private static float rough(float part) {
            return Math.round(part * STEPS) / STEPS;
        }
    }

    /** The way from the middle of the shield to the hit, along the axes of its ship, about one long. If it has sheets: which, and where on it, see {@link #sheet}. `blow` is how heavy it was, from 0 to 1, and `broke` whether the shield broke of it. */
    public record Hit(int id, float x, float y, float z, float blow, boolean broke) {
        private static final float BLOWS = 127.0f; // and one bit for the last

        /** @param fromMiddle of the shield, on its body; @param number of the sheet that was hit, if it has any */
        public static Hit on(int id, ShieldBody body, int number, Vec3 fromMiddle, float blow) {
            if (body.sheets() == null) {
                return of(id, fromMiddle, blow);
            }
            ShieldSheets.Sheet sheet = body.sheets().all().get(number);
            Vec3 from = fromMiddle.subtract(sheet.middle());
            return new Hit(id, number / 127.0f, rough(Math.clamp(from.dot(sheet.right()) / sheet.width(), -1.0, 1.0)), rough(Math.clamp(from.dot(sheet.up()) / sheet.height(), -1.0, 1.0)), Math.round(blow * BLOWS) / BLOWS, false);
        }

        /** Which sheet was hit. `y` and `z` are then where on it, in widths and heights from its middle. */
        public int sheet() {
            return Math.round(x * 127.0f);
        }

        /** Where it was on a shield with these sheets, from its middle. */
        public Vec3 place(ShieldSheets sheets) {
            ShieldSheets.Sheet at = sheets.all().get(sheet());
            return at.middle().add(at.right().scale(y * at.width())).add(at.up().scale(z * at.height()));
        }

        /** @param fromMiddle of any length */
        public static Hit of(int id, Vec3 fromMiddle, float blow) {
            Vec3 way = fromMiddle.normalize();
            return new Hit(id, rough(way.x), rough(way.y), rough(way.z), Math.round(blow * BLOWS) / BLOWS, false);
        }

        public Hit breaking(boolean itBroke) {
            return new Hit(id, x, y, z, blow, itBroke);
        }

        /** Which of too many are left out first: the lightest, and never the one that broke the shield. */
        public double matters() {
            return broke ? 2.0 : blow;
        }

        /** As it is after its trip: half a degree is enough. */
        private static float rough(double part) {
            return Math.round(part * 127.0) / 127.0f;
        }
    }

    public static final CustomPacketPayload.Type<NeutronShieldsPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "shields"));

    public static final StreamCodec<FriendlyByteBuf, NeutronShieldsPayload> STREAM_CODEC =
        StreamCodec.of(NeutronShieldsPayload::encode, NeutronShieldsPayload::decode);

    public int wireBytes() {
        return HEADER_BYTES + gone.size() * GONE_BYTES + placed.stream().mapToInt(Dome::wireBytes).sum() + told.size() * STRENGTH_BYTES + hits.size() * HIT_BYTES + pushes.size() * PUSH_BYTES;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(FriendlyByteBuf buf, NeutronShieldsPayload payload) {
        buf.writeBoolean(payload.reset);
        buf.writeVarInt(payload.gone.size());
        payload.gone.forEach(buf::writeInt);
        buf.writeVarInt(payload.placed.size());
        for (Dome d : payload.placed) {
            buf.writeInt(d.id);
            buf.writeLong(d.subLevelId);
            buf.writeInt(d.block.getX());
            buf.writeInt(d.block.getY());
            buf.writeInt(d.block.getZ());
            writeBody(buf, d.body);
            buf.writeByte(d.shieldType | d.people.ordinal() << 4);
            buf.writeByte(d.step);
        }
        buf.writeVarInt(payload.told.size());
        for (Strength s : payload.told) {
            buf.writeInt(s.id);
            buf.writeByte(s.step);
        }
        buf.writeByte(payload.hits.size());
        for (Hit hit : payload.hits) {
            buf.writeInt(hit.id);
            buf.writeByte(Math.round(hit.x * 127.0f));
            buf.writeByte(Math.round(hit.y * 127.0f));
            buf.writeByte(Math.round(hit.z * 127.0f));
            buf.writeByte(Math.round(hit.blow * Hit.BLOWS) << 1 | (hit.broke ? 1 : 0));
        }
        buf.writeByte(payload.pushes.size());
        for (Push push : payload.pushes) {
            buf.writeInt(push.id);
            buf.writeByte(push.sheet | (push.hurries ? Push.HURRIES : 0));
            for (float part : new float[] {push.right, push.up, push.nowRight, push.nowUp}) {
                buf.writeByte(Math.round(part * Push.STEPS));
            }
        }
    }

    public static NeutronShieldsPayload decode(FriendlyByteBuf buf) {
        boolean reset = buf.readBoolean();
        int count = count(buf);
        List<Integer> gone = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            gone.add(buf.readInt());
        }
        count = count(buf);
        List<Dome> placed = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int id = buf.readInt();
            long subLevelId = buf.readLong();
            BlockPos block = new BlockPos(buf.readInt(), buf.readInt(), buf.readInt());
            ShieldBody body = readBody(buf);
            int kind = buf.readUnsignedByte();
            placed.add(new Dome(id, subLevelId, block, body, Math.min(4, kind & 15), ShieldPeople.of(kind >> 4), soundStep(buf.readUnsignedByte())));
        }
        count = count(buf);
        List<Strength> told = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            told.add(new Strength(buf.readInt(), soundStep(buf.readUnsignedByte())));
        }
        count = buf.readUnsignedByte();
        if (count > MAX_HITS) {
            throw new IllegalArgumentException("Hit count out of bounds: " + count);
        }
        List<Hit> hits = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Hit light = new Hit(buf.readInt(), buf.readByte() / 127.0f, buf.readByte() / 127.0f, buf.readByte() / 127.0f, 0.0f, false);
            int blow = buf.readUnsignedByte();
            hits.add(new Hit(light.id, light.x, light.y, light.z, (blow >> 1) / Hit.BLOWS, (blow & 1) == 1));
        }
        count = buf.readUnsignedByte();
        if (count > MAX_HITS) {
            throw new IllegalArgumentException("Push count out of bounds: " + count);
        }
        List<Push> pushes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int id = buf.readInt();
            int sheet = buf.readUnsignedByte();
            pushes.add(new Push(id, sheet & ~Push.HURRIES, buf.readByte() / Push.STEPS, buf.readByte() / Push.STEPS, buf.readByte() / Push.STEPS, buf.readByte() / Push.STEPS, (sheet & Push.HURRIES) != 0));
        }
        return new NeutronShieldsPayload(reset, gone, placed, told, hits, pushes);
    }

    private static void writeBody(FriendlyByteBuf buf, ShieldBody body) {
        if (body.isBall()) { // that of a block on the ground, which there may be thousands of
            buf.writeByte(BALL);
            buf.writeFloat((float) body.half().x);
            return;
        }
        buf.writeByte(body.sheets() == null ? OVAL : SHEETS);
        write(buf, body.middle());
        write(buf, body.half());
    }

    private static ShieldBody readBody(FriendlyByteBuf buf) {
        int kind = buf.readByte();
        if (kind == BALL) {
            return ShieldBody.ball(sound(buf.readFloat(), 1.0f, MOST_BALL));
        }
        ShieldBody oval = new ShieldBody(read(buf, -MOST_HALF, MOST_HALF), read(buf, 1.0f, MOST_HALF));
        return kind != SHEETS ? oval : ShieldBody.ofSheets(oval.middle(), oval.half());
    }

    private static void write(FriendlyByteBuf buf, Vec3 value) {
        buf.writeFloat((float) value.x);
        buf.writeFloat((float) value.y);
        buf.writeFloat((float) value.z);
    }

    private static Vec3 read(FriendlyByteBuf buf, float least, float most) {
        return new Vec3(sound(buf.readFloat(), least, most), sound(buf.readFloat(), least, most), sound(buf.readFloat(), least, most));
    }

    private static int count(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_SHIELDS) {
            throw new IllegalArgumentException("Shield count out of bounds: " + count);
        }
        return count;
    }

    private static float sound(float value, float least, float most) {
        return Float.isFinite(value) ? Math.max(least, Math.min(most, value)) : least;
    }

    private static int soundStep(int step) {
        return step == STEP_BROKEN ? step : Math.min(STRENGTH_STEPS, step);
    }
}
