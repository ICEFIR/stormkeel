package dev.projectneutron.neutron.client.look;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * What {@code dome.glsl} has to know of this moment.
 *
 * @param sun     to the sun in the world, also at night when it is below
 * @param clear   the colours of the sky in fair weather
 * @param rain    0 to 1; then the sky takes the game's own colours, which know rain and thunder
 * @param above   the game's colour of the sky, and {@code around}: that of its fog
 */
record SkyNow(Vector3f sun, SkyTable clear, float rain, Vector3f above, Vector3f around) {
    static SkyNow of(ClientLevel level, Vec3 eye, float partial) {
        Vec3 sky = level.getSkyColor(eye, partial);
        float[] fog = RenderSystem.getShaderFogColor();
        float angle = level.getSunAngle(partial);
        Vector3f sun = sun(angle);
        return new SkyNow(sun, SkyTable.at(sun.y, sun.x > 0.0f), level.getRainLevel(partial), sky.toVector3f(), new Vector3f(fog[0], fog[1], fog[2]));
    }

    /** @param sunAngle the game's: 0 at noon, then growing */
    static Vector3f sun(float sunAngle) {
        float height = Mth.cos(sunAngle);
        return new Vector3f(-Mth.sin(sunAngle), height * Mth.cos(SunHour.TOWARDS_SOUTH), height * Mth.sin(SunHour.TOWARDS_SOUTH));
    }
}
