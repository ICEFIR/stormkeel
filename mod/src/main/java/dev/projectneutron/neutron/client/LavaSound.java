package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.LavaFields;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.life.Held;
import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.neutron.sound.NeutronSounds;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

/** What one hears of lava: one quiet loop for each of the {@link LavaFields} near by, however many blocks it has, and a last gulp when one runs dry. */
final class LavaSound {
    /** Ticks from the end of one look at the blocks to the next, and near a lake, which costs more and hardly changes. */
    private static final int LOOK = 10, LAKE_LOOK = 40;
    /** So many loops sound at once, those that fade out counted. */
    private static final int VOICES = 3;
    /** How fast a loop swells and fades, for a tick, and how fast it goes over to another place. */
    private static final double SWELL = 0.05, TURN = 0.2;
    /** So much louder a field must be to take the place of one that sounds already. */
    private static final double CLEARLY = 0.1;

    private static final LavaFields FIELDS = new LavaFields();
    private static final Map<Integer, Voice> LOOPS = new HashMap<>();
    private static final Held<Level> HEARD_IN = new Held<>(Scope.CLIENT_WORLD, "where lava is heard");
    private static int ticks, rest;

    private LavaSound() {}

    /** A sound that is held to a place in the level, so it goes along with the ship that place is aboard. How loud it is we reckon ourselves, for the game knows only one point. */
    private static final class Voice extends AbstractTickableSoundInstance {
        private final Level level;
        private BlockPos block;
        private Vec3 from;
        /** How loud it would be if it were the only one. */
        private double alone;

        private Voice(Level level, SoundEvent sound, boolean loop, LavaFields.Tone tone, float pitch) {
            super(sound, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
            this.level = level;
            this.looping = loop;
            this.attenuation = Attenuation.NONE;
            this.block = tone.block();
            this.from = tone.from();
            this.pitch = pitch;
            this.volume = loop ? 0 : (float) tone.loud();
            tick();
        }

        private void follow(@Nullable LavaFields.Tone tone) {
            double wanted = tone == null ? 0 : tone.loud();
            alone += Math.clamp(wanted - alone, -SWELL, SWELL);
            if (wanted > 0) {
                block = tone.block();
                from = from.lerp(tone.from(), TURN);
            }
        }

        private void end() {
            stop();
            Minecraft.getInstance().getSoundManager().stop(this);
        }

        private void share(double share) {
            volume = (float) (alone * share);
        }

        @Override
        public void tick() {
            SubLevelAdapter.View seen = SubLevelAdapter.viewOf(level, block);
            Vector3d off = seen.turn().transform(new Vector3d(from.x - block.getX(), from.y - block.getY(), from.z - block.getZ()));
            x = seen.corner().x + off.x;
            y = seen.corner().y + off.y;
            z = seen.corner().z + off.z;
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }
    }

    /** What each of these gives of its own loudness, so that all together are no louder than the loudest would be alone. */
    static double share(Collection<Double> loud) {
        double sum = 0, most = 0;
        for (double one : loud) {
            sum += one * one;
            most = Math.max(most, one);
        }
        return sum == 0 ? 0 : most / Math.sqrt(sum);
    }

    /** Which fields are to sound: the loudest, but one that sounds already gives way only to one that is clearly louder. */
    static List<Integer> chosen(Map<Integer, Double> loud, Set<Integer> sounding) {
        return loud.keySet().stream().filter(field -> loud.get(field) > 0)
            .sorted(Comparator.comparingDouble((Integer field) -> -loud.get(field) - (sounding.contains(field) ? CLEARLY : 0)).thenComparing(field -> field)).limit(VOICES).toList();
    }

    static void onClientTick(ClientTickEvent.Post event) {
        Minecraft game = Minecraft.getInstance();
        if (game.level == null || game.isPaused()) {
            return;
        }
        if (game.options.getSoundSourceVolume(SoundSource.MASTER) <= 0 || game.options.getSoundSourceVolume(SoundSource.BLOCKS) <= 0) {
            forget();   // the game loses track of a loop that is turned off, so it begins anew when it is turned on
            return;
        }
        if (HEARD_IN.get() != game.level) {
            forget();
            HEARD_IN.set(game.level);
        }
        Vec3 ear = game.gameRenderer.getMainCamera().getPosition();
        ticks++;
        rest = FIELDS.isLooking() ? 0 : rest - 1;
        if (rest <= 0) {
            LavaFields.Tone dry = FIELDS.look(game.level, ear);
            rest = FIELDS.fields().stream().anyMatch(LavaFields.Field::isLake) ? LAKE_LOOK : LOOK;
            if (dry != null) {
                game.getSoundManager().play(new Voice(game.level, NeutronSounds.LAVA_DRAIN.get(), false, dry, 1));
            }
        }
        if (ticks % LOOK == 0) {
            LOOPS.values().removeIf(loop -> !game.getSoundManager().isActive(loop));   // the game itself ends all sounds when its packs change
        }
        Map<Integer, LavaFields.Tone> tones = new HashMap<>();
        FIELDS.fields().forEach(field -> tones.put(field.id(), field.at(game.level, ear)));
        Map<Integer, Double> loud = new HashMap<>();
        tones.forEach((field, tone) -> loud.put(field, tone.loud()));
        List<Integer> chosen = chosen(loud, LOOPS.keySet());
        LOOPS.forEach((field, loop) -> loop.follow(chosen.contains(field) ? tones.get(field) : null));
        LOOPS.values().removeIf(loop -> {
            boolean over = loop.alone <= 0;
            if (over) {
                loop.end();
            }
            return over;
        });
        for (int field : chosen) {
            if (!LOOPS.containsKey(field) && LOOPS.size() < VOICES) {
                Voice loop = new Voice(game.level, NeutronSounds.LAVA_FLOW.get(), true, tones.get(field), 0.94f + 0.12f * game.level.random.nextFloat());   // no two alike, or two streams would beat against each other
                loop.follow(tones.get(field));
                LOOPS.put(field, loop);
                game.getSoundManager().play(loop);
            }
        }
        double share = share(LOOPS.values().stream().map(loop -> loop.alone).toList());
        LOOPS.values().forEach(loop -> loop.share(share));
    }

    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        forget();
        HEARD_IN.clear();
    }

    private static void forget() {
        LOOPS.values().forEach(Voice::end);
        LOOPS.clear();
        FIELDS.forget();
        rest = 0;
    }
}
