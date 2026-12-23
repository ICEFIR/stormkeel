package dev.projectneutron.neutron.module;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;

/** A piece that grows on a foot. It is a block so that a module can keep its look as a block state; it never stands in the grid by itself. */
public final class ModulePartBlock extends Block {
    public ModulePartBlock(Properties properties) {
        super(properties);
    }

    /** Used on a foot or on what has grown there, it grows; anywhere else nothing happens. */
    public static final class Item extends BlockItem {
        public Item(Block block, Properties properties) {
            super(block, properties);
        }

        @Override
        public InteractionResult place(BlockPlaceContext context) {
            return InteractionResult.FAIL;
        }
    }
}
