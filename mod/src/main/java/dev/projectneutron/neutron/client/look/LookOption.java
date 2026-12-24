package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.client.CombatClient;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.TranslatableEnum;

import java.util.Locale;

/** How much of our own shader a player wants. Theirs alone, in `config/neutron-client.toml` and in the game's list of mods. */
public enum LookOption implements TranslatableEnum {
    OFF, LIGHT, FULL;

    public static final ModConfigSpec SPEC;
    private static final ModConfigSpec.EnumValue<LookOption> CHOSEN;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        CHOSEN = builder
            .comment(
                "Stormkeel's own shader. It steps aside by itself while a shader pack is in use.",
                "OFF: the plain game. LIGHT: fuller colours, and a glow round what shines. FULL: also the light of the sun on every side."
            )
            .defineEnum("ownShader", FULL);
        CombatClient.defineOptions(builder); // a second file of this kind is refused, and the game does not start
        SPEC = builder.build();
    }

    static LookOption chosen() {
        return SPEC.isLoaded() ? CHOSEN.get() : OFF;
    }

    @Override
    public Component getTranslatedName() {
        return Component.translatable("neutron.configuration.ownShader." + name().toLowerCase(Locale.ROOT));
    }
}
