package dev.projectneutron.neutron.block;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.StringRepresentable;

/** Whose craft a shield projector is. It decides how the shield looks, and dwarves raise one with flat faces round a ship instead of an oval. */
public enum ShieldPeople implements StringRepresentable {
    PLAIN("plain"), FAE("fae"), HUMAN("human"), DWARF("dwarf");

    public static final StringRepresentable.EnumCodec<ShieldPeople> CODEC = StringRepresentable.fromEnum(ShieldPeople::values);
    public static final StreamCodec<ByteBuf, ShieldPeople> STREAM_CODEC = ByteBufCodecs.BYTE.map(b -> of(b), p -> (byte) p.ordinal());

    private final String name;

    ShieldPeople(String name) {
        this.name = name;
    }

    /** Plain for a number that nobody has. */
    public static ShieldPeople of(int ordinal) {
        return ordinal >= 0 && ordinal < values().length ? values()[ordinal] : PLAIN;
    }

    @Override
    public String getSerializedName() {
        return name;
    }
}
