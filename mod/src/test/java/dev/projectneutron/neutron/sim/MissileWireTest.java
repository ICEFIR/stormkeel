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
    void flightsPayloadPreservesMissileBurningAndBurstFlags() {
        NeutronFlightsPayload.Round cold = new NeutronFlightsPayload.Round(
            NeutronFlightsPayload.id(3, 1),
            NeutronFlightsPayload.LAUNCHED | NeutronFlightsPayload.MISSILE,
            new Vec3(1.5, 61.0, 2.5),
            new Vec3(0.0, 24.0, 0.0),
            0
        );
        NeutronFlightsPayload.Round burning = new NeutronFlightsPayload.Round(
            NeutronFlightsPayload.id(3, 1),
            NeutronFlightsPayload.FLIES_ON | NeutronFlightsPayload.MISSILE | NeutronFlightsPayload.BURNS,
            new Vec3(4.0, 70.0, 2.5),
            new Vec3(45.0, 12.0, 0.0),
            0
        );
        NeutronFlightsPayload.End burst = new NeutronFlightsPayload.End(
            NeutronFlightsPayload.id(3, 1),
            NeutronFlightsPayload.BURST,
            new Vec3(60.5, 60.5, 2.5)
        );

        NeutronFlightsPayload payload = new NeutronFlightsPayload(List.of(cold, burning), List.of(burst), List.of());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronFlightsPayload.STREAM_CODEC.encode(buf, payload);
        assertTrue(buf.readableBytes() <= payload.wireBytes(), "wireBytes must not underestimate missile payload");

        NeutronFlightsPayload decoded = NeutronFlightsPayload.STREAM_CODEC.decode(buf);
        assertEquals(payload, decoded);

        NeutronFlightsPayload.Round dCold = decoded.rounds().get(0);
        assertTrue(dCold.isMissile());
        assertFalse(dCold.isBurning());
        assertEquals(NeutronFlightsPayload.LAUNCHED, dCold.reason());

        NeutronFlightsPayload.Round dBurn = decoded.rounds().get(1);
        assertTrue(dBurn.isMissile());
        assertTrue(dBurn.isBurning());
        assertEquals(NeutronFlightsPayload.FLIES_ON, dBurn.reason());

        assertEquals(NeutronFlightsPayload.BURST, decoded.ends().getFirst().why());
    }
}
