package dev.projectneutron.ships;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsPacket;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/**
 * A player in the world uses blocks aboard. Every action goes in as the packet a client would
 * send, and the player stands at the drawn position, thousands of blocks from the blocks' host position.
 */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipInteractionGameTests {
    private ShipInteractionGameTests() {}

    /** A server player without a real connection; what the server sends them lands in {@code received}. */
    static ServerPlayer crew(GameTestHelper helper, GameType mode, List<Packet<?>> received) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), "crew");
        ServerPlayer player = new ServerPlayer(helper.getLevel().getServer(), helper.getLevel(), profile, ClientInformation.createDefault());
        new ServerGamePacketListenerImpl(
            helper.getLevel().getServer(), new Connection(PacketFlow.SERVERBOUND), player, CommonListenerCookie.createInitial(profile, false)
        ) {
            @Override
            public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                received.add(packet);
            }
        };
        player.setGameMode(mode);
        return player;
    }

    /** A crew member who stays at one spot of the deck and records what the server sends them. */
    static final class Crew {
        final ServerShip ship;
        final DemoDeck deck;
        final ServerPlayer player;
        final List<Packet<?>> received = new ArrayList<>();
        private int sequence;

        Crew(GameTestHelper helper, GameType mode) {
            ship = CreateShipGameTests.launch(helper);
            deck = DemoDeck.on(ship).build();
            player = crew(helper, mode, received);
        }

        /** Stands the player next to a block, looking at it. */
        void standAt(Vec3i local, double distance) {
            Vec3 target = Vec3.atCenterOf(deck.at(local));
            player.setPos(ship.pose().toWorld(target.add(0, 0.5, distance)).subtract(0, player.getEyeHeight(), 0));
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, ship.pose().toWorld(target));
        }

        void send(Packet<?> packet) {
            ship.watchers.add(player);
            ShipNetwork.handleInShip(player, new ShipNetwork.ToServer(ship.id, ship.tick(), packet));
        }

        void use(Vec3i local, Direction face, ItemStack held) {
            player.setItemInHand(InteractionHand.MAIN_HAND, held);
            BlockPos pos = deck.at(local);
            Vec3 point = Vec3.atCenterOf(pos).relative(face, 0.5);
            send(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, new BlockHitResult(point, face, pos, false), ++sequence));
        }

        void dig(Vec3i local, ServerboundPlayerActionPacket.Action action) {
            send(new ServerboundPlayerActionPacket(action, deck.at(local), Direction.UP, ++sequence));
        }
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void crewPlacesAndBreaksBlocks(GameTestHelper helper) {
        Crew crew = new Crew(helper, GameType.SURVIVAL);
        Vec3i floor = new Vec3i(12, 0, 4);
        helper.onEachTick(() -> crew.standAt(floor, 2)); // Mining stops when the ship leaves the player behind.
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                crew.standAt(floor, 2);
                crew.use(floor, Direction.UP, new ItemStack(AllBlocks.SHAFT.get()));
                BlockPos placed = crew.deck.at(floor.above());
                helper.assertTrue(AllBlocks.SHAFT.has(crew.ship.host.getBlockState(placed)), "shaft must be placed aboard");
                helper.assertTrue(crew.player.getMainHandItem().isEmpty(), "the item must be used up");
                helper.assertTrue(helper.getLevel().getBlockState(placed).isAir(), "nothing may appear at the host position in the world");
                helper.assertTrue(crew.player.level() == helper.getLevel(), "player must be back in the world");
                crew.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
                crew.dig(floor.above(), ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK);
                helper.assertTrue(!crew.ship.host.getBlockState(placed).isAir(), "survival mining must take time");
            })
            .thenIdle(60)
            .thenExecute(() -> {
                crew.standAt(floor, 2);
                BlockPos placed = crew.deck.at(floor.above());
                crew.dig(floor.above(), ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK);
                helper.assertTrue(crew.ship.host.getBlockState(placed).isAir(), "mined block must be gone");
                List<ItemEntity> drops = crew.ship.host.getEntitiesOfClass(ItemEntity.class, AABB.ofSize(Vec3.atCenterOf(placed), 3, 3, 3));
                helper.assertTrue(drops.stream().anyMatch(e -> e.getItem().is(AllBlocks.SHAFT.asItem())), "shaft must drop on the deck");
            })
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void crewWrenchTurnsAndRemovesMachines(GameTestHelper helper) {
        Crew crew = new Crew(helper, GameType.SURVIVAL);
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                crew.standAt(DemoDeck.PUMP, 2);
                crew.use(DemoDeck.PUMP, Direction.UP, AllItems.WRENCH.asStack());
                helper.assertTrue(
                    crew.ship.host.getBlockState(crew.deck.at(DemoDeck.PUMP)).getValue(BlockStateProperties.FACING) == Direction.NORTH,
                    "wrench must turn the pump round"
                );
                crew.player.setShiftKeyDown(true);
                crew.standAt(DemoDeck.GEARBOX, 2);
                crew.use(DemoDeck.GEARBOX, Direction.UP, AllItems.WRENCH.asStack());
                helper.assertTrue(crew.ship.host.getBlockState(crew.deck.at(DemoDeck.GEARBOX)).isAir(), "sneak-wrench must pick the gearbox up");
                helper.assertTrue(crew.player.getInventory().contains(AllBlocks.GEARBOX.asStack()), "gearbox must land in the inventory");
            })
            .thenIdle(2)
            .thenExecute(() -> helper.assertTrue(crew.deck.speed(DemoDeck.COG) == 0, "cog must stop without the gearbox"))
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void crewKeepsMenuOpenWhileShipMoves(GameTestHelper helper) {
        Crew crew = new Crew(helper, GameType.SURVIVAL);
        Consumer<String> tickMenu = why -> {
            crew.standAt(DemoDeck.INPUT_CHEST, 2);
            crew.player.tick(); // Vanilla closes the menu here when the reach check fails.
            helper.assertTrue(crew.player.containerMenu instanceof ChestMenu, why);
        };
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                crew.standAt(DemoDeck.INPUT_CHEST, 2);
                crew.use(DemoDeck.INPUT_CHEST, Direction.UP, ItemStack.EMPTY);
                tickMenu.accept("menu must open");
            })
            .thenIdle(100)
            .thenExecute(() -> {
                tickMenu.accept("menu must stay open after the ship moved 75 blocks");
                crew.player.setPos(crew.player.position().add(0, 12, 0));
                crew.player.tick();
                helper.assertTrue(crew.player.containerMenu == crew.player.inventoryMenu, "menu must close when the player leaves");
            })
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void crewSetsMotorSpeedThroughCreatePacket(GameTestHelper helper) {
        Crew crew = new Crew(helper, GameType.SURVIVAL);
        BlockPos motor = crew.deck.at(DemoDeck.MOTOR);
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                crew.standAt(DemoDeck.MOTOR, 2);
                int id = ((CreativeMotorBlockEntity) crew.ship.host.getBlockEntity(motor)).getBehaviour(ScrollValueBehaviour.TYPE).netId();
                // The mock connection has no negotiated channels, so call Create's own handler where the envelope would.
                ShipFrame.run(crew.player, crew.ship,
                    () -> new ValueSettingsPacket(motor, 0, 128, null, null, Direction.UP, false, id).handle(crew.player));
            })
            .thenIdle(3)
            .thenExecute(() -> helper.assertTrue(Math.abs(crew.deck.speed(DemoDeck.COG)) == 128, "cog speed " + crew.deck.speed(DemoDeck.COG)))
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void crewOutOfReachIsRejected(GameTestHelper helper) {
        Crew crew = new Crew(helper, GameType.CREATIVE);
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                Vec3i floor = new Vec3i(12, 0, 4);
                crew.standAt(floor, 9);
                crew.use(floor, Direction.UP, new ItemStack(Items.STONE));
                helper.assertTrue(crew.ship.host.getBlockState(crew.deck.at(floor.above())).isAir(), "9 blocks is out of reach");
                // Standing at the raw host coordinates in the world must not grant access either.
                crew.player.setPos(Vec3.atCenterOf(crew.deck.at(floor.above())));
                crew.dig(floor, ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK);
                helper.assertTrue(!crew.ship.host.getBlockState(crew.deck.at(floor)).isAir(), "host coordinates are not a way in");
            })
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void crewReceivesMachineUpdates(GameTestHelper helper) {
        Crew crew = new Crew(helper, GameType.CREATIVE);
        helper.onEachTick(() -> {
            crew.standAt(DemoDeck.TARGET_TANK, 2);
            crew.ship.watchers.add(crew.player);
        });
        helper.succeedWhen(() -> helper.assertTrue(crew.received.stream().anyMatch(packet ->
            packet instanceof ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof ShipNetwork.ToClient inShip
                && inShip.id() == crew.ship.id
                && inShip.packet() instanceof ClientboundBlockEntityDataPacket data
                && data.getPos().equals(crew.deck.at(DemoDeck.TARGET_TANK))
        ), "tank contents must reach the crew"));
    }
}
