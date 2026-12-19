package dev.projectneutron.neutron.lab;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * Premade playable airship & drydock blueprint assembler for the in-game Neutron Test Lab
 * (`/neutron lab`, `/neutron spawn <preset>`) and automated end-to-end `GameTest` journeys.
 *
 * Pre-validates the full footprint against loaded chunks, world height, world border, and player
 * interaction permissions (`mayInteract`), skips indestructible blocks (`destroySpeed < 0`) via
 * `SubLevelAdapter` (D-001), and only registers 3D shield domes / drydock holograms when block
 * placement actually succeeds.
 */
public final class PremadeShipBlueprints {

    public enum Preset {
        GUNBOAT_SKIFF("skiff", "Starter Gunboat Skiff (9x5x13)", 4, 4, 12),
        AA_FLAK_DESTROYER("destroyer", "Koldrun AA Flak Destroyer (11x6x19)", 5, 5, 18),
        BEAM_CRUISER("cruiser", "Solaric Beam Cruiser (13x7x25)", 6, 6, 24),
        DRYDOCK_SLIPWAY("drydock", "Blueprint Drydock Repair Slipway (13x9x15)", 6, 8, 14);

        private final String id;
        private final String displayName;
        private final int halfWidthX;
        private final int heightY;
        private final int lengthZ;

        Preset(String id, String displayName, int halfWidthX, int heightY, int lengthZ) {
            this.id = id;
            this.displayName = displayName;
            this.halfWidthX = halfWidthX;
            this.heightY = heightY;
            this.lengthZ = lengthZ;
        }

        public String id() {
            return id;
        }

        public String displayName() {
            return displayName;
        }

        public int halfWidthX() {
            return halfWidthX;
        }

        public int heightY() {
            return heightY;
        }

        public int lengthZ() {
            return lengthZ;
        }

        public static Preset byId(String id) {
            if (id == null) {
                return null;
            }
            for (Preset p : values()) {
                if (p.id.equalsIgnoreCase(id)) {
                    return p;
                }
            }
            return null;
        }
    }

    public record SpawnResult(
        Preset preset,
        BlockPos origin,
        int blocksPlaced,
        int shieldsRegistered,
        int drydocksRegistered,
        @Nullable String abortedReason
    ) {
        public boolean succeeded() {
            return abortedReason == null && blocksPlaced > 0;
        }
    }

    private PremadeShipBlueprints() {}

    public static SpawnResult spawn(ServerLevel level, BlockPos requestedOrigin, Preset preset, int empireStyle) {
        return spawn(level, requestedOrigin, preset, empireStyle, null);
    }

    public static SpawnResult spawn(
        ServerLevel level,
        BlockPos requestedOrigin,
        Preset preset,
        int empireStyle,
        @Nullable ServerPlayer actor
    ) {
        int clampedY = Math.max(
            level.getMinBuildHeight() + 2,
            Math.min(level.getMaxBuildHeight() - preset.heightY() - 2, requestedOrigin.getY())
        );
        BlockPos origin = new BlockPos(requestedOrigin.getX(), clampedY, requestedOrigin.getZ());
        int style = Math.max(0, Math.min(2, empireStyle));

        String validationErr = validateFootprint(level, origin, preset, actor);
        if (validationErr != null) {
            return new SpawnResult(preset, origin, 0, 0, 0, validationErr);
        }

        return switch (preset) {
            case GUNBOAT_SKIFF -> buildSkiff(level, origin, style);
            case AA_FLAK_DESTROYER -> buildDestroyer(level, origin, style);
            case BEAM_CRUISER -> buildCruiser(level, origin, style);
            case DRYDOCK_SLIPWAY -> buildDrydock(level, origin, style);
        };
    }

    private static @Nullable String validateFootprint(
        ServerLevel level,
        BlockPos origin,
        Preset preset,
        @Nullable ServerPlayer actor
    ) {
        int minX = origin.getX() - preset.halfWidthX();
        int maxX = origin.getX() + preset.halfWidthX();
        int minY = origin.getY();
        int maxY = origin.getY() + preset.heightY();
        int minZ = origin.getZ();
        int maxZ = origin.getZ() + preset.lengthZ();

        if (!level.isInWorldBounds(new BlockPos(minX, minY, minZ))
            || !level.isInWorldBounds(new BlockPos(maxX, maxY, maxZ))) {
            return "Blueprint footprint exceeds world vertical bounds.";
        }
        // Check every chunk spanned by the footprint (step by <= 8 blocks + exact edges)
        for (int x = minX; ; x = Math.min(x + 8, maxX)) {
            for (int z = minZ; ; z = Math.min(z + 8, maxZ)) {
                BlockPos sample = new BlockPos(x, minY, z);
                if (!level.isLoaded(sample)) {
                    return "Target chunk at (" + x + ", " + z + ") is not loaded; move closer before spawning.";
                }
                if (!level.getWorldBorder().isWithinBounds(sample)) {
                    return "Blueprint footprint extends outside the world border.";
                }
                if (actor != null && !level.mayInteract(actor, sample)) {
                    return "Blueprint footprint overlaps a protected area.";
                }
                if (z == maxZ) {
                    break;
                }
            }
            if (x == maxX) {
                break;
            }
        }
        return null;
    }

    private static SpawnResult buildSkiff(ServerLevel level, BlockPos origin, int empireStyle) {
        int[] stats = new int[3];
        BlockState hull = hullBlockForEmpire(empireStyle);
        BlockState trim = trimBlockForEmpire(empireStyle);
        BlockState deck = Blocks.SPRUCE_PLANKS.defaultBlockState();

        for (int z = 0; z <= 12; z++) {
            int halfW = (z <= 1 || z >= 11) ? 2 : (z == 2 || z == 10 ? 3 : 4);
            for (int x = -halfW; x <= halfW; x++) {
                boolean rim = (Math.abs(x) == halfW || z == 0 || z == 12);
                place(level, origin.offset(x, 0, z), hull, stats);
                place(level, origin.offset(x, 1, z), rim ? trim : deck, stats);
                if (rim) {
                    place(level, origin.offset(x, 2, z), hull, stats);
                }
            }
        }
        for (int x = -2; x <= 2; x++) {
            for (int z = 9; z <= 11; z++) {
                place(level, origin.offset(x, 2, z), trim, stats);
            }
        }
        place(level, origin.offset(0, 3, 10), Blocks.GLASS.defaultBlockState(), stats);

        place(level, origin.offset(0, 2, 7), NeutronBlocks.ACCELERATOR_BREECH.get().defaultBlockState(), stats);
        for (int c = 4; c <= 6; c++) {
            place(level, origin.offset(0, 2, c), NeutronBlocks.ACCELERATOR_COIL.get().defaultBlockState(), stats);
        }
        place(level, origin.offset(-2, 2, 6), NeutronBlocks.VISCOUS_TURBINE.get().defaultBlockState(), stats);
        place(level, origin.offset(2, 2, 6), NeutronBlocks.KINETIC_FLUX_GENERATOR.get().defaultBlockState(), stats);
        place(level, origin.offset(0, 2, 8), NeutronBlocks.NEUTRON_CRYSTAL_BLOCK.get().defaultBlockState(), stats);
        place(level, origin.offset(0, 3, 9), NeutronBlocks.EMP_TURRET_BASE.get().defaultBlockState(), stats);

        placeShield(level, origin.offset(0, 2, 2), 0, stats);

        NeutronSimManager.getInstance().broadcastDimensionSnapshot(level);
        return new SpawnResult(Preset.GUNBOAT_SKIFF, origin, stats[0], stats[1], stats[2], null);
    }

    private static SpawnResult buildDestroyer(ServerLevel level, BlockPos origin, int empireStyle) {
        int[] stats = new int[3];
        BlockState hull = Blocks.DEEPSLATE_TILES.defaultBlockState();
        BlockState armor = hullBlockForEmpire(empireStyle);
        BlockState trim = Blocks.GOLD_BLOCK.defaultBlockState();
        BlockState deck = Blocks.POLISHED_DEEPSLATE.defaultBlockState();

        for (int z = 0; z <= 18; z++) {
            int halfW = (z <= 2 || z >= 16) ? 2 : (z <= 4 || z >= 14 ? 4 : 5);
            for (int x = -halfW; x <= halfW; x++) {
                boolean rim = (Math.abs(x) == halfW || z == 0 || z == 18);
                place(level, origin.offset(x, 0, z), hull, stats);
                place(level, origin.offset(x, 1, z), rim ? armor : deck, stats);
                if (rim) {
                    place(level, origin.offset(x, 2, z), (z % 3 == 0) ? trim : armor, stats);
                }
            }
        }
        place(level, origin.offset(0, 2, 8), NeutronBlocks.ACCELERATOR_BREECH.get().defaultBlockState(), stats);
        for (int z = 4; z <= 7; z++) {
            place(level, origin.offset(0, 2, z), NeutronBlocks.ACCELERATOR_COIL.get().defaultBlockState(), stats);
        }
        place(level, origin.offset(-3, 2, 9), NeutronBlocks.EMP_TURRET_BASE.get().defaultBlockState(), stats);
        place(level, origin.offset(3, 2, 9), NeutronBlocks.EMP_TURRET_BASE.get().defaultBlockState(), stats);
        place(level, origin.offset(-2, 2, 13), NeutronBlocks.VISCOUS_TURBINE.get().defaultBlockState(), stats);
        place(level, origin.offset(2, 2, 13), NeutronBlocks.VISCOUS_TURBINE.get().defaultBlockState(), stats);
        place(level, origin.offset(-2, 2, 14), NeutronBlocks.KINETIC_FLUX_GENERATOR.get().defaultBlockState(), stats);
        place(level, origin.offset(2, 2, 14), NeutronBlocks.KINETIC_FLUX_GENERATOR.get().defaultBlockState(), stats);
        place(level, origin.offset(0, 2, 13), NeutronBlocks.NEUTRON_CRYSTAL_BLOCK.get().defaultBlockState(), stats);
        place(level, origin.offset(0, 2, 14), NeutronBlocks.NEUTRON_CRYSTAL_BLOCK.get().defaultBlockState(), stats);

        placeShield(level, origin.offset(0, 3, 11), 3, stats);

        NeutronSimManager.getInstance().broadcastDimensionSnapshot(level);
        return new SpawnResult(Preset.AA_FLAK_DESTROYER, origin, stats[0], stats[1], stats[2], null);
    }

    private static SpawnResult buildCruiser(ServerLevel level, BlockPos origin, int empireStyle) {
        int[] stats = new int[3];
        BlockState hull = Blocks.IRON_BLOCK.defaultBlockState();
        BlockState citadel = hullBlockForEmpire(empireStyle);
        BlockState trim = trimBlockForEmpire(empireStyle);
        BlockState deck = Blocks.QUARTZ_BRICKS.defaultBlockState();

        for (int z = 0; z <= 24; z++) {
            int halfW = (z <= 2 || z >= 22) ? 2 : (z <= 5 || z >= 19 ? 4 : 6);
            for (int x = -halfW; x <= halfW; x++) {
                boolean rim = (Math.abs(x) == halfW || z == 0 || z == 24);
                place(level, origin.offset(x, 0, z), citadel, stats);
                place(level, origin.offset(x, 1, z), rim ? hull : deck, stats);
                if (rim) {
                    place(level, origin.offset(x, 2, z), (z % 4 == 0) ? trim : hull, stats);
                }
            }
        }
        place(level, origin.offset(0, 2, 11), NeutronBlocks.ACCELERATOR_BREECH.get().defaultBlockState(), stats);
        for (int z = 5; z <= 10; z++) {
            place(level, origin.offset(0, 2, z), NeutronBlocks.ACCELERATOR_COIL.get().defaultBlockState(), stats);
        }
        for (int z = 14; z <= 16; z++) {
            place(level, origin.offset(0, 2, z), NeutronBlocks.NEUTRON_CRYSTAL_BLOCK.get().defaultBlockState(), stats);
            place(level, origin.offset(-3, 2, z), NeutronBlocks.VISCOUS_TURBINE.get().defaultBlockState(), stats);
            place(level, origin.offset(3, 2, z), NeutronBlocks.KINETIC_FLUX_GENERATOR.get().defaultBlockState(), stats);
        }
        place(level, origin.offset(-4, 2, 8), NeutronBlocks.EMP_TURRET_BASE.get().defaultBlockState(), stats);
        place(level, origin.offset(4, 2, 8), NeutronBlocks.EMP_TURRET_BASE.get().defaultBlockState(), stats);

        placeShield(level, origin.offset(0, 3, 4), 2, stats);
        placeShield(level, origin.offset(0, 3, 18), 1, stats);

        NeutronSimManager.getInstance().broadcastDimensionSnapshot(level);
        return new SpawnResult(Preset.BEAM_CRUISER, origin, stats[0], stats[1], stats[2], null);
    }

    private static SpawnResult buildDrydock(ServerLevel level, BlockPos origin, int empireStyle) {
        int[] stats = new int[3];
        BlockState frame = Blocks.DEEPSLATE_BRICKS.defaultBlockState();
        BlockState rail = trimBlockForEmpire(empireStyle);
        BlockState floor = Blocks.SMOOTH_STONE.defaultBlockState();

        for (int x = -6; x <= 6; x++) {
            for (int z = 0; z <= 14; z++) {
                boolean border = (Math.abs(x) == 6 || z == 0 || z == 14);
                place(level, origin.offset(x, 0, z), border ? frame : floor, stats);
            }
        }
        int[] archZ = {2, 7, 12};
        for (int z : archZ) {
            for (int y = 1; y <= 7; y++) {
                place(level, origin.offset(-6, y, z), frame, stats);
                place(level, origin.offset(6, y, z), frame, stats);
            }
            for (int x = -6; x <= 6; x++) {
                place(level, origin.offset(x, 7, z), rail, stats);
            }
        }
        place(level, origin.offset(-5, 1, 7), NeutronBlocks.KINETIC_FLUX_GENERATOR.get().defaultBlockState(), stats);
        BlockPos anchorTurbinePos = origin.offset(5, 1, 7);
        boolean turbinePlaced = place(level, anchorTurbinePos, NeutronBlocks.VISCOUS_TURBINE.get().defaultBlockState(), stats);
        place(level, origin.offset(0, 1, 1), NeutronBlocks.NEUTRON_CRYSTAL_BLOCK.get().defaultBlockState(), stats);

        // Anchor hologram directly to the placed ViscousTurbineBlock so breaking it evicts the wireframe cleanly.
        if (turbinePlaced) {
            NeutronSimManager.getInstance().registerDrydockHolo(
                level.dimension(),
                SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID,
                anchorTurbinePos,
                0.35f,
                empireStyle
            );
            stats[2]++;
        }

        NeutronSimManager.getInstance().broadcastDimensionSnapshot(level);
        return new SpawnResult(Preset.DRYDOCK_SLIPWAY, origin, stats[0], stats[1], stats[2], null);
    }

    private static BlockState hullBlockForEmpire(int empireStyle) {
        return switch (empireStyle) {
            case 1 -> Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState();
            case 2 -> Blocks.QUARTZ_BLOCK.defaultBlockState();
            default -> Blocks.IRON_BLOCK.defaultBlockState();
        };
    }

    private static BlockState trimBlockForEmpire(int empireStyle) {
        return switch (empireStyle) {
            case 1 -> Blocks.COPPER_BLOCK.defaultBlockState();
            case 2 -> Blocks.GOLD_BLOCK.defaultBlockState();
            default -> Blocks.WAXED_CUT_COPPER.defaultBlockState();
        };
    }

    private static boolean place(ServerLevel level, BlockPos pos, BlockState state, int[] stats) {
        BlockState existing = NeutronSimManager.getInstance()
            .subLevelAdapter()
            .getBlockState(level, SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID, pos);
        if (existing.getDestroySpeed(level, pos) < 0.0f) {
            return false;
        }
        if (level.setBlock(pos, state, Block.UPDATE_ALL)) {
            stats[0]++;
            return true;
        }
        return false;
    }

    private static void placeShield(ServerLevel level, BlockPos pos, int shieldType, int[] stats) {
        if (place(level, pos, NeutronBlocks.SHIELD_PROJECTOR.get().defaultBlockState(), stats)) {
            NeutronSimManager.getInstance().registerShieldProjector(
                level.dimension(),
                SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID,
                pos,
                shieldType
            );
            stats[1]++;
        }
    }
}
