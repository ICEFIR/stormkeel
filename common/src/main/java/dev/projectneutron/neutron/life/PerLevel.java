package dev.projectneutron.neutron.life;

import net.minecraft.server.level.ServerLevel;

import java.util.function.Function;

/** One thing for each dimension of a server, made when it is first asked for there and gone when that dimension is unloaded. */
public final class PerLevel<T> {
    final Function<Lifetime, T> make;

    /** @param make gets everything that has to be freed from the lifetime it is given, which is that of the dimension */
    public PerLevel(Function<Lifetime, T> make) {
        this.make = make;
    }

    /** Only on the server thread. */
    public T get(ServerLevel level) {
        return ServerLives.of(level, this);
    }
}
