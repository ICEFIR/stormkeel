package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.compat.ShaderPacks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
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
 * <p>All effect numbers live in {@link #TABLE} apart from the drawing code so a shared GPU effects system can adopt
 * them directly. Under shader packs ({@link ShaderPacks#inUse()}) that draw additive lightning layers black, emissive
 * geometry falls back to plain full-bright solid surfaces tapered to vanish as alpha drops.
 */
final class MissileHitEffects {
    private static final ResourceLocation WHITE = ResourceLocation.fromNamespaceAndPath("neoforge", "white");
    static final int MAX_ACTIVE_PER_KIND = 64;

    /**
     * Pure data specification for one effect piece kind. Kept independent of rendering so a shared GPU system can
     * consume the same numbers without reading draw code.
     */
    record PieceSpec(
        String kind,
        int count,
        float sizeStart,
        float sizeEnd,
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

    static final PieceSpec IGNITION_FLARE = new PieceSpec(
        "ignition_flare", 6, 0.65f, 1.80f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        1, 5, 0xFFEB8C, 0xFFEB8C, 0.90f, 0.0f, true
    );
    static final PieceSpec STAR_CORE = new PieceSpec(
        "star_core", 2, 0.40f, 1.16f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        2, 12, 0xFFFFFF, 0xADEDFF, 0.98f, 0.0f, true
    );
    static final PieceSpec STAR_FACETS = new PieceSpec(
        "star_facets", 6, 0.90f, 2.62f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        2, 12, 0xFFFFFF, 0xADEFFF, 0.96f, 0.0f, true
    );
    static final PieceSpec WALL_GLOW = new PieceSpec(
        "wall_glow", 1, 1.14f, 3.30f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        2, 12, 0x9EE6FF, 0x9EE6FF, 0.62f, 0.0f, true
    );
    static final PieceSpec GROUND_GLOW = new PieceSpec(
        "ground_glow", 1, 1.75f, 5.06f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        2, 12, 0x94E0FF, 0x94E0FF, 0.48f, 0.0f, true
    );
    static final PieceSpec WALL_RING = new PieceSpec(
        "wall_ring", 1, 0.55f, 4.90f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        0, 12, 0xBDEDFF, 0xBDEDFF, 0.88f, 0.0f, true
    );
    static final PieceSpec CRYSTAL_SPLINTERS = new PieceSpec(
        "crystal_splinters", 12, 1.40f, 0.91f, 17.5f, 32.0f, 0.94f, 0.18f, 22.0f, 52.0f,
        0, 17, 0xBDF2FF, 0xFFEB9E, 0.98f, 0.0f, true
    );
    static final PieceSpec LINGERING_TRAIL = new PieceSpec(
        "lingering_trail", 1, 0.34f, 0.07f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
        0, 13, 0xF5F7F0, 0x8FDBFF, 0.84f, 0.0f, true
    );

    static final List<PieceSpec> SPECS = List.of(
        IGNITION_FLARE, STAR_CORE, STAR_FACETS, WALL_GLOW, GROUND_GLOW, WALL_RING, CRYSTAL_SPLINTERS, LINGERING_TRAIL
    );
    static final Map<String, PieceSpec> TABLE = SPECS.stream()
        .collect(Collectors.toUnmodifiableMap(PieceSpec::kind, Function.identity()));

    private static final class CrystalBurst {
        final Vec3 at;
        final Vec3 faceNormal;
        final double groundY;
        final Vec3[] dirs;
        final float[] speeds;
        final float[] lengths;
        final float[] widths;
        final boolean[] gold;
        int age;

        CrystalBurst(Vec3 at, Vec3 faceNormal, double groundY) {
            this.at = at;
            this.faceNormal = faceNormal.lengthSqr() > 1e-6 ? faceNormal.normalize() : new Vec3(-1.0, 0.0, 0.0);
            this.groundY = groundY;
            int n = CRYSTAL_SPLINTERS.count();
            this.dirs = new Vec3[n];
            this.speeds = new float[n];
            this.lengths = new float[n];
            this.widths = new float[n];
            this.gold = new boolean[n];

            Vec3 ref = Math.abs(this.faceNormal.y) < 0.9 ? new Vec3(0.0, 1.0, 0.0) : new Vec3(1.0, 0.0, 0.0);
            Vec3 u = this.faceNormal.cross(ref).normalize();
            Vec3 v = this.faceNormal.cross(u).normalize();
            double seed = at.x * 1.37 + at.y * 2.13 + at.z * 3.19;
            float speedSpan = CRYSTAL_SPLINTERS.speedMax() - CRYSTAL_SPLINTERS.speedMin();
            for (int i = 0; i < n; i++) {
                double frac = (i + 0.5) / n;
                double angle = (2.0 * Math.PI * frac) + seed * 0.4 + ((i % 3) - 1) * 0.14;
                double spread = 0.52 + (CRYSTAL_SPLINTERS.spreadRad() - 0.52) * (((i * 5) % 7) / 6.0);
                double out = 0.58 + 0.35 * (((i * 3) % 5) / 4.0);
                dirs[i] = this.faceNormal.scale(out)
                    .add(u.scale(Math.cos(angle) * spread))
                    .add(v.scale(Math.sin(angle) * spread))
                    .add(0.0, 0.34 + 0.20 * ((i % 4) / 3.0), 0.0)
                    .normalize();
                speeds[i] = CRYSTAL_SPLINTERS.speedMin() + (((i * 7) % 11) / 10.0f) * speedSpan;
                lengths[i] = CRYSTAL_SPLINTERS.sizeStart() + ((i * 5) % 7) * 0.16f;
                widths[i] = 0.24f + ((i * 3) % 5) * 0.025f;
                gold[i] = (i % 4) == 0;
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

    static void tick() {
        int burstLife = Math.max(CRYSTAL_SPLINTERS.lifeTicks(), Math.max(STAR_FACETS.lifeTicks(), WALL_RING.lifeTicks()));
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
        BlockPos scan = BlockPos.containing(at.x + n.x * 1.1, at.y, at.z + n.z * 1.1);
        double groundY = at.y - 4.0;
        for (int dy = 0; dy <= 16; dy++) {
            BlockPos check = scan.below(dy);
            if (!level.getBlockState(check).getCollisionShape(level, check).isEmpty()) {
                groundY = check.getY() + 1.0;
                break;
            }
        }
        spawnBurstAtGround(at, n, groundY);
    }

    /** Pure overload (no world lookup) for deterministic lifecycle tests. */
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
            float fadeT = Math.clamp((tr.age + partial) / life, 0.0f, 1.0f);
            float overallAlpha = (1.0f - fadeT) * (1.0f - fadeT * 0.45f);
            ribbonPoints(out, white, pose, eye, tr.pts, fadeT * 0.85f, overallAlpha);
        }
    }

    private static void renderIgnitions(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose, Vec3 eye, float partial
    ) {
        int life = IGNITION_FLARE.lifeTicks();
        float r = red(IGNITION_FLARE.colorStartRgb());
        float g = green(IGNITION_FLARE.colorStartRgb());
        float b = blue(IGNITION_FLARE.colorStartRgb());
        for (IgnitionFlare f : IGNITIONS) {
            float t = Math.clamp((f.age + partial) / life, 0.0f, 1.0f);
            float alpha = (1.0f - t) * (1.0f - t) * IGNITION_FLARE.alphaStart();
            float sizeScale = white != null ? Math.max(0.05f, 1.0f - t) : 1.0f;
            float reach = lerp(IGNITION_FLARE.sizeStart(), IGNITION_FLARE.sizeEnd(), (float) Math.sin(t * Math.PI * 0.5)) * sizeScale;
            float halfWide = 0.22f * (1.0f - t * 0.6f) * sizeScale;
            starBurst(out, white, pose, f.at.subtract(eye), reach, halfWide, r, g, b, alpha);
        }
    }

    private static void renderBursts(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose, Vec3 eye, float partial
    ) {
        boolean solid = white != null;
        float upTicks = STAR_FACETS.riseTicks();
        float downTicks = STAR_FACETS.lifeTicks() - STAR_FACETS.riseTicks();
        float ringLife = WALL_RING.lifeTicks();
        float shardLife = CRYSTAL_SPLINTERS.lifeTicks();

        for (CrystalBurst b : BURSTS) {
            float ageTicks = b.age + partial;
            Vec3 center = b.at.subtract(eye);
            Vec3 n = b.faceNormal;

            // 1. Crystal star (4-5 blocks across at peak), up in 2 ticks, out over 10, + wall & ground light wash
            if (ageTicks < STAR_FACETS.lifeTicks()) {
                float env;
                float growth;
                if (ageTicks <= upTicks) {
                    float u = ageTicks / upTicks;
                    env = (float) Math.pow(u, 0.50);
                    growth = 0.38f + 0.62f * (float) Math.sin(u * Math.PI * 0.5);
                } else {
                    float d = (ageTicks - upTicks) / downTicks;
                    env = (float) Math.pow(Math.max(0.0f, 1.0f - d), 1.55);
                    growth = 1.0f + 0.10f * d;
                }
                // Under shader packs solid surfaces cannot fade alpha, so taper scale cleanly to zero as env drops.
                float solidScale = solid ? Math.max(0.0f, env) : 1.0f;
                Vec3 starCenter = center.add(n.scale(0.18));
                float coreR = (STAR_CORE.sizeEnd() / 1.10f) * growth * solidScale;
                float facetReach = (STAR_FACETS.sizeEnd() / 1.10f) * growth * solidScale;
                float facetWide = 0.64f * (0.55f + 0.45f * env) * solidScale;
                if (coreR > 0.04f) {
                    octaCore(out, white, pose, starCenter, coreR * 0.62f, 1.00f, 1.00f, 1.00f, env * STAR_CORE.alphaStart());
                    if (!solid) {
                        octaCore(out, null, pose, starCenter, coreR,
                            red(STAR_CORE.colorEndRgb()), green(STAR_CORE.colorEndRgb()), blue(STAR_CORE.colorEndRgb()), env * 0.64f);
                    }
                    crystalStarFacets(out, white, pose, starCenter, n, facetReach, facetWide, env);
                }
                // Soft wall & ground washes rely on smooth additive feathering; skip under opaque solid fallback.
                if (!solid) {
                    Vec3 wallPos = center.add(n.scale(0.05));
                    glowDisc(out, pose, wallPos, n, (WALL_GLOW.sizeEnd() / 1.10f) * growth,
                        red(WALL_GLOW.colorStartRgb()), green(WALL_GLOW.colorStartRgb()), blue(WALL_GLOW.colorStartRgb()),
                        env * WALL_GLOW.alphaStart());
                    Vec3 groundPos = new Vec3(b.at.x + n.x * 1.4, b.groundY + 0.04, b.at.z + n.z * 1.4).subtract(eye);
                    glowDisc(out, pose, groundPos, new Vec3(0.0, 1.0, 0.0), (GROUND_GLOW.sizeEnd() / 1.10f) * growth,
                        red(GROUND_GLOW.colorStartRgb()), green(GROUND_GLOW.colorStartRgb()), blue(GROUND_GLOW.colorStartRgb()),
                        env * GROUND_GLOW.alphaStart());
                }
            }

            // 2. Single thin pale-blue ring in the plane of the hit face, running outward over the wall
            if (ageTicks < ringLife) {
                float rt = ageTicks / ringLife;
                float ringR = lerp(WALL_RING.sizeStart(), WALL_RING.sizeEnd(), (float) Math.pow(rt, 0.65));
                float ringAlpha = (1.0f - rt) * (1.0f - rt * 0.4f) * WALL_RING.alphaStart();
                float ringWidth = solid
                    ? Math.max(0.02f, (1.0f - rt) * (1.0f - rt) * 0.22f)
                    : Math.max(0.11f, (1.0f - rt * 0.55f) * 0.24f);
                if (!solid || ringWidth > 0.025f) {
                    Vec3 ringPos = center.add(n.scale(0.08));
                    ring(out, white, pose, ringPos, n, ringR, ringWidth,
                        red(WALL_RING.colorStartRgb()), green(WALL_RING.colorStartRgb()), blue(WALL_RING.colorStartRgb()), ringAlpha);
                }
            }

            // 3. Fewer, larger fast-falling crystal splinters spraying outward from the wall, out in < 1s
            if (ageTicks < shardLife) {
                float st = Math.clamp(ageTicks / shardLife, 0.0f, 1.0f);
                float elapsed = ageTicks * 0.05f;
                float shardAlpha = Math.max(0.0f, 1.0f - st * st) * CRYSTAL_SPLINTERS.alphaStart();
                float solidShrink = solid ? Math.max(0.0f, 1.0f - st * st) : 1.0f;
                float cyanR = red(CRYSTAL_SPLINTERS.colorStartRgb());
                float cyanG = green(CRYSTAL_SPLINTERS.colorStartRgb());
                float cyanB = blue(CRYSTAL_SPLINTERS.colorStartRgb());
                float goldR = red(CRYSTAL_SPLINTERS.colorEndRgb());
                float goldG = green(CRYSTAL_SPLINTERS.colorEndRgb());
                float goldB = blue(CRYSTAL_SPLINTERS.colorEndRgb());
                Vec3 shardOrigin = center.add(n.scale(0.22));
                int count = CRYSTAL_SPLINTERS.count();
                for (int i = 0; i < count; i++) {
                    Vec3 dir = b.dirs[i];
                    float dist = b.speeds[i] * elapsed * (1.0f - CRYSTAL_SPLINTERS.drag() * st);
                    double drop = 0.5 * CRYSTAL_SPLINTERS.gravity() * elapsed * elapsed;
                    Vec3 tip = shardOrigin.add(dir.x * dist, dir.y * dist - drop, dir.z * dist);
                    double minY = (b.groundY + 0.08) - eye.y;
                    if (tip.y < minY) {
                        continue;
                    }
                    Vec3 vel = new Vec3(dir.x * b.speeds[i], dir.y * b.speeds[i] - CRYSTAL_SPLINTERS.gravity() * elapsed, dir.z * b.speeds[i]);
                    Vec3 axis = vel.lengthSqr() > 1e-6 ? vel.normalize() : dir;
                    float shrink = (1.0f - 0.35f * st) * solidShrink;
                    float len = b.lengths[i] * shrink;
                    float wide = b.widths[i] * shrink;
                    if (len < 0.05f || wide < 0.02f) {
                        continue;
                    }
                    float glint = 0.78f + 0.22f * (float) Math.sin(elapsed * CRYSTAL_SPLINTERS.spinRadPerSec() + i * 2.1);
                    if (b.gold[i]) {
                        shard(out, white, pose, tip, axis, len, wide, goldR * glint, goldG * glint, goldB * glint, shardAlpha);
                    } else {
                        shard(out, white, pose, tip, axis, len, wide, cyanR * glint, cyanG * glint, cyanB * glint, shardAlpha);
                    }
                }
            }
        }
    }

    private static void octaCore(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 c, float r, float cr, float cg, float cb, float a
    ) {
        float cx = (float) c.x, cy = (float) c.y, cz = (float) c.z;
        float[][] eq = {{cx + r, cy, cz}, {cx, cy, cz + r}, {cx - r, cy, cz}, {cx, cy, cz - r}};
        Vec3 top = new Vec3(cx, cy + r * 1.15f, cz);
        Vec3 bot = new Vec3(cx, cy - r * 1.15f, cz);
        for (int i = 0; i < 4; i++) {
            Vec3 p0 = new Vec3(eq[i][0], eq[i][1], eq[i][2]);
            Vec3 p1 = new Vec3(eq[(i + 1) % 4][0], eq[(i + 1) % 4][1], eq[(i + 1) % 4][2]);
            emitQuad(out, white, pose, top, p0, p1, top,
                1.0f, 1.0f, 1.0f, a, cr, cg, cb, a * 0.78f, cr, cg, cb, a * 0.78f, 1.0f, 1.0f, 1.0f, a);
            emitQuad(out, white, pose, bot, p1, p0, bot,
                1.0f, 1.0f, 1.0f, a, cr, cg, cb, a * 0.78f, cr, cg, cb, a * 0.78f, 1.0f, 1.0f, 1.0f, a);
        }
    }

    private static void crystalStarFacets(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 c, Vec3 normal, float reach, float halfWide, float env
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
        float er = red(STAR_FACETS.colorEndRgb());
        float eg = green(STAR_FACETS.colorEndRgb());
        float eb = blue(STAR_FACETS.colorEndRgb());
        for (int i = 0; i < dirs.length; i++) {
            float len = reach * scales[i];
            float w = halfWide * (i < 2 ? 1.0f : 0.80f);
            Vec3 ax = dirs[i];
            Vec3 tipA = c.add(ax.scale(len));
            Vec3 tipB = i < 4 ? c.subtract(ax.scale(len)) : c.subtract(ax.scale(len * 0.25f));
            Vec3 side = billboardSide(ax, c.scale(-1.0)).scale(w);
            Vec3 left = c.add(side);
            Vec3 right = c.subtract(side);
            quadTwoSided(out, white, pose, tipA, left, tipB, right, er, eg, eb, 0.0f, 0.82f, 0.97f, 1.00f, env * 0.88f);
            if (white == null) {
                Vec3 innerLeft = c.add(side.scale(0.42));
                Vec3 innerRight = c.subtract(side.scale(0.42));
                Vec3 innerA = c.add(ax.scale(len * 0.74));
                Vec3 innerB = i < 4 ? c.subtract(ax.scale(len * 0.74)) : c.subtract(ax.scale(len * 0.18));
                quadTwoSided(out, null, pose, innerA, innerLeft, innerB, innerRight, 1.0f, 1.0f, 1.0f, 0.0f, 1.0f, 1.0f, 1.0f, env * STAR_FACETS.alphaStart());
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
                1.0f, 1.0f, 1.0f, centerAlpha, r, g, b, centerAlpha * 0.42f, r, g, b, centerAlpha * 0.42f, 1.0f, 1.0f, 1.0f, centerAlpha);
            emitQuadTwoSided(out, null, pose, m0, o0, o1, m1,
                r, g, b, centerAlpha * 0.42f, r, g, b, 0.0f, r, g, b, 0.0f, r, g, b, centerAlpha * 0.42f);
        }
    }

    private static void starBurst(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 c, float reach, float halfWide, float r, float g, float b, float a
    ) {
        Vec3[] axes = {
            new Vec3(1.0, 0.0, 0.0),
            new Vec3(0.0, 1.0, 0.0),
            new Vec3(0.0, 0.0, 1.0),
            new Vec3(0.707, 0.707, 0.0),
            new Vec3(-0.707, 0.707, 0.0),
            new Vec3(0.0, 0.707, 0.707)
        };
        for (int i = 0; i < axes.length; i++) {
            float len = i < 3 ? reach : reach * 0.72f;
            Vec3 ax = axes[i];
            Vec3 tipA = c.add(ax.scale(len));
            Vec3 tipB = c.subtract(ax.scale(len));
            Vec3 side = billboardSide(ax, c.scale(-1.0)).scale(halfWide);
            quadTwoSided(out, white, pose, tipA, c.add(side), tipB, c.subtract(side), r, g, b, 0.0f, 1.0f, 1.0f, 1.0f, a);
        }
    }

    private static void ring(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 center, Vec3 normal, float outerRadius, float width, float r, float g, float b, float alpha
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
                r, g, b, 0.0f, r, g, b, alpha, r, g, b, alpha, r, g, b, 0.0f);
        }
    }

    private static void shard(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 tip, Vec3 axis, float length, float halfWide, float r, float g, float b, float alpha
    ) {
        Vec3 tail = tip.subtract(axis.scale(length));
        Vec3 mid = tip.subtract(axis.scale(length * 0.32));
        Vec3 side = billboardSide(axis, tip.scale(-1.0)).scale(halfWide);
        Vec3 pLeft = mid.add(side);
        Vec3 pRight = mid.subtract(side);
        emitQuadTwoSided(out, white, pose, tip, pRight, tail, pLeft,
            1.0f, 1.0f, 1.0f, alpha, r, g, b, alpha * 0.95f, r, g, b, 0.0f, r, g, b, alpha * 0.95f);
    }

    private static void ribbonPoints(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 eye, Vec3[] pts, float tailCut, float overallAlpha
    ) {
        int n = pts.length;
        if (n < 2 || overallAlpha <= 0.01f) {
            return;
        }
        boolean solid = white != null;
        float r0c = red(LINGERING_TRAIL.colorEndRgb()), g0c = green(LINGERING_TRAIL.colorEndRgb()), b0c = blue(LINGERING_TRAIL.colorEndRgb());
        float r1c = red(LINGERING_TRAIL.colorStartRgb()), g1c = green(LINGERING_TRAIL.colorStartRgb()), b1c = blue(LINGERING_TRAIL.colorStartRgb());
        Vec3[] sides = new Vec3[n];
        float[] alphas = new float[n];
        float[] cr = new float[n];
        float[] cg = new float[n];
        float[] cb = new float[n];

        for (int i = 0; i < n; i++) {
            Vec3 seg = i == 0 ? pts[1].subtract(pts[0])
                : (i == n - 1 ? pts[n - 1].subtract(pts[n - 2]) : pts[i + 1].subtract(pts[i - 1]));
            if (seg.lengthSqr() < 1e-8) {
                seg = new Vec3(1.0, 0.0, 0.0);
            }
            float t = (float) i / (n - 1);
            float vis = tailCut <= 0.0f ? t : Math.clamp((t - tailCut) / Math.max(0.05f, 1.0f - tailCut), 0.0f, 1.0f);
            float smooth = vis * vis * (3.0f - 2.0f * vis);
            float width = lerp(LINGERING_TRAIL.sizeEnd(), LINGERING_TRAIL.sizeStart(), smooth)
                * (solid ? overallAlpha * smooth : (0.65f + 0.35f * overallAlpha));
            alphas[i] = LINGERING_TRAIL.alphaStart() * smooth * overallAlpha;
            cr[i] = lerp(r0c, r1c, smooth);
            cg[i] = lerp(g0c, g1c, smooth);
            cb[i] = lerp(b0c, b1c, smooth);
            sides[i] = billboardSide(seg, eye.subtract(pts[i])).scale(width);
        }

        for (int i = 0; i < n - 1; i++) {
            if (alphas[i] <= 0.005f && alphas[i + 1] <= 0.005f) {
                continue;
            }
            Vec3 r0 = pts[i].subtract(eye);
            Vec3 r1 = pts[i + 1].subtract(eye);
            Vec3 s0 = sides[i];
            Vec3 s1 = sides[i + 1];
            emitQuadTwoSided(out, white, pose, r0.subtract(s0), r0.add(s0), r1.add(s1), r1.subtract(s1),
                cr[i], cg[i], cb[i], alphas[i], cr[i], cg[i], cb[i], alphas[i],
                cr[i + 1], cg[i + 1], cb[i + 1], alphas[i + 1], cr[i + 1], cg[i + 1], cb[i + 1], alphas[i + 1]);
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
        float rMid, float gMid, float bMid, float aMid
    ) {
        emitQuadTwoSided(out, white, pose, a, d, c, b,
            rTip, gTip, bTip, aTip, rMid, gMid, bMid, aMid, rTip, gTip, bTip, aTip, rMid, gMid, bMid, aMid);
    }

    private static void emitQuadTwoSided(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 a, Vec3 b, Vec3 c, Vec3 d,
        float ra, float ga, float ba, float aa,
        float rb, float gb, float bb, float ab,
        float rc, float gc, float bc, float ac,
        float rd, float gd, float bd, float ad
    ) {
        emitQuad(out, white, pose, a, b, c, d, ra, ga, ba, aa, rb, gb, bb, ab, rc, gc, bc, ac, rd, gd, bd, ad);
        emitQuad(out, white, pose, a, d, c, b, ra, ga, ba, aa, rd, gd, bd, ad, rc, gc, bc, ac, rb, gb, bb, ab);
    }

    private static void emitQuad(
        VertexConsumer out, @Nullable TextureAtlasSprite white, PoseStack.Pose pose,
        Vec3 a, Vec3 b, Vec3 c, Vec3 d,
        float ra, float ga, float ba, float aa,
        float rb, float gb, float bb, float ab,
        float rc, float gc, float bc, float ac,
        float rd, float gd, float bd, float ad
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
        out.addVertex(pose, (float) a.x, (float) a.y, (float) a.z).setColor(ra, ga, ba, 1.0f).setUv(u0, v0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        out.addVertex(pose, (float) b.x, (float) b.y, (float) b.z).setColor(rb, gb, bb, 1.0f).setUv(u1, v0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        out.addVertex(pose, (float) c.x, (float) c.y, (float) c.z).setColor(rc, gc, bc, 1.0f).setUv(u1, v1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        out.addVertex(pose, (float) d.x, (float) d.y, (float) d.z).setColor(rd, gd, bd, 1.0f).setUv(u0, v1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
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
