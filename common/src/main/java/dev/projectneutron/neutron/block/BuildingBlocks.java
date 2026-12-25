package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.block.line.ConduitBlock;
import dev.projectneutron.neutron.block.line.LightBandBlock;
import dev.projectneutron.neutron.block.line.SurfaceLine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Building blocks of the empires. Ids, models, tags, drops and recipes come from `scripts/building_blocks.py`.
 *
 * `HEAT`, `TONE` and `LIT` are plain block states the server sets; no ship system drives them yet.
 */
public final class BuildingBlocks {
    /** How hot an ember plate is: 0 cold, 3 white hot. */
    public static final IntegerProperty HEAT = IntegerProperty.create("heat", 0, 3);
    public static final EnumProperty<Tone> TONE = EnumProperty.create("tone", Tone.class);
    public static final BooleanProperty LIT = BlockStateProperties.LIT;

    /** What a wing crystal shows: cyan at rest, amber while heat gathers, gold when hot. */
    public enum Tone implements StringRepresentable {
        CALM("calm", 6), AMBER("amber", 9), GOLD("gold", 12);

        private final String id;
        private final int light;

        Tone(String id, int light) {
            this.id = id;
            this.light = light;
        }

        @Override
        public String getSerializedName() {
            return id;
        }
    }

    /** What heat did to a piece of forged steel: soot at a muzzle, straw, violet and blue about a chamber. */
    public enum Temper implements StringRepresentable {
        BLACK, SOOT, SMOKE, PLAIN, WARM, STRAW, VIOLET, DUSK, BLUE;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final EnumProperty<Temper> TEMPER = EnumProperty.create("temper", Temper.class);
    /** A block of a level or an upright plank, and one where such a plank ends. */
    public enum Plank implements StringRepresentable {
        RUN, BUTT, UP_RUN, UP_BUTT;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final EnumProperty<Plank> PLANK = EnumProperty.create("plank", Plank.class);

    private static final List<DeferredBlock<? extends Block>> ALL = new ArrayList<>();

    public static final DeferredBlock<Block> RIVETED_IRON = block("riveted_iron", BuildingBlocks::iron);
    public static final DeferredBlock<Block> RIVETED_BRONZE = block("riveted_bronze", BuildingBlocks::bronze);
    public static final DeferredBlock<Block> BRONZE_TRIM = block("bronze_trim", BuildingBlocks::bronze);
    public static final DeferredBlock<Block> BLACKENED_IRON = block("blackened_iron", BuildingBlocks::iron);
    public static final DeferredBlock<Block> AGED_BRONZE = block("aged_bronze", BuildingBlocks::bronze);
    public static final DeferredBlock<Block> RIVETED_UMBER_BRONZE = block("riveted_umber_bronze", BuildingBlocks::bronze);
    public static final DeferredBlock<Block> UMBER_BRONZE = block("umber_bronze", BuildingBlocks::bronze);
    public static final DeferredBlock<Block> HOLDSTONE = block("holdstone", BuildingBlocks::holdstone);
    public static final DeferredBlock<Block> HOLDSTONE_BRICKS = block("holdstone_bricks", BuildingBlocks::holdstone);
    public static final DeferredBlock<Block> FIRELIT_HOLDSTONE = block("firelit_holdstone", BuildingBlocks::holdstone);
    public static final DeferredBlock<Block> FIRELIT_HOLDSTONE_BRICKS = block("firelit_holdstone_bricks", BuildingBlocks::holdstone);
    public static final DeferredBlock<Block> EMBERLIT_HOLDSTONE = block("emberlit_holdstone", BuildingBlocks::holdstone);
    public static final DeferredBlock<Block> EMBERLIT_HOLDSTONE_BRICKS = block("emberlit_holdstone_bricks", BuildingBlocks::holdstone);
    public static final DeferredBlock<RotatedPillarBlock> HOLDSTONE_PILLAR = add("holdstone_pillar", RotatedPillarBlock::new, BuildingBlocks::holdstone);
    public static final DeferredBlock<HoneyglassBlock> HONEYGLASS =
        add("honeyglass", HoneyglassBlock::new, () -> glass(MapColor.COLOR_ORANGE).lightLevel(s -> 8));
    public static final DeferredBlock<HoneyglassBlock> QUENCHGLASS =
        add("quenchglass", QuenchglassBlock::new, () -> glass(MapColor.COLOR_BLACK));
    public static final DeferredBlock<TransparentBlock> AMBERGLASS = add("amberglass", TransparentBlock::new, () -> glass(MapColor.COLOR_ORANGE).lightLevel(s -> 6));
    public static final DeferredBlock<TransparentBlock> CLEARGLASS = add("clearglass", TransparentBlock::new, () -> glass(MapColor.NONE));
    public static final DeferredBlock<HeatGlassBlock> HEAT_GLASS = add("heat_glass", HeatGlassBlock::new, () -> glass(MapColor.COLOR_ORANGE).strength(2, 9));
    public static final DeferredBlock<HeatGlassBlock> KINDLED_HEAT_GLASS = add("kindled_heat_glass", HeatGlassBlock::new, () -> glass(MapColor.COLOR_ORANGE).strength(2, 9).lightLevel(s -> 10));
    public static final DeferredBlock<HeatGlassFloorBlock> HEAT_GLASS_FLOOR = add("heat_glass_floor", HeatGlassFloorBlock::new, () -> glass(MapColor.COLOR_BROWN).strength(2, 9));
    public static final DeferredBlock<HeatGlassLidBlock> HEAT_GLASS_LID = add("heat_glass_lid", HeatGlassLidBlock::new, HeatGlassLidBlock.Item::new, () -> glass(MapColor.COLOR_ORANGE).strength(2, 9).forceSolidOn());
    public static final DeferredBlock<HeatGlassRiserBlock> HEAT_GLASS_RISER = add("heat_glass_riser", HeatGlassRiserBlock::new, () -> glass(MapColor.COLOR_ORANGE).strength(2, 9).forceSolidOn());
    public static final DeferredBlock<HeatGlassPipeBlock> HEAT_GLASS_PIPE = add("heat_glass_pipe", HeatGlassPipeBlock::new, () -> glass(MapColor.COLOR_ORANGE).strength(2, 9).forceSolidOn().lightLevel(s -> s.getValue(HeatGlassPipeBlock.FILLED) ? DeepLava.LIGHT : 0));
    public static final DeferredBlock<ForgeFrameBlock> FORGE_FRAME = add("forge_frame", ForgeFrameBlock::new, BuildingBlocks::iron);
    public static final DeferredBlock<GunCoilBlock> GUN_COIL = add("gun_coil", p -> new GunCoilBlock(false, p), () -> metal(MapColor.COLOR_BLACK, 4, 9).noOcclusion().lightLevel(GunCoilBlock::light));
    public static final DeferredBlock<GunCoilBlock> GUN_COIL_HALF = add("gun_coil_half", p -> new GunCoilBlock(true, p), () -> metal(MapColor.COLOR_BLACK, 4, 9).noOcclusion().lightLevel(GunCoilBlock::light));
    public static final DeferredBlock<GunShellBlock> GUN_SHELL = add("gun_shell", GunShellBlock::new, () -> metal(MapColor.COLOR_BLACK, 4, 9).noOcclusion());
    public static final DeferredBlock<WallSignBlock> CHALK_MARKS = add("chalk_marks", p -> new WallSignBlock(0.5, p), () -> small(SoundType.CALCITE));
    public static final DeferredBlock<WallSignBlock> TOOL_BOARD = add("tool_board", p -> new WallSignBlock(4, p), () -> small(SoundType.WOOD).ignitedByLava());
    /** The game's chain with links half a block wide, two to a block. */
    public static final DeferredBlock<HeavyChainBlock> DARK_IRON_CHAIN = add("dark_iron_chain", p -> new HeavyChainBlock(9, p), () -> metal(MapColor.COLOR_BLACK, 5, 9).forceSolidOn().sound(SoundType.CHAIN).noOcclusion());
    /** The slim one that lamps hang on, and a lamp that lies flush in a pier or a floor. */
    public static final DeferredBlock<HeavyChainBlock> DARK_IRON_LAMP_CHAIN = add("dark_iron_lamp_chain", p -> new HeavyChainBlock(4, p), () -> metal(MapColor.COLOR_BLACK, 5, 9).forceSolidOn().sound(SoundType.CHAIN).noOcclusion());
    public static final DeferredBlock<Block> DARK_IRON_LAMP = block("dark_iron_lamp", () -> metal(MapColor.COLOR_BLACK, 4, 9).lightLevel(s -> 15));
    public static final DeferredBlock<HeavyChainBlock> STUDDED_STEEL_CHAIN = add("studded_steel_chain", p -> new HeavyChainBlock(9, p), () -> metal(MapColor.COLOR_GRAY, 5, 9).forceSolidOn().sound(SoundType.CHAIN).noOcclusion());
    public static final DeferredBlock<HeavyChainBlock> PEARL_CHAIN = add("pearl_chain", p -> new HeavyChainBlock(5, p), () -> metal(MapColor.QUARTZ, 5, 9).forceSolidOn().sound(SoundType.CHAIN).noOcclusion());
    public static final DeferredBlock<HeavyChainBlock> CRYSTAL_CHAIN = add("crystal_chain", p -> new HeavyChainBlock(4, p), () -> metal(MapColor.COLOR_LIGHT_BLUE, 5, 9).forceSolidOn().sound(SoundType.CHAIN).noOcclusion());
    /** The game's lantern in brass, with glass as amber as the windows of the humans. */
    public static final DeferredBlock<LanternBlock> BRASS_LANTERN = add("brass_lantern", LanternBlock::new, () -> Properties.ofFullCopy(Blocks.LANTERN));
    /** Ladders are the game's own of another make: its shape, its hold on the wall and its water are the same, and they break by hand as it does. */
    public static final DeferredBlock<LadderBlock> DARK_IRON_LADDER =
        add("dark_iron_ladder", LadderBlock::new, () -> ladder(MapColor.METAL, SoundType.NETHERITE_BLOCK));
    public static final DeferredBlock<LadderBlock> PEARL_LADDER =
        add("pearl_ladder", LadderBlock::new, () -> ladder(MapColor.QUARTZ, SoundType.CALCITE));
    public static final DeferredBlock<StandingBlock> KETTLE = add("kettle", p -> new StandingBlock(Block.box(3, 0, 3, 13, 12, 13), p), () -> small(SoundType.LANTERN));
    public static final DeferredBlock<MugsBlock> MUGS = add("mugs", MugsBlock::new, () -> small(SoundType.LANTERN));
    public static final DeferredBlock<WoodCarvingBlock> WOOD_CARVING = add("wood_carving", WoodCarvingBlock::new, () -> small(SoundType.WOOD).ignitedByLava());
    public static final DeferredBlock<WallSignBlock> CREW_CLOTH = add("crew_cloth", p -> new WallSignBlock(1, p), () -> small(SoundType.WOOL).ignitedByLava());
    public static final DeferredBlock<EmberPlateBlock> EMBER_PLATE =
        add("ember_plate", EmberPlateBlock::new, () -> metal(MapColor.COLOR_BLACK, 4, 9).lightLevel(s -> 4 * s.getValue(HEAT)));
    public static final DeferredBlock<ForgeLavaBlock> FORGE_LAVA =
        add("forge_lava", ForgeLavaBlock::new, () -> hard(MapColor.FIRE, 1.5f, 6, SoundType.BASALT).isValidSpawn((s, l, p, type) -> type.fireImmune()));
    public static final DeferredBlock<ForgeStreamBlock> FORGE_LAVA_STREAM =
        add("forge_lava_stream", ForgeStreamBlock::new, () -> hard(MapColor.FIRE, 1.5f, 6, SoundType.BASALT).isValidSpawn((s, l, p, type) -> type.fireImmune()).lightLevel(s -> 15));
    public static final DeferredBlock<EmberSeamBlock> EMBER_SEAM =
        add("ember_seam", EmberSeamBlock::new, () -> metal(MapColor.COLOR_BLACK, 4, 9).lightLevel(s -> 3));
    public static final DeferredBlock<RunePlateBlock> RUNE_PLATE =
        add("rune_plate", RunePlateBlock::new, () -> metal(MapColor.COLOR_BLACK, 4, 9).lightLevel(s -> s.getValue(RunePlateBlock.LIT) ? 7 : 0));
    public static final DeferredBlock<RuneInlayBlock> RUNE_INLAY =
        add("rune_inlay", RuneInlayBlock::new, BuildingBlocks::inlaidRune);
    public static final DeferredBlock<RuneInlayBlock> EMBER_LINE = add("ember_line", RuneInlayBlock::new, BuildingBlocks::inlaidRune);
    public static final DeferredBlock<Block> HEARTH_WINDOW = block("hearth_window", BuildingBlocks::hearth);
    public static final DeferredBlock<LanternGlassBlock> LANTERN_GLASS = add("lantern_glass", LanternGlassBlock::new, () -> glass(MapColor.COLOR_ORANGE).lightLevel(s -> 13));
    public static final DeferredBlock<Block> WHITE_CERAMIC = block("white_ceramic", BuildingBlocks::ceramic);
    public static final DeferredBlock<Block> PEARL = block("pearl", BuildingBlocks::ceramic);
    public static final DeferredBlock<Block> PEARL_TILES = block("pearl_tiles", BuildingBlocks::ceramic);
    public static final DeferredBlock<Block> COURT_IVORY = block("court_ivory", BuildingBlocks::ceramic);
    public static final DeferredBlock<Block> PALE_IVORY = block("pale_ivory", BuildingBlocks::ceramic);
    public static final DeferredBlock<RotatedPillarBlock> GILDED_CERAMIC = add("gilded_ceramic", RotatedPillarBlock::new, BuildingBlocks::ceramic);
    public static final DeferredBlock<RotatedPillarBlock> GOLD_TRIM = add("gold_trim", RotatedPillarBlock::new, BuildingBlocks::gold);
    public static final DeferredBlock<Block> VERMILION_INLAY = block("vermilion_inlay", BuildingBlocks::inlay);
    public static final DeferredBlock<Block> VERMILION_LACQUER = block("vermilion_lacquer", BuildingBlocks::inlay);
    public static final DeferredBlock<Block> DUSK_RIB = block("dusk_rib", BuildingBlocks::rib);
    public static final DeferredBlock<Block> DUSK_PLATE = block("dusk_plate", BuildingBlocks::dusk);
    public static final DeferredBlock<Block> MIDNIGHT_PLATE = block("midnight_plate", BuildingBlocks::dusk);
    public static final DeferredBlock<Block> NIGHT_BLUE = block("night_blue", BuildingBlocks::dusk);
    public static final DeferredBlock<Block> DUSK_WINDOW = block("dusk_window", () -> dusk().lightLevel(s -> 6));
    public static final DeferredBlock<GalleryWindow> GALLERY_WINDOW = add("gallery_window", GalleryWindow::new, () -> dusk().lightLevel(s -> 6));
    public static final DeferredBlock<CrystalPanelBlock> CRYSTAL_PANEL = add("crystal_panel", CrystalPanelBlock::new, BuildingBlocks::crystal);
    public static final DeferredBlock<PetalGlassBlock> PETAL_GLASS = add("petal_glass", PetalGlassBlock::new, BuildingBlocks::petal);
    public static final DeferredBlock<WindowGlass.Full> FAEGLASS = add("faeglass", p -> new WindowGlass.Full("faeglass", p), () -> glass(MapColor.NONE));
    public static final DeferredBlock<VeilglassBlock> VEILGLASS = add("veilglass", VeilglassBlock::new, () -> seeThrough(ceramic().mapColor(MapColor.COLOR_BLUE).sound(SoundType.GLASS)).noOcclusion());
    public static final DeferredBlock<PetalGlassPanelBlock> PETAL_GLASS_PANEL = add("petal_glass_panel", PetalGlassPanelBlock::new, BuildingBlocks::petal);
    public static final DeferredBlock<PetalGlassVeinBlock> PETAL_GLASS_VEIN = add("petal_glass_vein", PetalGlassVeinBlock::new, BuildingBlocks::petal);
    public static final DeferredBlock<CrystalWindowBlock> CRYSTAL_WINDOW =
        add("crystal_window", CrystalWindowBlock::new, () -> hard(MapColor.COLOR_LIGHT_BLUE, 2, 4, SoundType.AMETHYST).lightLevel(s -> 7));
    public static final DeferredBlock<ConduitBlock> CRYSTAL_CONDUIT = add("crystal_conduit", ConduitBlock::new, BuildingBlocks::line);
    public static final DeferredBlock<ConduitBlock.Half> CRYSTAL_CONDUIT_HALF = add("crystal_conduit_half", ConduitBlock.Half::new, BuildingBlocks::line);
    public static final DeferredBlock<SurfaceLine> VERMILION_LINE = add("vermilion_line", p -> new SurfaceLine("vermilion_line", 6, 1, p), BuildingBlocks::paint);
    public static final DeferredBlock<SurfaceLine.Half> VERMILION_BORDER = add("vermilion_border", p -> new SurfaceLine.Half("vermilion_border", 12, 1, p), BuildingBlocks::paint);
    public static final DeferredBlock<SurfaceLine> GOLD_LINE = add("gold_line", p -> new SurfaceLine("gold_line", 6, 1, p), BuildingBlocks::paint);
    public static final DeferredBlock<SurfaceLine> GOLD_HAIRLINE = add("gold_hairline", p -> new SurfaceLine("gold_hairline", 2, 1, p), BuildingBlocks::paint);
    public static final DeferredBlock<SurfaceLine.Half> GOLD_BORDER = add("gold_border", p -> new SurfaceLine.Half("gold_border", 12, 1, p), BuildingBlocks::paint);
    public static final DeferredBlock<SurfaceLine> LIGHT_BAND = add("light_band", p -> new SurfaceLine("light_band", 6, 2, p), () -> line().lightLevel(s -> 14));
    public static final DeferredBlock<SurfaceLine.Half> LIGHT_BAND_HALF = add("light_band_half", p -> new SurfaceLine.Half("light_band", 6, 2, p), () -> line().lightLevel(s -> 14));
    public static final DeferredBlock<LightBandBlock> BLUE_LIGHT_BAND = add("blue_light_band", p -> new LightBandBlock("blue_light_band", 6, 2, p), BuildingBlocks::line);
    public static final DeferredBlock<LightBandBlock> BARE_BLUE_LIGHT_BAND = add("bare_blue_light_band", p -> new LightBandBlock("bare_blue_light_band", 6, 1, p), BuildingBlocks::line);
    public static final DeferredBlock<LightBandBlock> WIDE_BLUE_LIGHT_BAND = add("wide_blue_light_band", p -> new LightBandBlock("wide_blue_light_band", 8, 1, p), BuildingBlocks::line);
    public static final DeferredBlock<LightBandBlock.Half> BLUE_LIGHT_BAND_HALF = add("blue_light_band_half", LightBandBlock.Half::new, BuildingBlocks::line);
    public static final DeferredBlock<Fitting.Spire> CRYSTAL_SPIRE = add("crystal_spire", Fitting.Spire::new, () -> ceramic().noOcclusion().lightLevel(s -> s.getValue(Fitting.Spire.PART) == Fitting.Spire.Part.TIP ? 6 : 0));
    public static final DeferredBlock<Fitting.CutCrystal> CUT_CRYSTAL =
        add("cut_crystal", Fitting.CutCrystal::new, () -> hard(MapColor.COLOR_LIGHT_BLUE, 2, 4, SoundType.AMETHYST).noOcclusion().lightLevel(s -> 6));
    public static final DeferredBlock<Fitting.Blade> CRYSTAL_BLADE =
        add("crystal_blade", Fitting.Blade::new, () -> hard(MapColor.COLOR_LIGHT_BLUE, 2, 4, SoundType.AMETHYST).noOcclusion().lightLevel(s -> s.getValue(Fitting.Blade.PART).light));
    public static final DeferredBlock<Fitting.RoundRim> ROUND_RIM = add("round_rim", Fitting.RoundRim::new, () -> ceramic().noOcclusion());
    public static final DeferredBlock<Fitting.RoundSteps> ROUND_STEPS = add("round_steps", Fitting.RoundSteps::new, () -> ceramic().noOcclusion());
    public static final DeferredBlock<Fitting.RoundFoot> ROUND_FOOT = add("round_foot", Fitting.RoundFoot::new, () -> ceramic().noOcclusion());
    public static final DeferredBlock<Fitting.Barrel> CERAMIC_BARREL = add("ceramic_barrel", Fitting.Barrel::new, () -> ceramic().noOcclusion());
    public static final DeferredBlock<Fitting.Hinge> PETAL_HINGE = add("petal_hinge", Fitting.Hinge::new, () -> gold().noOcclusion());
    public static final DeferredBlock<Block> BLOSSOM_LAMP =
        block("blossom_lamp", () -> Properties.of().mapColor(MapColor.COLOR_LIGHT_BLUE).strength(0.8f).sound(SoundType.GLASS).lightLevel(s -> 15));

    /** Forged plates of the dwarves, four blocks long and two high: each comes as a block and as a slope, some in more shapes. */
    public static final List<String> GUN_METALS = List.of("dark_iron", "dark_bronze", "worn_iron", "old_bronze");

    public static final DeferredBlock<Block> BRASS_PLATE = block("brass_plate", BuildingBlocks::brass);
    public static final DeferredBlock<ForgedSteelBlock> FORGED_STEEL = add("forged_steel", ForgedSteelBlock::new, BuildingBlocks::iron);
    public static final DeferredBlock<Block> FORGED_BRASS = block("forged_brass", BuildingBlocks::brass);
    public static final DeferredBlock<Block> FORGED_BRONZE = block("forged_bronze", BuildingBlocks::bronze);
    public static final DeferredBlock<Block> FORGED_DARK_BRASS = block("forged_dark_brass", BuildingBlocks::brass);
    public static final DeferredBlock<Block> BOLTED_STEEL = block("bolted_steel", BuildingBlocks::iron);
    public static final DeferredBlock<RotatedPillarBlock> STEEL_HOOP = add("steel_hoop", RotatedPillarBlock::new, BuildingBlocks::iron);
    public static final DeferredBlock<RotatedPillarBlock> BRASS_HOOP = add("brass_hoop", RotatedPillarBlock::new, BuildingBlocks::brass);
    public static final DeferredBlock<StrakeBlock> BRASS_STRAKE = add("brass_strake", StrakeBlock::new, BuildingBlocks::brass);
    public static final DeferredBlock<StrakeBlock> DARK_BRASS_STRAKE = add("dark_brass_strake", StrakeBlock::new, BuildingBlocks::brass);
    public static final DeferredBlock<StrakeBlock> STEEL_STRAKE = add("steel_strake", StrakeBlock::new, BuildingBlocks::iron);
    public static final DeferredBlock<CogCrestBlock> COG_CREST = add("cog_crest", CogCrestBlock::new, BuildingBlocks::iron);
    public static final DeferredBlock<Block> BRASS_WINDOW = block("brass_window", BuildingBlocks::hearth);
    public static final DeferredBlock<SashWindowBlock> SASH_WINDOW = add("sash_window", SashWindowBlock::new, () -> glass(MapColor.SAND));
    public static final DeferredBlock<SashWindowBlock> BRASS_SASH_WINDOW = add("brass_sash_window", SashWindowBlock::new, () -> glass(MapColor.COLOR_ORANGE));
    public static final DeferredBlock<Block> RED_CANVAS = add("red_canvas", Canvas.Full::new, BuildingBlocks::canvas);
    public static final DeferredBlock<Block> CRIMSON_CANVAS = add("crimson_canvas", Canvas.Full::new, BuildingBlocks::canvas);
    public static final DeferredBlock<Block> TEAL_CANVAS = add("teal_canvas", Canvas.Full::new, () -> canvas().mapColor(MapColor.TERRACOTTA_CYAN));
    public static final DeferredBlock<Block> OCHRE_CANVAS = add("ochre_canvas", Canvas.Full::new, () -> canvas().mapColor(MapColor.TERRACOTTA_YELLOW));
    public static final DeferredBlock<RotatedPillarBlock> RED_CANVAS_SEAM = add("red_canvas_seam", Canvas.Seamed::new, BuildingBlocks::canvas);
    public static final DeferredBlock<Block> CREAM_PLASTER = block("cream_plaster", BuildingBlocks::plaster);
    /** Ship's planking of the humans: broad and narrow boards with wooden pegs, as hard as the planks they are made of. */
    public static final DeferredBlock<Block> PEGGED_SPRUCE = block("pegged_spruce", () -> Properties.ofFullCopy(Blocks.SPRUCE_PLANKS));
    public static final DeferredBlock<Block> PEGGED_DARK_OAK = block("pegged_dark_oak", () -> Properties.ofFullCopy(Blocks.DARK_OAK_PLANKS));
    public static final DeferredBlock<Block> PEGGED_OAK = block("pegged_oak", () -> Properties.ofFullCopy(Blocks.OAK_PLANKS));
    public static final DeferredBlock<Block> OXBLOOD_PANEL =
        block("oxblood_panel", () -> Properties.of().mapColor(MapColor.COLOR_RED).strength(2, 3).sound(SoundType.WOOD).ignitedByLava());

    public static final DeferredBlock<ClockFaceBlock> CLOCK_FACE = add("clock_face", ClockFaceBlock::new, BuildingBlocks::clock);
    public static final DeferredBlock<GreatClockBlock> GREAT_CLOCK_FACE =
        add("great_clock_face", GreatClockBlock::new, () -> clock().lightLevel(s -> s.getValue(GreatClockBlock.PART) == GreatClockBlock.MIDDLE ? 9 : 0).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<FishingNetBlock> FISHING_NET =
        add("fishing_net", FishingNetBlock::new, () -> Properties.of().mapColor(MapColor.WOOD).strength(0.3f).sound(SoundType.WOOL).noCollission().noOcclusion().ignitedByLava());

    static {
        add("clearglass_upright_diagonal", UprightPaneBlock::new, () -> glass(MapColor.NONE));
        for (String stone : List.of("hewn_stone", "dark_hewn_stone")) {
            stairsAndSlab(block(stone, BuildingBlocks::holdstone), BuildingBlocks::holdstone);
            add(stone + "_upright_slab", UprightSlabBlock::new, BuildingBlocks::holdstone);
            add(stone + "_slope", EvenSlopeBlock::new, BuildingBlocks::holdstone);
            add(stone + "_wedge", WedgeBlock::new, BuildingBlocks::holdstone);
        }
        for (String metal : GUN_METALS) {
            Supplier<Properties> properties = metal.endsWith("iron") ? BuildingBlocks::iron : BuildingBlocks::bronze;
            DeferredBlock<Block> plate = block(metal, properties);
            add(metal + "_slope", EvenSlopeBlock::new, properties);
            if (metal.startsWith("dark")) {
                stairsAndSlab(plate, properties);
                add(metal + "_upright_slab", UprightSlabBlock::new, properties);
                add(metal + "_wedge", WedgeBlock::new, properties);
            } else if (metal.equals("worn_iron")) {
                add(metal + "_slab", SlabBlock::new, properties);
            }
        }
        stairsAndSlab(RIVETED_IRON, BuildingBlocks::iron);
        add("riveted_iron_upright_slab", UprightSlabBlock::new, BuildingBlocks::iron);
        add("riveted_iron_wall", WallBlock::new, () -> iron().forceSolidOn());
        add("riveted_iron_trapdoor", p -> new TrapDoorBlock(BlockSetType.COPPER, p), () -> iron().noOcclusion().isValidSpawn((s, l, p, e) -> false));
        stairsAndSlab(RIVETED_BRONZE, BuildingBlocks::bronze);
        add("riveted_bronze_upright_slab", UprightSlabBlock::new, BuildingBlocks::bronze);
        add("riveted_bronze_wall", WallBlock::new, () -> bronze().forceSolidOn());
        slabs("blackened_iron", BuildingBlocks::iron);
        add("aged_bronze_slab", SlabBlock::new, BuildingBlocks::bronze);
        stairsAndSlab(RIVETED_UMBER_BRONZE, BuildingBlocks::bronze);
        add("riveted_umber_bronze_upright_slab", UprightSlabBlock::new, BuildingBlocks::bronze);
        stairsAndSlab(UMBER_BRONZE, BuildingBlocks::bronze);
        add("umber_bronze_upright_slab", UprightSlabBlock::new, BuildingBlocks::bronze);
        stairsAndSlab(BRONZE_TRIM, BuildingBlocks::bronze);
        add("bronze_trim_upright_slab", UprightSlabBlock::new, BuildingBlocks::bronze);
        stairsAndSlab(HOLDSTONE_BRICKS, BuildingBlocks::holdstone);
        add("holdstone_brick_wall", WallBlock::new, () -> holdstone().forceSolidOn());
        add("honeyglass_pane", PaneBlock::new, () -> pane(MapColor.COLOR_ORANGE).lightLevel(s -> 8));
        add("amberglass_pane", PaneBlock::new, () -> pane(MapColor.COLOR_ORANGE).lightLevel(s -> 6));
        add("faeglass_pane", WindowGlass.Pane::new, () -> glass(MapColor.NONE));
        add("faeglass_steep_slope", p -> new WindowGlass.Slope("faeglass", SlopeBlock.Pitch.STEEP, p), () -> glass(MapColor.NONE));
        add("faeglass_diagonal", p -> new WindowGlass.Diagonal("faeglass", p), () -> glass(MapColor.NONE));
        add("faeglass_shallow_slope", p -> new WindowGlass.Slope("faeglass", SlopeBlock.Pitch.SHALLOW, p), () -> glass(MapColor.NONE));
        add("quenchglass_pane", PaneBlock::new, () -> pane(MapColor.COLOR_BLACK));
        add("hearth_window_pane", PaneBlock::new, () -> pane(MapColor.COLOR_ORANGE).lightLevel(s -> 13));
        stairsAndSlab(WHITE_CERAMIC, BuildingBlocks::ceramic);
        add("white_ceramic_upright_slab", UprightSlabBlock::new, BuildingBlocks::ceramic);
        add("white_ceramic_wall", WallBlock::new, () -> ceramic().forceSolidOn());
        add("white_ceramic_steep_slope", p -> new SlopeBlock(SlopeBlock.Pitch.STEEP, p), BuildingBlocks::ceramic);
        add("white_ceramic_shallow_slope", p -> new SlopeBlock(SlopeBlock.Pitch.SHALLOW, p), BuildingBlocks::ceramic);
        stairsAndSlab(PEARL, BuildingBlocks::ceramic);
        stairsAndSlab(COURT_IVORY, BuildingBlocks::ceramic);
        add("court_ivory_upright_slab", UprightSlabBlock::new, BuildingBlocks::ceramic);
        stairsAndSlab(PEARL_TILES, BuildingBlocks::ceramic);
        stairsAndSlab(PEGGED_SPRUCE, () -> Properties.ofFullCopy(Blocks.SPRUCE_PLANKS));
        stairsAndSlab(PEGGED_DARK_OAK, () -> Properties.ofFullCopy(Blocks.DARK_OAK_PLANKS));
        stairsAndSlab(PEGGED_OAK, () -> Properties.ofFullCopy(Blocks.OAK_PLANKS));
        add("pearl_upright_slab", UprightSlabBlock::new, BuildingBlocks::ceramic);
        add("vermilion_inlay_slab", SlabBlock::new, BuildingBlocks::inlay);
        add("vermilion_lacquer_slab", SlabBlock::new, BuildingBlocks::inlay);
        stairsAndSlab(GOLD_TRIM, BuildingBlocks::gold);
        add("gold_trim_upright_slab", UprightSlabBlock::new, BuildingBlocks::gold);
        stairsAndSlab(DUSK_RIB, BuildingBlocks::rib);
        add("dusk_rib_upright_slab", UprightSlabBlock::new, BuildingBlocks::rib);
        add("dusk_rib_steep_slope", p -> new SlopeBlock(SlopeBlock.Pitch.STEEP, p), BuildingBlocks::rib);
        stairsAndSlab(DUSK_PLATE, BuildingBlocks::dusk);
        add("dusk_plate_upright_slab", UprightSlabBlock::new, BuildingBlocks::dusk);
        add("dusk_plate_steep_slope", p -> new SlopeBlock(SlopeBlock.Pitch.STEEP, p), BuildingBlocks::dusk);
        add("night_blue_upright_slab", UprightSlabBlock::new, BuildingBlocks::dusk);
        add("gallery_window_steep_slope", GalleryWindow.Slope::new, () -> dusk().lightLevel(s -> 6));
        add("crystal_panel_slab", CrystalPanelSlabBlock::new, BuildingBlocks::crystal);
        add("crystal_panel_upright_slab", CrystalPanelUprightSlabBlock::new, BuildingBlocks::crystal);
        stairsAndSlab(BRASS_PLATE, BuildingBlocks::brass);
        add("brass_plate_upright_slab", UprightSlabBlock::new, BuildingBlocks::brass);
        add("brass_plate_wall", WallBlock::new, () -> brass().forceSolidOn());
        add("brass_window_pane", PaneBlock::new, () -> pane(MapColor.COLOR_ORANGE).lightLevel(s -> 13));
        add("red_canvas_stairs", Canvas.Stairs::new, BuildingBlocks::canvas);   // a carpet on a flight of steps
        canvasSlabs("red_canvas", BuildingBlocks::canvas);
        canvasSlabs("crimson_canvas", BuildingBlocks::canvas);
        canvasSlabs("teal_canvas", () -> canvas().mapColor(MapColor.TERRACOTTA_CYAN));
        canvasSlabs("ochre_canvas", () -> canvas().mapColor(MapColor.TERRACOTTA_YELLOW));
        add("red_canvas_seam_slab", SeamedCanvas.Slab::new, BuildingBlocks::canvas);
        add("red_canvas_seam_upright_slab", SeamedCanvas.UprightSlab::new, BuildingBlocks::canvas);
        add("cream_plaster_upright_slab", UprightSlabBlock::new, BuildingBlocks::plaster);
        add("deepslate_tile_upright_slab", UprightSlabBlock::new, () -> hard(MapColor.DEEPSLATE, 3.5f, 6, SoundType.DEEPSLATE_TILES));
        add("copper_shingle_upright_slab", UprightSlabBlock::new, () -> metal(MapColor.COLOR_ORANGE, 3, 6));
        add("weathered_copper_shingle_upright_slab", UprightSlabBlock::new, () -> metal(MapColor.WARPED_STEM, 3, 6));
    }

    private BuildingBlocks() {}

    /** All blocks above have entered themselves by the time this is called. */
    public static void register(IEventBus modEventBus) {
        BuildingParts.register(modEventBus);
    }

    public static List<DeferredBlock<? extends Block>> all() {
        return Collections.unmodifiableList(ALL);
    }

    private static <B extends Block> DeferredBlock<B> add(String id, Function<Properties, B> make, Supplier<Properties> properties) {
        return add(id, make, BlockItem::new, properties);
    }

    private static <B extends Block> DeferredBlock<B> add(String id, Function<Properties, B> make, BiFunction<Block, Item.Properties, BlockItem> item, Supplier<Properties> properties) {
        DeferredBlock<B> block = BuildingParts.BLOCKS.register(id, () -> make.apply(properties.get()));
        BuildingParts.ITEMS.registerItem(id, p -> item.apply(block.get(), p));
        ALL.add(block);
        return block;
    }

    private static DeferredBlock<Block> block(String id, Supplier<Properties> properties) {
        return add(id, Block::new, properties);
    }

    private static void slabs(String id, Supplier<Properties> properties) {
        add(id + "_slab", SlabBlock::new, properties);
        add(id + "_upright_slab", UprightSlabBlock::new, properties);
    }

    private static void canvasSlabs(String id, Supplier<Properties> properties) {
        add(id + "_slab", Canvas.Slab::new, properties);
        add(id + "_upright_slab", Canvas.UprightSlab::new, properties);
    }

    private static void stairsAndSlab(DeferredBlock<? extends Block> base, Supplier<Properties> properties) {
        String id = base.getId().getPath().replaceFirst("bricks$", "brick");
        add(id + "_stairs", p -> new StairBlock(base.get().defaultBlockState(), p), properties);
        add(id + "_slab", SlabBlock::new, properties);
    }

    // --- Materials ---------------------------------------------------------------------------------

    private static Properties hard(MapColor color, float hardness, float blast, SoundType sound) {
        return Properties.of().mapColor(color).strength(hardness, blast).requiresCorrectToolForDrops().sound(sound);
    }

    private static Properties metal(MapColor color, float hardness, float blast) {
        return hard(color, hardness, blast, SoundType.COPPER);
    }

    private static Properties iron() {
        return hard(MapColor.METAL, 5, 9, SoundType.NETHERITE_BLOCK);
    }

    private static Properties bronze() {
        return metal(MapColor.COLOR_BROWN, 4, 8);
    }

    private static Properties brass() {
        return metal(MapColor.COLOR_ORANGE, 3.5f, 7);
    }

    private static Properties clock() {
        return metal(MapColor.COLOR_BROWN, 2, 6).noCollission().noOcclusion();
    }

    private static Properties plaster() {
        return hard(MapColor.SAND, 1.5f, 4, SoundType.CALCITE);
    }

    private static Properties canvas() {
        return Properties.of().mapColor(MapColor.COLOR_RED).strength(0.8f).sound(SoundType.WOOL).ignitedByLava();
    }

    private static Properties inlaidRune() {
        return metal(MapColor.COLOR_BLACK, 4, 9).lightLevel(s -> s.getValue(RuneInlayBlock.GLOW).light);
    }

    private static Properties holdstone() {
        return hard(MapColor.TERRACOTTA_LIGHT_GRAY, 2.5f, 7, SoundType.DEEPSLATE_BRICKS);
    }

    private static Properties hearth() {
        return hard(MapColor.COLOR_ORANGE, 1.5f, 3, SoundType.GLASS).lightLevel(s -> 13);
    }

    private static Properties ceramic() {
        return hard(MapColor.QUARTZ, 2.5f, 7, SoundType.CALCITE);
    }

    private static Properties gold() {
        return metal(MapColor.GOLD, 3, 6);
    }

    private static Properties inlay() {
        return hard(MapColor.COLOR_RED, 2, 6, SoundType.CALCITE);
    }

    private static Properties rib() {
        return hard(MapColor.TERRACOTTA_BLUE, 2.5f, 7, SoundType.POLISHED_DEEPSLATE);
    }

    private static Properties dusk() {
        return hard(MapColor.TERRACOTTA_BLUE, 4, 9, SoundType.NETHERITE_BLOCK);
    }

    private static Properties crystal() {
        return hard(MapColor.COLOR_LIGHT_BLUE, 2, 4, SoundType.AMETHYST).lightLevel(s -> s.getValue(LIT) ? 10 : 0);
    }

    /** A small thing of the household that a hand takes away. */
    private static Properties small(SoundType sound) {
        return Properties.of().strength(0.3f).sound(sound).noCollission().noOcclusion();
    }

    private static Properties ladder(MapColor color, SoundType sound) {
        return Properties.of().mapColor(color).forceSolidOff().strength(0.4f).sound(sound).noOcclusion().pushReaction(PushReaction.DESTROY);
    }

    private static Properties glass(MapColor color) {
        return seeThrough(pane(color));
    }

    private static Properties seeThrough(Properties block) {
        return block.isValidSpawn((s, l, p, e) -> false).isRedstoneConductor((s, l, p) -> false).isSuffocating((s, l, p) -> false).isViewBlocking((s, l, p) -> false);
    }

    private static Properties pane(MapColor color) {
        return Properties.of().mapColor(color).strength(0.6f, 1.5f).sound(SoundType.GLASS).noOcclusion();
    }

    private static Properties line() {
        return Properties.of().mapColor(MapColor.COLOR_LIGHT_BLUE).strength(0.3f).sound(SoundType.AMETHYST).noCollission().noOcclusion().pushReaction(PushReaction.DESTROY);
    }

    private static Properties paint() {
        return Properties.of().mapColor(MapColor.COLOR_RED).strength(0.2f).sound(SoundType.CALCITE).noCollission().noOcclusion().pushReaction(PushReaction.DESTROY);
    }

    private static Properties petal() {
        return glass(MapColor.COLOR_LIGHT_BLUE).sound(SoundType.AMETHYST).lightLevel(s -> s.getValue(TONE).light);
    }

    // --- Blocks with a form or state of their own ----------------------------------------------------

    /** Tube wall: hoops cross the axis, and blocks of one tank show no faces between them. */
    public static class HoneyglassBlock extends RotatedPillarBlock {
        HoneyglassBlock(Properties properties) {
            super(properties);
        }

        @Override
        protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
            return neighbor.is(this) || super.skipRendering(state, neighbor, side);
        }

        /** Daylight passes as through plain glass, whichever way the tube runs. */
        @Override
        protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
            return true;
        }

        @Override
        protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
            return 1.0f;
        }
    }

    /** Tank of cooling water. The server lets it boil after a shot; one placed by hand is at rest. */
    public static class QuenchglassBlock extends HoneyglassBlock {
        public static final BooleanProperty BOILING = BooleanProperty.create("boiling");

        QuenchglassBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(BOILING, false));
        }

        /** Whether two blocks hold one body of water. Tubes that run another way are tanks of their own, with glass between: the picture of the water lies across each tube, so it could not run on. */
        public static boolean together(BlockState one, BlockState other) {
            return other.is(one.getBlock()) && other.getValue(AXIS) == one.getValue(AXIS);
        }

        @Override
        protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
            return neighbor.is(this) ? together(state, neighbor) : super.skipRendering(state, neighbor, side);
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(BOILING);
        }
    }

    /** Steel that joins into long plates; sneak with an empty hand to change its colour. */
    public static class ForgedSteelBlock extends Block {
        ForgedSteelBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(TEMPER, Temper.PLAIN));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(TEMPER);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            return ByHand.cycle(state, TEMPER, level, pos, player, SoundEvents.ANVIL_USE, 0.3f, 1.4f);
        }
    }

    /** A piece of a level plank on a hull. It joins nothing: a plank ends where a player sets a joint, by sneaking with an empty hand. */
    public static class StrakeBlock extends Block {
        StrakeBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(PLANK, Plank.RUN));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(PLANK);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            return ByHand.cycle(state, PLANK, level, pos, player, SoundEvents.CHISELED_BOOKSHELF_INSERT, 1, 0.7f);
        }
    }

    public static class EmberPlateBlock extends Block {
        EmberPlateBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(HEAT, 0));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(HEAT);
        }
    }

    /** Plate whose line of heat runs around the four sides next to its foot; `FACING` points at the foot. */
    public static class EmberSeamBlock extends DirectionalBlock {
        private static final MapCodec<EmberSeamBlock> CODEC = simpleCodec(EmberSeamBlock::new);

        EmberSeamBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.DOWN));
        }

        @Override
        protected MapCodec<EmberSeamBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING);
        }

        /** The foot stands against the block it is placed on. */
        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getClickedFace().getOpposite());
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        protected BlockState mirror(BlockState state, Mirror mirror) {
            return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
        }
    }

    public static class CrystalPanelBlock extends Block {
        CrystalPanelBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(LIT, true).setValue(TONE, Tone.CALM));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(LIT, TONE);
        }
    }

    public static class CrystalPanelUprightSlabBlock extends UprightSlabBlock {
        CrystalPanelUprightSlabBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(LIT, true));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(LIT);
        }
    }

    public static class CrystalPanelSlabBlock extends SlabBlock {
        CrystalPanelSlabBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(LIT, true));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(LIT);
        }
    }

    public static class PetalGlassBlock extends TransparentBlock {
        PetalGlassBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(TONE, Tone.CALM));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(TONE);
        }

        /** Plain and veined blocks read as one crystal. */
        @Override
        protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
            return neighbor.getBlock() instanceof PetalGlassBlock;
        }
    }

    /** A blade of wing glass three pixels thick, standing against the side it is placed on. */
    public static class PetalGlassPanelBlock extends DirectionalBlock {
        private static final MapCodec<PetalGlassPanelBlock> CODEC = simpleCodec(PetalGlassPanelBlock::new);

        PetalGlassPanelBlock(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(TONE, Tone.CALM));
        }

        @Override
        protected MapCodec<PetalGlassPanelBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING, TONE);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getClickedFace());
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return switch (state.getValue(FACING)) {
                case NORTH -> box(0, 0, 13, 16, 16, 16);
                case SOUTH -> box(0, 0, 0, 16, 16, 3);
                case WEST -> box(13, 0, 0, 16, 16, 16);
                case EAST -> box(0, 0, 0, 3, 16, 16);
                case UP -> box(0, 0, 0, 16, 3, 16);
                case DOWN -> box(0, 13, 0, 16, 16, 16);
            };
        }

        /** Blades side by side read as one sheet. */
        @Override
        protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
            Direction facing = state.getValue(FACING);
            return neighbor.is(this) && neighbor.getValue(FACING) == facing && side.getAxis() != facing.getAxis();
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        protected BlockState mirror(BlockState state, Mirror mirror) {
            return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
        }
    }

    /** Vanilla keeps the pane constructor to itself. */
    public static class PaneBlock extends IronBarsBlock {
        PaneBlock(Properties properties) {
            super(properties);
        }
    }
}
