package dev.projectneutron.ships.client;

import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import org.jetbrains.annotations.Nullable;

/**
 * A lasting sound that follows an entity aboard, such as a rolling minecart. It knows only the entity's hidden position,
 * so this passes everything on except the place, which is where the ship is drawn at the moment.
 */
record ShipSound(ClientShip ship, TickableSoundInstance inner) implements TickableSoundInstance {
    /** Single sounds are placed by {@link ShipClientLevel}; lasting ones skip it and are caught here. */
    static void onPlay(PlaySoundEvent event) {
        ClientShip ship = ClientFrame.current();
        if (ship != null && event.getSound() instanceof TickableSoundInstance sound && !(sound instanceof ShipSound) && !sound.isRelative()
            && ship.bounds().inflate(4).contains(sound.getX(), sound.getY(), sound.getZ())) {
            event.setSound(new ShipSound(ship, sound));
        }
    }

    private Vec3 drawn() {
        return ship.pose().toWorld(new Vec3(inner.getX(), inner.getY(), inner.getZ()));
    }

    @Override
    public double getX() {
        return drawn().x;
    }

    @Override
    public double getY() {
        return drawn().y;
    }

    @Override
    public double getZ() {
        return drawn().z;
    }

    @Override
    public boolean isStopped() {
        return inner.isStopped() || ClientShips.byId(ship.id) != ship;
    }

    @Override
    public void tick() {
        inner.tick();
    }

    @Override
    @Nullable
    public WeighedSoundEvents resolve(SoundManager manager) {
        return inner.resolve(manager);
    }

    @Override
    public ResourceLocation getLocation() {
        return inner.getLocation();
    }

    @Override
    public Sound getSound() {
        return inner.getSound();
    }

    @Override
    public SoundSource getSource() {
        return inner.getSource();
    }

    @Override
    public boolean isLooping() {
        return inner.isLooping();
    }

    @Override
    public boolean isRelative() {
        return inner.isRelative();
    }

    @Override
    public int getDelay() {
        return inner.getDelay();
    }

    @Override
    public float getVolume() {
        return inner.getVolume();
    }

    @Override
    public float getPitch() {
        return inner.getPitch();
    }

    @Override
    public SoundInstance.Attenuation getAttenuation() {
        return inner.getAttenuation();
    }

    @Override
    public boolean canStartSilent() {
        return inner.canStartSilent();
    }

    @Override
    public boolean canPlaySound() {
        return inner.canPlaySound();
    }
}
