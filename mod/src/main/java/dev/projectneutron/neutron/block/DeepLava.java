package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.item.NeutronItems;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.LavaFluid;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.ticks.TickPriority;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.common.SoundActions;
import net.neoforged.neoforge.fluids.FluidInteractionRegistry;
import net.neoforged.neoforge.fluids.FluidType;
import net.minecraft.sounds.SoundEvents;

/**
 * The lava the dwarves lead through their halls. In the open it runs as far as lava does. In a covered gutter it keeps its heat and runs on for
 * `REACH` blocks from its source, or from the foot of a fall: there each block keeps the length of its shortest way in `RUN`, so it drains when no source is
 * left, and while there is one nothing blinks. It burns whoever touches it but sets nothing around it on fire, and it never
 * ticks at rest.
 */
public abstract class DeepLava extends LavaFluid {
    public static final int REACH = 32;
    /** How far a block of a covered gutter lies from where the lava came in, or 0 in the open. */
    public static final IntegerProperty RUN = IntegerProperty.create("run", 0, REACH);

    /**
     * So many blocks may the deep lava of one dimension look at in one tick while it follows its gutters; whatever has its turn after that comes first in the
     * next tick. That takes two or three of the fifty milliseconds a tick has. A hall never comes near it, a very large field only drains more slowly. The block that reaches it still ends its own turn.
     */
    public static final int LOOKS = 8192;
    /** Ticks after which lava asks again if a way led into ground that is not loaded. */
    private static final int ASK_AGAIN = 100;
    private static final int NONE = REACH + 1;
    /** What each dimension has looked at; only the server's own thread comes here. */
    private static final Map<Level, Looks> LOOKED = new WeakHashMap<>();

    private static final class Looks {
        private long tick;
        private int count;
    }

    /** The shortest way to a spring over loaded ground, or `NONE`, and whether ground that is not loaded may hold a shorter one. */
    private record Way(int run, boolean unsure) {}

    /** A full gutter, and its last block, from which nothing runs on. */
    private static final int FULL = 7, LAST = 2;
    /**
     * Its light, wherever it lies, runs or falls. With more, shader packs draw it brighter than the lava behind a window; and all has the same, for the game
     * lights a liquid by what stands above it too, and a brighter spring would show in the top of its pipe.
     */
    static final int LIGHT = 12;
    /** How much the surface falls over the whole reach. */
    private static final float SLOPE = 0.05f;

    static FluidType type() {
        return new FluidType(FluidType.Properties.create().descriptionId("block.neutron.deep_lava").canSwim(false).canDrown(false).pathType(PathType.LAVA).adjacentPathType(null).lightLevel(LIGHT)
            .density(3000).viscosity(6000).temperature(1300).sound(SoundActions.BUCKET_FILL, SoundEvents.BUCKET_FILL_LAVA).sound(SoundActions.BUCKET_EMPTY, SoundEvents.BUCKET_EMPTY_LAVA)) {
            @Override
            public double motionScale(Entity entity) {
                return NeoForgeMod.LAVA_TYPE.value().motionScale(entity);
            }

            /** One wades through it as slowly as through lava; without this the game would let one swim as in water. */
            @Override
            public boolean move(FluidState state, LivingEntity entity, Vec3 way, double gravity) {
                entity.moveRelative(0.02f, way);
                entity.move(MoverType.SELF, entity.getDeltaMovement());
                entity.setDeltaMovement(entity.getDeltaMovement().scale(0.5).add(0, -gravity / 4, 0));
                return true;
            }
        };
    }

    /** For every block that holds it, with the space it fills there: the game burns only who stands in its own lava. Nobody is hurt by the glass that closes it in. */
    static void burn(Level level, BlockPos pos, Entity entity, AABB space) {
        if (entity.isInFluidType(NeutronBlocks.DEEP_LAVA_TYPE.get()) && SubLevelAdapter.reachesInto(level, pos, entity.getBoundingBox(), space)) {
            entity.lavaHurt();
        }
    }

    private static FluidState fluid(BlockGetter blocks, BlockPos from, BlockPos at) {
        return SubLevelAdapter.getNeighborState(blocks, from, at).getFluidState();
    }

    private static boolean dropping(FluidState fluid) {
        return fluid.getType() instanceof DeepLava && fluid.getValue(FALLING);
    }

    /** Whether the deep lava at `at`, looked at from `from`, falls or pours over an edge. */
    public static boolean falls(BlockGetter blocks, BlockPos from, BlockPos at) {
        FluidState fluid = fluid(blocks, from, at);
        return dropping(fluid) || fluid.getType() instanceof DeepLava && fluid(blocks, from, at.below()).getType() instanceof DeepLava;
    }

    /**
     * The place of falling lava in its picture, one more with every block down. A single fall has its own by where it stands, so that two pipes do not show the
     * same at once; a broad one is one picture. The edge a fall pours over goes by the column under it, or by its neighbours if it drops no farther than into a pool.
     */
    public static int fallPlace(BlockGetter blocks, BlockPos pos) {
        boolean edge = !dropping(fluid(blocks, pos, pos)), column = edge && dropping(fluid(blocks, pos, pos.below()));
        BlockPos at = column ? pos.below() : pos;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos beside = at.relative(side);
            if (edge && !column ? falls(blocks, pos, beside) : dropping(fluid(blocks, pos, beside))) {
                return -pos.getY();
            }
        }
        return -pos.getY() + 3 * pos.getX() + 5 * pos.getZ();
    }

    /** In the open it spits a spark now and then, as lava does. How it flows one hears by whole fields, see {@link LavaFields}, not from every block by itself. */
    @Override
    public void animateTick(Level level, BlockPos pos, FluidState state, RandomSource random) {
        if (random.nextInt(100) == 0 && SubLevelAdapter.getNeighborState(level, pos, pos.above()).isAir()) {
            double x = pos.getX() + random.nextDouble(), z = pos.getZ() + random.nextDouble();
            level.addParticle(ParticleTypes.LAVA, x, pos.getY() + 1.0, z, 0, 0, 0);
            level.playLocalSound(x, pos.getY() + 1.0, z, SoundEvents.LAVA_POP, SoundSource.BLOCKS, 0.2f, 0.9f + 0.15f * random.nextFloat(), false);
        }
    }

    /** Water turns it to stone, as it does lava. */
    public static void meetWater() {
        FluidInteractionRegistry.addInteraction(NeutronBlocks.DEEP_LAVA_TYPE.get(), new FluidInteractionRegistry.InteractionInformation(NeoForgeMod.WATER_TYPE.value(),
            lava -> (lava.isSource() ? Blocks.OBSIDIAN : Blocks.COBBLESTONE).defaultBlockState()));
    }

    /** Whether a liquid could go from `pos` to the block on that side. */
    private static boolean open(Level level, BlockPos pos, BlockState state, Direction side, BlockState there) {
        return (!there.blocksMotion() || there.getFluidState().getType() instanceof DeepLava) && !Shapes.mergedFaceOccludes(state.getCollisionShape(level, pos), there.getCollisionShape(level, pos.relative(side)), side);
    }

    /** Whether a gutter is one block wide where it goes on to these sides: two of them beside each other have something solid in the corner between them. */
    private static boolean narrow(Level level, BlockPos pos, Set<Direction> ways) {
        for (Direction side : ways) {
            Direction next = side.getClockWise();
            if (ways.contains(next)) {
                BlockState corner = SubLevelAdapter.getNeighborState(level, pos, pos.relative(side).relative(next));
                if (!corner.blocksMotion()) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Looks looked(Level level) {
        Looks looks = LOOKED.computeIfAbsent(level, l -> new Looks());
        if (looks.tick != level.getGameTime()) {
            looks.tick = level.getGameTime();
            looks.count = 0;
        }
        return looks;
    }

    /** How many blocks the deep lava of this dimension has looked at in this tick. */
    public static int looks(Level level) {
        return looked(level).count;
    }

    /** Whoever leaves the lava at `pos` as it is, or gives it a longer way, because some ground is not loaded, has it ask again later. */
    private void askAgain(Level level, BlockPos pos, BlockState state) {
        if (state.getFluidState().getType().isSame(this)) {
            level.scheduleTick(pos, state.getFluidState().getType(), ASK_AGAIN);
        }
    }

    private FluidState stay(Level level, BlockPos pos, BlockState state) {
        askAgain(level, pos, state);
        return state.getFluidState().getType().isSame(this) ? state.getFluidState() : Fluids.EMPTY.defaultFluidState();
    }

    /** What belongs at `pos`, by what stands around it. */
    @Override
    protected FluidState getNewLiquid(Level level, BlockPos pos, BlockState state) {
        BlockState above = SubLevelAdapter.getNeighborState(level, pos, pos.above());
        boolean covered = !open(level, pos, state, Direction.UP, above);
        if (!covered && above.getFluidState().getType().isSame(this)) {
            return getFlowing(8, true);
        }
        int most = 0;
        Set<Direction> ways = EnumSet.noneOf(Direction.class);
        Map<BlockPos, BlockState> gutter = new HashMap<>();
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockState there = SubLevelAdapter.getNeighborState(level, pos, pos.relative(side));
            if (open(level, pos, state, side, there)) {
                ways.add(side);
                FluidState from = there.getFluidState();
                if (from.getType().isSame(this) && !feeds(from) && from.getValue(RUN) > 0) {
                    gutter.put(pos.relative(side), there);
                } else if (from.getType().isSame(this)) {
                    most = Math.max(most, from.getAmount());
                }
            }
        }
        if (covered && narrow(level, pos, ways)) {
            Way way = way(level, pos, state, pos);
            int run = way.run;
            if (run <= REACH) {
                if (way.unsure) {
                    askAgain(level, pos, state);
                }
                return getFlowing(run < REACH ? FULL : LAST, false).setValue(RUN, run);
            }
            if (way.unsure) {
                return stay(level, pos, state);
            }
        } else {
            for (Map.Entry<BlockPos, BlockState> from : gutter.entrySet()) {   // out of a gutter, but not back out of one that only this block feeds
                Way way = way(level, from.getKey(), from.getValue(), pos);
                if (way.run <= REACH) {
                    most = Math.max(most, from.getValue().getFluidState().getAmount());
                } else if (way.unsure) {
                    return stay(level, pos, state);
                }
            }
        }
        int left = most - getDropOff(level);
        return left <= 0 ? Fluids.EMPTY.defaultFluidState() : getFlowing(left, false);
    }

    /** A spring, or the foot of a fall. */
    private static boolean feeds(FluidState lava) {
        return lava.isSource() || lava.getValue(FALLING);
    }

    /**
     * The one rule of a gutter: a block of it holds lava as long as a spring, or the foot of a fall, is at most `REACH` blocks away along the gutter, and `RUN` is the
     * shortest such way. The way is followed block by block, without the block `but`, and never read from the neighbours' numbers, which may be out of date: so
     * streams that meet keep the smaller number, a ring cannot feed itself, and what has no spring left goes. It loads no ground and waits for none.
     */
    private static Way way(Level level, BlockPos pos, BlockState state, BlockPos but) {
        Set<BlockPos> seen = new HashSet<>(List.of(pos, but));
        Map<BlockPos, BlockState> here = Map.of(pos, state);
        Looks looks = looked(level);
        boolean beyond = false;
        for (int far = 1; far <= REACH && !here.isEmpty(); far++) {
            Map<BlockPos, BlockState> next = new HashMap<>();
            boolean shorter = beyond;   // what is not loaded at this very distance could only be as near
            for (Map.Entry<BlockPos, BlockState> from : here.entrySet()) {
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    BlockPos at = from.getKey().relative(side);
                    if (seen.contains(at)) {
                        continue;
                    }
                    looks.count++;
                    BlockState there = SubLevelAdapter.getLoadedNeighborState(level, pos, at);
                    if (there == null) {
                        beyond = true;
                        continue;
                    }
                    if (there.getFluidState().getType() instanceof DeepLava && open(level, from.getKey(), from.getValue(), side, there)) {
                        if (feeds(there.getFluidState())) {
                            return new Way(far, shorter);
                        }
                        if (there.getFluidState().getValue(RUN) > 0 && seen.add(at)) {
                            next.put(at, there);
                        }
                    }
                }
            }
            here = next;
        }
        return new Way(NONE, beyond);
    }

    /** Later, but then before all others, if its dimension has looked at enough blocks in this tick. In a pipe only the lava goes when it no longer comes from above; the game would take the pipe with it. */
    @Override
    public void tick(Level level, BlockPos pos, FluidState state) {
        if (looks(level) >= LOOKS) {
            level.scheduleTick(pos, state.getType(), 1, TickPriority.EXTREMELY_HIGH);
            return;
        }
        BlockState there = level.getBlockState(pos);
        if (!(there.getBlock() instanceof HeatGlassPipeBlock)) {
            super.tick(level, pos, state);
        } else if (getNewLiquid(level, pos, there).isEmpty()) {
            level.setBlock(pos, there.setValue(HeatGlassPipeBlock.FILLED, false), 3);
        } else {
            spread(level, pos, state);
        }
    }

    @Override
    public FluidType getFluidType() {
        return NeutronBlocks.DEEP_LAVA_TYPE.get();
    }

    @Override
    public Fluid getFlowing() {
        return NeutronBlocks.RUNNING_DEEP_LAVA_FLUID.get();
    }

    @Override
    public Fluid getSource() {
        return NeutronBlocks.DEEP_LAVA_FLUID.get();
    }

    @Override
    public boolean isSame(Fluid fluid) {
        return fluid instanceof DeepLava;
    }

    @Override
    public Item getBucket() {
        return NeutronItems.DEEP_LAVA_BUCKET.get();
    }

    @Override
    public BlockState createLegacyBlock(FluidState state) {
        return NeutronBlocks.DEEP_LAVA.get().defaultBlockState().setValue(LiquidBlock.LEVEL, getLegacyLevel(state)).setValue(RUN, state.isSource() ? 0 : state.getValue(RUN));
    }

    /** As quick as lava in the Nether, for a gutter is long. */
    @Override
    public int getTickDelay(LevelReader level) {
        return 10;
    }

    @Override
    protected boolean canConvertToSource(Level level) {
        return false;
    }

    /** It lights no fire: halls have carpets. */
    @Override
    protected boolean isRandomlyTicking() {
        return false;
    }

    public static final class Source extends DeepLava {
        @Override
        public int getAmount(FluidState state) {
            return 8;
        }

        @Override
        public boolean isSource(FluidState state) {
            return true;
        }
    }

    public static final class Running extends DeepLava {
        @Override
        protected void createFluidStateDefinition(StateDefinition.Builder<Fluid, FluidState> builder) {
            super.createFluidStateDefinition(builder);
            builder.add(LEVEL, RUN);
        }

        @Override
        public float getOwnHeight(FluidState state) {
            int run = state.getValue(RUN);
            return run > 0 ? 8 / 9f - SLOPE * run / REACH : super.getOwnHeight(state);
        }

        @Override
        public int getAmount(FluidState state) {
            return state.getValue(LEVEL);
        }

        @Override
        public boolean isSource(FluidState state) {
            return false;
        }
    }
}
