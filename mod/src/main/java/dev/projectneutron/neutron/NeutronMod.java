package dev.projectneutron.neutron;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

@Mod(NeutronMod.MOD_ID)
public final class NeutronMod {
    public static final String MOD_ID = "neutron";
    public static final Logger LOGGER = LogUtils.getLogger();

    public NeutronMod(IEventBus modEventBus) {
        LOGGER.info("Stormkeel initializing (1.21.1 NeoForge + Rust SIMD sim bridge)");
    }
}
