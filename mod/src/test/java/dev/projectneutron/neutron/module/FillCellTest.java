package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** Whatever a click hits, the cell it is taken for is a solid one at that very point, and the server finds the same as the client. */
class FillCellTest {
    /** As the packet of a click brings it to the server. */
    private static BlockHitResult sent(BlockHitResult click) {
        FriendlyByteBuf packet = new FriendlyByteBuf(Unpooled.buffer());
        packet.writeBlockHitResult(click);
        return packet.readBlockHitResult();
    }

    private static long cell(BlockHitResult click, long solid) {
        return Fill.cell(click.getLocation().subtract(Vec3.atLowerCornerOf(click.getBlockPos())), click.getDirection(), solid);
    }

    private static AABB box(BlockPos space, long cell) {
        int i = Long.numberOfTrailingZeros(cell);
        return new AABB(i % 4 / 4.0, i / 4 % 4 / 4.0, i / 16 / 4.0, i % 4 / 4.0 + 0.25, i / 4 % 4 / 4.0 + 0.25, i / 16 / 4.0 + 0.25).move(space);
    }

    /** A place in one direction: anywhere, on a border, or so close to one that a float cannot tell. */
    private static double place(Random random) {
        double border = random.nextInt(5) / 4.0;
        return switch (random.nextInt(5)) {
            case 0, 1 -> border;
            case 2 -> border + (random.nextDouble() - 0.5) * 1e-7;
            case 3 -> border + (random.nextDouble() - 0.5) * 4e-6;
            default -> random.nextDouble();
        };
    }

    @Test
    void everyHitHasASolidCellAndTheServerFindsTheSame() {
        Random random = new Random(1);
        int hits = 0, borders = 0;
        for (BlockPos space : new BlockPos[] {BlockPos.ZERO, new BlockPos(-37, 70, 1003), new BlockPos(20_480_003, 131, 20_479_990)}) {   // the last one aboard a ship
            for (int i = 0; i < 20_000; i++) {
                long solid = random.nextLong() & random.nextLong() | (random.nextInt(3) == 0 ? 0x0033_0033_0033_0033L : 0);
                Direction side = Direction.values()[random.nextInt(6)];
                Vec3 on = Vec3.atLowerCornerOf(space).add(place(random), place(random), place(random)), out = Vec3.atLowerCornerOf(side.getNormal()).scale(3);
                Vec3 lean = random.nextBoolean() ? Vec3.ZERO : new Vec3(random.nextDouble() - 0.5, random.nextDouble() - 0.5, random.nextDouble() - 0.5);
                BlockHitResult click = Fill.shape(solid).clip(on.add(out).add(lean), on.subtract(out).subtract(lean), space);
                if (click == null || click.isInside()) {
                    continue;
                }
                long cell = cell(click, solid);
                String what = Long.toHexString(solid) + " hit at " + click.getLocation().subtract(Vec3.atLowerCornerOf(space)) + " " + click.getDirection();
                assertTrue((cell & solid) != 0, "no solid cell: " + what);
                assertTrue(box(space, cell).inflate(2e-6).contains(click.getLocation()), "a cell elsewhere: " + what);
                assertEquals(cell, cell(sent(click), solid), "the server finds another: " + what);
                hits++;
                borders += Long.bitCount(cell(click, -1) ^ cell) != 0 ? 1 : 0;
            }
        }
        assertTrue(hits > 15_000 && borders > 150, hits + " hits, " + borders + " of them where the first cell was empty");
    }

    /** The case that was found: a drum's corner fills x and y up to the middle, and a machine aims right at the middle. */
    @Test
    void theMiddleBelongsToWhatIsHitThere() {
        long drum = 0;
        for (int i = 0; i < 64; i++) {
            drum |= i % 4 < 2 && i / 4 % 4 < 2 ? 1L << i : 0;
        }
        long plate = 0x8888_8888_8888_8888L, solid = drum | plate;
        for (double x : new double[] {0.5, 0.49999999, 0.5 - 1e-7, 0.5 + 5e-8}) {
            BlockHitResult click = new BlockHitResult(new Vec3(x, 0.5, 0.5), Direction.UP, BlockPos.ZERO, false);
            assertTrue((cell(click, solid) & drum) != 0 && cell(click, solid) == cell(sent(click), solid), "x = " + x);
        }
        assertEquals(0, Fill.cell(new Vec3(0.6, 0.5, 0.5), Direction.UP, solid), "beside it there is nothing");
    }

    /** On a corner of four cells any single one may be the solid one; of several it is always the same. */
    @Test
    void onACornerTheSolidOneCounts() {
        for (Direction side : Direction.values()) {
            Vec3 middle = new Vec3(0.5, 0.5, 0.5), in = Vec3.atLowerCornerOf(side.getNormal()).scale(-0.125);
            Direction.Axis a = side.getAxis() == Direction.Axis.X ? Direction.Axis.Y : Direction.Axis.X, b = side.getAxis() == Direction.Axis.Z ? Direction.Axis.Y : Direction.Axis.Z;
            long all = 0;
            for (int i = 0; i < 4; i++) {
                Vec3 at = middle.add(in).with(a, i % 2 == 0 ? 0.375 : 0.625).with(b, i / 2 == 0 ? 0.375 : 0.625);
                long one = 1L << (int) (4 * at.x) + 4 * (int) (4 * at.y) + 16 * (int) (4 * at.z);
                all |= one;
                for (double off : new double[] {0, -1e-8, 1e-8}) {
                    BlockHitResult click = new BlockHitResult(middle.with(a, 0.5 + off).with(b, 0.5 - off), side, BlockPos.ZERO, false);
                    assertEquals(one, cell(click, one), side + " " + i);
                    assertEquals(one, cell(sent(click), one), side + " " + i + " on the server");
                }
            }
            long first = Fill.cell(middle, side, all);
            for (double off : new double[] {-1e-8, 1e-8}) {
                assertEquals(first, Fill.cell(middle.with(a, 0.5 + off).with(b, 0.5 + off), side, all), side + ": always the same of four");
            }
        }
    }
}
