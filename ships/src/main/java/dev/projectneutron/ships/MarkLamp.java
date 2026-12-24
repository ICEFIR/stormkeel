package dev.projectneutron.ships;

import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** A block with the small red stone that is lit while the ship has a target. */
interface MarkLamp {
    BooleanProperty LIT = BlockStateProperties.LIT;
}
