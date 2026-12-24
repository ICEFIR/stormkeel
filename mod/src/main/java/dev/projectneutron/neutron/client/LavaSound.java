package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.LavaFields;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.sound.NeutronSounds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/** What one hears of deep lava: one quiet loop for each of the {@link LavaFields} near by, however many blocks it has, and a last gulp when one runs dry. */
final class LavaSound {
    /** Ticks from one look at the blocks to the next. */
    private static final int LOOK = 10;
    /** So many fields sound at once, the loudest. */
    private static final int VOICES = 3;
    /** How fast a loop swells and fades, for a tick, and how fast it goes over to another place. */
    private static final float SWELL = 0.05f, TURN = 0.2f;

    private static final LavaFields FIELDS = new LavaFields();
    private static final Map<LavaFields.Field, Voice> LOOPS = new HashMap<>();
    private static @Nullable Level heardIn;
    private static int ticks;

    private LavaSound() {}

    /** A sound that is held to a place in the level, so it goes along with the ship that place is aboard. How loud it is we reckon ourselves, for the game knows only one point. */
    private static final class Voice extends AbstractTickableSoundInstance {
        private final Level level;
        private BlockPos block;
        private Vec3 from;
        private float wanted;

        private Voice(Level level, SoundEvent sound, boolean loop, BlockPos block, LavaFields.Tone tone, float pitch) {
            super(sound, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
            this.level = level;
            this.looping = loop;
            this.attenuation = Attenuation.NONE;
            this.block = block;
            this.from = tone.from();
            this.pitch = pitch;
            this.volume = loop ? 0 : (float) tone.loud();
            this.wanted = volume;
            place();
        }

        private void place() {
            SubLevelAdapter.View seen = SubLevelAdapter.viewOf(level, block);
            Vector3d off = seen.turn().transform(new Vector3d(from.x - block.getX(), from.y - block.getY(), from.z - block.getZ()));
            x = seen.corner().x + off.x;
            y = seen.corner().y + off.y;
            z = seen.corner().z + off.z;
        }

        private void follow(BlockPos block, LavaFields.Tone tone, double share) {
            wanted = (float) (tone.loud() * share);
            if (tone.loud() > 0) {
                this.block = block;
                from = volume == 0 ? tone.from() : from.lerp(tone.from(), TURN);
            }
        }

        @Override
        public void tick() {
            volume += Math.clamp(wanted - volume, -SWELL, SWELL);
            place();
            if (looping && wanted == 0 && volume <= 0) {
                stop();
            }
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }
    }

    /** What each of these fields gives of its own loudness, so that all together are no louder than the loudest would be alone. */
    static double share(List<Double> loud) {
        double sum = 0, most = 0;
        for (double one : loud) {
            sum += one * one;
            most = Math.max(most, one);
        }
        return sum == 0 ? 0 : most / Math.sqrt(sum);
    }

    static void onClientTick(ClientTickEvent.Post event) {
        Minecraft game = Minecraft.getInstance();
        if (game.level == null || game.isPaused()) {
            return;
        }
        if (heardIn != game.level) {
            forget();
            heardIn = game.level;
        }
        Vec3 ear = game.gameRenderer.getMainCamera().getPosition();
        if (ticks++ % LOOK == 0) {
            Map<LavaFields.Field, LavaFields.Tone> before = new HashMap<>();
            Map<LavaFields.Field, BlockPos> first = new HashMap<>();
            FIELDS.fields().forEach(field -> {
                before.put(field, field.at(game.level, ear));
                first.put(field, field.first());
            });
            // Pipes that run dry together make one gulp, not the same one twice over.
            FIELDS.look(game.level, ear).stream().filter(dry -> before.get(dry).loud() > 0).max(Comparator.comparingDouble(dry -> before.get(dry).loud())).ifPresent(
                dry -> game.getSoundManager().play(new Voice(game.level, NeutronSounds.LAVA_DRAIN.get(), false, first.get(dry), before.get(dry), 1)));
            LOOPS.values().removeIf(voice -> voice.isStopped() || !game.getSoundManager().isActive(voice));   // the game itself ends all sounds when its volume or its packs change
        }
        Map<LavaFields.Field, LavaFields.Tone> tones = new HashMap<>();
        FIELDS.fields().forEach(field -> tones.put(field, field.at(game.level, ear)));
        List<LavaFields.Field> loudest = new ArrayList<>(tones.keySet());
        loudest.removeIf(field -> tones.get(field).loud() == 0);
        loudest.sort(Comparator.comparingDouble(field -> -tones.get(field).loud()));
        loudest = loudest.subList(0, Math.min(VOICES, loudest.size()));
        double share = share(loudest.stream().map(field -> tones.get(field).loud()).toList());
        for (Map.Entry<LavaFields.Field, Voice> loop : LOOPS.entrySet()) {
            if (!loudest.contains(loop.getKey())) {
                loop.getValue().follow(loop.getKey().first(), LavaFields.Tone.NONE, 0);
            }
        }
        for (LavaFields.Field field : loudest) {
            Voice loop = LOOPS.get(field);
            if (loop == null) {
                if (ticks % LOOK != 1) {
                    continue;   // it was just looked at whether the last one still plays
                }
                loop = new Voice(game.level, NeutronSounds.LAVA_FLOW.get(), true, field.first(), tones.get(field), 0.94f + 0.12f * game.level.random.nextFloat());   // no two alike, or two streams would beat against each other
                LOOPS.put(field, loop);
                game.getSoundManager().play(loop);
            }
            loop.follow(field.first(), tones.get(field), share);
        }
    }

    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        forget();
        heardIn = null;
    }

    private static void forget() {
        LOOPS.values().forEach(loop -> Minecraft.getInstance().getSoundManager().stop(loop));
        LOOPS.clear();
        FIELDS.forget();
    }
}
