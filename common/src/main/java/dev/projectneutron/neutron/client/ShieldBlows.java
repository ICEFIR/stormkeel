package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Keeper;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.LimitedList;
import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sound.NeutronSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** What a player hears and feels of hits on shields, as the wave comes to them. Whoever is behind one that takes a heavy blow is shaken for a moment. */
final class ShieldBlows {
    /** Blows from this on are felt, and the heaviest right beside it turns the view by so many degrees at first. */
    private static final double FELT_FROM = 0.45;
    private static final double MOST = 1.5;
    /** So many blocks farther than its wave runs a hit is heard: from the deck of a large ship her shield is 40 blocks away, and a small hit is to be heard there too. */
    private static final double BEYOND = 60.0;
    /** Up to so many blocks away every hit is as loud as its force makes it; behind that it falls with the way, softened by so many blocks. */
    private static final double NEAR = 28.0;
    private static final double HALVES = 56.0;
    /** The sound files of the three sizes, a small, a middle and a great one, are played this much louder: so one arrow is heard beside a great gun. */
    private static final double[] GAIN = {1.5, 0.83, 1.0};
    /** Over these blocks the great hit goes over into the dull one from far away. */
    private static final double CLEAR = 35.0;
    private static final double DULL = 125.0;
    /** Seconds between two small ones on all shields together. A hail is heard as one, but not as a wall. */
    private static final float SMALL_APART = 0.1f;
    /** Seconds until nothing is felt any more. */
    private static final float LASTS = 1.4f;

    /** So many at once, on their way or felt. One hit in each tick leaves 70 at most. */
    private static final int MOST_JOLTS = 128;

    /** @param at when the wave comes to the player */
    private record Jolt(float at, double strength) {}

    /** So many sounds of hits at once, on their way or heard. Minecraft has a few hundred for everything. */
    static final int MOST_SOUNDS = 12;

    /**
     * A hit as it comes to the ear. One that broke the shield is heard as that alone, which the server sees to.
     *
     * @param far  the sound from far away, if this one has any
     * @param dull how much of that is heard, from 0 to 1. The two files are the same blow, so their shares simply add up to 1.
     */
    record Heard(int shield, int size, ResourceLocation sound, @Nullable ResourceLocation far, double dull, Vec3 place, double loud, float arrives, boolean broke) {}

    /** It is heard once and ends by itself. How loud it is where the player stands is worked out here and not by the game. */
    private static final class Sound extends AbstractSoundInstance {
        Sound(ResourceLocation file, double loud, Vec3 at) {
            super(file, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
            volume = (float) loud;
            attenuation = SoundInstance.Attenuation.NONE;
            x = at.x;
            y = at.y;
            z = at.z;
        }
    }

    /** @param at when its wave comes to the ear */
    private record Waiting(Heard hit, float at) {}

    /** Those of the world the player is in. What was on its way in another one is gone with it. */
    static final Keeper<ShieldBlows> HERE = new Keeper<>(Scope.CLIENT_WORLD, "blows on shields", 4, ShieldBlows::new);

    private final LimitedList<Jolt> jolts;
    /** The hits of one message, until all of them are there. */
    private final LimitedList<Heard> heard;
    private final LimitedList<Waiting> waiting;
    /** The sounds of each hit. It keeps its place until the last of them has ended. */
    private final LimitedList<List<SoundInstance>> playing;
    private float lastSmall = Float.NEGATIVE_INFINITY;

    private ShieldBlows(Lifetime life) {
        jolts = new LimitedList<>(life, MOST_JOLTS, Full.dropWeakest(Jolt::strength));
        heard = new LimitedList<>(life, NeutronShieldsPayload.MAX_HITS, Full.refuseNew());
        waiting = new LimitedList<>(life, MOST_SOUNDS, Full.refuseNew());
        playing = new LimitedList<>(life, MOST_SOUNDS, Full.refuseNew());
    }

    /**
     * Every hit on a shield that this player is told of comes through here. How heavy it was says how far it is heard and felt, and its force how much.
     *
     * @param place where, from the middle of the shield, along the axes of its ship
     */
    void felt(Dome dome, Vec3 place, Hit hit, float now) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        Vec3 middle = ShieldDomes.inWorld(level, dome, 0, 0, 0);
        Vec3 x = ShieldDomes.inWorld(level, dome, 1, 0, 0);
        Vec3 y = ShieldDomes.inWorld(level, dome, 0, 1, 0);
        Vec3 z = ShieldDomes.inWorld(level, dome, 0, 0, 1);
        if (middle == null || x == null || y == null || z == null) {
            return;
        }
        Vec3 way = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().subtract(middle);
        Vec3 eye = new Vec3(way.dot(x.subtract(middle)), way.dot(y.subtract(middle)), way.dot(z.subtract(middle)));
        double away = eye.distanceTo(place);
        float arrives = (float) away / ShieldWave.speed(hit.blow());
        int size = size(hit.blow());
        heard.add(new Heard(dome.id(), size, sound(dome.people(), size), size == 2 && NeutronSounds.SHIELD_HITS.containsKey(dome.people()) ? sound(dome.people(), 3) : null, ShieldWave.smooth(CLEAR, DULL, away), middle.add(x.subtract(middle).scale(place.x)).add(y.subtract(middle).scale(place.y)).add(z.subtract(middle).scale(place.z)),
            loud(hit, away), arrives, hit.broke()));
        double strength = MOST * ShieldWave.smooth(FELT_FROM, 1.0, hit.force());
        double left = 1.0 - away / ShieldWave.reach(hit.blow());
        if (strength > 0.0 && left > 0.0 && ShieldOptions.chosen.shakes().getAsBoolean() && dome.body().at(Vec3.ZERO).holds(eye)) {
            add(now + arrives, strength * left);
        }
    }

    /** Outside, or a little farther than the wave runs, it is still heard. An 800 mm hit is 6 dB quieter from 108 blocks than from 35. */
    static double loud(Hit hit, double away) {
        double share = away / (ShieldWave.reach(hit.blow()) + BEYOND);
        return Math.min(1.0, GAIN[size(hit.blow())] * (0.35 + 0.65 * hit.force()) * Math.min(1.0, (NEAR + HALVES) / (away + HALVES)) * Math.max(0.0, 1.0 - share * share));
    }

    /** An arrow, a gun of 100 mm and one of 800 mm have their own; what lies between takes the nearest. A shield that no people made keeps the plain one. */
    private static ResourceLocation sound(ShieldPeople people, int size) {
        var own = NeutronSounds.SHIELD_HITS.get(people);
        return (own == null ? NeutronSounds.bySoundId(NativeSimBridge.SOUND_SHIELD_HEX_HIT) : own.get(size).get()).getLocation();
    }

    static int size(float blow) {
        return blow < 0.26f ? 0 : blow < 0.65f ? 1 : 2;
    }

    /**
     * Of the hits told together those that shall sound: of each shield the one that is loudest here, none of a shield that just broke, and no more than
     * there is room for beside all else in a battle.
     *
     * @param soundsNow so many are heard already
     */
    void choose(List<Heard> all, int soundsNow, float now) {
        Map<Integer, Heard> loudest = new HashMap<>();
        for (Heard one : all) {
            loudest.merge(one.shield, one, (a, b) -> a.broke || !b.broke && a.loud >= b.loud ? a : b);
        }
        for (Heard one : loudest.values().stream().sorted(Comparator.comparingDouble(one -> -one.loud)).toList()) {
            float at = now + one.arrives;
            // The same one twice in the same moment is only louder.
            if (!one.broke && one.loud > 0.01 && waiting.size() + soundsNow < MOST_SOUNDS && waiting.view().stream().noneMatch(other -> other.hit.sound.equals(one.sound) && Math.abs(other.at - at) < 0.05f)) {
                waiting.add(new Waiting(one, at));
            }
        }
    }

    /** Those whose wave has come. What should have been heard long ago, as the game stood still, is not made up for. */
    List<Heard> arrived(float now) {
        List<Heard> due = new ArrayList<>();
        for (Waiting one : waiting.view()) {
            if (one.at > now || now - one.at >= 0.5f) {
                continue;
            }
            if (one.hit.size == 0) {
                if (now - lastSmall < SMALL_APART) {
                    continue;
                }
                lastSmall = now;
            }
            due.add(one.hit);
        }
        waiting.removeIf(one -> one.at <= now);
        return due;
    }

    /** After all hits of a message have come through {@link #felt}. */
    void told(float now) {
        choose(heard.view(), playing(isMute(), Minecraft.getInstance().getSoundManager()::isActive), now);
        heard.clear();
    }

    /** How many hits are heard. Minecraft goes on calling those active that it stopped when the player turned blocks down to nothing. */
    int playing(boolean mute, Predicate<SoundInstance> isActive) {
        playing.removeIf(hit -> mute || hit.stream().noneMatch(isActive));
        return playing.size();
    }

    private static boolean isMute() {
        return Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.BLOCKS) <= 0.0f;
    }

    /** @return the sounds to play together: the near one, the far one, or both on the way from one to the other. None if there is no room */
    List<SoundInstance> begin(Heard one) {
        double dull = one.far == null ? 0.0 : one.dull;
        List<SoundInstance> both = new ArrayList<>(2);
        if (dull < 1.0) {
            both.add(new Sound(one.sound, one.loud * (1.0 - dull), one.place));
        }
        if (dull > 0.0) {
            both.add(new Sound(one.far, one.loud * dull, one.place));
        }
        return playing.add(both) ? both : List.of();
    }

    static void onTick(ClientTickEvent.Post event) {
        ShieldBlows here = HERE.ifMade();
        if (here == null) {
            return;
        }
        if (isMute()) {
            here.playing.clear();
        }
        if (here.waiting.size() == 0 || Minecraft.getInstance().isPaused()) {
            return;
        }
        for (Heard one : here.arrived(ShieldDomes.now())) {
            here.begin(one).forEach(Minecraft.getInstance().getSoundManager()::play);
        }
    }

    /** The server tells all shields anew. What is on its way belongs to those from before; what is heard already ends by itself and still needs its room. */
    void toldAnew() {
        jolts.clear();
        heard.clear();
        waiting.clear();
    }

    /** How far they turn the view now. {@link CameraShake} takes it together with what great guns do. */
    static double degreesNow(float now) {
        ShieldBlows here = HERE.ifMade();
        return here == null ? 0.0 : here.degrees(now);
    }

    double degrees(float now) {
        if (jolts.size() == 0) {
            return 0.0;
        }
        if (!ShieldOptions.chosen.shakes().getAsBoolean()) { // it may have been switched off since
            jolts.clear();
            return 0.0;
        }
        jolts.removeIf(jolt -> now - jolt.at > LASTS);
        double all = 0.0;
        for (Jolt jolt : jolts.view()) {
            float age = now - jolt.at;
            if (age > 0.0f) {
                all = Math.hypot(all, jolt.strength * Math.exp(-4.5 * age) * (1.0 - age / LASTS));
            }
        }
        return all;
    }

    void add(float at, double strength) {
        jolts.add(new Jolt(at, strength));
    }
}
