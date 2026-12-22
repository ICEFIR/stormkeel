package dev.projectneutron.neutron;

import net.neoforged.neoforge.common.ModConfigSpec;

/** What the owner of a server can set, in `config/neutron-server.toml`. A copy in a world's `serverconfig/` wins. */
public final class NeutronConfig {
    public static final ModConfigSpec SERVER_SPEC;
    public static final ModConfigSpec.IntValue WORLD_SPEED_PERCENT;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        WORLD_SPEED_PERCENT = builder
            .comment(
                "How fast the living world (trade, wars, Strain) moves while somebody is on the server, in percent.",
                "100 is one hour of the world for each hour played, 0 switches it off."
            )
            .defineInRange("worldSpeedPercent", 100, 0, 10_000);
        SERVER_SPEC = builder.build();
    }

    private NeutronConfig() {}
}
