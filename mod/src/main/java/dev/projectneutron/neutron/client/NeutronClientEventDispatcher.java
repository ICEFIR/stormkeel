package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronSimEventsPayload;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sound.NeutronSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/**
 * Client-only dispatcher for server-authoritative Rust sim audio & VFX cues.
 *
 * Never referenced directly on dedicated servers; always invoked behind a `Dist.CLIENT` guard.
 * Resolves ship/sub-level coordinates via `SubLevelAdapter` so effects anchor cleanly to moving
 * Create: Aeronautics / Sable airships (D-001).
 */
public final class NeutronClientEventDispatcher {
    private static volatile SubLevelAdapter subLevelAdapter = SubLevelAdapter.VANILLA_FALLBACK;

    private NeutronClientEventDispatcher() {}

    public static void setSubLevelAdapter(SubLevelAdapter adapter) {
        if (adapter != null) {
            subLevelAdapter = adapter;
        }
    }

    public static void dispatch(NeutronSimEventsPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }

        for (NeutronSimEventsPayload.AudioCueDto cue : payload.audioCues()) {
            SoundEvent event = NeutronSounds.bySoundId(cue.soundId());
            if (event == null) {
                continue;
            }
            Vec3 worldPos = subLevelAdapter.toWorldPos(
                level,
                cue.subLevelId(),
                new Vec3(cue.localX(), cue.localY(), cue.localZ())
            );
            // Distance-muffled thunder cues slightly darken pitch and lower dry gain.
            float effectiveVol = Math.max(0.05f, Math.min(2.0f, cue.gain() * (1.0f - 0.35f * cue.muffle())));
            float effectivePitch = Math.max(0.5f, Math.min(2.0f, cue.pitch() * (1.0f - 0.12f * cue.muffle())));
            boolean distanceDelay = cue.delayTicks() > 0 || cue.muffle() > 0.35f;
            SoundSource source = (cue.soundId() >= NativeSimBridge.SOUND_AMBIENT_ALTITUDE_CAVERN
                && cue.soundId() <= NativeSimBridge.SOUND_AMBIENT_ALTITUDE_HIGHSKY)
                ? SoundSource.AMBIENT
                : SoundSource.BLOCKS;
            level.playLocalSound(
                worldPos.x,
                worldPos.y,
                worldPos.z,
                event,
                source,
                effectiveVol,
                effectivePitch,
                distanceDelay
            );
        }

        for (NeutronSimEventsPayload.VfxCueDto vfx : payload.vfxCues()) {
            Vec3 worldPos = subLevelAdapter.toWorldPos(
                level,
                vfx.subLevelId(),
                new Vec3(vfx.localX(), vfx.localY(), vfx.localZ())
            );
            ParticleOptions particle = particleForVfx(vfx.vfxKind());
            int count = Math.max(1, Math.min(16, Math.round(4.0f * Math.max(0.25f, vfx.intensity()))));
            for (int i = 0; i < count; i++) {
                double ox = (level.random.nextDouble() - 0.5) * 0.9;
                double oy = (level.random.nextDouble() - 0.5) * 0.9;
                double oz = (level.random.nextDouble() - 0.5) * 0.9;
                double vx = (level.random.nextDouble() - 0.5) * 0.28;
                double vy = 0.08 + level.random.nextDouble() * 0.22;
                double vz = (level.random.nextDouble() - 0.5) * 0.28;
                level.addParticle(particle, worldPos.x + ox, worldPos.y + oy, worldPos.z + oz, vx, vy, vz);
            }
        }
    }

    private static ParticleOptions particleForVfx(int vfxKind) {
        return switch (vfxKind) {
            case NativeSimBridge.VFX_STEAM_VENT -> ParticleTypes.CLOUD;
            case NativeSimBridge.VFX_HONEY_LEAK -> ParticleTypes.FALLING_HONEY;
            case NativeSimBridge.VFX_EMP_SPARK -> ParticleTypes.ELECTRIC_SPARK;
            case NativeSimBridge.VFX_BARREL_THERMAL_GLOW -> ParticleTypes.FLAME;
            case NativeSimBridge.VFX_WELDING_ARC -> ParticleTypes.CRIT;
            case NativeSimBridge.VFX_BLUEPRINT_SCAN_WAVE -> ParticleTypes.ENCHANTED_HIT;
            case NativeSimBridge.VFX_BLOCK_MATERIALIZE -> ParticleTypes.END_ROD;
            case NativeSimBridge.VFX_HULL_BREACH_SMOKE -> ParticleTypes.LARGE_SMOKE;
            case NativeSimBridge.VFX_RICOCHET_SPARKS -> ParticleTypes.FIREWORK;
            case NativeSimBridge.VFX_ERA_COUNTER_BLAST -> ParticleTypes.EXPLOSION;
            case NativeSimBridge.VFX_FLAK_AIRBURST -> ParticleTypes.POOF;
            case NativeSimBridge.VFX_CARRIER_LAUNCH -> ParticleTypes.CAMPFIRE_COSY_SMOKE;
            default -> ParticleTypes.CRIT;
        };
    }
}
