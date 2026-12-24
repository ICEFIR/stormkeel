package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.Neutron;
import org.jetbrains.annotations.Nullable;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * When our own shader draws, and what becomes of it when it does not. Nothing is made before it is needed, and what has failed
 * once stays off until the game starts anew: then the plain picture remains.
 *
 * @param <C> what draws
 */
final class LookSwitch<C> {
    private final Supplier<LookOption> option;
    private final BooleanSupplier pack;
    private final Supplier<C> make;
    private final Consumer<C> rest;
    private final Consumer<C> end;
    private @Nullable C card;
    private boolean tried;
    private boolean failed;
    private boolean rests = true;

    /** @param rest gives its memory back for a while; {@code end}: for good */
    LookSwitch(Supplier<LookOption> option, BooleanSupplier pack, Supplier<C> make, Consumer<C> rest, Consumer<C> end) {
        this.option = option;
        this.pack = pack;
        this.make = make;
        this.rest = rest;
        this.end = end;
    }

    /** Whether the player wants it, no shader pack is in use and nothing has failed. If not, it rests. */
    boolean isOn() {
        if (failed || option.get() == LookOption.OFF || pack.getAsBoolean()) {
            rest();
            return false;
        }
        return true;
    }

    /** To be asked only while it is on. Whatever goes wrong ends here. */
    void draw(Consumer<C> with) {
        try {
            if (!tried) {
                tried = true;
                card = make.get();
            }
            if (card != null) {
                rests = false;
                with.accept(card);
            }
        } catch (RuntimeException e) {
            Neutron.LOGGER.warn("Our own shader does not run on this graphics card, so the picture stays plain", e);
            failed = true;
            C broken = card;
            card = null;
            if (broken != null) {
                end.accept(broken);
            }
        }
    }

    /** For news about the world, if there is anybody to hear them. */
    void holds(Consumer<C> news) {
        if (card != null && !rests) {
            news.accept(card);
        }
    }

    void rest() {
        if (card != null && !rests) {
            rests = true;
            rest.accept(card);
        }
    }
}
