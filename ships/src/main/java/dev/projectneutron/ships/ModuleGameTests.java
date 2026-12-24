package dev.projectneutron.ships;

import dev.projectneutron.neutron.gametest.Awake;
import dev.projectneutron.ships.NeutronShips;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The module runs with Create and without any other ship engine. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ModuleGameTests {
    private ModuleGameTests() {}

    @GameTest(template = "empty")
    public static void runsWithCreateAndWithoutSable(GameTestHelper helper) {
        for (String wanted : List.of(NeutronShips.MOD_ID, "create", "flywheel")) {
            helper.assertTrue(ModList.get().isLoaded(wanted), wanted + " is missing");
        }
        for (String unwanted : List.of("sable", "neutron")) {
            helper.assertFalse(ModList.get().isLoaded(unwanted), unwanted + " must not be here");
        }
        helper.succeed();
    }

    /** Where a test happens to stand must not decide what it finds. */
    @GameTest(template = "empty", batch = "land_around")
    public static void theLandRoundEveryTestRuns(GameTestHelper helper) {
        Awake.mustRunAround(helper);
        helper.succeed();
    }
}
