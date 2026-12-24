package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;

/** A branch of blossoms that hangs from a ceiling, as long as one likes; it joins only others of its sort, not lanterns. */
public class HangingBranchBlock extends HangingLanternBlock {
    private static final MapCodec<HangingBranchBlock> CODEC = simpleCodec(HangingBranchBlock::new);

    HangingBranchBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<HangingBranchBlock> codec() {
        return CODEC;
    }
}
