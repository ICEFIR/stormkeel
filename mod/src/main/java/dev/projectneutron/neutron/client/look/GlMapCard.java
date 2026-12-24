package dev.projectneutron.neutron.client.look;

import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/** The graphics card itself. Expects that pictures are read from plain memory without gaps, as {@link GlScope} sees to. */
final class GlMapCard implements MapCard, AutoCloseable {
    private static final int LARGEST = ShipMap.SECTION;
    private final IntBuffer numbers = MemoryUtil.memAllocInt(LARGEST * LARGEST / 2 * LARGEST / 2);
    private final ByteBuffer bytes = MemoryUtil.memAlloc(LARGEST * LARGEST * LARGEST / 64);

    static int widest() {
        return GL33C.glGetInteger(GL33C.GL_MAX_3D_TEXTURE_SIZE);
    }

    @Override
    public int make(int wide, int high, int deep, boolean isNumbers) {
        listen();
        int kind = isNumbers ? GL33C.GL_UNSIGNED_INT : GL33C.GL_UNSIGNED_BYTE, texture = GL33C.glGenTextures();
        ByteBuffer slice = null;
        try {
            GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, texture);
            for (int filter : new int[] {GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_TEXTURE_MAG_FILTER}) {
                GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, filter, GL33C.GL_NEAREST);
            }
            GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, GL33C.GL_TEXTURE_MAX_LEVEL, 0);
            GL33C.glTexImage3D(GL33C.GL_TEXTURE_3D, 0, isNumbers ? GL33C.GL_R32UI : GL33C.GL_R8UI, wide, high, deep, 0, GL33C.GL_RED_INTEGER, kind, (ByteBuffer) null);
            check("room for a ship's map of " + wide + " x " + high + " x " + deep);
            slice = MemoryUtil.memCalloc(Math.multiplyExact(wide * high, isNumbers ? 4 : 1));
            for (int z = 0; z < deep; z++) {
                GL33C.glTexSubImage3D(GL33C.GL_TEXTURE_3D, 0, 0, 0, z, wide, high, 1, GL33C.GL_RED_INTEGER, kind, slice);
            }
            check("an empty map for a ship");
            return texture;
        } catch (RuntimeException | OutOfMemoryError e) {
            GL33C.glDeleteTextures(texture);
            throw e;
        } finally {
            MemoryUtil.memFree(slice);
        }
    }

    @Override
    public void cells(int texture, BlockBits bits, int x, int y, int z, int size) {
        numbers.clear();
        for (int k = z / 2; k < (z + size) / 2; k++) {
            for (int j = y / 2; j < (y + size) / 2; j++) {
                numbers.put(bits.cells, x + bits.wide * (j + bits.high / 2 * k), size);
            }
        }
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, texture);
        GL33C.glTexSubImage3D(GL33C.GL_TEXTURE_3D, 0, x, y / 2, z / 2, size, size / 2, size / 2, GL33C.GL_RED_INTEGER, GL33C.GL_UNSIGNED_INT, numbers.flip());
    }

    @Override
    public void coarse(int texture, BlockBits bits, int x, int y, int z, int size) {
        int wide = bits.wide / BlockBits.PIECE, high = bits.high / BlockBits.PIECE;
        bytes.clear();
        for (int k = z; k < z + size; k++) {
            for (int j = y; j < y + size; j++) {
                bytes.put(bits.coarse, x + wide * (j + high * k), size);
            }
        }
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, texture);
        GL33C.glTexSubImage3D(GL33C.GL_TEXTURE_3D, 0, x, y, z, size, size, size, GL33C.GL_RED_INTEGER, GL33C.GL_UNSIGNED_BYTE, bytes.flip());
    }

    @Override
    public void drop(int texture) {
        GL33C.glDeleteTextures(texture);
    }

    @Override
    public void listen() {
        while (GL33C.glGetError() != GL33C.GL_NO_ERROR) {
            // faults of others that nobody has asked for yet
        }
    }

    @Override
    public void check(String what) {
        int fault = GL33C.glGetError();
        if (fault != GL33C.GL_NO_ERROR) {
            throw new IllegalStateException(what + ": OpenGL reports fault " + fault);
        }
    }

    @Override
    public void close() {
        MemoryUtil.memFree(numbers);
        MemoryUtil.memFree(bytes);
    }
}
