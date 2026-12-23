package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.Wing;
import dev.projectneutron.neutron.module.WingShape;
import dev.projectneutron.neutron.module.WingShape.Pose;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.AddSectionGeometryEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Wings at rest, drawn into the chunk sections they lie in, so that they cost nothing while nothing changes. The moment one stirs it is
 * drawn by itself again; in its breath it still lies where it was, so the old picture is gone before it could show. The same way back:
 * it is drawn by itself until its sections have been made anew.
 */
public final class WingStill {
    /** How a wing lies. As long as that is the same, its picture in the sections is right. */
    private record Look(BlockPos foot, Direction out, Pose pose, double opened, int upper, boolean upperTip, int lower, boolean lowerTip) {
        static Look of(ModuleFootEntity foot) {
            Wing wing = foot.wing();
            return new Look(foot.getBlockPos().immutable(), wing.out(), wing.pose(), wing.opened(0), wing.rows(false), wing.tip(false), wing.rows(true), wing.tip(true));
        }

        AABB room() {
            return new AABB(foot).inflate(Wing.MOST_ROWS + 5);
        }

        List<Piece> pieces() {
            List<Piece> pieces = new ArrayList<>();
            pieces.add(new Piece(WingRenderer.DRUM, new Quaternionf(WingShape.frame(out, pose.roll())), new Vector3d(0.5)));
            for (boolean low : new boolean[] {false, true}) {
                int rows = low ? lower : upper;
                if (rows > 0) {
                    pieces.add(new Piece(WingRenderer.blade(rows, low ? lowerTip : upperTip), new Quaternionf(WingShape.turn(out, pose, low, opened)), WingShape.hinge(out, pose, low).add(0.5, 0.5, 0.5)));
                }
            }
            return pieces;
        }
    }

    /** A mesh, how it is turned, and where it turns, from the lower corner of the foot. */
    private record Piece(WingMesh mesh, Quaternionf turn, Vector3d at) {}

    private static final class Still {
        final Look look;
        /** Sections that have not been made anew since. */
        final Set<SectionPos> waiting = ConcurrentHashMap.newKeySet();
        int ticks;

        Still(Look look) {
            this.look = look;
        }
    }

    /** A section is made and brought to the graphics card a little after it was asked for. */
    private static final int LAG = 20;   // ticks

    private static final Map<Level, Map<BlockPos, Still>> LEVELS = Collections.synchronizedMap(new WeakHashMap<>());   // sections may ask from other threads

    private WingStill() {}

    private static Map<BlockPos, Still> in(Level level) {
        return LEVELS.computeIfAbsent(level, k -> new ConcurrentHashMap<>());
    }

    /** Whether a wing need not be drawn by itself. */
    static boolean isInSections(ModuleFootEntity foot) {
        Still still = in(foot.getLevel()).get(foot.getBlockPos());
        return still != null && still.ticks > LAG;
    }

    /** Once a tick: which wings have come to rest, and which have stirred, changed or gone. */
    public static void onClientTick(ClientTickEvent.Post event) {
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        Map<BlockPos, Still> stills = in(level);
        for (Still still : List.copyOf(stills.values())) {
            if (!(at(level, still.look.foot) instanceof ModuleFootEntity foot) || !rests(foot) || !Look.of(foot).equals(still.look)) {
                stills.remove(still.look.foot);
                sections(still.look).forEach(WingStill::makeAnew);
            } else if (still.waiting.isEmpty() && still.ticks <= LAG) {
                still.ticks++;
            }
        }
    }

    private static @Nullable Object at(Level level, BlockPos foot) {
        return level.isLoaded(foot) ? level.getBlockEntity(foot) : null;
    }

    private static boolean rests(ModuleFootEntity foot) {
        return foot.wing().calm() && foot.wing().stuck() == null;
    }

    /** A wing that is drawn by itself asks to become part of the sections, if it lies still. */
    static void offer(ModuleFootEntity foot) {
        Map<BlockPos, Still> stills = in(foot.getLevel());
        if (rests(foot) && !stills.containsKey(foot.getBlockPos())) {
            Still still = new Still(Look.of(foot));
            still.waiting.addAll(sections(still.look));
            stills.put(still.look.foot, still);
            List.copyOf(still.waiting).forEach(WingStill::makeAnew);
        }
    }

    private static Set<SectionPos> sections(Look look) {
        Set<SectionPos> out = ConcurrentHashMap.newKeySet();
        look.pieces().forEach(piece -> faces(look, piece).forEach(face -> out.add(face.section())));
        return out;
    }

    private static void makeAnew(SectionPos section) {
        BlockPos in = section.origin();
        Minecraft.getInstance().levelRenderer.setBlocksDirty(in.getX() + 1, in.getY() + 1, in.getZ() + 1, in.getX() + 14, in.getY() + 14, in.getZ() + 14);
    }

    /** A face belongs to the section its middle lies in. */
    private record Placed(WingMesh.Face face, SectionPos section, Vector3f normal) {}

    private static List<Placed> faces(Look look, Piece piece) {
        List<Placed> out = new ArrayList<>();
        for (WingMesh.Face face : piece.mesh.faces) {
            Vector3f normal = piece.turn.transform(new Vector3f(face.normal())), middle = new Vector3f();
            for (int i = 0; i < 20; i += 5) {
                middle.add(face.corners()[i] / 4, face.corners()[i + 1] / 4, face.corners()[i + 2] / 4);
            }
            piece.turn.transform(middle);
            out.add(new Placed(face, SectionPos.of(BlockPos.containing(look.foot.getX() + piece.at.x + middle.x - 0.01 * normal.x, look.foot.getY() + piece.at.y + middle.y - 0.01 * normal.y, look.foot.getZ() + piece.at.z + middle.z - 0.01 * normal.z)), normal));
        }
        return out;
    }

    public static void onSection(AddSectionGeometryEvent event) {
        BlockPos origin = event.getSectionOrigin().immutable();
        SectionPos section = SectionPos.of(origin);
        AABB room = new AABB(origin.getX(), origin.getY(), origin.getZ(), origin.getX() + 16, origin.getY() + 16, origin.getZ() + 16);
        List<Look> here = new ArrayList<>();
        for (Still still : in(event.getLevel()).values()) {
            if (still.look.room().intersects(room)) {
                here.add(still.look);
                still.waiting.remove(section);
            }
        }
        if (!here.isEmpty()) {
            event.addRenderer(context -> {
                VertexConsumer out = context.getOrCreateChunkBuffer(RenderType.solid());
                here.forEach(look -> draw(look, section, context.getRegion(), context.getPoseStack().last().pose(), out));
            });
        }
    }

    private static void draw(Look look, SectionPos section, BlockAndTintGetter level, Matrix4f pose, VertexConsumer out) {
        float glow = WingRenderer.glow(look.opened);
        for (Piece piece : look.pieces()) {
            for (Placed placed : faces(look, piece)) {
                if (!placed.section.equals(section)) {
                    continue;
                }
                WingRenderer.still(placed.face, placed.normal, piece.turn, new Vector3f((float) (look.foot.getX() - section.minBlockX() + piece.at.x), (float) (look.foot.getY() - section.minBlockY() + piece.at.y), (float) (look.foot.getZ() - section.minBlockZ() + piece.at.z)),
                    glow, level, section.origin(), pose, out);
            }
        }
    }
}
