package dev.projectneutron.neutron.client.plate;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.projectneutron.neutron.module.Part;
import dev.projectneutron.neutron.module.Plate;
import dev.projectneutron.neutron.module.PlatePlacement;
import dev.projectneutron.neutron.module.PlateSpan;
import dev.projectneutron.neutron.module.PlateSpan.Kind;
import dev.projectneutron.neutron.module.PlateSpan.Snap;
import dev.projectneutron.neutron.module.Plates;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * Setting plates with the mouse. Use sets the first point and then builds; sneak and use, or a hit, cancels. With sprint held two clicks give an
 * edge instead of a point. The wheel changes the width; with sneak it turns the plate about its length, with sprint it changes the thickness.
 * Sprint and use on a plate that stands makes it one step thicker.
 */
public final class PlateClicks {
    /** The space that was clicked first, in which world and on which ship, if any: both points belong to the same one. */
    private record Start(Level world, BlockPos at, @Nullable UUID ship) {
        /** Not after joining another world, nor when another ship lies where the first one was. */
        boolean stillThere(@Nullable Level now) {
            return now == world && Objects.equals(ship, SubLevelAdapter.shipAt(world, at));
        }
    }

    private static @Nullable Start start;
    private static @Nullable Snap from;
    private static @Nullable Snap pending;
    private static double width = 4;
    private static int turn;
    private static int step = Plate.NORMAL;

    private PlateClicks() {}

    private static boolean active() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.level != null && mc.screen == null && mc.player.getMainHandItem().is(NeutronItems.ARMOR_PLATE.get());
    }

    // --- Aiming --------------------------------------------------------------------------------------

    /** What the crosshair is on, in the places of the ship or the ground it belongs to. */
    private record Aim(@Nullable Snap snap, Plates.@Nullable Kept plate, BlockPos at, Direction side) {}

    private static @Nullable Aim aim(LocalPlayer player) {
        Level level = player.level();
        Vec3 eye = player.getEyePosition(), end = eye.add(player.getViewVector(1).scale(Plates.REACH));
        BlockHitResult hit = SubLevelAdapter.look(player, eye, end);
        if (hit.getType() == HitResult.Type.MISS) {
            return null;
        }
        BlockPos pos = hit.getBlockPos();
        Vec3 from = SubLevelAdapter.asSeenFrom(level, pos, eye), to = SubLevelAdapter.asSeenFrom(level, pos, end);
        BlockState state = SubLevelAdapter.getNeighborState(level, pos, pos);
        BlockHitResult near = state.is(NeutronBlocks.MODULE_BODY.get()) ? null : state.getShape(level, pos).clip(from, to, pos);
        if (Plates.hit(player, pos, hit) instanceof Part part && part.number() >= 0) {
            return null;   // a wing is before whatever lies behind it
        }
        Plates.Seen seen = Plates.seen(level, pos, from, to);
        if (seen != null && (near == null || seen.hit().at().distanceToSqr(from) <= near.getLocation().distanceToSqr(from) + 0.01)) {
            return new Aim(plateSnap(seen.kept().plate(), v(seen.hit().at()), v(seen.hit().normal())), seen.kept(), pos, hit.getDirection());
        }
        return near == null ? null : new Aim(blockSnap(level, near), null, pos, near.getDirection());
    }

    private static Vector3d v(Vec3 p) {
        return new Vector3d(p.x, p.y, p.z);
    }

    private static Snap blockSnap(Level level, BlockHitResult hit) {
        BlockPos pos = hit.getBlockPos();
        AABB box = SubLevelAdapter.getNeighborState(level, pos, pos).getShape(level, pos).bounds().move(pos);
        Direction face = hit.getDirection();
        Vector3d at = v(hit.getLocation()), middle = v(box.getCenter()), half = new Vector3d(box.getXsize() / 2, box.getYsize() / 2, box.getZsize() / 2);
        Vector3d out = new Vector3d(face.getStepX(), face.getStepY(), face.getStepZ());
        int f = face.getAxis().ordinal(), a = (f + 1) % 3, b = (f + 2) % 3;
        double[] near = {(at.get(a) - middle.get(a)) / half.get(a), (at.get(b) - middle.get(b)) / half.get(b)};
        int sa = Math.abs(near[0]) < 0.5 ? 0 : near[0] > 0 ? 1 : -1, sb = Math.abs(near[1]) < 0.5 ? 0 : near[1] > 0 ? 1 : -1;
        Vector3d point = new Vector3d(middle).add(new Vector3d(half).mul(out));
        point.setComponent(a, middle.get(a) + sa * half.get(a));
        point.setComponent(b, middle.get(b) + sb * half.get(b));
        if (sa == 0 && sb == 0) {
            return new Snap(Kind.FACE, point, out, null, null);
        }
        Vector3d edge = new Vector3d();
        if (sa != 0 && sb != 0) {   // a corner: along the edge that the aim leans to, into the block
            boolean alongA = Math.abs(near[0]) < Math.abs(near[1]);
            edge.setComponent(alongA ? a : b, alongA ? -sa : -sb);
            return new Snap(Kind.CORNER, point, out, edge, null);
        }
        edge.setComponent(sa == 0 ? a : b, 1);
        return new Snap(Kind.EDGE, point, out, edge, null);
    }

    private static Snap plateSnap(Plate plate, Vector3d at, Vector3d out) {
        Snap best = null;
        double nearest = 1e9;
        int n = plate.inner.length;
        for (int i = 0; i < n; i++) {
            Vector3d a = plate.inner[i], b = plate.inner[(i + 1) % n], top = new Vector3d(plate.outer[i]).lerp(plate.outer[(i + 1) % n], 0.5);
            double edge = Math.min(top.distance(at), new Vector3d(a).lerp(b, 0.5).distance(at)) - 0.35 * a.distance(b), corner = plate.outer[i].distance(at);
            if (edge < nearest) {
                nearest = edge;
                best = Snap.whole(a, b, out);
            }
            if (corner < 0.6 && corner - 1e3 < nearest) {
                nearest = corner - 1e3;
                best = new Snap(Kind.CORNER, new Vector3d(a), out, new Vector3d(b).sub(a).normalize(), null);
            }
        }
        return best;
    }

    // --- Clicking ------------------------------------------------------------------------------------

    public static void click(InputEvent.InteractionKeyMappingTriggered event) {
        if (!active()) {
            return;
        }
        if (event.isAttack()) {
            if (from != null || pending != null) {
                cancel();
                event.setCanceled(true);
                event.setSwingHand(false);
            }
        } else if (event.isUseItem()) {
            event.setCanceled(true);
            event.setSwingHand(false);
            Minecraft mc = Minecraft.getInstance();
            if (mc.player.isShiftKeyDown()) {
                cancel();
            } else {
                use(mc.player, mc.options.keySprint.isDown());
            }
        }
    }

    private static void use(LocalPlayer player, boolean edge) {
        Aim aim = aim(player);
        if (aim == null) {
            return;
        }
        if (start != null && !start.stillThere(player.level())) {
            forget();
        }
        if (edge && from == null && pending == null && aim.plate() != null) {
            grow(player, aim);
            return;
        }
        if (from == null && pending == null) {
            start = new Start(player.level(), aim.at(), SubLevelAdapter.shipAt(player.level(), aim.at()));
        } else if (SubLevelAdapter.getNeighborState(player.level(), start.at(), aim.at()).is(Blocks.VOID_AIR)) {
            say(player, Component.translatable("neutron.plate.other_ship").withStyle(ChatFormatting.RED));
            return;
        }
        Snap aimed = aim.snap(), half = pending;
        if (pending != null) {
            aimed = Snap.whole(pending.at(), aimed.at(), new Vector3d(pending.out()).add(aimed.out()));
            pending = null;
        } else if (edge) {
            pending = aimed;
            say(player, Component.translatable("neutron.plate.edge"));
            return;
        }
        if (from == null) {
            from = aimed;
            turn = 0;
            settings(player);
            return;
        }
        Vector3d eye = v(SubLevelAdapter.asSeenFrom(player.level(), start.at(), player.getEyePosition()));
        Vector3d[] corners = PlateSpan.between(from, aimed, width, turn, eye);
        if (corners == null) {
            pending = half;
            say(player, Component.translatable("neutron.plate.too_small").withStyle(ChatFormatting.RED));
            return;
        }
        Plates.Refusal refusal = PlatePlacement.refusal(player, aim.at(), new Plate(-1, corners, Plate.STEPS[step], PlatePlacement.material(player)), null);
        if (refusal == null) {
            PacketDistributor.sendToServer(new PlatePlacement(aim.at(), aim.side(), corners, step, aim.plate() == null ? BlockPos.ZERO : aim.plate().keeper(), aim.plate() == null ? 0 : aim.plate().plate().id));
            forget();
        } else {
            pending = half;   // refused: what was chosen so far stays
            say(player, refusal.why().copy().withStyle(ChatFormatting.RED));
        }
    }

    private static void grow(LocalPlayer player, Aim aim) {
        Plates.Kept kept = aim.plate();
        int next = kept.plate().step() + 1;
        if (next >= Plate.STEPS.length) {
            say(player, Component.translatable("neutron.plate.thickest").withStyle(ChatFormatting.RED));
            return;
        }
        Plate thicker = kept.plate().thicker(next);
        Plates.Refusal refusal = PlatePlacement.refusal(player, aim.at(), thicker, kept);
        if (refusal == null) {
            PacketDistributor.sendToServer(PlatePlacement.growth(aim.at(), aim.side(), kept));
            say(player, thickness(next));
        } else {
            say(player, refusal.why().copy().withStyle(ChatFormatting.RED));
        }
    }

    private static void cancel() {
        if (from != null || pending != null) {
            say(Minecraft.getInstance().player, Component.translatable("neutron.plate.cancelled"));
        }
        forget();
    }

    private static void forget() {
        from = null;
        pending = null;
        start = null;   // holds on to a world
    }

    public static void wheel(InputEvent.MouseScrollingEvent event) {
        if (!active() || from == null && pending == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        int by = event.getScrollDeltaY() > 0 ? 1 : -1;
        if (mc.options.keySprint.isDown()) {
            step = Math.clamp(step + by, 0, Plate.STEPS.length - 1);
        } else if (mc.player.isShiftKeyDown()) {
            turn = Math.floorMod(turn + 15 * by, 360);
        } else {
            width = Math.clamp(width + 0.5 * by, 0.5, Plates.WIDEST);
        }
        event.setCanceled(true);
        settings(mc.player);
    }

    /** Points belong to one level and one place: whoever puts the plates away or goes far begins anew. */
    public static void tick(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        if (from == null && pending == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Vector3d at = (from != null ? from : pending).at();
        if (mc.player == null || !start.stillThere(mc.level) || !mc.player.getMainHandItem().is(NeutronItems.ARMOR_PLATE.get())
            || SubLevelAdapter.asSeenFrom(mc.level, start.at(), mc.player.getEyePosition()).distanceToSqr(at.x, at.y, at.z) > PlatePlacement.FAR * PlatePlacement.FAR) {
            forget();
        }
    }

    private static Component thickness(int step) {
        return Component.translatable("neutron.plate.thickness." + step);
    }

    private static void settings(LocalPlayer player) {
        say(player, Component.translatable("neutron.plate.settings", width == Math.rint(width) ? String.valueOf((int) width) : String.valueOf(width), turn, thickness(step)));
    }

    private static void say(LocalPlayer player, Component text) {
        player.displayClientMessage(text, true);
    }
}
