package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.client.module.MovingSolids;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.List;

/** A turret, a wing or another machine aboard, as the half blocks it fills. They are worked out anew only when it has moved far enough to be seen in its shadow. */
final class DrawnPart {
    /** A movement below this, in blocks, does not change its shadow. */
    private static final float SEEN = 0.25f;
    /** As far from the middle of a piece, in blocks, a turn is judged. */
    private static final float ARM = 8.0f;
    /** Ticks between two looks. */
    private static final int LOOK_AGAIN = 2;

    private final BlockEntity foot;
    private final Long2ObjectOpenHashMap<byte[]> halves = new Long2ObjectOpenHashMap<>();
    private List<Matrix4f> places = List.of();
    private long next;

    DrawnPart(BlockEntity foot) {
        this.foot = foot;
    }

    BlockEntity foot() {
        return foot;
    }

    byte @Nullable [] in(long section) {
        return halves.get(section);
    }

    LongSet sections() {
        return halves.keySet();
    }

    /** @return the sections that have to be read again; empty if it has not moved */
    LongSet look() {
        long now = foot.getLevel().getGameTime();
        if (now < next && next - now <= LOOK_AGAIN) {
            return LongSet.of();
        }
        next = now + LOOK_AGAIN;
        List<Matrix4f> stands = MovingSolids.places(foot);
        if (!moved(places, stands)) {
            return LongSet.of();
        }
        places = stands;
        LongOpenHashSet again = new LongOpenHashSet(halves.keySet());
        halves.clear();
        BlockPos home = foot.getBlockPos();
        float[] here = new float[12];
        MovingSolids.faces(foot, (at, normal) -> {
            int[] low = new int[3], high = new int[3];
            for (int axis = 0; axis < 3; axis++) {
                float least = Math.min(Math.min(at[axis], at[axis + 3]), Math.min(at[axis + 6], at[axis + 9])), most = Math.max(Math.max(at[axis], at[axis + 3]), Math.max(at[axis + 6], at[axis + 9]));
                int from = axis == 0 ? home.getX() : axis == 1 ? home.getY() : home.getZ();
                low[axis] = Mth.floor(from + (double) least - 0.2) >> 4;
                high[axis] = Mth.floor(from + (double) most + 0.2) >> 4;
            }
            for (int x = low[0]; x <= high[0]; x++) {
                for (int y = low[1]; y <= high[1]; y++) {
                    for (int z = low[2]; z <= high[2]; z++) {
                        for (int i = 0; i < 12; i += 3) {
                            here[i] = at[i] + home.getX() - (x << 4);
                            here[i + 1] = at[i + 1] + home.getY() - (y << 4);
                            here[i + 2] = at[i + 2] + home.getZ() - (z << 4);
                        }
                        HalfFaces.mark(here, normal.x, normal.y, normal.z, halves.computeIfAbsent(SectionPos.asLong(x, y, z), k -> new byte[HalfFaces.SIZE * HalfFaces.SIZE * HalfFaces.SIZE]));
                    }
                }
            }
        });
        again.addAll(halves.keySet());
        return again;
    }

    /** Whether any piece is new, gone, or has gone or turned so far that one sees it. */
    static boolean moved(List<Matrix4f> was, List<Matrix4f> is) {
        if (was.size() != is.size()) {
            return true;
        }
        for (int i = 0; i < is.size(); i++) {
            for (int column = 0; column < 4; column++) {
                for (int row = 0; row < 3; row++) {
                    if (Math.abs(was.get(i).get(column, row) - is.get(i).get(column, row)) * (column < 3 ? ARM : 1.0f) > SEEN) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
