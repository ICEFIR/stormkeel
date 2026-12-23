package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.sim.GunTuning;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GunAimTest {
    private static final GunTuning GUN = new GunTuning(1, 3.0f, 150.0f, -12.0f, 65.0f, 40);

    @Test
    void aDirectionComesBackFromItsAngles() {
        Random random = new Random(3);
        for (int i = 0; i < 1000; i++) {
            Vec3 way = new Vec3(random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0)).normalize();
            float front = 90.0f * random.nextInt(4);
            assertEquals(0.0, GunAim.at(way, front).direction(front).distanceTo(way), 1.0e-3);
        }
        // South is ahead, so west is to the right.
        assertEquals(90.0f, GunAim.at(new Vec3(-1.0, 0.0, 0.0), 0.0f).side(), 1.0e-4f);
        assertEquals(45.0f, GunAim.at(new Vec3(0.0, 1.0, 1.0), 0.0f).up(), 1.0e-4f);
    }

    @Test
    void itTurnsAsFastAsItCanAndAsFarAsItMay() {
        GunAim aim = GunAim.AHEAD.towards(new GunAim(170.0f, 80.0f), GUN);
        assertEquals(new GunAim(3.0f, 3.0f), aim);
        for (int i = 0; i < 60; i++) {
            aim = aim.towards(new GunAim(170.0f, 80.0f), GUN);
        }
        assertEquals(new GunAim(150.0f, 65.0f), aim);
        // What it aims at crosses behind it: it goes round by the front.
        aim = aim.towards(new GunAim(-170.0f, -80.0f), GUN);
        assertEquals(new GunAim(147.0f, 62.0f), aim);
    }

    @Test
    void theShippedGunsHaveSensibleNumbers() {
        GunTuning gun = GunTuning.DECK_GUN;
        assertTrue(gun.id() == 1 && gun.turnPerTick() > 0.0f && gun.traverse() > 0.0f && gun.lowest() < gun.highest() && gun.reloadTicks() > 0);
        GunTuning great = GunTuning.GREAT_GUN;
        assertTrue(great.id() == 2 && great.turnPerTick() > 0.0f && great.traverse() == 0.0f && great.lowest() < great.highest() && great.reloadTicks() > gun.reloadTicks());
    }
}
