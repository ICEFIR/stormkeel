package dev.projectneutron.neutron;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * What the owner of a server can set, in `config/neutron-server.toml`; a copy in a world's `serverconfig/` wins. And what each player
 * can set, in `config/neutron-client.toml`.
 */
public final class NeutronConfig {
    public static final ModConfigSpec SERVER_SPEC;
    public static final ModConfigSpec.IntValue WORLD_SPEED_PERCENT;
    public static final ModConfigSpec CLIENT_SPEC;
    public static final ModConfigSpec.BooleanValue SHIELD_SHAKE;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        WORLD_SPEED_PERCENT = builder
            .comment(
                "How fast the living world (trade, wars, Strain) moves while somebody is on the server, in percent.",
                "100 is one hour of the world for each hour played, 0 switches it off."
            )
            .defineInRange("worldSpeedPercent", 100, 0, 10_000);
        SERVER_SPEC = builder.build();
        ModConfigSpec.Builder client = new ModConfigSpec.Builder();
        SHIELD_SHAKE = client
            .comment("Whether the view shakes for a moment when the shield round you takes a heavy blow. How much follows Minecraft's setting for distortion effects.")
            .define("shieldShake", true);
        CLIENT_SPEC = client.build();
    }

    private NeutronConfig() {}
}
