package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.ServerShips;
import dev.projectneutron.ships.ShipHostLevel;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** A chest counts who still looks into it by searching around itself. On a ship those players stand in the world. */
@Mixin(ContainerOpenersCounter.class)
abstract class ContainerOpenersCounterMixin {
    @Shadow
    protected abstract boolean isOwnContainer(Player player);

    @WrapMethod(method = "getPlayersWithContainerOpen")
    private List<Player> neutron$countViewers(Level level, BlockPos pos, Operation<List<Player>> original) {
        List<Player> near = original.call(level, pos);
        if (!(level instanceof ShipHostLevel)) {
            return near;
        }
        return Stream.concat(near.stream(), ServerShips.get().viewers(pos).stream().filter(this::isOwnContainer)).distinct().toList();
    }
}
