package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import net.minecraft.world.level.block.LecternBlock;

/** Minecraft's lectern in ivory and gold; it keeps a book and opens it as that one does. */
public final class FaeLecternBlock extends LecternBlock {
    FaeLecternBlock(Properties properties) {
        super(properties);
    }

    @Override
    public MapCodec<LecternBlock> codec() {
        return simpleCodec(FaeLecternBlock::new);
    }
}
