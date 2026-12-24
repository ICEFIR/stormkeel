package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.ServerLives;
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

    /** Two halves and one block between them. That one breaks. If one half keeps her number, it is still she. */
    @GameTest(template = "empty", batch = "life_split", timeoutTicks = 400)
    public static void aShipThatBreaksInTwoHasTwoLives(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(2, 40, 2));
        for (int x = -4; x <= 4; x++) {
            for (int z = -1; z <= 1; z++) {
                if (Math.abs(x) > 1 || z == 0) {
                    level.setBlockAndUpdate(at.offset(x, 0, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
        ServerSubLevel ship = ModuleGameTests.launchAtRest(helper, at);
        long whole = idOf(level, ship);
        List<String> freed = new ArrayList<>();
        Lifetime life = ServerLives.ofShip(level, whole);
        life.keep("of the whole ship", freed::add);
        Vec3 middle = Vec3.atCenterOf(at);
        ModuleGameTests.whenOver(helper, () -> { // the part that broke off too, or it would lie about in the next test
            Set<Long> parts = near(level, middle);
            SubLevelContainer all = SubLevelContainer.getContainer(level);
            List.copyOf(all.getAllSubLevels()).stream().filter(ServerSubLevel.class::isInstance).map(ServerSubLevel.class::cast).filter(part -> parts.contains(idOf(level, part)))
                .forEach(part -> all.removeSubLevel(part, SubLevelRemovalReason.REMOVED));
        });
        helper.startSequence().thenExecuteAfter(5, () -> level.destroyBlock(ship.getPlot().getCenterBlock(), false)).thenWaitUntil(() -> {
            Set<Long> parts = near(level, middle);
            helper.assertTrue(parts.size() == 2, "she must have broken in two, but there are " + parts);
        }).thenExecuteAfter(2, () -> {
            Set<Long> parts = near(level, middle);
            helper.assertTrue(life.isClosed() != parts.contains(whole), "the life of the whole ship goes on only if one part is still she: " + whole + " of " + parts);
            helper.assertTrue(freed.equals(life.isClosed() ? List.of("of the whole ship") : List.of()), "freed was " + freed);
            Set<Lifetime> lives = new HashSet<>();
            for (long part : parts) {
                Lifetime its = ServerLives.ofShip(level, part);
                helper.assertTrue(!its.isClosed() && lives.add(its), "each part must have a life of its own");
                if (part != whole) {
                    helper.assertTrue(its.left().isEmpty(), "a new part has nothing yet, but " + its.left());
                }
            }
        }).thenSucceed();
    }

    private static Set<Long> near(ServerLevel level, Vec3 at) {
        Set<Long> found = new TreeSet<>();
        Ships.get().near(level, at.add(-8.0, 0.0, 0.0), at.add(8.0, 0.0, 0.0), ship -> found.add(ship.id()));
        return found;
    }
}
