package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.ServerLives;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** What belongs to a ship ends with her. The lifetimes themselves are tested in {@code LifetimeTest}. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LifeGameTests {
    private LifeGameTests() {}

    private static long idOf(ServerLevel level, ServerSubLevel ship) {
        return SubLevelAdapter.anchorOf(level, ship.getPlot().getCenterBlock()).subLevelId();
    }

    @GameTest(template = "empty", batch = "life_removed", timeoutTicks = 200)
    public static void whatBelongsToAShipEndsWithHer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(2, 40, 2));
        level.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState());
        ServerSubLevel ship = ModuleGameTests.launchAtRest(helper, at);
        List<String> freed = new ArrayList<>();
        Lifetime life = ServerLives.ofShip(level, idOf(level, ship));
        life.keep("hers", freed::add);
        helper.startSequence().thenExecuteAfter(5, () -> {
            helper.assertTrue(!life.isClosed() && freed.isEmpty() && ServerLives.ofShip(level, idOf(level, ship)) == life, "she flies, so her life goes on");
            SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
            helper.assertTrue(life.isClosed() && freed.equals(List.of("hers")), "with her everything of hers must go, but " + life.left() + " is left");
        }).thenSucceed();
    }

    /** Two halves and one block between them. That one breaks. A half that keeps her number is still she. */
    private record Halves(long whole, Lifetime life, List<String> freed, Vec3 middle, BlockPos between, int shieldSide) {}

    private static Halves twoHalves(GameTestHelper helper, BlockPos at, int shield) {
        ServerLevel level = helper.getLevel();
        for (int x = -4; x <= 4; x++) {
            for (int z = -1; z <= 1; z++) {
                if (Math.abs(x) > 1 || z == 0) {
                    level.setBlockAndUpdate(at.offset(x, 0, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
        ShieldGameTests.powered(level, at.offset(shield, 1, 0), ShieldGameTests.BALANCED, 1.0f, ShieldGameTests.FULL_SPEED);
        ServerSubLevel ship = ModuleGameTests.launchAtRest(helper, at);
        Vec3 middle = Vec3.atCenterOf(at);
        ModuleGameTests.whenOver(helper, () -> { // the part that broke off too, or it would lie about in the next test
            Set<Long> parts = near(level, middle);
            SubLevelContainer all = SubLevelContainer.getContainer(level);
            List.copyOf(all.getAllSubLevels()).stream().filter(ServerSubLevel.class::isInstance).map(ServerSubLevel.class::cast).filter(part -> parts.contains(idOf(level, part)))
                .forEach(part -> all.removeSubLevel(part, SubLevelRemovalReason.REMOVED));
        });
        long whole = idOf(level, ship);
        List<String> freed = new ArrayList<>();
        Lifetime life = ServerLives.ofShip(level, whole);
        life.keep("of the whole ship", freed::add);
        return new Halves(whole, life, freed, middle, ship.getPlot().getCenterBlock(), shield);
    }

    /** One ship has her shield in the east and the other in the west. So one of the two shields is on the half that gets a new number. */
    @GameTest(template = "empty", batch = "life_split", timeoutTicks = 600)
    public static void aShipThatBreaksInTwoHasTwoLivesAndHerShieldGoesWithItsHalf(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Awake.land(helper, helper.absolutePos(new BlockPos(2, 40, 14)), 32); // in land that does not run a ship is put away, and her shield with her
        List<Halves> ships = List.of(twoHalves(helper, helper.absolutePos(new BlockPos(2, 40, 2)), 3), twoHalves(helper, helper.absolutePos(new BlockPos(2, 40, 26)), -3));
        helper.startSequence().thenWaitUntil(() -> ships.forEach(ship -> helper.assertTrue(shieldsOf(level, Set.of(ship.whole)).size() == 1, "her shield must be up, but she has " + shieldsOf(level, Set.of(ship.whole)) + ", and these ships are there: " + near(level, ship.middle))))
            .thenExecute(() -> ships.forEach(ship -> level.destroyBlock(ship.between, false)))
            .thenWaitUntil(() -> ships.forEach(ship -> {
                Set<Long> parts = near(level, ship.middle);
                helper.assertTrue(parts.size() == 2, "she must have broken in two, but there are " + parts);
            }))
            .thenExecuteAfter(2, () -> ships.forEach(ship -> twoLives(helper, level, ship)))
            .thenWaitUntil(() -> bothShields(helper, level, ships)).thenIdle(40).thenExecute(() -> bothShields(helper, level, ships)).thenSucceed();
    }

    private static void twoLives(GameTestHelper helper, ServerLevel level, Halves ship) {
        Set<Long> parts = near(level, ship.middle);
        helper.assertTrue(ship.life.isClosed() != parts.contains(ship.whole), "the life of the whole ship goes on only if one part is still she: " + ship.whole + " of " + parts);
        helper.assertTrue(ship.freed.equals(ship.life.isClosed() ? List.of("of the whole ship") : List.of()), "freed was " + ship.freed);
        Set<Lifetime> lives = new HashSet<>();
        for (long part : parts) {
            Lifetime its = ServerLives.ofShip(level, part);
            helper.assertTrue(!its.isClosed() && lives.add(its), "each part must have a life of its own");
            if (part != ship.whole) {
                helper.assertTrue(its.left().isEmpty(), "a new part has nothing yet, but " + its.left());
            }
        }
    }

    private static void bothShields(GameTestHelper helper, ServerLevel level, List<Halves> ships) {
        boolean isOneNew = false;
        for (Halves ship : ships) {
            Set<Long> parts = near(level, ship.middle);
            parts.add(ship.whole); // also if nothing of that number is there any more
            List<NeutronShieldsPayload.Dome> up = shieldsOf(level, parts);
            helper.assertTrue(up.size() == 1, "exactly one shield must be left, but there are " + up);
            NeutronShieldsPayload.Dome one = up.getFirst();
            helper.assertTrue(SubLevelAdapter.getBlockEntity(level, new SubLevelAdapter.Anchor(one.subLevelId(), one.block())) instanceof ShieldProjectorBlockEntity, "its projector must stand where the shield says, " + one);
            Vec3 at = SubLevelAdapter.toWorldPos(level, one.subLevelId(), Vec3.atCenterOf(one.block()));
            helper.assertTrue(at != null && (at.x - ship.middle.x) * ship.shieldSide > 0, "it must be on the half where it was built, not at " + at);
            isOneNew |= one.subLevelId() != ship.whole;
        }
        helper.assertTrue(isOneNew, "one of the two shields must be on a half with a new number, or this shows nothing");
    }

    private static List<NeutronShieldsPayload.Dome> shieldsOf(ServerLevel level, Set<Long> ships) {
        return NeutronSimManager.getInstance().shieldDomes(level.dimension(), ships::contains).stream().filter(dome -> ships.contains(dome.subLevelId())).toList();
    }

    private static Set<Long> near(ServerLevel level, Vec3 at) {
        Set<Long> found = new TreeSet<>();
        Ships.get().near(level, at.add(-8.0, 0.0, 0.0), at.add(8.0, 0.0, 0.0), ship -> found.add(ship.id()));
        return found;
    }
}
