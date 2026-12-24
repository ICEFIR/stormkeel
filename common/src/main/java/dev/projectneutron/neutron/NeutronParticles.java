package dev.projectneutron.neutron;

import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Particles of the mod that belong to no block. */
public final class NeutronParticles {
    private static final DeferredRegister<ParticleType<?>> PARTICLES = DeferredRegister.create(Registries.PARTICLE_TYPE, Neutron.MOD_ID);

    /** Thrown out by great guns. */
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> GUN_SMOKE = PARTICLES.register("gun_smoke", () -> new SimpleParticleType(true));

    private NeutronParticles() {}

    public static void register(IEventBus modEventBus) {
        PARTICLES.register(modEventBus);
    }
}
