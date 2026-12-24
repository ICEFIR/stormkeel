package dev.projectneutron.neutron.gametest;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * When the last test is over, no more land may be loaded than before the first one. Whatever stays is held by something that a test left behind, or by
 * something that never lets go in the game either. The first makes every later test slower until the memory is full, the second is a leak.
 */
public final class Leftovers {
    private static final Logger LOGGER = LoggerFactory.getLogger(Leftovers.class);
    private static final long PATIENCE = TimeUnit.SECONDS.toNanos(60);

    private static final Map<ResourceKey<Level>, Integer> BEFORE = new HashMap<>();
    private static final List<Supplier<List<String>>> ASKED = new ArrayList<>();
    private static long end;
    private static boolean found;

    private Leftovers() {}

    /** @param who names each thing that is still there, to be asked after the last test */
    public static void ask(Supplier<List<String>> who) {
        ASKED.add(who);
    }

    /** Before the first test. */
    public static void begin(MinecraftServer server) {
        server.getAllLevels().forEach(level -> BEFORE.put(level.dimension(), level.getChunkSource().chunkMap.size()));
        end = 0;
        found = false;
    }

    /** In every tick after the last test. @return whether all is gone, or it has been waited long enough */
    public static boolean settled(MinecraftServer server) {
        if (end == 0) {
            end = System.nanoTime() + PATIENCE;
        }
        List<String> left = new ArrayList<>();
        ASKED.forEach(who -> left.addAll(who.get()));
        for (ServerLevel level : server.getAllLevels()) {
            int before = BEFORE.getOrDefault(level.dimension(), 0);
            int now = level.getChunkSource().chunkMap.size();
            if (now > before) {
                left.add(now + " chunks of " + level.dimension().location() + ", and it was " + before + " before the first test");
            }
        }
        if (left.isEmpty()) {
            return true;
        }
        found = System.nanoTime() - end > 0;
        if (found) {
            LOGGER.error("The tests are over, but these are still there: {}", String.join("; ", left));
        }
        return found;
    }

    public static boolean found() {
        return found;
    }
}
