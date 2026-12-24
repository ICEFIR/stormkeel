package dev.projectneutron.neutron.life;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.Ships;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Where the lifetimes of a server end: its own, that of each dimension, and that of each ship. All on the server thread.
 *
 * <p>The life of a ship ends when it is no longer there as a whole: unloaded, destroyed or taken away. If it breaks in two, each part that gets a
 * number of its own has a new life. It is looked at once a tick, so it holds for every engine that moves ships.
 */
public final class ServerLives {
    /** Far more than there ever are. Whoever gets there has forgotten to end them. */
    private static final int MOST_DIMENSIONS = 1024;
    private static final int MOST_SHIPS = 1 << 16;
    private static final int OWNERS = 4096;

    private record Ship(long id, Lifetime life) {}

    private record Dimension(ServerLevel level, Lifetime life, LimitedMap<Long, Ship> ships) {
        static Dimension of(Lifetime server, ServerLevel level) {
            Lifetime life = server.within(level.dimension().location().toString(), OWNERS + MOST_SHIPS);
            return new Dimension(level, life, new LimitedMap<>(life, MOST_SHIPS, Full.refuseNew(), ship -> ship.life.close()));
        }
    }

    private static final Keeper<LimitedMap<ServerLevel, Dimension>> DIMENSIONS =
        new Keeper<>(Scope.SERVER, "dimensions", MOST_DIMENSIONS, life -> new LimitedMap<>(life, MOST_DIMENSIONS, Full.refuseNew(), dimension -> dimension.life.close()));

    private ServerLives() {}

    public static void register() {
        // Last of all, as others still use what is theirs in the same event.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (ServerTickEvent.Post event) -> afterTick());
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (LevelEvent.Unload event) -> {
            if (event.getLevel() instanceof ServerLevel level && DIMENSIONS.ifMade() instanceof LimitedMap<ServerLevel, Dimension> open) {
                ends(() -> open.remove(level));
            }
        });
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (ServerStoppedEvent event) -> {
            ends(Scope.SERVER::end);
            if (FMLEnvironment.dist.isDedicatedServer()) {
                ends(Scope.GAME::end);
            }
        });
    }

    /** From now until this dimension is unloaded. */
    public static Lifetime of(ServerLevel level) {
        return dimension(level).life;
    }

    /** From now until this ship is not there any more, see above. */
    public static Lifetime ofShip(ServerLevel world, long id) {
        Dimension dimension = dimension(world);
        Ship known = dimension.ships.get(id);
        if (known == null) {
            known = new Ship(id, dimension.life.within("ship " + id, OWNERS));
            dimension.ships.put(id, known);
        }
        return known.life;
    }

    private static Dimension dimension(ServerLevel level) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("only the server thread may ask for the life of " + level);
        }
        LimitedMap<ServerLevel, Dimension> all = DIMENSIONS.get();
        Dimension known = all.get(level);
        if (known == null) {
            known = Dimension.of(Scope.SERVER.get(), level);
            all.put(level, known);
        }
        return known;
    }

    private static void afterTick() {
        LimitedMap<ServerLevel, Dimension> open = DIMENSIONS.ifMade();
        if (open != null) {
            open.view().values().forEach(dimension -> ends(() -> dimension.ships.removeIf(ship -> Ships.get().byId(dimension.level, ship.id) == null)));
        }
    }

    /** The end of a world never fails because of something of ours: the rest is freed all the same, and what went wrong is told. */
    public static void ends(Runnable end) {
        try {
            end.run();
        } catch (RuntimeException e) {
            if (Lifetime.IS_TEST) {
                throw e;
            }
            Neutron.LOGGER.error("Something could not be freed", e);
        }
    }
}
