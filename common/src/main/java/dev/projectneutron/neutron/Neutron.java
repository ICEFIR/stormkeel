package dev.projectneutron.neutron;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

/** What everything of ours needs, whichever mod it runs in: the name before each id, and the log. */
public final class Neutron {
    public static final String MOD_ID = "neutron";
    public static final Logger LOGGER = LogUtils.getLogger();

    private Neutron() {}
}
