package dev.projectneutron.neutron.sound;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Canonical 1:1 NeoForge `SoundEvent` registry synchronized with `sim/neutron-sim/src/audio.rs`,
 * `scripts/generate_audio.py`, `NativeSimBridge.SOUND_*`, and `assets/neutron/sounds.json`.
 */
public final class NeutronSounds {
    public static final DeferredRegister<SoundEvent> SOUND_EVENTS =
        DeferredRegister.create(Registries.SOUND_EVENT, Neutron.MOD_ID);

    /** 1-indexed sound keys matching `SoundId` discriminants `1..=NativeSimBridge.SOUND_ID_MAX`. */
    public static final List<String> ORDERED_KEYS = Collections.unmodifiableList(List.of(
        "weapon.leviathan_cannon",     // 1
        "weapon.leviathan_distant",    // 2
        "weapon.railgun_fire",         // 3
        "weapon.swarm_missile_launch",   // 4
        "weapon.ciws_burst",           // 5
        "weapon.flak_intercept",       // 6
        "weapon.arcane_missile",       // 7
        "weapon.spell_beam_loop",      // 8
        "shield.hex_hit",              // 9
        "shield.overload_shatter",     // 10
        "shield.emp_discharge",        // 11
        "damage.steam_leak_loop",      // 12
        "damage.honey_leak_loop",      // 13
        "damage.barrel_overheat_tick", // 14
        "damage.emp_arc_crackle",      // 15
        "damage.hull_derelict_groan",  // 16
        "diegetic.valve_crank",        // 17
        "diegetic.breech_lock",        // 18
        "diegetic.crystal_socket",     // 19
        "drydock.repair_dwarf",        // 20
        "drydock.repair_human",        // 21
        "drydock.repair_elf",          // 22
        "drydock.complete_horn",       // 23
        "ambient.altitude_cavern",     // 24
        "ambient.altitude_city",       // 25
        "ambient.altitude_highsky",    // 26
        "weapon.armor_ricochet",       // 27
        "weapon.era_detonate",         // 28
        "weapon.torpedo_launch",       // 29
        "diegetic.radar_ping",         // 30
        "weapon.carrier_catapult",     // 31
        "weapon.aa_flak_airburst"      // 32
    ));

    @SuppressWarnings("unchecked")
    private static final DeferredHolder<SoundEvent, SoundEvent>[] BY_ID =
        new DeferredHolder[NativeSimBridge.SOUND_ID_MAX + 1];

    static {
        if (ORDERED_KEYS.size() != NativeSimBridge.SOUND_ID_MAX) {
            throw new IllegalStateException(
                "NeutronSounds.ORDERED_KEYS size (" + ORDERED_KEYS.size()
                    + ") != NativeSimBridge.SOUND_ID_MAX (" + NativeSimBridge.SOUND_ID_MAX + ")"
            );
        }
        for (int i = 0; i < ORDERED_KEYS.size(); i++) {
            final int id = i + 1;
            final String key = ORDERED_KEYS.get(i);
            BY_ID[id] = SOUND_EVENTS.register(
                key,
                () -> SoundEvent.createVariableRangeEvent(
                    ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, key)
                )
            );
        }
    }

    /** A shot of a great gun, from near and from afar. Only clients play them, so Rust has no number for them. */
    public static final DeferredHolder<SoundEvent, SoundEvent> GREAT_GUN_NEAR = own("weapon.great_gun_near"), GREAT_GUN_FAR = own("weapon.great_gun_far");
    /** Deep lava: one loop for a whole field of it, and its end when it runs dry. Only clients play them too. */
    public static final DeferredHolder<SoundEvent, SoundEvent> LAVA_FLOW = own("lava.flow"), LAVA_DRAIN = own("lava.drain");

    /** A hit on the shield of a people: a small, a middle and a great one, and the great one as it is heard from far away. */
    public static final Map<ShieldPeople, List<DeferredHolder<SoundEvent, SoundEvent>>> SHIELD_HITS = Map.of(
        ShieldPeople.HUMAN, hits("human"), ShieldPeople.DWARF, hits("dwarf"), ShieldPeople.FAE, hits("fae"));

    private static List<DeferredHolder<SoundEvent, SoundEvent>> hits(String people) {
        return Stream.of("small", "middle", "great", "great_far").map(size -> own("shield." + people + "_hit_" + size)).toList();
    }

    private static DeferredHolder<SoundEvent, SoundEvent> own(String key) {
        return SOUND_EVENTS.register(key, () -> SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, key)));
    }

    private NeutronSounds() {}

    public static void register(IEventBus modEventBus) {
        SOUND_EVENTS.register(modEventBus);
    }

    /**
     * O(1) lookup from Rust `SoundId` discriminant (`1..=SOUND_ID_MAX`) to registered `SoundEvent`.
     * Returns `null` for out-of-range IDs or before registry binding completes.
     */
    public static SoundEvent bySoundId(int soundId) {
        if (soundId < 1 || soundId >= BY_ID.length) {
            return null;
        }
        DeferredHolder<SoundEvent, SoundEvent> holder = BY_ID[soundId];
        return (holder != null && holder.isBound()) ? holder.value() : null;
    }

    public static String keyForSoundId(int soundId) {
        if (soundId < 1 || soundId > ORDERED_KEYS.size()) {
            return null;
        }
        return ORDERED_KEYS.get(soundId - 1);
    }
}
