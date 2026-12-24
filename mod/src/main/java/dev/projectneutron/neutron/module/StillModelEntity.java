package dev.projectneutron.neutron.module;

import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.block.NeutronBlocks;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.Logger;

/**
 * Says which still models stand where: `models: [{file, shape, at: [x, y, z], turn: [x, y, z, w]}, ...]`. `at` counts from the corner of
 * this block with everything pointing north; `turn` may be missing. The client writes their faces into the chunk sections they lie in.
 */
public final class StillModelEntity extends BlockEntity {
    private static final Logger LOG = LogUtils.getLogger();

    /** One shape of a mesh file, and the way from its origin to the corner of the block that names it. */
    public record Placed(ResourceLocation file, String shape, Vector3f at, Quaternionf turn) {
        Matrix4f way() {
            return new Matrix4f().translation(at).rotate(turn);
        }
    }

    /** What the client does when one has come, changed or gone. */
    public static Consumer<StillModelEntity> changed = one -> {};

    private List<Placed> models = List.of();

    public StillModelEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.STILL_MODEL_ENTITY.get(), pos, state);
    }

    public List<Placed> models() {
        return models;
    }

    /** The way of one of them to the corner of this block, as this block is turned. */
    public Matrix4f way(Placed one) {
        float turn = (float) Math.toRadians(180 - getBlockState().getValue(StillModelBlock.FACING).toYRot());
        return new Matrix4f().translation(0.5f, 0.5f, 0.5f).rotateY(turn).translate(-0.5f, -0.5f, -0.5f).mul(one.way());
    }

    private void tell() {
        if (level != null && level.isClientSide) {
            changed.accept(this);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        List<Placed> read = new ArrayList<>();
        ListTag all = tag.getList("models", Tag.TAG_COMPOUND);
        if (all.size() > StillLimits.MODELS) {
            LOG.error("the unseen block at {} names {} still models, more than {}: it shows none", worldPosition.toShortString(), all.size(), StillLimits.MODELS);
            all = new ListTag();
        }
        for (Tag each : all) {
            CompoundTag one = (CompoundTag) each;
            ResourceLocation file = ResourceLocation.tryParse(one.getString("file"));
            float[] at = floats(one, "at", 3), turn = one.contains("turn") ? floats(one, "turn", 4) : new float[] {0, 0, 0, 1};
            if (file == null || at == null || turn == null || Math.max(Math.abs(at[0]), Math.max(Math.abs(at[1]), Math.abs(at[2]))) > StillLimits.FAR) {
                continue;
            }
            Quaternionf way = new Quaternionf(turn[0], turn[1], turn[2], turn[3]);
            float square = way.lengthSquared();
            if (square > 1e-6f && Float.isFinite(square)) {
                read.add(new Placed(file, one.getString("shape"), new Vector3f(at), way.normalize()));
            }
        }
        models = List.copyOf(read);
        tell();
    }

    private static float[] floats(CompoundTag tag, String key, int count) {
        ListTag list = tag.getList(key, Tag.TAG_FLOAT);
        if (list.size() != count) {
            return null;
        }
        float[] out = new float[count];
        for (int i = 0; i < count; i++) {
            out[i] = list.getFloat(i);
            if (!Float.isFinite(out[i])) {
                return null;
            }
        }
        return out;
    }

    private static ListTag list(float... values) {
        ListTag out = new ListTag();
        for (float v : values) {
            out.add(FloatTag.valueOf(v));
        }
        return out;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag all = new ListTag();
        for (Placed one : models) {
            CompoundTag t = new CompoundTag();
            t.putString("file", one.file.toString());
            t.putString("shape", one.shape);
            t.put("at", list(one.at.x, one.at.y, one.at.z));
            t.put("turn", list(one.turn.x, one.turn.y, one.turn.z, one.turn.w));
            all.add(t);
        }
        tag.put("models", all);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        tell();
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        tell();
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
