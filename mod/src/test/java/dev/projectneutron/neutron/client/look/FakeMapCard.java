package dev.projectneutron.neutron.client.look;

import java.util.HashMap;
import java.util.Map;

/** Stands in for the graphics card: what it holds can be read, and it can be made to fail. */
final class FakeMapCard implements MapCard {
    record Texture(int wide, int high, int deep, int[] numbers) {
        int at(int x, int y, int z) {
            return numbers[x + wide * (y + high * z)];
        }
    }

    final Map<Integer, Texture> held = new HashMap<>();
    private int names;
    /** The number of the request for room that fails, counted from 1; 0 for none. */
    int failsAt;
    boolean faulty;
    int writes;
    private int asked;

    @Override
    public int make(int wide, int high, int deep, boolean numbers) {
        if (++asked == failsAt) {
            throw new IllegalStateException("no room");
        }
        held.put(++names, new Texture(wide, high, deep, new int[wide * high * deep]));
        return names;
    }

    @Override
    public void cells(int texture, BlockBits bits, int x, int y, int z, int size) {
        copy(texture, x, y / 2, z / 2, size, size / 2, at -> bits.cells[at]);
    }

    @Override
    public void coarse(int texture, BlockBits bits, int x, int y, int z, int size) {
        copy(texture, x, y, z, size, size, at -> bits.coarse[at]);
    }

    private void copy(int texture, int x, int y, int z, int wide, int high, java.util.function.IntUnaryOperator from) {
        Texture to = held.get(texture);
        writes++;
        if (x < 0 || y < 0 || z < 0 || x + wide > to.wide || y + high > to.high || z + high > to.deep) {
            throw new IllegalStateException("outside of the texture");
        }
        for (int k = z; k < z + high; k++) {
            for (int j = y; j < y + high; j++) {
                for (int i = x; i < x + wide; i++) {
                    int at = i + to.wide * (j + to.high * k);
                    to.numbers[at] = from.applyAsInt(at);
                }
            }
        }
    }

    @Override
    public void drop(int texture) {
        if (held.remove(texture) == null) {
            throw new IllegalStateException("dropped twice");
        }
    }

    @Override
    public void listen() {}

    @Override
    public void check(String what) {
        if (faulty) {
            throw new IllegalStateException(what);
        }
    }

    /** Whether a cell is solid, read exactly as the shadow step does. */
    static boolean solid(Texture cells, int x, int y, int z) {
        return (cells.at(x >> 1, y >> 2, z >> 2) >>> (x & 1) + 2 * (y & 3) + 8 * (z & 3) & 1) != 0;
    }

    static int count(Texture texture) {
        int count = 0;
        for (int number : texture.numbers) {
            count += Integer.bitCount(number);
        }
        return count;
    }
}
