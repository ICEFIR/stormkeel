package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.life.Lifetime;
import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryStack;

/** The graphics card itself. Expects that pictures are read from plain memory without gaps, as {@link GlScope} sees to. */
final class GlLampCard implements LampMap.Card {
    private final Faults faults;

    GlLampCard(Faults faults) {
        this.faults = faults;
    }

    @Override
    public int make(Lifetime life) {
        faults.clear();
        int texture = life.keep(GL33C.glGenTextures(), GL33C::glDeleteTextures);
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, texture);
        for (int filter : new int[] {GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_TEXTURE_MAG_FILTER}) {
            GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, filter, GL33C.GL_LINEAR);
        }
        for (int side : new int[] {GL33C.GL_TEXTURE_WRAP_S, GL33C.GL_TEXTURE_WRAP_T, GL33C.GL_TEXTURE_WRAP_R}) {
            GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, side, GL33C.GL_REPEAT);
        }
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, GL33C.GL_TEXTURE_MAX_LEVEL, 0);
        GL33C.glTexImage3D(GL33C.GL_TEXTURE_3D, 0, GL33C.GL_RGBA8, LampMap.WIDE * LampMap.PART, LampMap.HIGH * LampMap.PART, LampMap.WIDE * LampMap.PART, 0, GL33C.GL_RGBA, GL33C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        faults.check("room for the light of lamps");
        return texture;
    }

    /** What others have done wrong before is not held against the lamps. */
    @Override
    public void begins() {
        faults.clear();
    }

    @Override
    public void ends() {
        faults.check("the light of lamps");
    }

    @Override
    public void part(int texture, int x, int y, int z, byte[] cells) {
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, texture);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GL33C.glTexSubImage3D(GL33C.GL_TEXTURE_3D, 0, x, y, z, LampMap.PART, LampMap.PART, LampMap.PART, GL33C.GL_RGBA, GL33C.GL_UNSIGNED_BYTE, stack.malloc(cells.length).put(cells).flip());
        }
    }
}
