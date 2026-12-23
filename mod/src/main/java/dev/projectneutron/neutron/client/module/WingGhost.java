package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.simibubi.create.AllItems;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.module.BodyOwner;
import dev.projectneutron.neutron.module.ModuleBodyEntity;
import dev.projectneutron.neutron.module.ModuleFootBlock;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.ModulePartBlock;
import dev.projectneutron.neutron.module.Wing;
import dev.projectneutron.neutron.module.Wing.Refusal;
import dev.projectneutron.neutron.module.WingShape;
import dev.projectneutron.neutron.module.WingShape.Pose;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * What the next click would do to a wing, seen before it is done: a new drum, the next row or tip, or the wing as the wrench would set
 * it, with the space the blades sweep. If the click would be refused its lines are broken, a cross marks what is in the way, and
 * the reason stands above the hotbar. It speaks for place, room, owner and the state of the wing. That the server has too much to do in
 * this moment it does not know: then the click is refused, and nothing is used up.
 */
public final class WingGhost {
    private static final int ARC = 12;   // lines from shut to open

    private static final int SAY_AGAIN = 40;   // ticks between two reminders, so that the answer to a click can be read
    private static final RenderType PIECES = RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS);

    /** The last question and its answer: whether there is room is looked up once a tick, not once a frame. */
    private static List<Object> asked = List.of();
    private static WeakReference<Object> askedOf = new WeakReference<>(null);
    private static @Nullable Refusal answer;
    private static @Nullable Component said;
    private static long saidAt;

    private WingGhost() {}

    /** `of`: the wing or level the question is about; another one at the same place has its own answer. */
    private static @Nullable Refusal ask(Sight sight, Object of, List<Object> about, Supplier<@Nullable Refusal> question) {
        List<Object> now = List.of(sight.level().getGameTime(), about);
        if (askedOf.get() != of || !now.equals(asked)) {
            answer = question.get();
            asked = now;
            askedOf = new WeakReference<>(of);
        }
        return answer;
    }

    public static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        asked = List.of();
        askedOf = new WeakReference<>(null);
        answer = null;
        said = null;
    }

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || mc.player == null || mc.options.hideGui || !(Sight.now() instanceof Sight sight)) {
            return;
        }
        ItemStack held = mc.player.getMainHandItem();
        boolean sneaks = mc.player.isSecondaryUseActive();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        PoseStack pose = event.getPoseStack();
        Refusal refusal;
        pose.pushPose();
        if (AllItems.WRENCH.isIn(held) && struck(sight) instanceof ModuleFootEntity foot) {
            Pose next = foot.wing().turned(sight.hit().getDirection(), sneaks);
            refusal = ask(sight, foot, List.of(foot.wing().heard(), next), () -> foot.wing().refuses(next));
            stand(sight, foot.getBlockPos(), event, pose);
            wing(foot, next, refusal, pose, buffers);
        } else if (!sneaks && held.getItem() instanceof BlockItem item && item.getBlock() instanceof ModulePartBlock part && struck(sight) instanceof ModuleFootEntity foot) {   // who sneaks uses the item, not the block
            boolean lower = foot.wing().lower(sight.hit().getLocation());
            refusal = ask(sight, foot, List.of(foot.wing().heard(), part, lower), () -> foot.wing().refuses(part.defaultBlockState(), lower));
            stand(sight, foot.getBlockPos(), event, pose);
            row(foot, part.defaultBlockState(), lower, refusal, pose, buffers);
        } else if (held.getItem() instanceof BlockItem item && item.getBlock() instanceof ModuleFootBlock foot) {
            BlockPlaceContext click = new BlockPlaceContext(sight.level(), mc.player, InteractionHand.MAIN_HAND, held, sight.hit());
            BlockPos at = click.getClickedPos();
            int roll = ModuleFootBlock.roll(click.getClickedFace(), mc.player);
            refusal = ask(sight, sight.level(), List.of(at, click.getClickedFace(), roll), () -> foot.refuses(click));
            stand(sight, at, event, pose);
            Quaternionf turn = new Quaternionf(WingShape.frame(click.getClickedFace(), roll));
            piece(WingRenderer.DRUM, turn, new Vector3f(), refusal, pose, buffers);
            if (refusal != null) {
                outline(turn, refusal, pose, buffers.getBuffer(RenderType.lines()));
            }
        } else {
            said = null;
            pose.popPose();
            return;
        }
        long now = sight.level().getGameTime();
        if (refusal == null) {
            said = null;
        } else {
            if (!refusal.why().equals(said) || now >= saidAt + SAY_AGAIN) {
                mc.gui.setOverlayMessage(refusal.why(), false);
                said = refusal.why();
                saidAt = now;
            }
            if (refusal.where() != null) {
                cross(refusal.where(), pose, buffers.getBuffer(RenderType.lines()));
            }
        }
        pose.popPose();
        buffers.endBatch(PIECES);
        buffers.endBatch(RenderType.lines());
    }

    /** Whose wing a click would reach, as the block itself answers it. */
    private static @Nullable BodyOwner struck(Sight sight) {
        BlockEntity there = sight.level().getBlockEntity(sight.hit().getBlockPos());
        return there instanceof ModuleBodyEntity body ? body.struck(Minecraft.getInstance().player, sight.hit()) : there instanceof BodyOwner owner ? owner : null;
    }

    /** The square a drum needs on the hull. */
    private static void outline(Quaternionf turn, Refusal refusal, PoseStack pose, VertexConsumer out) {
        float[][] corners = {{-2.5f, -2.5f}, {2.5f, -2.5f}, {2.5f, 2.5f}, {-2.5f, 2.5f}};
        for (int i = 0; i < 4; i++) {
            float[] a = corners[i], b = corners[(i + 1) % 4];
            line(new Vector3d(turn.transform(new Vector3f(a[0], a[1], -0.45f))).add(0.5, 0.5, 0.5), new Vector3d(turn.transform(new Vector3f(b[0], b[1], -0.45f))).add(0.5, 0.5, 0.5), refusal, pose, out);
        }
    }

    /** Moves the pose to the lower corner of a block, wherever its ship is. */
    private static void stand(Sight sight, BlockPos at, RenderLevelStageEvent event, PoseStack pose) {
        SubLevelAdapter.View view = SubLevelAdapter.viewOf(sight.level(), at);
        Vec3 from = view.corner().subtract(event.getCamera().getPosition());
        pose.translate(from.x, from.y, from.z);
        pose.mulPose(new Quaternionf(view.turn()));
    }

    private static void wing(ModuleFootEntity foot, Pose next, @Nullable Refusal refusal, PoseStack pose, MultiBufferSource buffers) {
        if (next.roll() != foot.wing().pose().roll()) {
            piece(WingRenderer.DRUM, new Quaternionf(WingShape.frame(foot.wing().out(), next.roll())), new Vector3f(), refusal, pose, buffers);
        }
        for (boolean lower : new boolean[] {false, true}) {
            int rows = foot.wing().rows(lower);
            if (rows > 0) {
                piece(WingRenderer.blade(rows, foot.wing().tip(lower)), new Quaternionf(WingShape.turn(foot.wing().out(), next, lower, foot.wing().opened(0))), new Vector3f(WingShape.hinge(foot.wing().out(), next, lower).get(new Vector3f())), refusal, pose, buffers);
                sweep(foot, next, lower, rows + (foot.wing().tip(lower) ? 1 : 0), refusal, pose, buffers.getBuffer(RenderType.lines()));
            }
        }
    }

    private static void row(ModuleFootEntity foot, BlockState part, boolean lower, @Nullable Refusal refusal, PoseStack pose, MultiBufferSource buffers) {
        int rows = foot.wing().rows(lower) + (foot.wing().tip(lower) ? 1 : 0);   // beyond a tip as well: there it is refused
        Quaternionf turn = new Quaternionf(WingShape.turn(foot.wing().out(), foot.wing().pose(), lower, foot.wing().opened(0)));
        piece(WingRenderer.lastRow(rows, part.is(NeutronBlocks.FIORWING_TIP.get())), turn, WingShape.hinge(foot.wing().out(), foot.wing().pose(), lower).get(new Vector3f()), refusal, pose, buffers);
        sweep(foot, foot.wing().pose(), lower, rows + 1, refusal, pose, buffers.getBuffer(RenderType.lines()));
    }

    /** `at`: where the piece turns, from the middle of the foot. */
    private static void piece(WingMesh mesh, Quaternionf turn, Vector3f at, @Nullable Refusal refusal, PoseStack pose, MultiBufferSource buffers) {
        pose.pushPose();
        pose.translate(0.5f + at.x, 0.5f + at.y, 0.5f + at.z);
        pose.mulPose(turn);
        pose.scale(1.004f, 1.004f, 1.004f);   // just outside what is there now
        float[] tint = refusal == null ? new float[] {0.75f, 0.95f, 1, 0.5f} : new float[] {1, 0.45f, 0.35f, 0.5f};
        WingRenderer.draw(mesh, turn, 1, LightTexture.FULL_BRIGHT, pose, buffers.getBuffer(PIECES), false, tint, WingRenderer::sprite);
        pose.popPose();
    }

    /** The way of the blade's end from shut to open, and its two outer edges at both ends of that way. */
    private static void sweep(ModuleFootEntity foot, Pose next, boolean lower, int rows, @Nullable Refusal refusal, PoseStack pose, VertexConsumer out) {
        Vector3d hinge = WingShape.hinge(foot.wing().out(), next, lower).add(0.5, 0.5, 0.5);
        for (int side = -1; side <= 1; side += 2) {
            Vector3d tip = new Vector3d(side * WingShape.half(rows), rows + 0.5, 0), root = new Vector3d(side * WingShape.half(1), 0.5, 0), last = null;
            for (int i = 0; i <= ARC; i++) {
                Vector3d now = WingShape.turn(foot.wing().out(), next, lower, (double) i / ARC).transform(new Vector3d(tip)).add(hinge);
                if (last != null) {
                    line(last, now, refusal, pose, out);
                }
                if (i == 0 || i == ARC) {
                    line(WingShape.turn(foot.wing().out(), next, lower, (double) i / ARC).transform(new Vector3d(root)).add(hinge), now, refusal, pose, out);
                }
                last = now;
            }
        }
    }

    /** Whole if the click would work, broken into dashes if not. */
    private static void line(Vector3d a, Vector3d b, @Nullable Refusal refusal, PoseStack pose, VertexConsumer out) {
        int parts = refusal == null ? 1 : Math.max(1, (int) Math.round(a.distance(b) / 0.4));
        Vector3f way = new Vector3d(b).sub(a).normalize().get(new Vector3f());
        for (int i = 0; i < parts; i++) {
            for (double t : new double[] {(double) i / parts, (i + (refusal == null ? 1 : 0.5)) / parts}) {
                Vector3d at = new Vector3d(a).lerp(b, t);
                out.addVertex(pose.last(), (float) at.x, (float) at.y, (float) at.z).setColor(refusal == null ? 0xE0C8F0FF : 0xFFFF6A40).setNormal(pose.last(), way.x, way.y, way.z);
            }
        }
    }

    private static void cross(BlockPos at, PoseStack pose, VertexConsumer out) {
        LevelRenderer.renderLineBox(pose, out, new AABB(at).inflate(0.02), 1, 0.4f, 0.2f, 1);
        for (int i = 0; i < 4; i++) {
            Vector3f way = new Vector3f((i & 1) == 0 ? 1 : -1, (i & 2) == 0 ? 1 : -1, 1), from = new Vector3f(at.getX() + 0.5f, at.getY() + 0.5f, at.getZ() + 0.5f).sub(way.x / 2, way.y / 2, 0.5f);
            Vector3f normal = new Vector3f(way).normalize();
            for (float t : List.of(0f, 1f)) {
                out.addVertex(pose.last(), from.x + way.x * t, from.y + way.y * t, from.z + t).setColor(1, 0.4f, 0.2f, 1).setNormal(pose.last(), normal.x, normal.y, normal.z);
            }
        }
    }
}
