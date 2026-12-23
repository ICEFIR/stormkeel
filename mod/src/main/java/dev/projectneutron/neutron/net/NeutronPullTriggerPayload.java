package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** A player at a gun wants to fire. Which gun, where it points and whether it can, the server knows itself. */
public record NeutronPullTriggerPayload() implements CustomPacketPayload {
    public static final NeutronPullTriggerPayload INSTANCE = new NeutronPullTriggerPayload();
    public static final CustomPacketPayload.Type<NeutronPullTriggerPayload> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "pull_trigger"));
    public static final StreamCodec<ByteBuf, NeutronPullTriggerPayload> STREAM_CODEC = StreamCodec.unit(INSTANCE);

    @Override
    public Type<NeutronPullTriggerPayload> type() {
        return TYPE;
    }
}
