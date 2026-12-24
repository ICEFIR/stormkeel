package dev.projectneutron.neutron.client;

import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.TranslatableEnum;

import java.util.Locale;

/** How a player wants to see hits on fae shields. Theirs alone. How far, how fast and how loud a hit runs does not differ. With rings the oval is drawn like those of the others, with a thinner edge at night. */
public enum FaeHits implements TranslatableEnum {
    HAZE, RING;

    @Override
    public Component getTranslatedName() {
        return Component.translatable("neutron.configuration.faeShieldHits." + name().toLowerCase(Locale.ROOT));
    }
}
