package dev.projectneutron.neutron.client.effect;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.ShaderPacks;
import dev.projectneutron.neutron.life.Held;
import dev.projectneutron.neutron.life.Keeper;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.LimitedList;
import dev.projectneutron.neutron.life.Scope;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Fire and smoke of all weapons (D-098). Whoever wants an effect says which, where, which way, and how strong; all else follows from its recipe.
 * From the same seed every player sees the same cloud. Only the client's main thread uses this.
 */
public final class Effects {
    public static final ResourceLocation MUZZLE_BLAST = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "muzzle_blast");

    /** As in {@code pieces.vsh}. */
    static final int FLASHES = 8;

    private record Flash(Vec3 at, float reach, Handfuls.Rank rank, int ticks) {
        float bright(float partial) {
            return Math.clamp(1.0f - (clock - rank.born() + partial) / ticks, 0.0f, 1.0f);
        }
    }

    /** What is in the air of one world. If there are more flashes than light smoke, the weakest does not. */
    record Air(Handfuls handfuls, LimitedList<Flash> lit) {
        Air(Lifetime life) {
            this(new Handfuls(life), new LimitedList<>(life, FLASHES, (all, fresh) -> Stream.concat(all.stream(), Stream.of(fresh)).min(Comparator.comparing(Flash::rank)).orElseThrow()));
        }
    }

    /** All recipes that were read; {@code rows}: where the kinds of each begin among all {@code kinds}. */
    private record Book(Map<ResourceLocation, Recipe> recipes, Map<ResourceLocation, Integer> rows, float[] kinds) {}

    private static final Held<Book> BOOK = new Held<>(Scope.RESOURCES, "recipes of effects");
    static final Keeper<Air> AIR = new Keeper<>(Scope.CLIENT_WORLD, "effects in the air", Air::new);
    private static final Keeper<EffectCard> CARD = new Keeper<>(Scope.CLIENT_WORLD, "effects on the graphics card", life -> new EffectCard(life, BOOK.get().kinds));
    private static final Guard GUARD = new Guard("Effects", () -> {
        try {
            AIR.end();
        } finally {
            CARD.end();
        }
    });
    /** Ticks since the game started, as this client counts them: the world's own clock is put right by the server now and then. */
    private static int clock;

    private Effects() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener((RegisterClientReloadListenersEvent event) -> event.registerReloadListener(new Recipes()));
        NeoForge.EVENT_BUS.addListener(Effects::onRenderLevelStage);
    }

    static void cook(Map<ResourceLocation, Recipe> read) {
        List<Recipe.Piece> all = new ArrayList<>();
        Map<ResourceLocation, Integer> begins = new java.util.HashMap<>();
        read.forEach((id, recipe) -> {
            begins.put(id, all.size());
            all.addAll(recipe.pieces());
        });
        float[] numbers = new float[Recipe.FLOATS * all.size()];
        for (int i = 0; i < all.size(); i++) {
            System.arraycopy(all.get(i).numbers(), 0, numbers, Recipe.FLOATS * i, Recipe.FLOATS);
        }
        AIR.end();
        CARD.end();
        BOOK.set(new Book(Map.copyOf(read), Map.copyOf(begins), numbers));
    }

    /**
     * @param way      of length 1
     * @param strength the cube root of its energy, 1 for a shot of 800 mm: eight times the energy is twice as large
     * @param seed     the same for every player
     */
    public static void burst(ClientLevel level, ResourceLocation effect, Vec3 place, Vec3 way, float strength, int seed) {
        Book book = BOOK.get();
        Recipe recipe = book == null ? null : book.recipes.get(effect);
        if (recipe == null || !(strength > 0.0f)) {
            return;
        }
        GUARD.run(() -> {
            Air air = add(level, book.rows.get(effect), recipe, place, way, strength, seed, clock);
            Recipe.Glow glow = recipe.glow();
            if (glow.ticks() > 0) {
                air.lit.add(new Flash(place.add(way.scale(glow.ahead() * strength)), glow.reach() * strength, new Handfuls.Rank(recipe.weight(), strength, clock, seed), glow.ticks()));
            }
        });
        if (GUARD.isOff()) {
            plainly(level, place, way, strength);
        }
    }

    /**
     * What something that flies leaves behind it in one tick, evenly along its way.
     *
     * @param end   where it is left behind at the end of this tick, and {@code step}: the way there from the end of the last one
     * @param flown the length of all its steps so far, this one included, in blocks
     * @param way   where the pieces are blown to, of length 1
     * @param seed  the same for the whole trail, and {@code tick}: how often it was told of before
     */
    public static void trail(ClientLevel level, ResourceLocation effect, Vec3 end, Vec3 step, float flown, Vec3 way, float strength, int seed, int tick) {
        Book book = BOOK.get();
        Recipe recipe = book == null ? null : book.recipes.get(effect);
        if (recipe == null || !(strength > 0.0f)) {
            return;
        }
        BlockPos at = BlockPos.containing(end);
        GUARD.run(() -> AIR.get().handfuls.add(recipe, book.rows.get(effect), end, way, strength, seed, Handfuls.seed(seed, -2, tick), step, flown, clock, clock, level.getBrightness(LightLayer.SKY, at), level.getBrightness(LightLayer.BLOCK, at)));
    }

    /** As {@link #burst}, but it began so many ticks ago: what is left of it, without its flash. */
    public static void old(ClientLevel level, ResourceLocation effect, Vec3 place, Vec3 way, float strength, int seed, int age) {
        Book book = BOOK.get();
        Recipe recipe = book == null ? null : book.recipes.get(effect);
        if (recipe != null && strength > 0.0f) {
            GUARD.run(() -> add(level, book.rows.get(effect), recipe, place, way, strength, seed, clock - age));
        }
    }

    private static Air add(ClientLevel level, int row, Recipe recipe, Vec3 place, Vec3 way, float strength, int seed, int born) {
        BlockPos at = BlockPos.containing(place);
        Air air = AIR.get();
        air.handfuls.add(recipe, row, place, way, strength, seed, born, clock, level.getBrightness(LightLayer.SKY, at), level.getBrightness(LightLayer.BLOCK, at));
        return air;
    }

    /** Where our own drawing has failed: a little of the game's own smoke still tells where it came from. */
    private static void plainly(ClientLevel level, Vec3 place, Vec3 way, float strength) {
        for (int i = 0; i < 12; i++) {
            Vec3 at = place.add(way.scale(12.0 * strength * level.random.nextDouble()));
            level.addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, true, at.x, at.y, at.z, 0.0, 0.02, 0.0);
        }
    }

    /** Once for each tick in which the world goes on. */
    public static void tick() {
        clock++;
        Air air = AIR.ifMade();
        if (air != null) {
            GUARD.run(() -> {
                air.handfuls.tick(clock);
                air.lit.removeIf(flash -> clock - flash.rank.born() >= flash.ticks);
            });
        }
    }

    /** Behind the blocks and before glass, so that one sees smoke through a window. While recipes are read again there are none for a few frames, and nothing is drawn. */
    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        ClientLevel level = Minecraft.getInstance().level;
        Air air = AIR.ifMade();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || level == null || air == null || BOOK.get() == null) {
            return;
        }
        GUARD.run(() -> {
            if (air.handfuls.alive() > 0) {
                try (EffectCard.Scope before = new EffectCard.Scope()) {
                    draw(level, event, air.handfuls, air.lit.view());
                }
            }
        });
    }

    private static void draw(ClientLevel level, RenderLevelStageEvent event, Handfuls handfuls, List<Flash> lit) {
        Minecraft game = Minecraft.getInstance();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 eye = event.getCamera().getPosition();
        handfuls.near(eye, clock);
        var lens = event.getProjectionMatrix();
        Quality quality = Quality.now();
        List<Handfuls.Shown> shown = handfuls.shown(new Handfuls.View(eye, lens.m11(), lens.m11() / lens.m00(), game.getMainRenderTarget().height),
            (middle, reach) -> event.getFrustum().isVisible(AABB.ofSize(middle, 2.0 * reach, 2.0 * reach, 2.0 * reach)), quality.layers, quality.dust, clock);
        if (shown.isEmpty()) {
            return;
        }
        List<EffectCard.Flash> flashes = lit.stream().map(flash -> new EffectCard.Flash(flash.at.subtract(handfuls.origin()).toVector3f(), flash.reach, flash.bright(partial), flash.rank.born() - handfuls.since())).toList();
        EffectCard.Frame frame = new EffectCard.Frame(event.getModelViewMatrix(), lens, event.getCamera(), clock - handfuls.since() + partial, light(level, partial), flashes, quality.soft);
        EffectCard card = CARD.get();
        card.write(handfuls);
        if (ShaderPacks.inUse()) {
            card.handOver(shown, frame, handfuls.origin());
        } else {
            card.draw(shown, frame, handfuls.origin());
        }
    }

    /**
     * What the player lets particles cost, by the game's own setting.
     *
     * @param layers so many times all pieces together may cover the picture
     * @param dust   the share of dust that is drawn
     * @param soft   whether they lose pixels at walls, which takes a copy of all depths
     */
    private record Quality(double layers, double dust, boolean soft) {
        static Quality now() {
            return switch (Minecraft.getInstance().options.particles().get()) {
                case ALL -> new Quality(150.0, 1.0, true);
                case DECREASED -> new Quality(30.0, 0.6, true);
                case MINIMAL -> new Quality(5.0, 0.3, false);
            };
        }
    }

    /** Sun, sky and ground as smoke sees them: much of the sky's blue is taken out, as our smoke is a warm grey. */
    private static EffectCard.Light light(ClientLevel level, float partial) {
        float turn = level.getSunAngle(partial), height = (float) Math.cos(turn);
        float day = Math.clamp(3.0f * height + 0.35f, 0.0f, 1.0f), low = 1.0f - Math.clamp(2.5f * height, 0.0f, 1.0f), dry = 1.0f - 0.7f * level.getRainLevel(partial);
        Vec3 blue = level.getSkyColor(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition(), partial);
        float grey = (float) (0.3 * blue.x + 0.59 * blue.y + 0.11 * blue.z);
        Vector3f sky = new Vector3f((float) blue.x, (float) blue.y, (float) blue.z).lerp(new Vector3f(grey, grey, grey), 0.7f).mul(0.75f).add(0.12f, 0.13f, 0.17f);
        Vector3f sun = new Vector3f(0.80f, 0.74f, 0.62f).lerp(new Vector3f(1.0f, 0.52f, 0.22f), low).mul(day * dry).add(0.10f, 0.12f, 0.18f);
        Vector3f way = new Vector3f((float) -Math.sin(turn), height, 0.0f).mul(height > -0.12f ? 1.0f : -1.0f);
        return new EffectCard.Light(way, sun, sky, new Vector3f(sky).mul(0.55f), RenderSystem.getShaderFogColor(), RenderSystem.getShaderFogStart(), RenderSystem.getShaderFogEnd());
    }
}
