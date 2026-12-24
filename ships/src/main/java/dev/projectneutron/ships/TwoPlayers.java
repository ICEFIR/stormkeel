package dev.projectneutron.ships;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import org.joml.Quaterniond;

/**
 * The server's part of the test with two real clients, see {@code scripts/two_players.py}: both board, Alice writes on signs
 * of two ships at once, one of them is taken out of the game but cannot be emptied, the other flies
 * while Bob walks on it, Alice leaves, Bob loses his connection and comes back. On a skiff Alice then steers while Bob marks
 * another one that flies as well, both with ordinary keys. Then the server stops with both aboard the first ship and starts again. Judged only by what the server knows.
 */
public final class TwoPlayers {
    /** The line that tells Bob's client to drop its connection and join again. */
    public static final String RECONNECT = "#reconnect";
    /** Nobody else gets in. */
    public static final List<String> NAMES = List.of("Alice", "Bob");
    /** What Alice writes on the sign of the first ship, and on that of the second. */
    public static final List<String> LINES = List.of("first ship", "second ship");
    /** Where a skiff has the wheel and the ring, for the clients. */
    public static final BlockPos HELM = Skiff.HELM;
    public static final BlockPos RING = Skiff.RING;
    private static final Quaterniond WEST = new Quaterniond().rotateY(Math.PI / 2);
    private static final int PATIENCE = 20 * 60;
    private static final double SPEED = 8;
    private static final BlockPos SIGN = new BlockPos(1, 2, 8);
    private static final BlockPos WRECK_SIGN = new BlockPos(4, 1, 4);

    private record Step(String what, BooleanSupplier done) {}

    private final MinecraftServer server;
    private final Deque<Step> steps = new ArrayDeque<>();
    private int ticks;
    private ServerShip ship;
    private Vec3 start;
    private Vec3 aliceSpot;
    private Vec3 bobBefore;
    private double walked;
    private int bobPlacement;
    private ServerPlayer bobGone;
    private ServerShip skiff;
    private ServerShip prey;
    private Vec3 skiffStart;
    private boolean over;
    private boolean failed;

    /** A second ship beside the first, which is taken out of the game while its cow may not leave. */
    private ServerShip wreck;
    private Vec3 wreckAt;
    private UUID cow;
    /** Nobody lets this one into another dimension. It outlives the server, as another mod would. */
    private static UUID forbidden;

    static {
        NeoForge.EVENT_BUS.addListener((EntityTravelToDimensionEvent event) -> {
            if (event.getEntity().getUUID().equals(forbidden)) {
                event.setCanceled(true);
            }
        });
    }

    /** What must be the same after a restart. */
    public record Left(int ship, ShipPose pose, Vec3 alice, int wreck, Vec3 wreckAt, UUID cow) {}

    /** After the restart. */
    public TwoPlayers(MinecraftServer server, Left left) {
        this.server = server;
        step("both players are back after the restart", this::bothAreHere);
        after(60, "the ship and its riders are where they were", () -> {
            ship = ServerShips.get().byId(left.ship);
            expect(ship != null, "the ship is gone");
            double off = ship.pose().position().distanceTo(left.pose.position());
            expect(off < 1.0E-6, "the ship is " + off + " blocks from where it was");
            expect(aboard("Alice") && local("Alice").distanceTo(left.alice) < 0.05, "Alice must be aboard at her place");
            expect(aboard("Bob"), "Bob must be aboard");
            bobPlacement = state("Bob").placement();
            start = ship.pose().position();
            String refused = ServerShips.get().launch(ship, Course.fly(new Vec3(0, 0, -SPEED), new Quaterniond()));
            expect(refused == null, "the engine refused the ship after the restart: " + refused);
        });
        after(100, "it flies again with both", () -> {
            expect(ship.pose().position().distanceTo(start) > 10, "it must fly");
            expect(aboard("Alice") && aboard("Bob") && state("Bob").placement() == bobPlacement, "both must ride on undisturbed");
            ServerShip waiting = ServerShips.get().byId(left.wreck);
            expect(waiting != null && waiting.removal != null && waiting.removal.isEmptied() && waiting.cargo.save().size() == 1, "the cow must still wait to leave the wreck");
            forbidden = null;
        });
        step("the wreck is gone, and everything of it is in the world once", () -> {
            if (ServerShips.get().byId(left.wreck) != null) {
                return false;
            }
            expectLanded(left.wreckAt, left.cow, 1);
            return true;
        });
    }

    public TwoPlayers(MinecraftServer server) {
        this.server = server;
        step("both players join", this::bothAreHere);
        after(100, "both board", this::board);
        after(60, "Alice writes on a sign of the first ship", () -> {
            expect(wreck.watchers.contains(player("Alice")) && !wreck.unsent.containsKey(player("Alice")), "she must see the wreck");
            write(ship, SIGN);
        });
        after(20, "a sign of the second ship takes its place", () -> {
            expect(writer(ship, SIGN) != null, "she must still be writing");
            write(wreck, WRECK_SIGN);
        });
        after(20, "what she wrote went to the first ship", () -> {
            expect(line(ship, SIGN).equals(LINES.get(0)), "the first sign says '" + line(ship, SIGN) + "'");
            expect(writer(ship, SIGN) == null, "nobody may be writing on the first sign any more");
            expect(writer(wreck, WRECK_SIGN) != null && line(wreck, WRECK_SIGN).isEmpty(), "she must still be writing on the second sign");
        });
        after(40, "and the rest to the second", () -> {
            expect(line(wreck, WRECK_SIGN).equals(LINES.get(1)), "the second sign says '" + line(wreck, WRECK_SIGN) + "'");
            expect(line(ship, SIGN).equals(LINES.get(0)), "the first sign says '" + line(ship, SIGN) + "' now");
            forbidden = cow;
            ServerShips.get().remove(wreck);
        });
        after(60, "the wreck gives up all but its cow, and the engine takes the first ship", () -> {
            expect(ServerShips.get().byId(wreck.id) == wreck && wreck.cargo.save().size() == 1, "only the cow must wait");
            expectLanded(wreckAt, cow, 0);
            start = ship.pose().position();
            walked = 0;
            bobPlacement = state("Bob").placement();
            String refused = ServerShips.get().launch(ship, Course.fly(new Vec3(0, 0, -SPEED), new Quaterniond()));
            expect(refused == null, "the engine refused the ship: " + refused);
        });
        after(300, "both ride for fifteen seconds while Bob walks", () -> {
            expect(aboard("Alice") && aboard("Bob"), "both must still be aboard");
            double off = local("Alice").distanceTo(aliceSpot);
            expect(off < 0.05, "Alice must stand where she stood, is off by " + off);
            expect(walked > 20, "Bob must have walked, but came only " + walked + " blocks far");
            expect(state("Bob").placement() == bobPlacement, "Bob must never have been corrected");
            double flown = ship.pose().position().distanceTo(start);
            expect(flown > SPEED * 10, "the ship must have flown, came " + flown + " blocks far");
            state("Alice").endRide();
            player("Alice").teleportTo(start.x, start.y, start.z);
        });
        after(60, "Alice has left and Bob rides on", () -> {
            expect(!aboard("Alice") && aboard("Bob"), "only Bob must be aboard");
            expect(state("Bob").placement() == bobPlacement, "nothing may have moved Bob");
            bobGone = player("Bob");
            bobGone.sendSystemMessage(Component.literal(RECONNECT));
        });
        step("Bob's connection ends", () -> player("Bob") == null);
        step("Bob is back", () -> player("Bob") != null && player("Bob") != bobGone);
        after(100, "Bob is aboard again and walks", () -> {
            expect(aboard("Bob"), "Bob must be aboard the ship he left the game on");
            walked = 0;
            bobPlacement = state("Bob").placement();
        });
        after(100, "Bob still walks", () -> {
            expect(aboard("Bob") && walked > 5, "Bob must walk aboard, came " + walked + " blocks far");
            expect(state("Bob").placement() == bobPlacement, "Bob must not have been corrected after his return");
            ServerShips.get().board(player("Alice"), ship, Vec3.atLowerCornerOf(ship.origin).add(aliceSpot));
        });
        after(60, "Alice is aboard again", () -> {
            expect(aboard("Alice"), "Alice must be aboard");
            buildSkiffs();
        });
        step("a skiff has turned to the west, and both change over to her", () -> {
            if (skiff.pose().directionToWorld(new Vec3(0, 0, -1)).x > -0.999) {
                return false;
            }
            changeToSkiff();
            return true;
        });
        step("Alice has clicked the wheel and Bob the ring", () -> skiff.helm.helmsman() == player("Alice") && skiff.mark.holder() == player("Bob"));
        step("Bob marks the other skiff while both fly", () -> {
            expect(skiff.helm.helmsman() == player("Alice") && skiff.mark.holder() == player("Bob"), "both must keep their places");
            ShipMark.Place place = skiff.mark.place();
            if (place == null) {
                return false;
            }
            expect(place.ship() == prey.id, "the other skiff is " + prey.id + ", marked is " + place);
            double flown = skiff.pose().position().distanceTo(skiffStart);
            expect(flown > 4, "Alice must have flown her on, came " + flown + " blocks far");
            return true;
        });
        step("each client was told of it and let go", () -> skiff.helm.helmsman() == null && skiff.mark.holder() == null);
        after(20, "the target stays, and both go back to the first ship", () -> {
            for (String name : NAMES) {
                expect(state(name).ridden() == skiff, name + " must have stayed aboard the skiff");
            }
            expect(skiff.mark.place() != null && skiff.mark.place().ship() == prey.id, "the target must stay when the places are empty");
            expect(skiff.host.getBlockState(skiff.origin.offset(HELM)).getValue(MarkLamp.LIT), "the stone at the wheel must be lit");
            expect(skiff.host.getBlockState(skiff.origin.offset(RING).offset(0, 1, -1)).is(Blocks.GLASS), "the glass must be whole, although Bob held the button down");
            Vec3 corner = Vec3.atLowerCornerOf(ship.origin);
            ServerShips.get().board(player("Alice"), ship, corner.add(aliceSpot));
            ServerShips.get().board(player("Bob"), ship, corner.add(Gunboat.DECK));
        });
        after(60, "neither client shows the mark of a ship it has left", () -> {
            ServerShips.get().remove(skiff);
            ServerShips.get().remove(prey);
        });
        after(60, "both are back, and the skiffs are gone", () -> {
            expect(aboard("Alice") && aboard("Bob"), "both must be aboard the first ship");
            expect(ServerShips.get().byId(skiff.id) == null && ServerShips.get().byId(prey.id) == null, "the skiffs must be gone");
        });
    }

    /** Far enough beside the first ship, which stands still from now on. The skiff points elsewhere than the world does. */
    private void buildSkiffs() {
        expect(ServerShips.get().steer(ship, Course.hover(ship.pose().rotation())), "the first ship must stop");
        ServerPlayer alice = player("Alice");
        skiffStart = ship.pose().position().add(40, 20, 0);
        skiff = Skiff.build(alice.serverLevel(), skiffStart);
        skiff.host.setBlockAndUpdate(skiff.origin.offset(RING).offset(0, 1, -1), Blocks.GLASS.defaultBlockState()); // Bob marks through it.
        prey = Skiff.build(alice.serverLevel(), skiffStart.add(-50, 8, 0));
        String refused = ServerShips.get().launch(skiff, Course.fly(Vec3.ZERO, WEST));
        expect(refused == null, "the engine refused the skiff: " + refused);
        refused = ServerShips.get().launch(prey, Course.fly(new Vec3(-2, 0, 0), new Quaterniond()));
        expect(refused == null, "the engine refused the other skiff: " + refused);
    }

    private void changeToSkiff() {
        ServerPlayer alice = player("Alice");
        skiffStart = skiff.pose().position();
        Vec3 corner = Vec3.atLowerCornerOf(skiff.origin);
        ServerShips.get().board(alice, skiff, corner.add(Skiff.DECK));
        ServerShips.get().board(player("Bob"), skiff, corner.add(RING.getX() + 0.5, RING.getY(), RING.getZ() + 1.5));
    }

    /** Whether this is a skiff's ring, for the clients. */
    public static boolean isRing(BlockState state) {
        return state.getBlock() instanceof SightingRingBlock;
    }

    private boolean bothAreHere() {
        if (player("Alice") == null || player("Bob") == null) {
            return false;
        }
        expect(server.getPlayerList().getPlayerCount() == 2, "only these two may be here, there are " + server.getPlayerList().getPlayerCount());
        expect(!player("Bob").hasPermissions(1), "a guest may not have commands");
        return true;
    }

    private void board() {
        ServerPlayer alice = player("Alice");
        start = alice.position().add(0, 60, 0);
        ship = Gunboat.build(alice.serverLevel(), start);
        aliceSpot = new Vec3(1.5, 2, 6.5);
        for (ServerPlayer player : List.of(alice, player("Bob"))) {
            player.setGameMode(GameType.SURVIVAL);
            player.setInvulnerable(true);
            ServerShips.get().board(player, ship, Vec3.atLowerCornerOf(ship.origin).add(player == alice ? aliceSpot : Gunboat.DECK));
        }
        ship.host.setBlockAndUpdate(ship.at(SIGN.getX(), SIGN.getY(), SIGN.getZ()), Blocks.OAK_SIGN.defaultBlockState());
        wreckAt = start.add(-9, 0, 0);
        wreck = ServerShips.get().create(alice.serverLevel().dimension(), wreckAt, new Vec3i(6, 5, 8));
        for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 5, 0, 7)) {
            wreck.host.setBlockAndUpdate(wreck.at(pos.getX(), 0, pos.getZ()), Blocks.OAK_PLANKS.defaultBlockState());
        }
        wreck.host.setBlockAndUpdate(wreck.at(WRECK_SIGN.getX(), WRECK_SIGN.getY(), WRECK_SIGN.getZ()), Blocks.OAK_SIGN.defaultBlockState());
        wreck.host.setBlockAndUpdate(wreck.at(1, 1, 1), Blocks.CHEST.defaultBlockState());
        ((ChestBlockEntity) wreck.host.getBlockEntity(wreck.at(1, 1, 1))).setItem(0, new ItemStack(Items.DIAMOND, 5));
        Cow animal = EntityType.COW.create(wreck.host);
        animal.setPos(Vec3.atBottomCenterOf(wreck.at(2, 1, 5)));
        animal.setNoAi(true);
        wreck.host.addFreshEntity(animal);
        cow = animal.getUUID();
    }

    private void write(ServerShip on, BlockPos local) {
        ShipFrame.run(player("Alice"), on, () -> ((SignBlock) Blocks.OAK_SIGN).openTextEdit(player("Alice"), sign(on, local), true));
    }

    private static SignBlockEntity sign(ServerShip on, BlockPos local) {
        return (SignBlockEntity) on.host.getBlockEntity(on.at(local.getX(), local.getY(), local.getZ()));
    }

    private static UUID writer(ServerShip on, BlockPos local) {
        return sign(on, local).getPlayerWhoMayEdit();
    }

    private static String line(ServerShip on, BlockPos local) {
        return sign(on, local).getFrontText().getMessage(0, false).getString();
    }

    private void expectLanded(Vec3 around, UUID cow, int cows) {
        AABB below = AABB.ofSize(around, 60, 300, 60);
        int diamonds = server.overworld().getEntitiesOfClass(ItemEntity.class, below).stream().map(ItemEntity::getItem)
            .filter(stack -> stack.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum();
        expect(diamonds == 5, "five diamonds must lie there, there are " + diamonds);
        long found = server.overworld().getEntitiesOfClass(Cow.class, below).stream().filter(each -> each.getUUID().equals(cow)).count();
        expect(found == cows, cows + " cow must be there, there are " + found);
    }

    /** Once per server tick. True when the test has ended, either way. */
    public boolean tick() {
        if (over) {
            return true;
        }
        measureWalk();
        Step step = steps.peek();
        try {
            if (step.done.getAsBoolean()) {
                NeutronShips.LOGGER.info("TWO PLAYERS ok: {}", step.what);
                steps.remove();
                ticks = 0;
            } else {
                expect(++ticks < PATIENCE, "it took more than a minute");
            }
        } catch (IllegalStateException failed) {
            NeutronShips.LOGGER.error("TWO PLAYERS FAILED: {}: {}", step.what, failed.getMessage());
            this.failed = true;
            over = true;
        }
        over |= steps.isEmpty();
        return over;
    }

    public boolean hasFailed() {
        return failed;
    }

    /** Asked when the server has stopped: the last it knew. */
    public Left left() {
        return new Left(ship.id, ship.pose(), aliceSpot, wreck.id, wreckAt, cow);
    }

    private void measureWalk() {
        Vec3 now = ship != null && player("Bob") != null && aboard("Bob") ? local("Bob") : null;
        if (now != null && bobBefore != null) {
            walked += now.subtract(bobBefore).horizontalDistance();
        }
        bobBefore = now;
    }

    private void step(String what, BooleanSupplier done) {
        steps.add(new Step(what, done));
    }

    private void after(int wait, String what, Runnable action) {
        step(what, () -> {
            if (ticks < wait) {
                return false;
            }
            action.run();
            return true;
        });
    }

    private static void expect(boolean right, String otherwise) {
        if (!right) {
            throw new IllegalStateException(otherwise);
        }
    }

    private ServerPlayer player(String name) {
        return server.getPlayerList().getPlayerByName(name);
    }

    private ShipPlayer state(String name) {
        return ServerShips.get().stateOf(player(name));
    }

    private boolean aboard(String name) {
        return state(name).ridden() == ship;
    }

    private Vec3 local(String name) {
        return state(name).feet().subtract(Vec3.atLowerCornerOf(ship.origin));
    }
}
