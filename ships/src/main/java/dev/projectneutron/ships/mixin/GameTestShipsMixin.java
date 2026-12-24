package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.ServerShip;
import dev.projectneutron.ships.ServerShips;
import dev.projectneutron.ships.TestWithShips;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestRunner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(GameTestInfo.class)
abstract class GameTestShipsMixin implements TestWithShips {
    @Unique
    private final List<Integer> neutron$ships = new ArrayList<>();
    /** Somebody has stopped it. It never gets done, but may still be in the middle of a tick. */
    @Unique
    private boolean neutron$stopped;

    @Shadow
    public abstract boolean isDone();

    @WrapMethod(method = "tick")
    private void neutron$takeShipsAlong(GameTestRunner runner, Operation<Void> tick) {
        ServerShips ships = ServerShips.get();
        int first = ships.nextId();
        tick.call(runner);
        for (int id = first; id < ships.nextId(); id++) {
            neutron$ships.add(id);
        }
        if (isDone() || neutron$stopped) {
            neutron$letShipsGo();
        }
    }

    @Override
    public void neutron$stop() {
        neutron$stopped = true;
        neutron$letShipsGo();
    }

    @Unique
    private void neutron$letShipsGo() {
        for (int id : neutron$ships) {
            ServerShip ship = ServerShips.get().byId(id);
            if (ship != null) {
                ServerShips.get().remove(ship);
            }
        }
        neutron$ships.clear();
    }
}
