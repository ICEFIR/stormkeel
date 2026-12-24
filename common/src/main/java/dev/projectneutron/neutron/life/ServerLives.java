package dev.projectneutron.neutron.life;

import dev.projectneutron.neutron.Neutron;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Where the lifetimes of a server end: its own, that of each dimension, and that of each ship. All on the server thread.
 *
 * <p>The life of a ship ends when she is unloaded, destroyed or taken away: whoever moves the ships says so with {@link #endShip}. If a part breaks
 * off, it gets a number and a life of its own. The part that keeps the number goes on.
 */
public final class ServerLives {
    /** Far more than there ever are. Whoever gets there has forgotten to end them. */
    private static final int MOST_DIMENSIONS = 1024;
    private static final int MOST_SHIPS = 1 << 16;
    private static final int OWNERS = 4096;
    private static final int MOST_THINGS = 256;

    private record Ship(long id, Lifetime life) {}

    private record Dimension(ServerLevel level, Lifetime life, LimitedMap<Long, Ship> ships, LimitedMap<PerLevel<?>, Object> things) {
        static Dimension of(Lifetime server, ServerLevel level) {
            Lifetime life = server.within(level.dimension().location().toString(), OWNERS + MOST_SHIPS);
            return new Dimension(level, life, new LimitedMap<>(life, MOST_SHIPS, Full.refuseNew(), ship -> ship.life.close()), new LimitedMap<>(life, MOST_THINGS, Full.refuseNew()));
        }
    }

    private static final Keeper<LimitedMap<ServerLevel, Dimension>> DIMENSIONS =
        new Keeper<>(Scope.SERVER, "dimensions", MOST_DIMENSIONS, life -> new LimitedMap<>(life, MOST_DIMENSIONS, Full.refuseNew(), dimension -> dimension.life.close()));

    private ServerLives() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (ServerAboutToStartEvent event) -> {
            Scope.SERVER.belongsHere();
            if (FMLEnvironment.dist.isDedicatedServer()) {
                Scope.GAME.belongsHere();
            }
        });
        // Last of all, as others still use what is theirs in the same event.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (LevelEvent.Unload event) -> {
            if (event.getLevel() instanceof ServerLevel level && DIMENSIONS.ifMade() instanceof LimitedMap<ServerLevel, Dimension> open) {
                Dimension dimension = open.get(level);
                ends(() -> endAndRemove(open, level, dimension == null ? null : dimension.life));
            }
        });
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (ServerStoppedEvent event) -> {
            ends(Scope.SERVER::end);
            Scope.SERVER.belongsToNobody();
            if (FMLEnvironment.dist.isDedicatedServer()) {
                ends(Scope.GAME::end);
            }
            if (Lifetime.IS_TEST) {
                Leftovers.look(event.getServer());
            }
        });
    }

    /** From now until this dimension is unloaded. */
    public static Lifetime of(ServerLevel level) {
        return dimension(level).life;
    }

    /** What {@link PerLevel#get} gives. */
    @SuppressWarnings("unchecked") // only what it made itself is put there
    static <T> T of(ServerLevel level, PerLevel<T> what) {
        Dimension dimension = dimension(level);
        Object known = dimension.things.get(what);
        if (known == null) {
            known = what.make.apply(dimension.life);
            dimension.things.put(what, known);
        }
        return (T) known;
    }

    /** From now until {@link #endShip}. */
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

    /** This ship is not there any more, or only on disk. To be called when everybody else has let go of her. She may come back at once under the same number. */
    public static void endShip(long id) {
        LimitedMap<ServerLevel, Dimension> open = DIMENSIONS.ifMade();
        if (open != null) {
            List.copyOf(open.view().values()).forEach(dimension -> {
                Ship ship = dimension.ships.get(id);
                ends(() -> endAndRemove(dimension.ships, id, ship == null ? null : ship.life));
            });
        }
    }

    /** It stays in the map until all is freed: if somebody asks for it meanwhile, they must not begin a new one. */
    private static void endAndRemove(LimitedMap<?, ?> from, Object key, @Nullable Lifetime life) {
        if (life != null) {
            try {
                life.close();
            } finally {
                if (life.isOver()) { // else somebody asked for the end while it is ending already
                    from.remove(key);
                }
            }
        }
    }

    /** The end of a world never fails because of something of ours: the rest is freed all the same, and what went wrong is told. */
    public static void ends(Runnable end) {
        try {
            end.run();
        } catch (RuntimeException | Error e) {
            Leftovers.failed(e);
            Neutron.LOGGER.error("Something could not be freed", e);
        }
    }
}
