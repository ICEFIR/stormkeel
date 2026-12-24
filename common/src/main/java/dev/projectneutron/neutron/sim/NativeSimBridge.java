package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec2;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Zero-copy batched direct-ByteBuffer bridge to the Rust `neutron-ffi` simulation engine (D-002, D-008).
 *
 * All byte offsets mirror `sim/neutron-sim/src/abi.rs`.
 */
public final class NativeSimBridge implements AutoCloseable {
    public static final int ABI_VERSION = 17;
    /** Largest world that can be stored, as in `abi.rs`. */
    public static final int MAX_SNAPSHOT_BYTES = 16 * 1024 * 1024;
    public static final int INPUT_HEADER_SIZE = 32;
    public static final int OUTPUT_HEADER_SIZE = 40;
    public static final int COMMAND_SIZE = 32;
    public static final int EVENT_SIZE = 32;

    public static final int MAX_COMMANDS_PER_TICK = 4096;
    public static final int MAX_TRADE_QTY = 10_000;
    public static final int MAX_SHIPS = 256;
    public static final int FLAG_COMMANDS_ONLY = 1;

    public static final int STATUS_OK = 0;
    public static final int STATUS_ABI_MISMATCH = 1;
    public static final int STATUS_BUFFER_TOO_SMALL = 2;
    public static final int STATUS_PANIC_RECOVERED = 3;
    public static final int STATUS_INVALID_WORLD = 4;
    public static final int STATUS_EVENT_OVERFLOW = 5;

    // Batched command opcodes (Java -> Rust)
    public static final int CMD_STEP_MACRO_HOURS = 1;
    public static final int CMD_PLAYER_BUBBLE_POS = 2;
    public static final int CMD_MARKET_TRADE = 3;
    public static final int CMD_EVAL_SALVAGE = 4;
    public static final int CMD_REGISTER_CANONICAL_SHIP = 5;
    public static final int CMD_SHIP_LOCALIZED_HIT = 6;
    public static final int CMD_SHIP_TOGGLE_VALVE = 7;
    public static final int CMD_DRYDOCK_REPAIR_STEP = 8;
    public static final int CMD_EMIT_AUDIO_CUE = 9;
    public static final int CMD_EVAL_ARMOR_IMPACT = 10;
    public static final int CMD_SOLVE_FIRE_CONTROL = 12;
    public static final int CMD_EVAL_TORPEDO_INTERCEPT = 13;
    public static final int CMD_EVAL_SHELL_FUSE = 14;
    public static final int CMD_EVAL_AA_ENGAGEMENT = 15;
    public static final int CMD_LAUNCH_STRIKE_WING = 16;
    public static final int CMD_RECORD_SHIP_POSE = 17;
    public static final int CMD_LAG_COMP_RAYCAST = 18;
    public static final int CMD_SET_EFFECT_ORIGIN = 19;
    /** Ship index of an evaluation that no registered ship takes part in. */
    public static final int NO_SHIP = -1;

    // Batched event opcodes (Rust -> Java)
    public static final int EVT_HYDRATE_FLEET_ACTOR = 1;
    public static final int EVT_DEHYDRATE_FLEET_ACTOR = 2;
    public static final int EVT_MARKET_TRADE_RESULT = 3;
    public static final int EVT_SALVAGE_RESULT = 4;
    public static final int EVT_SHIP_DAMAGE_REPORT = 5;
    public static final int EVT_DRYDOCK_PROGRESS = 6;
    public static final int EVT_VFX_EMIT = 7;
    public static final int EVT_AUDIO_EMIT = 8;
    public static final int EVT_ARMOR_IMPACT_RESULT = 9;
    public static final int EVT_FIRE_CONTROL_SOLUTION = 11;
    public static final int EVT_TORPEDO_STATUS = 12;
    public static final int EVT_SHELL_FUSE_RESULT = 13;
    public static final int EVT_AA_ENGAGEMENT_RESULT = 14;
    public static final int EVT_STRIKE_WING_STATUS = 15;
    public static final int EVT_LAG_COMP_HIT_RESULT = 16;
    public static final int EVT_SHIELD_HIT = 17;
    public static final int EVT_SHIELD_STATE = 18;
    public static final int EVT_SHIELD_REFUSED = 19;
    public static final int EVT_SHIELD_SHEET = 20;
    public static final int EVT_FLIGHT = 40;
    public static final int EVT_FLIGHT_WAY = 41;
    public static final int EVT_LAUNCHED = 42;
    public static final int EVT_BLOCK_BROKEN = 43;
    public static final int EVT_BODY_HIT = 44;
    public static final int EVT_FLIGHT_BOUNCED = 45;
    public static final int EVT_FLIGHT_OVER = 46;

    public static final int SHIELD_BOUNCED = 1;
    public static final int SHIELD_BROKE = 4;

    /** Which sheet of light was hit, from the flags of a hit. */
    static int sheetOf(int flags) {
        return flags >>> 8 & 0xFF;
    }

    /** How heavy the blow was, from 0 to 1. */
    static float blowOf(int flags) {
        return (flags >>> 16 & 0xFF) / 255.0f;
    }

    /** One of our own rounds hit it, so there is no arrow to stop. */
    public static final int SHIELD_BY_ROUND = 8;
    public static final int MAX_SHIELDS = 4096;
    public static final int EMPIRE_INDEPENDENT = 3;
    private static final int MIRROR_HEADER = 8;
    private static final int MIRROR_ENTRY = 24;
    /** One fact for each command at most, and one command for each shield near an explosion. */
    private static final int NARROW_COMMANDS = MAX_SHIELDS + 16;

    // Carrier strike craft & AA weapon IDs (`sim/neutron-sim/src/carrier.rs`)
    public static final int CRAFT_INTERCEPTOR = 1;
    public static final int CRAFT_TORPEDO_BOMBER = 2;
    public static final int CRAFT_GYRO_BOMBER = 3;

    public static final int AA_CIWS_ROTARY = 1;
    public static final int AA_FLAK_HEVT = 2;
    public static final int AA_SAM_POD = 3;
    public static final int AA_CAP_INTERCEPTOR = 4;
    public static final int AA_PRISM_PD_BEAM = 5;
    public static final int AA_EMP_ARC_FLAK = 6;
    public static final int AA_HONEY_WEB_FLAK = 7;
    public static final int AA_BEEHIVE_MAIN_FLAK = 8;

    public static final int STRIKE_PHASE_OUTBOUND = 0;
    public static final int STRIKE_PHASE_ATTACK_RUN = 1;
    public static final int STRIKE_PHASE_RETURNING = 2;
    public static final int STRIKE_PHASE_DESTROYED = 3;

    // Shell IDs (`config/balance/munitions.toml`)
    public static final int SHELL_AP_CAPPED = 1;
    public static final int SHELL_APHE_BASE_FUSE = 2;
    public static final int SHELL_RAILGUN_SABOT = 3;
    public static final int SHELL_HE_CONTACT = 4;
    public static final int SHELL_HE_VT_PROXIMITY = 5;
    public static final int SHELL_HESH_HONEY_GEL = 6;
    public static final int SHELL_FLAK_TIMED = 7;
    public static final int SHELL_EMP_CANISTER = 8;
    public static final int SHELL_CRYSTAL_PLASMA = 9;

    // Torpedo IDs (`config/balance/munitions.toml`)
    public static final int TORPEDO_LIGHT_ANTISHIP_300 = 1;
    public static final int TORPEDO_HEAVY_PROW_600 = 2;
    public static final int TORPEDO_GREAT_SIEGE_2000 = 3;
    public static final int TORPEDO_BOARDING_ASSAULT_POD = 4;
    public static final int TORPEDO_DWARF_MAGMA_BORE = 5;
    public static final int TORPEDO_ELF_ASTRAL_RIFT = 6;

    // Torpedo statuses (`EVT_TORPEDO_STATUS`)
    public static final int TORPEDO_STATUS_FLYING = 0;
    public static final int TORPEDO_STATUS_INTERCEPTED = 1;
    public static final int TORPEDO_STATUS_DETONATED = 2;
    public static final int TORPEDO_STATUS_BOARDING_BREACHED = 3;
    public static final int TORPEDO_STATUS_FUEL_EXPIRED = 4;

    // Shell fuse outcomes (`EVT_SHELL_FUSE_RESULT`)
    public static final int FUSE_NOT_TRIGGERED = 0;
    public static final int FUSE_DETONATED_EXTERIOR = 1;
    public static final int FUSE_APHE_CITADEL_BURST = 2;
    public static final int FUSE_APHE_OVERPENETRATED = 3;
    public static final int FUSE_PROXIMITY_AIRBURST = 4;

    // Typed energy field IDs (`config/balance/shields.toml`)
    public static final int SHIELD_TYPE_BALANCED_HEX = 0;
    public static final int SHIELD_TYPE_KINETIC_DEFLECTOR = 1;
    public static final int SHIELD_TYPE_PRISM_REFRACTOR = 2;
    public static final int SHIELD_TYPE_BLAST_DAMPENER = 3;
    public static final int SHIELD_TYPE_FARADAY_WARD = 4;

    // Sub-block armor plate thickness classes
    public static final int PLATE_QUARTER = 0;
    public static final int PLATE_HALF = 1;
    public static final int PLATE_THREE_QUARTER = 2;
    public static final int PLATE_FULL = 3;

    // Armor material IDs (`config/balance/materials.toml`)
    public static final int MATERIAL_LIGHT_TIMBER_BRASS = 1;
    public static final int MATERIAL_SOLID_RUNIC_STEEL = 2;
    public static final int MATERIAL_SPACED_HONEY_COMPOSITE = 3;
    public static final int MATERIAL_ABLATIVE_CRYSTAL_CERAMIC = 4;
    public static final int MATERIAL_FARADAY_COPPER_WEAVE = 5;
    public static final int MATERIAL_IMPERIAL_COMPOSITE_PLATE = 6;
    public static final int MATERIAL_DRESSED_STONE = 7;

    // Damage channels (`sim/neutron-sim/src/armor.rs`)
    public static final int DMG_KINETIC_AP = 0;
    public static final int DMG_KINETIC_RAILGUN = 1;
    public static final int DMG_EXPLOSIVE_HE = 2;
    public static final int DMG_ENERGY_BEAM = 3;
    public static final int DMG_ARCANE_ENERGY = 4;
    public static final int DMG_EMP_PULSE = 5;

    // Armor impact outcomes (`EVT_ARMOR_IMPACT_RESULT`)
    public static final int ARMOR_OUTCOME_STOPPED = 0;
    public static final int ARMOR_OUTCOME_RICOCHET = 1;
    public static final int ARMOR_OUTCOME_PENETRATED = 2;
    public static final int ARMOR_OUTCOME_OVERMATCHED = 3;
    public static final int ARMOR_OUTCOME_REFLECTED = 4;

    // Audio priority tiers (`EVT_AUDIO_EMIT`)
    public static final int AUDIO_PRIORITY_P0_CRITICAL = 0;
    public static final int AUDIO_PRIORITY_P1_COMBAT = 1;
    public static final int AUDIO_PRIORITY_P2_SHIP_LOOP = 2;
    public static final int AUDIO_PRIORITY_P3_DISTANT = 3;

    // Canonical 1:1 SoundId constants (synced with `sim/neutron-sim/src/audio.rs` & `sounds.json`)
    public static final int SOUND_LEVIATHAN_CANNON = 1;
    public static final int SOUND_LEVIATHAN_DISTANT = 2;
    public static final int SOUND_RAILGUN_FIRE = 3;
    public static final int SOUND_SWARM_MISSILE_LAUNCH = 4;
    public static final int SOUND_CIWS_BURST = 5;
    public static final int SOUND_FLAK_INTERCEPT = 6;
    public static final int SOUND_ARCANE_MISSILE = 7;
    public static final int SOUND_SPELL_BEAM_LOOP = 8;
    public static final int SOUND_SHIELD_HEX_HIT = 9;
    public static final int SOUND_SHIELD_OVERLOAD_SHATTER = 10;
    public static final int SOUND_SHIELD_EMP_DISCHARGE = 11;
    public static final int SOUND_STEAM_LEAK_LOOP = 12;
    public static final int SOUND_HONEY_LEAK_LOOP = 13;
    public static final int SOUND_BARREL_OVERHEAT_TICK = 14;
    public static final int SOUND_EMP_ARC_CRACKLE = 15;
    public static final int SOUND_HULL_DERELICT_GROAN = 16;
    public static final int SOUND_VALVE_CRANK = 17;
    public static final int SOUND_BREECH_LOCK = 18;
    public static final int SOUND_CRYSTAL_SOCKET = 19;
    public static final int SOUND_DRYDOCK_REPAIR_DWARF = 20;
    public static final int SOUND_DRYDOCK_REPAIR_HUMAN = 21;
    public static final int SOUND_DRYDOCK_REPAIR_ELF = 22;
    public static final int SOUND_DRYDOCK_COMPLETE_HORN = 23;
    public static final int SOUND_AMBIENT_ALTITUDE_CAVERN = 24;
    public static final int SOUND_AMBIENT_ALTITUDE_CITY = 25;
    public static final int SOUND_AMBIENT_ALTITUDE_HIGHSKY = 26;
    public static final int SOUND_ARMOR_RICOCHET = 27;
    public static final int SOUND_ERA_DETONATE = 28;
    public static final int SOUND_TORPEDO_LAUNCH = 29;
    public static final int SOUND_RADAR_PING = 30;
    public static final int SOUND_CARRIER_CATAPULT = 31;
    public static final int SOUND_AA_FLAK_AIRBURST = 32;
    public static final int SOUND_ID_MAX = 32;

    // VFX kind constants (low byte of `tagOrBloc` on `EVT_VFX_EMIT`)
    public static final int VFX_STEAM_VENT = 1;
    public static final int VFX_HONEY_LEAK = 2;
    public static final int VFX_EMP_SPARK = 3;
    public static final int VFX_BARREL_THERMAL_GLOW = 4;
    public static final int VFX_WELDING_ARC = 5;
    public static final int VFX_BLUEPRINT_SCAN_WAVE = 6;
    public static final int VFX_BLOCK_MATERIALIZE = 7;
    public static final int VFX_HULL_BREACH_SMOKE = 8;
    public static final int VFX_RICOCHET_SPARKS = 9;
    public static final int VFX_ERA_COUNTER_BLAST = 10;
    public static final int VFX_FLAK_AIRBURST = 11;
    public static final int VFX_CARRIER_LAUNCH = 12;

    private final ByteBuffer inputBuf;
    private final ByteBuffer outputBuf;
    private final ShieldCommands commands;
    /** For explosions, which cannot wait for the next batch. */
    private final ByteBuffer narrowIn;
    private final ByteBuffer narrowOut;
    private final ShieldCommands narrow;
    private int shieldCalls;
    /** The exact state of every shield, written by Rust after each batch. */
    private final ByteBuffer mirror;
    private final int maxEvents;
    private int lastEventCount;
    private final Thread owner = Thread.currentThread();
    private boolean inUse;
    private long worldHandle;

    public record StepSummary(
        int abiVersion,
        int statusCode,
        int stepMicros,
        int activeMissiles,
        int activeShields,
        int activeFluidVessels,
        int eventCount,
        int nanSanitizedCount,
        long stateHash
    ) {}

    public record SimEvent(
        int opcode,
        int tagOrBloc,
        long primaryU64,
        int a,
        int b,
        int c,
        int d
    ) {
        public float posX() {
            return Float.intBitsToFloat(a);
        }

        public float posY() {
            return Float.intBitsToFloat(b);
        }

        public float posZ() {
            return Float.intBitsToFloat(c);
        }

        public boolean accepted() {
            return a != 0;
        }

        public int remainingStock() {
            return b;
        }

        public boolean isSell() {
            return c != 0;
        }

        public boolean empBonus() {
            return a != 0;
        }

        public int vfxKind() {
            return tagOrBloc & 0xFF;
        }

        public int vfxEmpireStyle() {
            return (tagOrBloc >>> 8) & 0xFF;
        }

        public float vfxIntensity() {
            return Float.intBitsToFloat(d);
        }

        public float repairProgress() {
            return Float.intBitsToFloat(c);
        }

        public boolean repairCompleted() {
            return d != 0;
        }

        public int activeLeaks() {
            return (c >>> 16) & 0xFFFF;
        }

        public boolean becameDerelict() {
            return d != 0;
        }

        public int audioSoundId() {
            return tagOrBloc & 0xFF;
        }

        public int audioEmpireStyle() {
            return (tagOrBloc >>> 8) & 0xFF;
        }

        public int audioPriority() {
            return (tagOrBloc >>> 16) & 0xFF;
        }

        public float audioGain() {
            return ((d >>> 24) & 0xFF) / 127.5f;
        }

        public float audioPitch() {
            return 0.5f + (((d >>> 16) & 0xFF) / 255.0f) * 1.5f;
        }

        public float audioMuffle() {
            return ((d >>> 8) & 0xFF) / 255.0f;
        }

        public int audioDelayTicks() {
            return d & 0xFF;
        }

        public int armorOutcome() {
            return (int) ((primaryU64 >>> 32) & 0xFFL);
        }

        public int armorDurabilityLoss() {
            return (int) ((primaryU64 >>> 40) & 0xFFL);
        }

        public boolean armorEraTriggered() {
            return ((primaryU64 >>> 48) & 1L) != 0L;
        }

        public int armorMaterialId() {
            return (int) (primaryU64 & 0xFFL);
        }

        public float armorHullDamage() {
            return Float.intBitsToFloat(a);
        }

        public float armorPenetratingDamage() {
            return Float.intBitsToFloat(b);
        }

        public float armorSpallDamage() {
            return Float.intBitsToFloat(c);
        }

        public float armorEffectiveThicknessMm() {
            return Float.intBitsToFloat(d);
        }

        /** {@code EVT_SHIELD_HIT}: which shield; the position is where it was hit, from the corner of its block. */
        public int shieldId() {
            return (int) primaryU64;
        }

        public int shieldFlags() {
            return (int) (primaryU64 >>> 32);
        }

        /** Which sheet of light was hit, if the shield has any. */
        public int shieldSheet() {
            return sheetOf(shieldFlags());
        }

        public boolean shieldBounced() {
            return (shieldFlags() & SHIELD_BOUNCED) != 0;
        }

        /** The share of the shot's way at which it was hit. */
        public float shieldHitTime() {
            return Float.intBitsToFloat(d);
        }

        /** {@code EVT_SHIELD_STATE}, with the shield in {@code tagOrBloc}. */
        public int shieldStep() {
            return (int) primaryU64;
        }

        /** {@code EVT_SHIELD_SHEET}, with the shield in {@code tagOrBloc}: which of its sheets. */
        public int shieldSheetMoved() {
            return (int) primaryU64 & 0xFF;
        }

        /** And how that moves from now on. */
        public SheetWay shieldSheetWay() {
            return new SheetWay(new Vec2(Float.intBitsToFloat(c), Float.intBitsToFloat(d)), new Vec2(Float.intBitsToFloat(a), Float.intBitsToFloat(b)), (primaryU64 & 0x100) != 0);
        }

        public boolean shieldRefusedIsHelper() {
            return a != 0;
        }

        public boolean fireControlSolvable() {
            return primaryU64 != 0L;
        }

        public float fireControlYawRad() {
            return Float.intBitsToFloat(a);
        }

        public float fireControlPitchRad() {
            return Float.intBitsToFloat(b);
        }

        public float fireControlFlightTimeSec() {
            return Float.intBitsToFloat(c);
        }

        public int torpedoId() {
            return (int) (primaryU64 & 0xFFL);
        }

        public int torpedoStatus() {
            return (int) ((primaryU64 >>> 32) & 0xFFL);
        }

        public int torpedoBoardingTroops() {
            return (int) ((primaryU64 >>> 40) & 0xFFL);
        }

        public float torpedoRemainingHp() {
            return Float.intBitsToFloat(a);
        }

        public float torpedoPayloadDamage() {
            return Float.intBitsToFloat(b);
        }

        public float torpedoShieldDrainAura() {
            return Float.intBitsToFloat(c);
        }

        public int torpedoBurrowBlocks() {
            return d;
        }

        public int shellFuseShellId() {
            return (int) (primaryU64 & 0xFFL);
        }

        public int shellFuseOutcome() {
            return (int) ((primaryU64 >>> 32) & 0xFFL);
        }

        public float shellFuseTotalDamage() {
            return Float.intBitsToFloat(a);
        }

        public float shellFuseInternalBlast() {
            return Float.intBitsToFloat(b);
        }

        public boolean aaFlakBurstTriggered() {
            return ((primaryU64 >>> 40) & 1L) != 0L;
        }

        public int aaCraftDestroyed() {
            return c;
        }

        public int aaCraftSurviving() {
            return d;
        }

        public float aaPayloadDeliveredFrac() {
            return Float.intBitsToFloat(a);
        }

        public float aaRadarLockQuality() {
            return Float.intBitsToFloat(b);
        }

        public int strikeWingSlot() {
            return (int) (primaryU64 & 0xFFFF_FFFFL);
        }

        public int strikeWingKind() {
            return (int) ((primaryU64 >>> 32) & 0xFFL);
        }

        public int strikeWingCraftAlive() {
            return (int) ((primaryU64 >>> 40) & 0xFFL);
        }

        public int strikeWingPhase() {
            return (int) ((primaryU64 >>> 48) & 0xFFL);
        }

        public float strikeWingPayloadDelivered() {
            return Float.intBitsToFloat(d);
        }

        public boolean lagCompHit() {
            return (primaryU64 & 1L) != 0L;
        }

        public int lagCompClampedRewindTicks() {
            return (int) ((primaryU64 >>> 32) & 0xFFFF_FFFFL);
        }

        public float lagCompHitDistance() {
            return Float.intBitsToFloat(a);
        }

        public float lagCompImpactAngleDeg() {
            return Float.intBitsToFloat(b);
        }

        public float lagCompShipLocalX() {
            return ((short) (c >>> 16)) / 64.0f;
        }

        public float lagCompShipLocalY() {
            return ((short) (c & 0xFFFF)) / 64.0f;
        }

        public float lagCompShipLocalZ() {
            return ((short) (d & 0xFFFF)) / 64.0f;
        }
    }

    public NativeSimBridge(int inputCapacityBytes, int outputCapacityBytes) {
        NativeSimLoader.ensureLoaded();
        requireAbi(nativeAbiVersion());
        int inCap = Math.max(inputCapacityBytes, INPUT_HEADER_SIZE);
        int outCap = Math.max(outputCapacityBytes, OUTPUT_HEADER_SIZE);
        this.inputBuf = ByteBuffer.allocateDirect(inCap).order(ByteOrder.LITTLE_ENDIAN);
        this.outputBuf = ByteBuffer.allocateDirect(outCap).order(ByteOrder.LITTLE_ENDIAN);
        this.commands = new ShieldCommands(inputBuf, INPUT_HEADER_SIZE, Math.min((inCap - INPUT_HEADER_SIZE) / COMMAND_SIZE, MAX_COMMANDS_PER_TICK));
        this.narrowIn = ByteBuffer.allocateDirect(NARROW_COMMANDS * COMMAND_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        this.narrowOut = ByteBuffer.allocateDirect(NARROW_COMMANDS * EVENT_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        this.narrow = new ShieldCommands(narrowIn, 0, NARROW_COMMANDS);
        this.mirror = ByteBuffer.allocateDirect(MIRROR_HEADER + MAX_SHIELDS * MIRROR_ENTRY).order(ByteOrder.LITTLE_ENDIAN);
        this.maxEvents = (outCap - OUTPUT_HEADER_SIZE) / EVENT_SIZE;
        this.lastEventCount = 0;
        this.worldHandle = nativeCreateWorld();
        if (this.worldHandle == 0L) {
            throw new IllegalStateException("Failed to allocate native Rust simulation world");
        }
    }

    private void ensureOpen() {
        if (worldHandle == 0L) {
            throw new IllegalStateException("NativeSimBridge has already been closed");
        }
    }

    /**
     * Rust writes into buffers that Java reads and fills again, so one thread owns them, the one that opened the bridge.
     * And one use has to be over before the next begins: from the first command to the last answer that is read.
     */
    void begin() {
        ensureMine();
        if (inUse) {
            throw new IllegalStateException("The simulation is in use: an answer to what was asked before is still being read");
        }
        inUse = true;
    }

    void end() {
        inUse = false;
    }

    private void ensureMine() {
        ensureOpen();
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("The simulation belongs to " + owner.getName() + ", not to " + Thread.currentThread().getName());
        }
    }

    private boolean pushRawCommand(int opcode, int tag, int p0, int p1, int p2, int p3, int p4, int p5) {
        ensureOpen();
        return commands.push(opcode, tag, p0, p1, p2, p3, p4, p5);
    }

    /** Commands about shields for the next batch. */
    public ShieldCommands shields() {
        ensureMine();
        return commands;
    }

    /** Commands about shields for {@link #sendShieldsNow}. */
    public ShieldCommands shieldsNow() {
        ensureMine();
        return narrow;
    }

    /**
     * The one exception to a single call for each tick (D-062): what explosions ask of shields. It touches nothing but
     * those shields, takes no hash of the world and passes no time.
     *
     * @return how many facts there are to read
     */
    public int sendShieldsNow() {
        ensureMine();
        int count = narrow.count();
        narrow.clear();
        shieldCalls++;
        int facts = nativeShieldBatch(worldHandle, narrowIn, count * COMMAND_SIZE, narrowOut, narrowOut.capacity(), mirror, mirror.capacity());
        if (facts < 0) {
            throw new IllegalStateException("Rust refused " + count + " commands about shields: status " + -facts);
        }
        return facts;
    }

    /** Calls of {@link #sendShieldsNow} so far. */
    int shieldCalls() {
        return shieldCalls;
    }

    int shieldsAsked() {
        return narrow.asked();
    }

    int factOpcode(int i) {
        return narrowOut.getInt(i * EVENT_SIZE);
    }

    int factTag(int i) {
        return narrowOut.getInt(i * EVENT_SIZE + 4);
    }

    /** The shield that was hit; of a refusal, how many there can be. */
    int factShield(int i) {
        return narrowOut.getInt(i * EVENT_SIZE + 8);
    }

    int factFlags(int i) {
        return narrowOut.getInt(i * EVENT_SIZE + 12);
    }

    boolean factRefusedIsHelper(int i) {
        return narrowOut.getInt(i * EVENT_SIZE + 16) != 0;
    }

    float factX(int i) {
        return narrowOut.getFloat(i * EVENT_SIZE + 16);
    }

    float factY(int i) {
        return narrowOut.getFloat(i * EVENT_SIZE + 20);
    }

    float factZ(int i) {
        return narrowOut.getFloat(i * EVENT_SIZE + 24);
    }

    /** Where the exact state of a shield is in the mirror, or less than 0 if Rust has none with this id. */
    public int mirrorIndex(int id) {
        ensureMine();
        int low = 0;
        int high = mirror.getInt(0) - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int found = mirror.getInt(MIRROR_HEADER + middle * MIRROR_ENTRY);
            if (found == id) {
                return middle;
            }
            if (found < id) {
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return -1;
    }

    /** In points, out of {@link #mirrorFullStrength}. */
    public float mirrorStrength(int index) {
        return mirror.getFloat(MIRROR_HEADER + index * MIRROR_ENTRY + 4);
    }

    public float mirrorFullStrength(int index) {
        return mirror.getFloat(MIRROR_HEADER + index * MIRROR_ENTRY + 8);
    }

    public float mirrorQuietSeconds(int index) {
        return mirror.getFloat(MIRROR_HEADER + index * MIRROR_ENTRY + 12);
    }

    public float mirrorBrokenSeconds(int index) {
        return mirror.getFloat(MIRROR_HEADER + index * MIRROR_ENTRY + 16);
    }

    public boolean mirrorBroken(int index) {
        return mirror.getInt(MIRROR_HEADER + index * MIRROR_ENTRY + 20) != 0;
    }

    public boolean queueStepMacroHours(int tag, int hours) {
        if (hours <= 0 || hours > 24) {
            return false;
        }
        return pushRawCommand(CMD_STEP_MACRO_HOURS, tag, hours, 0, 0, 0, 0, 0);
    }

    public boolean queuePlayerBubblePos(int tag, float x, float y, float z, float hydrateRadius, float dehydrateRadius) {
        return pushRawCommand(
            CMD_PLAYER_BUBBLE_POS,
            tag,
            Float.floatToRawIntBits(x),
            Float.floatToRawIntBits(y),
            Float.floatToRawIntBits(z),
            Float.floatToRawIntBits(hydrateRadius),
            Float.floatToRawIntBits(dehydrateRadius),
            0
        );
    }

    public boolean queueMarketTrade(int tag, int cityIdx, int commodityId, int qty, int playerStanding, boolean isSell) {
        if (cityIdx < 0 || commodityId < 0 || qty <= 0 || qty > MAX_TRADE_QTY) {
            return false;
        }
        return pushRawCommand(CMD_MARKET_TRADE, tag, cityIdx, commodityId, qty, playerStanding, isSell ? 1 : 0, 0);
    }

    public boolean queueEvalSalvage(int tag, long baseShipValue, float hullFraction, boolean empDisabled) {
        if (baseShipValue < 0L) {
            return false;
        }
        return pushRawCommand(
            CMD_EVAL_SALVAGE,
            tag,
            (int) baseShipValue,
            (int) (baseShipValue >>> 32),
            Float.floatToRawIntBits(hullFraction),
            empDisabled ? 1 : 0,
            0,
            0
        );
    }

    public boolean queueRegisterCanonicalShip(int tag, long subLevelId, int empireStyle) {
        if (subLevelId < 0L || empireStyle < 0 || empireStyle > 3) {
            return false;
        }
        return pushRawCommand(
            CMD_REGISTER_CANONICAL_SHIP,
            tag,
            (int) subLevelId,
            (int) (subLevelId >>> 32),
            empireStyle,
            0,
            0,
            0
        );
    }

    public boolean queueShipLocalizedHit(int tag, int shipIdx, float x, float y, float z, float radius, float damage) {
        if (shipIdx < 0 || shipIdx >= MAX_SHIPS
            || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
            || !Float.isFinite(radius) || !Float.isFinite(damage)
            || radius <= 0.0f || damage < 0.0f) {
            return false;
        }
        return pushRawCommand(
            CMD_SHIP_LOCALIZED_HIT,
            tag,
            shipIdx,
            Float.floatToRawIntBits(x),
            Float.floatToRawIntBits(y),
            Float.floatToRawIntBits(z),
            Float.floatToRawIntBits(radius),
            Float.floatToRawIntBits(damage)
        );
    }

    public boolean queueShipToggleValve(int tag, int shipIdx, int nodeIdx, boolean closed) {
        if (shipIdx < 0 || shipIdx >= MAX_SHIPS || nodeIdx < 0) {
            return false;
        }
        return pushRawCommand(CMD_SHIP_TOGGLE_VALVE, tag, shipIdx, nodeIdx, closed ? 1 : 0, 0, 0, 0);
    }

    public boolean queueDrydockRepairStep(int tag, int shipIdx, int maxOps) {
        if (shipIdx < 0 || shipIdx >= MAX_SHIPS || maxOps <= 0 || maxOps > 32) {
            return false;
        }
        return pushRawCommand(CMD_DRYDOCK_REPAIR_STEP, tag, shipIdx, maxOps, 0, 0, 0, 0);
    }

    public static int packAudioParams(float gain, float pitch, float muffle, int delayTicks) {
        int g = Float.isFinite(gain)
            ? (Math.round(Math.max(0.0f, Math.min(2.0f, gain)) * 127.5f) & 0xFF)
            : 128;
        int p = Float.isFinite(pitch)
            ? (Math.round(((Math.max(0.5f, Math.min(2.0f, pitch)) - 0.5f) / 1.5f) * 255.0f) & 0xFF)
            : 85;
        int m = Float.isFinite(muffle)
            ? (Math.round(Math.max(0.0f, Math.min(1.0f, muffle)) * 255.0f) & 0xFF)
            : 0;
        int d = Math.max(0, Math.min(255, delayTicks)) & 0xFF;
        return (g << 24) | (p << 16) | (m << 8) | d;
    }

    /** Place the rest of the batch's effects at a local point, unless a mounted ship emits them. */
    public boolean queueSetEffectOrigin(long subLevelId, float x, float y, float z) {
        return pushRawCommand(
            CMD_SET_EFFECT_ORIGIN,
            0,
            (int) subLevelId,
            (int) (subLevelId >>> 32),
            Float.floatToRawIntBits(x),
            Float.floatToRawIntBits(y),
            Float.floatToRawIntBits(z),
            0
        );
    }

    public boolean queueEmitAudioCue(
        int soundId,
        int priority,
        int empireStyle,
        long subLevelId,
        float x,
        float y,
        float z,
        float gain,
        float pitch,
        float muffle,
        int delayTicks
    ) {
        if (soundId < 1 || soundId > SOUND_ID_MAX
            || priority < AUDIO_PRIORITY_P0_CRITICAL || priority > AUDIO_PRIORITY_P3_DISTANT
            || empireStyle < 0 || empireStyle > 3
            || subLevelId < 0L
            || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
            || !Float.isFinite(gain) || !Float.isFinite(pitch) || !Float.isFinite(muffle)
            || delayTicks < 0 || delayTicks > 255) {
            return false;
        }
        int packedTag = ((priority & 0xFF) << 16) | ((empireStyle & 0xFF) << 8) | (soundId & 0xFF);
        int packedParams = packAudioParams(gain, pitch, muffle, delayTicks);
        return pushRawCommand(
            CMD_EMIT_AUDIO_CUE,
            packedTag,
            (int) subLevelId,
            (int) (subLevelId >>> 32),
            Float.floatToRawIntBits(x),
            Float.floatToRawIntBits(y),
            Float.floatToRawIntBits(z),
            packedParams
        );
    }

    public boolean queueEvalArmorImpact(
        int tag,
        int materialId,
        int damageKind,
        int empireStyle,
        float impactAngleDeg,
        float caliberMm,
        float penetration,
        float rawDamage,
        int shipIdx
    ) {
        return queueEvalArmorPlateImpact(
            tag, materialId, damageKind, empireStyle,
            PLATE_FULL, 15, false, false, false,
            impactAngleDeg, caliberMm, penetration, rawDamage, shipIdx
        );
    }

    public boolean queueEvalArmorPlateImpact(
        int tag,
        int materialId,
        int damageKind,
        int empireStyle,
        int plateThickness,
        int durability,
        boolean reactiveArmed,
        boolean spallLiner,
        boolean isTandem,
        float impactAngleDeg,
        float caliberMm,
        float penetration,
        float rawDamage,
        int shipIdx
    ) {
        if (materialId < 1 || materialId > 15
            || damageKind < DMG_KINETIC_AP || damageKind > DMG_EMP_PULSE
            || empireStyle < 0 || empireStyle > 3
            || plateThickness < PLATE_QUARTER || plateThickness > PLATE_FULL
            || durability < 0 || durability > 15
            || shipIdx < -1 || shipIdx >= MAX_SHIPS
            || !Float.isFinite(impactAngleDeg) || impactAngleDeg < 0.0f || impactAngleDeg > 89.0f
            || !Float.isFinite(caliberMm) || caliberMm < 0.0f
            || !Float.isFinite(penetration) || penetration < 0.0f
            || !Float.isFinite(rawDamage) || rawDamage < 0.0f) {
            return false;
        }
        int packedP0 = (materialId & 0xFF)
            | ((damageKind & 0xFF) << 8)
            | ((empireStyle & 0x0F) << 16)
            | ((plateThickness & 0x03) << 20)
            | ((durability & 0x0F) << 22)
            | ((reactiveArmed ? 1 : 0) << 26)
            | ((spallLiner ? 1 : 0) << 27)
            | ((isTandem ? 1 : 0) << 28);
        int encodedShipIdx = (shipIdx < 0) ? -1 : shipIdx;
        return pushRawCommand(
            CMD_EVAL_ARMOR_IMPACT,
            tag,
            packedP0,
            Float.floatToRawIntBits(impactAngleDeg),
            Float.floatToRawIntBits(caliberMm),
            Float.floatToRawIntBits(penetration),
            Float.floatToRawIntBits(rawDamage),
            encodedShipIdx
        );
    }

    public boolean queueSolveFireControl(
        int tag,
        float relX,
        float relY,
        float relZ,
        float relVx,
        float relVy,
        float relVz,
        float muzzleSpeedMps,
        float gravityMps2,
        boolean highArc
    ) {
        if (!Float.isFinite(relX) || !Float.isFinite(relY) || !Float.isFinite(relZ)
            || !Float.isFinite(relVx) || !Float.isFinite(relVy) || !Float.isFinite(relVz)
            || !Float.isFinite(muzzleSpeedMps) || muzzleSpeedMps <= 1.0f
            || !Float.isFinite(gravityMps2) || gravityMps2 < 0.0f || gravityMps2 > 327.0f) {
            return false;
        }
        int qVx = Math.max(-32768, Math.min(32767, Math.round(relVx * 10.0f))) & 0xFFFF;
        int qVy = Math.max(-32768, Math.min(32767, Math.round(relVy * 10.0f))) & 0xFFFF;
        int qVz = Math.max(-32768, Math.min(32767, Math.round(relVz * 10.0f))) & 0xFFFF;
        int gCm = Math.max(0, Math.min(32767, Math.round(gravityMps2 * 100.0f))) & 0x7FFF;
        int p3 = (qVx << 16) | qVy;
        int p4 = ((highArc ? 1 : 0) << 31) | (gCm << 16) | qVz;
        return pushRawCommand(
            CMD_SOLVE_FIRE_CONTROL,
            tag,
            Float.floatToRawIntBits(relX),
            Float.floatToRawIntBits(relY),
            Float.floatToRawIntBits(relZ),
            p3,
            p4,
            Float.floatToRawIntBits(muzzleSpeedMps)
        );
    }

    public boolean queueEvalTorpedoIntercept(
        int tag,
        int torpedoId,
        float currentHp,
        float pdDamage,
        float pdPen,
        float distanceToTargetM,
        int shipIdx
    ) {
        if (torpedoId < 1 || torpedoId > 31
            || shipIdx < -1 || shipIdx >= MAX_SHIPS
            || !Float.isFinite(currentHp) || currentHp < 0.0f
            || !Float.isFinite(pdDamage) || pdDamage < 0.0f
            || !Float.isFinite(pdPen) || pdPen < 0.0f
            || !Float.isFinite(distanceToTargetM) || distanceToTargetM < 0.0f) {
            return false;
        }
        return pushRawCommand(
            CMD_EVAL_TORPEDO_INTERCEPT,
            tag,
            torpedoId,
            Float.floatToRawIntBits(currentHp),
            Float.floatToRawIntBits(pdDamage),
            Float.floatToRawIntBits(pdPen),
            Float.floatToRawIntBits(distanceToTargetM),
            shipIdx < 0 ? -1 : shipIdx
        );
    }

    public boolean queueEvalShellFuse(
        int tag,
        int shellId,
        float baseDamage,
        float struckThicknessMm,
        float closestApproachM,
        float elapsedFlightSec,
        float programmedFuseSec
    ) {
        if (shellId < 1 || shellId > 31
            || !Float.isFinite(baseDamage) || baseDamage < 0.0f
            || !Float.isFinite(struckThicknessMm) || struckThicknessMm < 0.0f
            || !Float.isFinite(closestApproachM) || closestApproachM < 0.0f
            || !Float.isFinite(elapsedFlightSec) || elapsedFlightSec < 0.0f
            || !Float.isFinite(programmedFuseSec) || programmedFuseSec < 0.0f) {
            return false;
        }
        return pushRawCommand(
            CMD_EVAL_SHELL_FUSE,
            tag,
            shellId,
            Float.floatToRawIntBits(baseDamage),
            Float.floatToRawIntBits(struckThicknessMm),
            Float.floatToRawIntBits(closestApproachM),
            Float.floatToRawIntBits(elapsedFlightSec),
            Float.floatToRawIntBits(programmedFuseSec)
        );
    }

    public boolean queueEvalAaEngagement(
        int tag,
        int craftKind,
        int aaKind,
        int craftCount,
        float rangeM,
        float exposureSeconds,
        float ecmJamming,
        float defenderRadarRangeM,
        int shipIdx
    ) {
        if (craftKind < 1 || craftKind > 3 || aaKind < 1 || aaKind > 8 || craftCount < 0 || craftCount > 64
            || shipIdx < -1 || shipIdx >= MAX_SHIPS
            || !Float.isFinite(rangeM) || rangeM < 0.0f
            || !Float.isFinite(exposureSeconds) || exposureSeconds < 0.0f
            || !Float.isFinite(ecmJamming) || ecmJamming < 0.0f
            || !Float.isFinite(defenderRadarRangeM) || defenderRadarRangeM <= 0.0f) {
            return false;
        }
        int packed = ((craftCount & 0xFFFF) << 16) | ((aaKind & 0xFF) << 8) | (craftKind & 0xFF);
        int encodedShipIdx = (shipIdx < 0) ? -1 : shipIdx;
        return pushRawCommand(
            CMD_EVAL_AA_ENGAGEMENT,
            tag,
            packed,
            Float.floatToRawIntBits(rangeM),
            Float.floatToRawIntBits(exposureSeconds),
            Float.floatToRawIntBits(ecmJamming),
            Float.floatToRawIntBits(defenderRadarRangeM),
            encodedShipIdx
        );
    }

    public boolean queueLaunchStrikeWing(
        int tag,
        int craftKind,
        int empireStyle,
        int craftCount,
        int shipIdx,
        float targetDx,
        float targetDy,
        float targetDz
    ) {
        if (craftKind < 1 || craftKind > 3 || empireStyle < 0 || empireStyle > 3
            || craftCount < 1 || craftCount > 16
            || shipIdx < -1 || shipIdx >= MAX_SHIPS
            || !Float.isFinite(targetDx) || !Float.isFinite(targetDy) || !Float.isFinite(targetDz)) {
            return false;
        }
        double distSq = (double) targetDx * targetDx + (double) targetDy * targetDy + (double) targetDz * targetDz;
        if (!Double.isFinite(distSq) || distSq > 1.0e12) {
            return false;
        }
        int packed = ((craftCount & 0xFFFF) << 16) | ((empireStyle & 0xFF) << 8) | (craftKind & 0xFF);
        int encodedShipIdx = (shipIdx < 0) ? -1 : shipIdx;
        return pushRawCommand(
            CMD_LAUNCH_STRIKE_WING,
            tag,
            packed,
            encodedShipIdx,
            Float.floatToRawIntBits(targetDx),
            Float.floatToRawIntBits(targetDy),
            Float.floatToRawIntBits(targetDz),
            0
        );
    }

    public boolean queueRecordShipPose(int tag, int shipIdx, float x, float y, float z, float radius) {
        if (shipIdx < 0 || shipIdx >= MAX_SHIPS
            || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
            || !Float.isFinite(radius) || radius <= 0.1f || radius > 500.0f) {
            return false;
        }
        return pushRawCommand(
            CMD_RECORD_SHIP_POSE,
            tag,
            shipIdx,
            Float.floatToRawIntBits(x),
            Float.floatToRawIntBits(y),
            Float.floatToRawIntBits(z),
            Float.floatToRawIntBits(radius),
            0
        );
    }

    public boolean queueLagCompRaycast(
        int tag,
        int shipIdx,
        int requestedRewindTicks,
        float originX,
        float originY,
        float originZ,
        float yawRad,
        float pitchRad,
        float maxRange
    ) {
        if (shipIdx < 0 || shipIdx >= MAX_SHIPS || requestedRewindTicks < 0 || requestedRewindTicks > 65535
            || !Float.isFinite(originX) || !Float.isFinite(originY) || !Float.isFinite(originZ)
            || !Float.isFinite(yawRad) || !Float.isFinite(pitchRad)
            || !Float.isFinite(maxRange) || maxRange <= 0.0f || maxRange > 10_000.0f) {
            return false;
        }
        double wrappedYaw = Math.IEEEremainder(yawRad, 2.0 * Math.PI);
        int qYaw = Math.max(-32767, Math.min(32767, (int) Math.round((wrappedYaw / Math.PI) * 32767.0))) & 0xFFFF;
        int qPitch = Math.max(-32767, Math.min(32767, (int) Math.round(Math.max(-1.0, Math.min(1.0, pitchRad / (Math.PI * 0.5))) * 32767.0))) & 0xFFFF;
        int packedP0 = ((requestedRewindTicks & 0xFFFF) << 16) | (shipIdx & 0xFFFF);
        int packedAngles = (qYaw << 16) | qPitch;
        return pushRawCommand(
            CMD_LAG_COMP_RAYCAST,
            tag,
            packedP0,
            Float.floatToRawIntBits(originX),
            Float.floatToRawIntBits(originY),
            Float.floatToRawIntBits(originZ),
            packedAngles,
            Float.floatToRawIntBits(maxRange)
        );
    }

    public StepSummary stepTick(long tick, float dtSeconds, int flags) {
        ensureMine();
        int cmdCount = commands.count();
        commands.clear();

        inputBuf.putInt(0, ABI_VERSION);
        inputBuf.putInt(4, 0);
        inputBuf.putLong(8, tick);
        inputBuf.putFloat(16, dtSeconds);
        inputBuf.putInt(20, cmdCount);
        inputBuf.putInt(24, flags);
        inputBuf.putInt(28, 0);

        int inputLen = INPUT_HEADER_SIZE + cmdCount * COMMAND_SIZE;
        int status = nativeStepWorld(worldHandle, inputBuf, inputLen, outputBuf, outputBuf.capacity(), mirror, mirror.capacity());
        if (status != STATUS_OK && status != STATUS_EVENT_OVERFLOW) {
            this.lastEventCount = 0;
            return new StepSummary(ABI_VERSION, status, 0, 0, 0, 0, 0, 0, 0L);
        }

        int evCount = Math.min(Math.max(outputBuf.getInt(24), 0), maxEvents);
        this.lastEventCount = evCount;
        return new StepSummary(
            outputBuf.getInt(0),
            status,
            outputBuf.getInt(8),
            outputBuf.getInt(12),
            outputBuf.getInt(16),
            outputBuf.getInt(20),
            evCount,
            outputBuf.getInt(28),
            outputBuf.getLong(32)
        );
    }

    public int lastEventCount() {
        ensureOpen();
        return lastEventCount;
    }

    public SimEvent readEvent(int index) {
        ensureOpen();
        if (index < 0 || index >= lastEventCount) {
            throw new IndexOutOfBoundsException("Event index " + index + " out of range 0.." + lastEventCount);
        }
        int off = OUTPUT_HEADER_SIZE + index * EVENT_SIZE;
        return new SimEvent(
            outputBuf.getInt(off),
            outputBuf.getInt(off + 4),
            outputBuf.getLong(off + 8),
            outputBuf.getInt(off + 16),
            outputBuf.getInt(off + 20),
            outputBuf.getInt(off + 24),
            outputBuf.getInt(off + 28)
        );
    }

    /** Tick, number of ships and state hash of the world as it is now. */
    public record WorldState(long tick, int ships, long hash) {}

    public WorldState worldState() {
        ensureOpen();
        long[] state = nativeWorldState(worldHandle);
        if (state == null) {
            throw new IllegalStateException("There is no such world");
        }
        return new WorldState(state[0], (int) state[1], state[2]);
    }

    /** Everything that decides how the world goes on. Throws if the world cannot be stored. */
    public byte[] exportWorldSnapshot() {
        ensureOpen();
        return nativeExportSnapshot(worldHandle);
    }

    /**
     * Puts a stored world in place of this one and drops what is queued. Throws an `IllegalStateException` that says
     * why if it is refused; this world is then unchanged.
     */
    public void importWorldSnapshot(byte[] snapshot) {
        ensureOpen();
        nativeImportSnapshot(worldHandle, snapshot);
        commands.clear();
        narrow.clear();
        this.lastEventCount = 0;
    }

    @Override
    public void close() {
        long handle = this.worldHandle;
        if (handle != 0L) {
            ensureMine();
            this.worldHandle = 0L;
            commands.clear();
            narrow.clear();
            this.lastEventCount = 0;
            nativeDestroyWorld(handle);
        }
    }

    /** An older library has functions of the same names that take other things, so none may be called before this. */
    static void requireAbi(int nativeAbi) {
        if (nativeAbi != ABI_VERSION) {
            throw new IllegalStateException("Rust ABI mismatch: Java=" + ABI_VERSION + ", Rust=" + nativeAbi);
        }
    }

    public static native int nativeAbiVersion();

    private static native long nativeCreateWorld();

    private static native void nativeDestroyWorld(long worldHandle);

    private static native int nativeStepWorld(
        long worldHandle,
        ByteBuffer inputBuf,
        int inputLen,
        ByteBuffer outputBuf,
        int outputCap,
        ByteBuffer mirror,
        int mirrorCap
    );

    private static native int nativeShieldBatch(
        long worldHandle,
        ByteBuffer commands,
        int commandsLen,
        ByteBuffer facts,
        int factsCap,
        ByteBuffer mirror,
        int mirrorCap
    );

    private static native byte[] nativeExportSnapshot(long worldHandle);

    private static native void nativeImportSnapshot(long worldHandle, byte[] snapshot);

    private static native long[] nativeWorldState(long worldHandle);
}
