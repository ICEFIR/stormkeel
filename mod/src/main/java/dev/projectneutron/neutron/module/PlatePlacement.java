package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.item.NeutronItems;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * The second click: the space and the side that were clicked, the corners that were chosen and the step of the thickness. If the click was on
 * a plate, also that one: the space that keeps it and its number, else 0. Without corners that plate is to grow to this step. The server asks
 * everything again before it builds; only a free line of sight it does not ask for, as the game does not for blocks.
 */
public record PlatePlacement(BlockPos at, Direction side, Vector3d[] corners, int step, BlockPos keeper, int number) implements CustomPacketPayload {
    /** Blocks whose picture a plate can have; the one in the other hand is taken. */
    public static final TagKey<Block> MATERIALS = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "plate_materials"));
    /** So far from the eye a corner may be. */
    public static final double FAR = 40;
    private static final Vector3d[] NONE = {};

    public static final Type<PlatePlacement> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "plate_placement"));
    public static final StreamCodec<ByteBuf, PlatePlacement> CODEC = StreamCodec.of((buf, plate) -> {
        buf.writeLong(plate.at.asLong()).writeByte(plate.side.get3DDataValue()).writeByte(plate.step).writeLong(plate.keeper.asLong()).writeInt(plate.number).writeByte(plate.corners.length);
        for (Vector3d c : plate.corners) {
            buf.writeDouble(c.x).writeDouble(c.y).writeDouble(c.z);
        }
    }, buf -> {
        BlockPos at = BlockPos.of(buf.readLong());
        Direction side = Direction.from3DDataValue(buf.readByte());
        int step = Math.clamp(buf.readByte(), 0, Plate.STEPS.length - 1);
        BlockPos keeper = BlockPos.of(buf.readLong());
        int number = buf.readInt();
        Vector3d[] corners = new Vector3d[Math.clamp(buf.readByte(), 0, 4)];
        for (int i = 0; i < corners.length; i++) {
            corners[i] = new Vector3d(buf.readDouble(), buf.readDouble(), buf.readDouble());
        }
        return new PlatePlacement(at, side, corners, step, keeper, number);
    });

    /** For a plate that stands to become one step thicker. */
    public static PlatePlacement growth(BlockPos at, Direction side, Plates.Kept kept) {
        return new PlatePlacement(at, side, NONE, kept.plate().step() + 1, kept.keeper(), kept.plate().id);
    }

    @Override
    public Type<PlatePlacement> type() {
        return TYPE;
    }

    /** The block in the other hand if a plate can look like it, else riveted iron. */
    public static BlockState material(Player player) {
        BlockState held = player.getOffhandItem().getItem() instanceof BlockItem item ? item.getBlock().defaultBlockState() : null;
        return held != null && held.is(MATERIALS) ? held : BuildingBlocks.RIVETED_IRON.get().defaultBlockState();
    }

    /**
     * The one question that both sides ask: why this player cannot build this plate, or nothing. `at` is a space of the ship or the ground
     * that it is for, and everything is asked about that one.
     */
    public static @Nullable Plates.Refusal refusal(Player player, BlockPos at, Plate plate, @Nullable Plates.Kept old) {
        Level level = player.level();
        Vec3 eye = SubLevelAdapter.asSeenFrom(level, at, player.getEyePosition());
        for (Vector3d c : plate.inner) {
            if (!c.isFinite() || !(eye.distanceToSqr(c.x, c.y, c.z) <= FAR * FAR)) {
                return Plates.Refusal.of("too_far");
            }
        }
        Plates.Refusal refusal = Plates.refusal(new LevelSite(level), at, plate, old);
        if (refusal == null && !plate.fills().keySet().stream().allMatch(space -> level.mayInteract(player, space))) {
            return Plates.Refusal.of("protected");
        }
        int cost = cost(plate, old), have = player.getInventory().countItem(NeutronItems.ARMOR_PLATE.get());
        return refusal == null && !player.isCreative() && have < cost ? Plates.Refusal.of("not_enough", have, cost) : refusal;
    }

    /** The plates it takes; for one that grows only those that are added. */
    private static int cost(Plate plate, @Nullable Plates.Kept old) {
        return plate.items() - (old == null ? 0 : old.plate().items());
    }

    /** What the server does with it. */
    public void handle(Player player) {
        Plates.Refusal refusal = build(player);
        if (refusal != null) {
            player.displayClientMessage(refusal.why(), true);
        }
    }

    private @Nullable Plates.Refusal build(Player player) {
        if (!player.getMainHandItem().is(NeutronItems.ARMOR_PLATE.get()) || !player.mayBuild() || player.isSpectator()) {
            return Plates.Refusal.of("no_plates");
        }
        Level level = player.level();
        LevelSite site = new LevelSite(level);
        double reach = Plates.REACH + 1;   // the server is a moment behind
        Vec3 eye = level.isLoaded(at) ? SubLevelAdapter.asSeenFrom(level, at, player.getEyePosition()) : null;
        if (eye == null || site.state(at, at).isAir() || new AABB(at).distanceToSqr(eye) > reach * reach) {
            return Plates.Refusal.of("too_far");
        }
        Plates.Kept clicked = number == 0 ? null : Plates.kept(site, at, keeper, number);
        if (number != 0 && (clicked == null || clicked.plate().around().distanceToSqr(eye) > reach * reach)) {
            return Plates.Refusal.of("gone");
        }
        if (Wing.busy(site) instanceof Wing.Refusal busy) {
            return new Plates.Refusal(busy.why(), null);
        }
        Plates.Kept grows = corners.length == 0 ? clicked : null;
        Plate plate;
        if (grows != null) {
            if (step != grows.plate().step() + 1) {
                return Plates.Refusal.of("no_thinner");
            }
            plate = grows.plate().thicker(step);
        } else if (corners.length < 3) {
            return Plates.Refusal.of("too_small");
        } else {
            plate = new Plate(level.random.nextInt() | Integer.MIN_VALUE, corners, Plate.STEPS[step], material(player));
        }
        Plates.Refusal refusal = refusal(player, at, plate, grows);
        if (refusal != null) {
            return refusal;
        }
        if (grows == null && !(clicked != null ? Plates.holdsAnEnd(plate, clicked.plate()) : Plates.holdsAnEnd(site, at, plate, at))) {
            return Plates.Refusal.of("elsewhere");
        }
        List<BlockSnapshot> before = plate.fills().keySet().stream().filter(space -> site.at(at, space) != null).map(space -> BlockSnapshot.create(level.dimension(), level, space)).toList();
        refusal = Plates.set(site, at, plate, grows);
        if (refusal != null) {
            return refusal;
        }
        if (EventHooks.onMultiBlockPlace(player, before, side)) {   // another mod protects one of the spaces
            if (grows == null) {
                before.stream().filter(space -> Plates.kept(site, at, space.getPos(), plate.id) != null).findFirst().ifPresent(space -> Plates.takeAway(level, new Plates.Kept(space.getPos(), plate), false));
            } else {
                Plates.set(site, at, grows.plate(), new Plates.Kept(grows.keeper(), plate));
            }
            return Plates.Refusal.of("protected");
        }
        if (!player.isCreative()) {
            player.getInventory().clearOrCountMatchingItems(item -> item.is(NeutronItems.ARMOR_PLATE.get()), cost(plate, grows), player.inventoryMenu.getCraftSlots());
        }
        level.playSound(null, BlockPos.containing(plate.inner[0].x, plate.inner[0].y, plate.inner[0].z), SoundEvents.NETHERITE_BLOCK_PLACE, SoundSource.BLOCKS, 1, 1.05f - 0.15f * step);
        return null;
    }
}
