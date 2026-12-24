package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.client.MissileRenderer;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for missile tuning, batched command encoding, and flight payload missile/burn/burst flags.
 */
class MissileWireTest {
    @Test
    void starlingAndRackTuningLoadFromMunitionsToml() {
        assertEquals(1, MissileTuning.RACK.id());
        assertEquals(2, MissileTuning.STARLING.id());
        assertEquals(24.0f, MissileTuning.STARLING.launchSpeed(), 1e-4f);
        assertEquals(0.4f, MissileTuning.STARLING.ejectSeconds(), 1e-4f);
        assertEquals(8.0f, MissileTuning.STARLING.burnSeconds(), 1e-4f);
        assertEquals(2.5f, MissileTuning.STARLING.fuseRadius(), 1e-4f);
        assertEquals(8, MissileTuning.STARLING.rippleTicks());
        assertEquals(6.30f, MissileRenderer.LENGTH, 1e-4f);
    }

    @Test
    void flightCommandsEncodeTargetAndMissileLaunchMatchingAbi() {
        ByteBuffer buf = ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN);
        ShieldCommands raw = new ShieldCommands(buf, 0, 16);
        FlightCommands cmds = new FlightCommands(raw);

        cmds.target(7, new Vec3(60.5, 64.25, -12.75), new Vec3(1.5, 0.0, -2.0));
        cmds.launchMissile(99, 1, new Vec3(0.5, 61.0, 0.5), new Vec3(0.0, 1.0, 0.0), 2, 12, 7);

        assertEquals(FlightCommands.FOR_MISSILE_LAUNCH, raw.count());

        // Command 0: CMD_TARGET (49)
        assertEquals(49, buf.getInt(0));
        assertEquals(7, buf.getInt(4));
        assertEquals(60, buf.getInt(8));
        assertEquals(64, buf.getInt(12));
        assertEquals(-13, buf.getInt(16));
        assertEquals(0.5f, buf.getFloat(20), 1e-5f);
        assertEquals(0.25f, buf.getFloat(24), 1e-5f);
        assertEquals(0.25f, buf.getFloat(28), 1e-5f);

        // Command 1: CMD_TARGET_MOTION (50)
        assertEquals(50, buf.getInt(32));
        assertEquals(7, buf.getInt(36));
        assertEquals(1.5f, buf.getFloat(40), 1e-5f);
        assertEquals(0.0f, buf.getFloat(44), 1e-5f);
        assertEquals(-2.0f, buf.getFloat(48), 1e-5f);

        // Command 2: CMD_LAUNCH (42) with IS_MISSILE | (clear << 17)
        assertEquals(42, buf.getInt(64));
        assertEquals(99, buf.getInt(68));
        assertEquals(1, buf.getInt(72));
        assertEquals(0, buf.getInt(76));
        assertEquals(61, buf.getInt(80));
        assertEquals(0, buf.getInt(84));
        assertEquals(2 | (1 << 16) | (12 << 17), buf.getInt(88));
        assertEquals(99, buf.getInt(92));

        // Command 3: CMD_LAUNCH_FROM (43) with tag = targetId
        assertEquals(43, buf.getInt(96));
        assertEquals(7, buf.getInt(100));
        assertEquals(0.5f, buf.getFloat(104), 1e-5f);
        assertEquals(0.0f, buf.getFloat(108), 1e-5f);
        assertEquals(0.5f, buf.getFloat(112), 1e-5f);
        assertEquals(0.0f, buf.getFloat(116), 1e-5f);
        assertEquals(1.0f, buf.getFloat(120), 1e-5f);
        assertEquals(0.0f, buf.getFloat(124), 1e-5f);
    }

    @Test
    void flightsPayloadPreservesMissileBurningAttitudeAndBurstFlags() {
        Vec3 noseUp = new Vec3(0.0, 1.0, 0.0);
        Vec3 jetDown = new Vec3(0.0, -1.0, 0.0);
        Vec3 noseTurn = new Vec3(0.8, 0.45, -0.39).normalize();
        Vec3 jetTilt = new Vec3(-0.7, -0.55, 0.45).normalize();
        NeutronFlightsPayload.Round shell = new NeutronFlightsPayload.Round(
            NeutronFlightsPayload.id(1, 1),
            NeutronFlightsPayload.LAUNCHED,
            new Vec3(0.5, 61.0, 0.5),
            new Vec3(120.0, 5.0, 0.0),
            1
        );
        NeutronFlightsPayload.Round cold = new NeutronFlightsPayload.Round(
            NeutronFlightsPayload.id(3, 1),
            NeutronFlightsPayload.LAUNCHED | NeutronFlightsPayload.MISSILE,
            new Vec3(1.5, 61.0, 2.5),
            new Vec3(0.0, 24.0, 0.0),
            0,
            NeutronFlightsPayload.packNormal(noseUp),
            NeutronFlightsPayload.packNormal(jetDown),
            0
        );
        NeutronFlightsPayload.Round burning = new NeutronFlightsPayload.Round(
            NeutronFlightsPayload.id(3, 1),
            NeutronFlightsPayload.FLIES_ON | NeutronFlightsPayload.MISSILE | NeutronFlightsPayload.BURNS,
            new Vec3(4.0, 70.0, 2.5),
            new Vec3(45.0, 12.0, 0.0),
            0,
            NeutronFlightsPayload.packNormal(noseTurn),
            NeutronFlightsPayload.packNormal(jetTilt),
            NeutronFlightsPayload.packThrust(0.65f)
        );
        NeutronFlightsPayload.End burst = new NeutronFlightsPayload.End(
            NeutronFlightsPayload.id(3, 1),
            NeutronFlightsPayload.BURST,
            new Vec3(60.5, 60.5, 2.5)
        );

        assertEquals(NeutronFlightsPayload.ROUND_BYTES, shell.wireBytes());
        assertEquals(NeutronFlightsPayload.ROUND_BYTES + NeutronFlightsPayload.MISSILE_ATTITUDE_BYTES, burning.wireBytes());

        NeutronFlightsPayload payload = new NeutronFlightsPayload(List.of(shell, cold, burning), List.of(burst), List.of());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronFlightsPayload.STREAM_CODEC.encode(buf, payload);
        assertTrue(buf.readableBytes() <= payload.wireBytes(), "wireBytes must not underestimate missile payload");

        NeutronFlightsPayload decoded = NeutronFlightsPayload.STREAM_CODEC.decode(buf);
        assertEquals(payload, decoded);

        NeutronFlightsPayload.Round dCold = decoded.rounds().get(1);
        assertTrue(dCold.isMissile());
        assertFalse(dCold.isBurning());
        assertEquals(NeutronFlightsPayload.LAUNCHED, dCold.reason());
        assertTrue(dCold.noseDir().distanceTo(noseUp) < 3e-3);
        assertEquals(0.0f, dCold.thrustShare(), 1e-5f);

        NeutronFlightsPayload.Round dBurn = decoded.rounds().get(2);
        assertTrue(dBurn.isMissile());
        assertTrue(dBurn.isBurning());
        assertEquals(NeutronFlightsPayload.FLIES_ON, dBurn.reason());
        assertTrue(dBurn.noseDir().distanceTo(noseTurn) < 4e-3, "nose unpack drift: " + dBurn.noseDir());
        assertTrue(dBurn.jetDir().distanceTo(jetTilt) < 4e-3, "jet unpack drift: " + dBurn.jetDir());
        assertEquals(0.65f, dBurn.thrustShare(), 0.006f);

        // Byte budget trimming accounts for the larger missile rounds cleanly.
        int fitShellAndOneMissile = NeutronFlightsPayload.HEADER_BYTES + NeutronFlightsPayload.END_BYTES
            + shell.wireBytes() + burning.wireBytes();
        // Nearest to burning: two 51-byte missiles are closest, so 42+51 bytes fits only 1 (proving missile bytes aren't underestimated).
        NeutronFlightsPayload trimmedFromMissile = payload.within(fitShellAndOneMissile, new Vec3(4.0, 70.0, 2.5));
        assertEquals(1, trimmedFromMissile.rounds().size());
        assertTrue(trimmedFromMissile.wireBytes() <= fitShellAndOneMissile);
        // Nearest to shell: 42-byte shell + 51-byte cold missile fit together in the exact same budget.
        NeutronFlightsPayload trimmedFromShell = payload.within(fitShellAndOneMissile, new Vec3(0.5, 61.0, 0.5));
        assertEquals(2, trimmedFromShell.rounds().size());
        assertTrue(trimmedFromShell.wireBytes() <= fitShellAndOneMissile);

        assertEquals(NeutronFlightsPayload.BURST, decoded.ends().getFirst().why());

        // Wire-safe max missile speed from Rust (4,000 blocks/s) round-trips cleanly without throwing.
        NeutronFlightsPayload.Round maxSpeed = new NeutronFlightsPayload.Round(
            NeutronFlightsPayload.id(9, 1),
            NeutronFlightsPayload.FLIES_ON | NeutronFlightsPayload.MISSILE | NeutronFlightsPayload.BURNS,
            new Vec3(10.0, 80.0, -5.0),
            new Vec3(4_000.0, -4_000.0, 2_500.0),
            0,
            NeutronFlightsPayload.packNormal(noseTurn),
            NeutronFlightsPayload.packNormal(jetTilt),
            NeutronFlightsPayload.packThrust(1.0f)
        );
        FriendlyByteBuf fastBuf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronFlightsPayload fastPayload = new NeutronFlightsPayload(List.of(maxSpeed), List.of(), List.of());
        NeutronFlightsPayload.STREAM_CODEC.encode(fastBuf, fastPayload);
        assertEquals(fastPayload, NeutronFlightsPayload.STREAM_CODEC.decode(fastBuf));
    }

    @Test
    void withinAndWireBytesAccountForBothMissilesAndShipHits() {
        Vec3 nose = new Vec3(0.0, 1.0, 0.0);
        Vec3 jet = new Vec3(0.0, -1.0, 0.0);
        NeutronFlightsPayload.Round missile = new NeutronFlightsPayload.Round(
            NeutronFlightsPayload.id(1, 1),
            NeutronFlightsPayload.FLIES_ON | NeutronFlightsPayload.MISSILE | NeutronFlightsPayload.BURNS,
            new Vec3(1.0, 64.0, 0.0),
            new Vec3(40.0, 10.0, 0.0),
            0,
            NeutronFlightsPayload.packNormal(nose),
            NeutronFlightsPayload.packNormal(jet),
            NeutronFlightsPayload.packThrust(0.8f)
        );
        NeutronFlightsPayload.Round shell = new NeutronFlightsPayload.Round(
            NeutronFlightsPayload.id(2, 1),
            NeutronFlightsPayload.LAUNCHED,
            new Vec3(2.0, 64.0, 0.0),
            new Vec3(120.0, 0.0, 0.0),
            1
        );
        NeutronFlightsPayload.Hit shipHitNear = new NeutronFlightsPayload.Hit(
            NeutronFlightsPayload.BROKE, new Vec3(3.0, 64.0, 0.0), new Vec3(1.0, 0.0, 0.0), 7, 42L, new Vec3(1.5, 2.5, 3.5)
        );
        NeutronFlightsPayload.Hit groundHitFar = new NeutronFlightsPayload.Hit(
            NeutronFlightsPayload.STUCK, new Vec3(10.0, 64.0, 0.0), new Vec3(1.0, 0.0, 0.0), 9
        );

        NeutronFlightsPayload full = new NeutronFlightsPayload(
            List.of(missile, shell), List.of(), List.of(shipHitNear, groundHitFar)
        );
        int expectedFull = NeutronFlightsPayload.HEADER_BYTES
            + (NeutronFlightsPayload.ROUND_BYTES + NeutronFlightsPayload.MISSILE_ATTITUDE_BYTES)
            + NeutronFlightsPayload.ROUND_BYTES
            + (NeutronFlightsPayload.HIT_BYTES + NeutronFlightsPayload.ABOARD_BYTES)
            + NeutronFlightsPayload.HIT_BYTES;
        assertEquals(expectedFull, full.wireBytes());

        FriendlyByteBuf fullBuf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronFlightsPayload.STREAM_CODEC.encode(fullBuf, full);
        assertTrue(fullBuf.readableBytes() <= full.wireBytes());
        assertEquals(full, NeutronFlightsPayload.STREAM_CODEC.decode(fullBuf));

        // Budget fits both rounds + shipHitNear (64 B), stops cleanly before groundHitFar (43 B).
        int budgetForShipHit = expectedFull - 1;
        NeutronFlightsPayload trimmed = full.within(budgetForShipHit, Vec3.ZERO);
        assertEquals(List.of(missile, shell), trimmed.rounds());
        assertEquals(List.of(shipHitNear), trimmed.hits());
        assertTrue(trimmed.wireBytes() <= budgetForShipHit);

        // Budget fits both rounds + 50 bytes left: nearest hit is aboard a ship (64 B > 50 B), so within() stops cleanly
        // without adding the farther 43-byte ground hit ahead of it or exceeding the byte budget.
        int budgetTooSmallForShipHit = NeutronFlightsPayload.HEADER_BYTES + missile.wireBytes() + shell.wireBytes() + 50;
        NeutronFlightsPayload trimmedNoHits = full.within(budgetTooSmallForShipHit, Vec3.ZERO);
        assertEquals(List.of(missile, shell), trimmedNoHits.rounds());
        assertTrue(trimmedNoHits.hits().isEmpty(), "hits loop must break cleanly when nearest ship hit exceeds remaining bytes");
        assertTrue(trimmedNoHits.wireBytes() <= budgetTooSmallForShipHit);
    }
}
