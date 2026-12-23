package dev.projectneutron.ships.mixin;

import com.simibubi.create.foundation.networking.BlockEntityConfigurationPacket;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets the server check which block a machine setting is for before it is applied. */
@Mixin(value = BlockEntityConfigurationPacket.class, remap = false)
public interface BlockEntityConfigurationPacketAccessor {
    @Accessor("pos")
    BlockPos neutron$pos();
}
