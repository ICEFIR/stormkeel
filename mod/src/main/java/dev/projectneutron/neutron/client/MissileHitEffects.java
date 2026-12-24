package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.compat.ShaderPacks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Client-side crystal missile hit and ignition effects: a faceted blue-white crystal star with wall and ground glow,
 * a single pale-blue ring in the hit plane, fast-falling crystal splinters, and a lingering post-hit trail.
 *
 * <p>Every effect parameter lives in {@link #TABLE} apart from the drawing code so a shared GPU effects system can
 * adopt it directly. Under shader packs ({@link ShaderPacks#inUse()}) that draw additive lightning layers black,
 * glowing pieces fall back to full-bright solid surfaces tapered to vanish as alpha drops.
 */
final class MissileHitEffects {
    private static final ResourceLocation WHITE = ResourceLocation.fromNamespaceAndPath("neoforge", "white");
    static final int MAX_ACTIVE_PER_KIND = 64;
    private static final double FLOOR_SCAN_DEPTH = 16.0;

    /**
     * Pure data specification for one effect piece kind. Every field directly drives the renderer through
     * {@link #sample(PieceSpec, float)} and {@link #sampleTrailVertex(float, float, boolean)}.
     */
    record PieceSpec(
        String kind,
        int count,
        float sizeStart,
        float sizeEnd,
        float sizeCurve,
        float speedMin,
        float speedMax,
        float spreadRad,
        float drag,
        float gravity,
        float spinRadPerSec,
        int riseTicks,
        int lifeTicks,
        int colorStartRgb,
        int colorEndRgb,
        float alphaStart,
        float alphaEnd,
        boolean glows
    ) {}

    /** Evaluated size, alpha, and RGB at a given age (or trail vertex) for one {@link PieceSpec}. */
    record Sample(float size, float alpha, float r, float g, float b) {}

    @FunctionalInterface
    interface WorldClipper {
        @Nullable SubLevelAdapter.WorldHit clip(Vec3 from, Vec3 to);
    }

    static final PieceSpec IGNITION_FLARE = new PieceSpec(
        "ignition_flare", 6, 0.65f, 1.80f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        1, 5, 0xFFF3B0, 0xFFE878, 0.90f, 0.0f, true
    );
    static final PieceSpec STAR_CORE = new PieceSpec(
        "star_core", 2, 0.40f, 1.16f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        2, 12, 0xFFFFFF, 0xADEDFF, 0.98f, 0.0f, true
    );
    static final PieceSpec STAR_FACETS = new PieceSpec(
        "star_facets", 6, 0.90f, 2.62f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        2, 12, 0xFFFFFF, 0xADEFFF, 0.96f, 0.0f, true
    );
    static final PieceSpec WALL_GLOW = new PieceSpec(
        "wall_glow", 1, 1.14f, 3.30f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        2, 12, 0x9EE6FF, 0x9EE6FF, 0.62f, 0.0f, true
    );
    static final PieceSpec GROUND_GLOW = new PieceSpec(
        "ground_glow", 1, 1.75f, 5.06f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        2, 12, 0x94E0FF, 0x94E0FF, 0.48f, 0.0f, true
    );
    static final PieceSpec WALL_RING = new PieceSpec(
        "wall_ring", 1, 0.55f, 4.90f, 0.65f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        0, 12, 0xBDEDFF, 0xBDEDFF, 0.88f, 0.0f, true
    );
    static final PieceSpec CRYSTAL_SPLINTERS_CYAN = new PieceSpec(
        "crystal_splinters_cyan", 9, 1.65f, 1.07f, 1.0f, 17.5f, 32.0f, 0.94f, 0.18f, 22.0f, 52.0f,
        0, 17, 0xD4F8FF, 0x8CE3FF, 0.98f, 0.0f, true
    );
    static final PieceSpec CRYSTAL_SPLINTERS_GOLD = new PieceSpec(
        "crystal_splinters_gold", 3, 1.75f, 1.14f, 1.0f, 19.0f, 31.0f, 0.88f, 0.18f, 22.0f, 52.0f,
        0, 17, 0xFFF5C2, 0xFFDC7A, 0.98f, 0.0f, true
    );
    /**
     * Lingering post-hit ribbon: {@code sizeStart}/{@code sizeEnd} are head and tail half-widths along the ribbon,
     * {@code colorStartRgb}/{@code colorEndRgb} are head and tail colours, and {@code alphaStart}/{@code alphaEnd}
     * fade over {@code lifeTicks} while trimming from the tail.
     */
    static final PieceSpec LINGERING_TRAIL = new PieceSpec(
        "lingering_trail", 1, 0.34f, 0.07f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        0, 13, 0xF5F7F0, 0x8FDBFF, 0.84f, 0.0f, true
    );

    static final List<PieceSpec> SPECS = List.of(
        IGNITION_FLARE, STAR_CORE, STAR_FACETS, WALL_GLOW, GROUND_GLOW, WALL_RING,
        CRYSTAL_SPLINTERS_CYAN, CRYSTAL_SPLINTERS_GOLD, LINGERING_TRAIL
    );
    static final Map<String, PieceSpec> TABLE = SPECS.stream()
        .collect(Collectors.toUnmodifiableMap(PieceSpec::kind, Function.identity()));

    private static final class Splinter {
        final PieceSpec spec;
        final Vec3 dir;
        final float speed;
        final float phase;

        Splinter(PieceSpec spec, Vec3 dir, float speed, float phase) {
            this.spec = spec;
            this.dir = dir;
            this.speed = speed;
            this.phase = phase;
        }
    }

    private static final class CrystalBurst {
        final Vec3 at;
        final Vec3 faceNormal;
        /** Actual world floor height intersected below the hit, or {@link Double#NaN} if airborne. */
        final double groundY;
        final Splinter[] splinters;
        int age;

        CrystalBurst(Vec3 at, Vec3 faceNormal, double groundY) {
            this.at = at;
            this.faceNormal = faceNormal.lengthSqr() > 1e-6 ? faceNormal.normalize() : new Vec3(-1.0, 0.0, 0.0);
            this.groundY = groundY;
            int total = CRYSTAL_SPLINTERS_CYAN.count() + CRYSTAL_SPLINTERS_GOLD.count();
            this.splinters = new Splinter[total];

            Vec3 ref = Math.abs(this.faceNormal.y) < 0.9 ? new Vec3(0.0, 1.0, 0.0) : new Vec3(1.0, 0.0, 0.0);
            Vec3 u = this.faceNormal.cross(ref).normalize();
            Vec3 v = this.faceNormal.cross(u).normalize();
            double seed = at.x * 1.37 + at.y * 2.13 + at.z * 3.19;
            int cyanLeft = CRYSTAL_SPLINTERS_CYAN.count();
            int goldLeft = CRYSTAL_SPLINTERS_GOLD.count();
            for (int i = 0; i < total; i++) {
                PieceSpec spec;
                if (goldLeft > 0 && ((i % 4) == 0 || cyanLeft == 0)) {
                    spec = CRYSTAL_SPLINTERS_GOLD;
                    goldLeft--;
                } else {
                    spec = CRYSTAL_SPLINTERS_CYAN;
                    cyanLeft--;
                }
                double frac = (i + 0.5) / total;
                double angle = (2.0 * Math.PI * frac) + seed * 0.4 + ((i % 3) - 1) * 0.14;
                double spread = 0.52 + Math.max(0.0, spec.spreadRad() - 0.52) * (((i * 5) % 7) / 6.0);
                double out = 0.58 + 0.35 * (((i * 3) % 5) / 4.0);
                double lift = this.faceNormal.y < -0.5 ? -0.10 : (0.34 + 0.20 * ((i % 4) / 3.0));
                Vec3 dir = this.faceNormal.scale(out)
                    .add(u.scale(Math.cos(angle) * spread))
                    .add(v.scale(Math.sin(angle) * spread))
                    .add(0.0, lift, 0.0)
                    .normalize();
                float speed = lerp(spec.speedMin(), spec.speedMax(), ((i * 7) % 11) / 10.0f);
                this.splinters[i] = new Splinter(spec, dir, speed, i * 2.1f);
            }
        }
    }

    private static final class IgnitionFlare {
        final Vec3 at;
        int age;

        IgnitionFlare(Vec3 at) {
            this.at = at;
        }
    }

    private static final class LingeringTrail {
        final Vec3[] pts;
        int age;

        LingeringTrail(Vec3[] pts) {
            this.pts = pts;
        }
    }

    private static final Deque<CrystalBurst> BURSTS = new ArrayDeque<>();
    private static final Deque<IgnitionFlare> IGNITIONS = new ArrayDeque<>();
    private static final Deque<LingeringTrail> LINGERING = new ArrayDeque<>();

    private MissileHitEffects() {}

    static void clear() {
        BURSTS.clear();
        IGNITIONS.clear();
        LINGERING.clear();
    }

    static boolean hasActive() {
        return !BURSTS.isEmpty() || !IGNITIONS.isEmpty() || !LINGERING.isEmpty();
    }

    static int activeBurstCount() {
        return BURSTS.size();
    }

    static int activeIgnitionCount() {
        return IGNITIONS.size();
    }

    static int activeTrailCount() {
        return LINGERING.size();
    }

    static int newestBurstAge() {
        CrystalBurst last = BURSTS.peekLast();
        return last != null ? last.age : -1;
    }

    static int newestTrailAge() {
        LingeringTrail last = LINGERING.peekLast();
        return last != null ? last.age : -1;
    }

    static double newestBurstGroundY() {
        CrystalBurst last = BURSTS.peekLast();
        return last != null ? last.groundY : Double.NaN;
    }

    /**
     * Evaluates size, alpha, and RGB directly from a {@link PieceSpec} at {@code ageTicks}. Used verbatim by the draw
     * path for every non-trail piece so table values match rendered geometry.
     */
    static Sample sample(PieceSpec spec, float ageTicks) {
        if (ageTicks < 0.0f || ageTicks >= spec.lifeTicks()) {
            return new Sample(spec.sizeEnd(), spec.alphaEnd(), red(spec.colorEndRgb()), green(spec.colorEndRgb()), blue(spec.colorEndRgb()));
        }
        float lifeT = ageTicks / spec.lifeTicks();
        float size;
        float alpha;
        if (spec.riseTicks() > 0) {
            float up = spec.riseTicks();
            float down = Math.max(1.0f, spec.lifeTicks() - up);
            if (ageTicks <= up) {
                float u = ageTicks / up;
                float env = (float) Math.pow(u, 0.50);
                float growth = (float) Math.sin(u * Math.PI * 0.5);
                size = lerp(spec.sizeStart(), spec.sizeEnd() * 0.91f, growth);
                alpha = lerp(spec.alphaEnd(), spec.alphaStart(), env);
            } else {
                float d = (ageTicks - up) / down;
                float env = (float) Math.pow(Math.max(0.0f, 1.0f - d), 1.55);
                size = lerp(spec.sizeEnd() * 0.91f, spec.sizeEnd(), d);
                alpha = lerp(spec.alphaEnd(), spec.alphaStart(), env);
            }
        } else {
            float shaped = spec.sizeCurve() == 1.0f ? lifeT : (float) Math.pow(lifeT, spec.sizeCurve());
            size = lerp(spec.sizeStart(), spec.sizeEnd(), shaped);
            float env = Math.max(0.0f, 1.0f - lifeT * lifeT);
            alpha = lerp(spec.alphaEnd(), spec.alphaStart(), env);
        }
        float r = lerp(red(spec.colorStartRgb()), red(spec.colorEndRgb()), lifeT);
        float g = lerp(green(spec.colorStartRgb()), green(spec.colorEndRgb()), lifeT);
        float b = lerp(blue(spec.colorStartRgb()), blue(spec.colorEndRgb()), lifeT);
        return new Sample(size, alpha, r, g, b);
    }

    /**
     * Evaluates one vertex along the lingering ribbon at spatial position {@code posFrac} (0 = tail, 1 = head) and
     * {@code ageTicks}. Used verbatim by {@link #ribbonPoints} so width, alpha, and colour match the spec table.
     */
    static Sample sampleTrailVertex(float posFrac, float ageTicks, boolean solid) {
        int life = LINGERING_TRAIL.lifeTicks();
        if (ageTicks < 0.0f || ageTicks >= life) {
            return new Sample(0.0f, LINGERING_TRAIL.alphaEnd(), red(LINGERING_TRAIL.colorEndRgb()), green(LINGERING_TRAIL.colorEndRgb()), blue(LINGERING_TRAIL.colorEndRgb()));
        }
        float fadeT = ageTicks / life;
        float ageEnv = (1.0f - fadeT) * (1.0f - fadeT * 0.45f);
        float tailCut = fadeT * 0.85f;
        float vis = Math.clamp((posFrac - tailCut) / Math.max(0.05f, 1.0f - tailCut), 0.0f, 1.0f);
        float smooth = vis * vis * (3.0f - 2.0f * vis);
        float baseWidth = lerp(LINGERING_TRAIL.sizeEnd(), LINGERING_TRAIL.sizeStart(), smooth);
        float width = baseWidth * (solid ? ageEnv * smooth : (0.65f + 0.35f * ageEnv));
        float alpha = lerp(LINGERING_TRAIL.alphaEnd(), LINGERING_TRAIL.alphaStart(), smooth * ageEnv);
        float r = lerp(red(LINGERING_TRAIL.colorEndRgb()), red(LINGERING_TRAIL.colorStartRgb()), smooth);
        float g = lerp(green(LINGERING_TRAIL.colorEndRgb()), green(LINGERING_TRAIL.colorStartRgb()), smooth);
        float b = lerp(blue(LINGERING_TRAIL.colorEndRgb()), blue(LINGERING_TRAIL.colorStartRgb()), smooth);
        return new Sample(width, alpha, r, g, b);
    }

    /** Counts how many splinters of the newest burst are visible (above any floor) at {@code ageTicks}. */
    static int visibleSplintersAt(float ageTicks) {
        CrystalBurst b = BURSTS.peekLast();
        if (b == null) {
            return 0;
        }
        int visible = 0;
        float elapsed = ageTicks * 0.05f;
        Vec3 origin = b.at.add(b.faceNormal.scale(0.22));
        for (Splinter sp : b.splinters) {
            if (ageTicks >= sp.spec.lifeTicks()) {
                continue;
            }
            float t = ageTicks / sp.spec.lifeTicks();
            float dist = sp.speed * elapsed * (1.0f - sp.spec.drag() * t);
            double drop = 0.5 * sp.spec.gravity() * elapsed * elapsed;
            double tipY = origin.y + sp.dir.y * dist - drop;
            if (!Double.isNaN(b.groundY) && tipY < b.groundY + 0.08) {
                continue;
            }
            visible++;
        }
        return visible;
    }

    static void tick() {
        int burstLife = Math.max(
            Math.max(CRYSTAL_SPLINTERS_CYAN.lifeTicks(), CRYSTAL_SPLINTERS_GOLD.lifeTicks()),
            Math.max(STAR_FACETS.lifeTicks(), WALL_RING.lifeTicks())
        );
        tickQueue(BURSTS, b -> ++b.age >= burstLife);
        tickQueue(IGNITIONS, f -> ++f.age >= IGNITION_FLARE.lifeTicks());
        tickQueue(LINGERING, tr -> ++tr.age >= LINGERING_TRAIL.lifeTicks());
    }

    private static <T> void tickQueue(Deque<T> queue, java.util.function.Predicate<T> expired) {
        Iterator<T> it = queue.iterator();
        while (it.hasNext()) {
            if (expired.test(it.next())) {
                it.remove();
            }
        }
    }

    static void spawnIgnition(Vec3 tail) {
        trimToCap(IGNITIONS);
        IGNITIONS.addLast(new IgnitionFlare(tail));
    }

    static void spawnBurst(ClientLevel level, Vec3 at, Vec3 faceNormal) {
        Vec3 n = faceNormal.lengthSqr() > 1e-6 ? faceNormal.normalize() : new Vec3(-1.0, 0.0, 0.0);
        double groundY = findFloorBelow(at, n, (from, to) -> SubLevelAdapter.clipWorld(level, from, to));
        spawnBurstAtGround(at, n, groundY);
    }

    /**
     * Casts a real downward ray strictly outside the struck surface through {@code clipper} (which handles both
     * fractional collision shapes and rotated Sable ships), returning {@link Double#NaN} when airborne.
     */
    static double findFloorBelow(Vec3 at, Vec3 faceNormal, WorldClipper clipper) {
        Vec3 n = faceNormal.lengthSqr() > 1e-6 ? faceNormal.normalize() : new Vec3(-1.0, 0.0, 0.0);
        Vec3 probe = at.add(n.scale(n.y < -0.5 ? 0.35 : 1.1));
        Vec3 start = new Vec3(probe.x, Math.min(at.y, probe.y) - 0.02, probe.z);
        Vec3 end = new Vec3(start.x, start.y - FLOOR_SCAN_DEPTH, start.z);
        SubLevelAdapter.WorldHit floor = clipper.clip(start, end);
        if (floor == null || floor.point().y > start.y + 1e-4) {
            return Double.NaN;
        }
        return floor.point().y;
    }

    /** Pure overload (no world lookup) for deterministic lifecycle tests. Pass {@link Double#NaN} for open air. */
    static void spawnBurstAtGround(Vec3 at, Vec3 faceNormal, double groundY) {
        trimToCap(BURSTS);
        BURSTS.addLast(new CrystalBurst(at, faceNormal, groundY));
    }

    /** Hands off a missile's trail at end of flight so it stays in the air and fades from the tail. */
    static void keepTrail(@Nullable Deque<Vec3> trail, Vec3 endPoint) {
        if (trail == null || trail.isEmpty()) {
            return;
        }
        Vec3[] pts = new Vec3[trail.size() + 1];
        int i = 0;
        for (Vec3 p : trail) {
            pts[i++] = p;
        }
        pts[i] = endPoint;
        trimToCap(LINGERING);
        LINGERING.addLast(new LingeringTrail(pts));
    }

    /** Dominant outward cardinal face normal opposing incoming heading when the hit block already broke. */
    static Vec3 dominantFaceNormal(Vec3 heading) {
        if (heading.lengthSqr() <= 1e-8) {
            return new Vec3(0.0, 1.0, 0.0);
        }
        double ax = Math.abs(heading.x);
        double ay = Math.abs(heading.y);
        double az = Math.abs(heading.z);
        if (ax >= ay && ax >= az) {
            return new Vec3(heading.x >= 0.0 ? -1.0 : 1.0, 0.0, 0.0);
        }
        if (ay >= az) {
            return new Vec3(0.0, heading.y >= 0.0 ? -1.0 : 1.0, 0.0);
        }
        return new Vec3(0.0, 0.0, heading.z >= 0.0 ? -1.0 : 1.0);
    }

    private static <T> void trimToCap(Deque<T> queue) {
        while (queue.size() >= MAX_ACTIVE_PER_KIND) {
            queue.removeFirst();
        }
    }

    // --- Drawing ---

    /** Renders active lingering trails, ignition star-flares, and crystal impact bursts. */
    static void render(PoseStack pose, MultiBufferSource.BufferSource buffers, Vec3 eye, float partial) {
        if (!hasActive()) {
            return;
        }
        boolean packed = ShaderPacks.inUse();
        VertexConsumer out = buffers.getBuffer(packed ? RenderType.solid() : RenderType.lightning());
        TextureAtlasSprite white = packed
            ? Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(WHITE)
            : null;
        PoseStack.Pose current = pose.last();

        renderLingeringTrails(out, white, current, eye, partial);
        renderIgnitions(out, white, current, eye, partial);
        renderBursts(out, white, current, eye, partial);
    }

    private static void renderLingeringTrails(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose, Vec3 eye, float partial
    ) {
        int life = LINGERING_TRAIL.lifeTicks();
        for (LingeringTrail tr : LINGERING) {
            float ageTicks = tr.age + partial;
            if (ageTicks >= life) {
                continue;
            }
            ribbonPoints(out, white, pose, eye, tr.pts, ageTicks, LINGERING_TRAIL.glows());
        }
    }

    private static void renderIgnitions(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose, Vec3 eye, float partial
    ) {
        for (IgnitionFlare f : IGNITIONS) {
            float ageTicks = f.age + partial;
            if (ageTicks >= IGNITION_FLARE.lifeTicks()) {
                continue;
            }
            Sample s = sample(IGNITION_FLARE, ageTicks);
            float alphaRatio = s.alpha() / IGNITION_FLARE.alphaStart();
            float solidScale = white != null ? Math.max(0.05f, alphaRatio) : 1.0f;
            float reach = s.size() * solidScale;
            float halfWide = 0.22f * (0.4f + 0.6f * alphaRatio) * solidScale;
            starBurst(out, white, pose, f.at.subtract(eye), reach, halfWide, s.r(), s.g(), s.b(), s.alpha(), IGNITION_FLARE.glows());
        }
    }

    private static void renderBursts(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose, Vec3 eye, float partial
    ) {
        boolean solid = white != null;
        for (CrystalBurst b : BURSTS) {
            float ageTicks = b.age + partial;
            Vec3 center = b.at.subtract(eye);
            Vec3 n = b.faceNormal;

            // 1. Crystal star (4-5 blocks across at peak), up in 2 ticks, out over 10, + wall & ground light wash
            if (ageTicks < STAR_FACETS.lifeTicks()) {
                Sample coreS = sample(STAR_CORE, ageTicks);
                Sample facetS = sample(STAR_FACETS, ageTicks);
                float alphaRatio = facetS.alpha() / STAR_FACETS.alphaStart();
                float solidScale = solid ? Math.max(0.0f, alphaRatio) : 1.0f;
                Vec3 starCenter = center.add(n.scale(0.18));
                float coreR = coreS.size() * solidScale;
                float facetReach = facetS.size() * solidScale;
                float facetWide = 0.64f * (0.55f + 0.45f * alphaRatio) * solidScale;
                if (coreR > 0.04f) {
                    octaCore(out, white, pose, starCenter, coreR * 0.62f, 1.00f, 1.00f, 1.00f, coreS.alpha(), STAR_CORE.glows());
                    if (!solid) {
                        octaCore(out, null, pose, starCenter, coreR, coreS.r(), coreS.g(), coreS.b(), coreS.alpha() * 0.65f, STAR_CORE.glows());
                    }
                    crystalStarFacets(out, white, pose, starCenter, n, facetReach, facetWide, facetS);
                }
                if (!solid) {
                    Sample wallS = sample(WALL_GLOW, ageTicks);
                    Vec3 wallPos = center.add(n.scale(0.05));
                    glowDisc(out, pose, wallPos, n, wallS.size(), wallS.r(), wallS.g(), wallS.b(), wallS.alpha());
                    if (!Double.isNaN(b.groundY)) {
                        Sample groundS = sample(GROUND_GLOW, ageTicks);
                        Vec3 groundPos = new Vec3(b.at.x + n.x * 1.4, b.groundY + 0.04, b.at.z + n.z * 1.4).subtract(eye);
                        glowDisc(out, pose, groundPos, new Vec3(0.0, 1.0, 0.0), groundS.size(), groundS.r(), groundS.g(), groundS.b(), groundS.alpha());
                    }
                }
            }

            // 2. Single thin pale-blue ring in the plane of the hit face, driven directly by sample(WALL_RING, ageTicks)
            if (ageTicks < WALL_RING.lifeTicks()) {
                Sample ringS = sample(WALL_RING, ageTicks);
                float rt = ageTicks / WALL_RING.lifeTicks();
                float ringWidth = solid
                    ? Math.max(0.02f, (1.0f - rt) * (1.0f - rt) * 0.22f)
                    : Math.max(0.11f, (1.0f - rt * 0.55f) * 0.24f);
                if (!solid || ringWidth > 0.025f) {
                    Vec3 ringPos = center.add(n.scale(0.08));
                    ring(out, white, pose, ringPos, n, ringS.size(), ringWidth, ringS.r(), ringS.g(), ringS.b(), ringS.alpha(), WALL_RING.glows());
                }
            }

            // 3. Fewer, larger fast-falling crystal splinters spraying outward from the wall, out in < 1s
            float elapsed = ageTicks * 0.05f;
            Vec3 shardOrigin = center.add(n.scale(0.22));
            for (Splinter sp : b.splinters) {
                if (ageTicks >= sp.spec.lifeTicks()) {
                    continue;
                }
                Sample s = sample(sp.spec, ageTicks);
                float st = ageTicks / sp.spec.lifeTicks();
                float solidShrink = solid ? Math.max(0.0f, s.alpha() / sp.spec.alphaStart()) : 1.0f;
                float dist = sp.speed * elapsed * (1.0f - sp.spec.drag() * st);
                double drop = 0.5 * sp.spec.gravity() * elapsed * elapsed;
                Vec3 tip = shardOrigin.add(sp.dir.x * dist, sp.dir.y * dist - drop, sp.dir.z * dist);
                if (!Double.isNaN(b.groundY) && tip.y < (b.groundY + 0.08) - eye.y) {
                    continue;
                }
                Vec3 vel = new Vec3(sp.dir.x * sp.speed, sp.dir.y * sp.speed - sp.spec.gravity() * elapsed, sp.dir.z * sp.speed);
                Vec3 axis = vel.lengthSqr() > 1e-6 ? vel.normalize() : sp.dir;
                float len = s.size() * solidShrink;
                float wide = (s.size() * 0.17f) * solidShrink;
                if (len < 0.05f || wide < 0.02f) {
                    continue;
                }
                float glint = 0.78f + 0.22f * (float) Math.sin(elapsed * sp.spec.spinRadPerSec() + sp.phase);
                shard(out, white, pose, tip, axis, len, wide, s.r() * glint, s.g() * glint, s.b() * glint, s.alpha(), sp.spec.glows());
            }
        }
    }

    private static void octaCore(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 c, float r, float cr, float cg, float cb, float a, boolean glows
    ) {
        float cx = (float) c.x, cy = (float) c.y, cz = (float) c.z;
        float[][] eq = {{cx + r, cy, cz}, {cx, cy, cz + r}, {cx - r, cy, cz}, {cx, cy, cz - r}};
        Vec3 top = new Vec3(cx, cy + r * 1.15f, cz);
        Vec3 bot = new Vec3(cx, cy - r * 1.15f, cz);
        for (int i = 0; i < 4; i++) {
            Vec3 p0 = new Vec3(eq[i][0], eq[i][1], eq[i][2]);
            Vec3 p1 = new Vec3(eq[(i + 1) % 4][0], eq[(i + 1) % 4][1], eq[(i + 1) % 4][2]);
            emitQuad(out, white, pose, top, p0, p1, top,
                1.0f, 1.0f, 1.0f, a, cr, cg, cb, a * 0.78f, cr, cg, cb, a * 0.78f, 1.0f, 1.0f, 1.0f, a, glows);
            emitQuad(out, white, pose, bot, p1, p0, bot,
                1.0f, 1.0f, 1.0f, a, cr, cg, cb, a * 0.78f, cr, cg, cb, a * 0.78f, 1.0f, 1.0f, 1.0f, a, glows);
        }
    }

    private static void crystalStarFacets(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 c, Vec3 normal, float reach, float halfWide, Sample s
    ) {
        Vec3 n = normal.normalize();
        Vec3 ref = Math.abs(n.y) < 0.9 ? new Vec3(0.0, 1.0, 0.0) : new Vec3(1.0, 0.0, 0.0);
        Vec3 u = n.cross(ref).normalize();
        Vec3 v = n.cross(u).normalize();
        Vec3[] dirs = {
            v,
            u,
            v.add(u).normalize(),
            v.subtract(u).normalize(),
            n.scale(0.88).add(v.scale(0.28)).normalize(),
            n.scale(0.88).add(u.scale(0.32)).normalize()
        };
        float[] scales = {1.00f, 0.92f, 0.82f, 0.82f, 0.88f, 0.76f};
        int count = Math.min(STAR_FACETS.count(), dirs.length);
        for (int i = 0; i < count; i++) {
            float len = reach * scales[i];
            float w = halfWide * (i < 2 ? 1.0f : 0.80f);
            Vec3 ax = dirs[i];
            Vec3 tipA = c.add(ax.scale(len));
            Vec3 tipB = i < 4 ? c.subtract(ax.scale(len)) : c.subtract(ax.scale(len * 0.25f));
            Vec3 side = billboardSide(ax, c.scale(-1.0)).scale(w);
            Vec3 left = c.add(side);
            Vec3 right = c.subtract(side);
            quadTwoSided(out, white, pose, tipA, left, tipB, right, s.r(), s.g(), s.b(), STAR_FACETS.alphaEnd(),
                0.82f, 0.97f, 1.00f, s.alpha() * 0.92f, STAR_FACETS.glows());
            if (white == null) {
                Vec3 innerLeft = c.add(side.scale(0.42));
                Vec3 innerRight = c.subtract(side.scale(0.42));
                Vec3 innerA = c.add(ax.scale(len * 0.74));
                Vec3 innerB = i < 4 ? c.subtract(ax.scale(len * 0.74)) : c.subtract(ax.scale(len * 0.18));
                quadTwoSided(out, null, pose, innerA, innerLeft, innerB, innerRight, 1.0f, 1.0f, 1.0f, STAR_FACETS.alphaEnd(),
                    1.0f, 1.0f, 1.0f, s.alpha(), STAR_FACETS.glows());
            }
        }
    }

    private static void glowDisc(
        VertexConsumer out, PoseStack.Pose pose, Vec3 center, Vec3 normal,
        float radius, float r, float g, float b, float centerAlpha
    ) {
        if (centerAlpha <= 0.01f) {
            return;
        }
        Vec3 n = normal.normalize();
        Vec3 ref = Math.abs(n.y) < 0.9 ? new Vec3(0.0, 1.0, 0.0) : new Vec3(1.0, 0.0, 0.0);
        Vec3 u = n.cross(ref).normalize();
        Vec3 v = n.cross(u).normalize();
        int segs = 24;
        float midR = radius * 0.45f;
        for (int i = 0; i < segs; i++) {
            double a0 = (2.0 * Math.PI * i) / segs;
            double a1 = (2.0 * Math.PI * (i + 1)) / segs;
            Vec3 d0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
            Vec3 d1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));
            Vec3 m0 = center.add(d0.scale(midR));
            Vec3 m1 = center.add(d1.scale(midR));
            Vec3 o0 = center.add(d0.scale(radius));
            Vec3 o1 = center.add(d1.scale(radius));
            emitQuadTwoSided(out, null, pose, center, m0, m1, center,
                1.0f, 1.0f, 1.0f, centerAlpha, r, g, b, centerAlpha * 0.42f, r, g, b, centerAlpha * 0.42f, 1.0f, 1.0f, 1.0f, centerAlpha, true);
            emitQuadTwoSided(out, null, pose, m0, o0, o1, m1,
                r, g, b, centerAlpha * 0.42f, r, g, b, 0.0f, r, g, b, 0.0f, r, g, b, centerAlpha * 0.42f, true);
        }
    }

    private static void starBurst(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 c, float reach, float halfWide, float r, float g, float b, float a, boolean glows
    ) {
        Vec3[] axes = {
            new Vec3(1.0, 0.0, 0.0),
            new Vec3(0.0, 1.0, 0.0),
            new Vec3(0.0, 0.0, 1.0),
            new Vec3(0.707, 0.707, 0.0),
            new Vec3(-0.707, 0.707, 0.0),
            new Vec3(0.0, 0.707, 0.707)
        };
        int count = Math.min(IGNITION_FLARE.count(), axes.length);
        for (int i = 0; i < count; i++) {
            float len = i < 3 ? reach : reach * 0.72f;
            Vec3 ax = axes[i];
            Vec3 tipA = c.add(ax.scale(len));
            Vec3 tipB = c.subtract(ax.scale(len));
            Vec3 side = billboardSide(ax, c.scale(-1.0)).scale(halfWide);
            quadTwoSided(out, white, pose, tipA, c.add(side), tipB, c.subtract(side), r, g, b, IGNITION_FLARE.alphaEnd(), 1.0f, 1.0f, 1.0f, a, glows);
        }
    }

    private static void ring(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 center, Vec3 normal, float outerRadius, float width, float r, float g, float b, float alpha, boolean glows
    ) {
        Vec3 n = normal.normalize();
        Vec3 ref = Math.abs(n.y) < 0.9 ? new Vec3(0.0, 1.0, 0.0) : new Vec3(1.0, 0.0, 0.0);
        Vec3 u = n.cross(ref).normalize();
        Vec3 v = n.cross(u).normalize();
        float innerRadius = Math.max(0.05f, outerRadius - width);
        int segs = 28;
        for (int i = 0; i < segs; i++) {
            double a0 = (2.0 * Math.PI * i) / segs;
            double a1 = (2.0 * Math.PI * (i + 1)) / segs;
            Vec3 d0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
            Vec3 d1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));
            Vec3 i0 = center.add(d0.scale(innerRadius));
            Vec3 o0 = center.add(d0.scale(outerRadius));
            Vec3 o1 = center.add(d1.scale(outerRadius));
            Vec3 i1 = center.add(d1.scale(innerRadius));
            emitQuadTwoSided(out, white, pose, i0, o0, o1, i1,
                r, g, b, WALL_RING.alphaEnd(), r, g, b, alpha, r, g, b, alpha, r, g, b, WALL_RING.alphaEnd(), glows);
        }
    }

    private static void shard(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 tip, Vec3 axis, float length, float halfWide, float r, float g, float b, float alpha, boolean glows
    ) {
        Vec3 tail = tip.subtract(axis.scale(length));
        Vec3 mid = tip.subtract(axis.scale(length * 0.32));
        Vec3 side = billboardSide(axis, tip.scale(-1.0)).scale(halfWide);
        Vec3 pLeft = mid.add(side);
        Vec3 pRight = mid.subtract(side);
        emitQuadTwoSided(out, white, pose, tip, pRight, tail, pLeft,
            1.0f, 1.0f, 1.0f, alpha, r, g, b, alpha * 0.95f, r, g, b, 0.0f, r, g, b, alpha * 0.95f, glows);
    }

    private static void ribbonPoints(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 eye, Vec3[] pts, float ageTicks, boolean glows
    ) {
        int n = pts.length;
        if (n < 2) {
            return;
        }
        boolean solid = white != null;
        Vec3[] sides = new Vec3[n];
        Sample[] samples = new Sample[n];

        for (int i = 0; i < n; i++) {
            Vec3 seg = i == 0 ? pts[1].subtract(pts[0])
                : (i == n - 1 ? pts[n - 1].subtract(pts[n - 2]) : pts[i + 1].subtract(pts[i - 1]));
            if (seg.lengthSqr() < 1e-8) {
                seg = new Vec3(1.0, 0.0, 0.0);
            }
            float posFrac = (float) i / (n - 1);
            Sample s = sampleTrailVertex(posFrac, ageTicks, solid);
            samples[i] = s;
            sides[i] = billboardSide(seg, eye.subtract(pts[i])).scale(s.size());
        }

        for (int i = 0; i < n - 1; i++) {
            Sample s0 = samples[i];
            Sample s1 = samples[i + 1];
            if (s0.alpha() <= 0.005f && s1.alpha() <= 0.005f) {
                continue;
            }
            Vec3 r0 = pts[i].subtract(eye);
            Vec3 r1 = pts[i + 1].subtract(eye);
            Vec3 o0 = sides[i];
            Vec3 o1 = sides[i + 1];
            emitQuadTwoSided(out, white, pose, r0.subtract(o0), r0.add(o0), r1.add(o1), r1.subtract(o1),
                s0.r(), s0.g(), s0.b(), s0.alpha(), s0.r(), s0.g(), s0.b(), s0.alpha(),
                s1.r(), s1.g(), s1.b(), s1.alpha(), s1.r(), s1.g(), s1.b(), s1.alpha(), glows);
        }
    }

    private static Vec3 billboardSide(Vec3 axis, Vec3 toEye) {
        Vec3 side = axis.cross(toEye);
        if (side.lengthSqr() < 1e-8) {
            side = axis.cross(new Vec3(0.0, 1.0, 0.0));
            if (side.lengthSqr() < 1e-8) {
                side = new Vec3(1.0, 0.0, 0.0);
            }
        }
        return side.normalize();
    }

    private static void quadTwoSided(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 a, Vec3 b, Vec3 c, Vec3 d,
        float rTip, float gTip, float bTip, float aTip,
        float rMid, float gMid, float bMid, float aMid, boolean glows
    ) {
        emitQuadTwoSided(out, white, pose, a, d, c, b,
            rTip, gTip, bTip, aTip, rMid, gMid, bMid, aMid, rTip, gTip, bTip, aTip, rMid, gMid, bMid, aMid, glows);
    }

    private static void emitQuadTwoSided(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 a, Vec3 b, Vec3 c, Vec3 d,
        float ra, float ga, float ba, float aa,
        float rb, float gb, float bb, float ab,
        float rc, float gc, float bc, float ac,
        float rd, float gd, float bd, float ad, boolean glows
    ) {
        emitQuad(out, white, pose, a, b, c, d, ra, ga, ba, aa, rb, gb, bb, ab, rc, gc, bc, ac, rd, gd, bd, ad, glows);
        emitQuad(out, white, pose, a, d, c, b, ra, ga, ba, aa, rd, gd, bd, ad, rc, gc, bc, ac, rb, gb, bb, ab, glows);
    }

    private static void emitQuad(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 a, Vec3 b, Vec3 c, Vec3 d,
        float ra, float ga, float ba, float aa,
        float rb, float gb, float bb, float ab,
        float rc, float gc, float bc, float ac,
        float rd, float gd, float bd, float ad, boolean glows
    ) {
        if (white == null) {
            var mat = pose.pose();
            out.addVertex(mat, (float) a.x, (float) a.y, (float) a.z).setColor(ra, ga, ba, aa);
            out.addVertex(mat, (float) b.x, (float) b.y, (float) b.z).setColor(rb, gb, bb, ab);
            out.addVertex(mat, (float) c.x, (float) c.y, (float) c.z).setColor(rc, gc, bc, ac);
            out.addVertex(mat, (float) d.x, (float) d.y, (float) d.z).setColor(rd, gd, bd, ad);
            return;
        }
        float u0 = white.getU0(), u1 = white.getU1(), v0 = white.getV0(), v1 = white.getV1();
        Vec3 n = b.subtract(a).cross(c.subtract(a));
        if (n.lengthSqr() < 1e-8) {
            n = new Vec3(0.0, 1.0, 0.0);
        } else {
            n = n.normalize();
        }
        float nx = (float) n.x, ny = (float) n.y, nz = (float) n.z;
        int light = glows ? LightTexture.FULL_BRIGHT : LightTexture.pack(12, 12);
        out.addVertex(pose, (float) a.x, (float) a.y, (float) a.z).setColor(ra, ga, ba, 1.0f).setUv(u0, v0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        out.addVertex(pose, (float) b.x, (float) b.y, (float) b.z).setColor(rb, gb, bb, 1.0f).setUv(u1, v0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        out.addVertex(pose, (float) c.x, (float) c.y, (float) c.z).setColor(rc, gc, bc, 1.0f).setUv(u1, v1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        out.addVertex(pose, (float) d.x, (float) d.y, (float) d.z).setColor(rd, gd, bd, 1.0f).setUv(u0, v1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float red(int rgb) {
        return ((rgb >>> 16) & 0xFF) / 255.0f;
    }

    private static float green(int rgb) {
        return ((rgb >>> 8) & 0xFF) / 255.0f;
    }

    private static float blue(int rgb) {
        return (rgb & 0xFF) / 255.0f;
    }
}
