package cn.shabaoai.companion.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static cn.shabaoai.companion.ai.PureUnitTestRunner.*;

public final class BuildGeometryCheckerTest {

    public static void runAll() {
        detectFurnitureOnFloorWarnsWhenChestIsInSolidFloorLayer(); recordPass();
        collectWallGridIdentifiesPerimeterWallsOnly(); recordPass();
        mostFrequentBlockPrefersStairsAndIgnoresAir(); recordPass();
        parsePlacedCountHandlesJsonAndPlainText(); recordPass();
        stepsHashAndAttachmentDecorationClassification(); recordPass();
    }

    static void detectFurnitureOnFloorWarnsWhenChestIsInSolidFloorLayer() {
        List<int[]> floorOffsets = new ArrayList<>();
        List<String> floorIds = new ArrayList<>();
        for (int x = 0; x < 5; x++) {
            for (int z = 0; z < 5; z++) {
                floorOffsets.add(new int[]{x, 64, z});
                floorIds.add("oak_planks");
            }
        }
        AgentAction.BuildStep floor = new AgentAction.BuildStep("地基", floorOffsets, floorIds);
        AgentAction.BuildStep chest = new AgentAction.BuildStep("箱子",
                List.of(new int[]{2, 64, 2}), List.of("chest"));

        List<String> warnings = BuildGeometryChecker.detectFurnitureOnFloor(List.of(floor, chest));
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("y=65"), "Expected suggestion for y=65");
    }

    static void collectWallGridIdentifiesPerimeterWallsOnly() {
        List<int[]> wallOffsets = new ArrayList<>();
        List<String> wallIds = new ArrayList<>();
        for (int x = 0; x <= 4; x++) {
            wallOffsets.add(new int[]{x, 65, 0});
            wallIds.add("oak_planks");
            wallOffsets.add(new int[]{x, 65, 4});
            wallIds.add("oak_planks");
        }
        for (int z = 1; z < 4; z++) {
            wallOffsets.add(new int[]{0, 65, z});
            wallIds.add("oak_planks");
            wallOffsets.add(new int[]{4, 65, z});
            wallIds.add("oak_planks");
        }
        AgentAction.BuildStep wall = new AgentAction.BuildStep("外墙", wallOffsets, wallIds);
        AgentAction.BuildStep bedOnly = new AgentAction.BuildStep("床",
                List.of(new int[]{1, 65, 1}), List.of("red_bed"));
        AgentAction.BuildStep clear = new AgentAction.BuildStep("清场",
                List.of(new int[]{0, 64, 0}, new int[]{4, 64, 4}), List.of("#CLEAR#", "#CLEAR#"));

        Set<Long> grid = BuildGeometryChecker.collectWallGrid(List.of(wall, bedOnly, clear));
        assertFalse(grid.isEmpty(), "Expected wall coordinates collected");
        assertTrue(BuildGeometryChecker.isFurnitureBlock("red_bed"), "Expected red_bed furniture");
        assertFalse(BuildGeometryChecker.isFurnitureBlock("oak_planks"), "Planks are not furniture");
    }

    static void mostFrequentBlockPrefersStairsAndIgnoresAir() {
        String block = BuildGeometryChecker.mostFrequentBlock(
                List.of("air", "oak_planks", "oak_planks", "oak_stairs[facing=north]"));
        assertEquals("oak_stairs", block);
        assertEquals("clear", BuildGeometryChecker.mostFrequentBlock(List.of("#CLEAR#", "#CLEAR#")));
        assertEquals("quartz_stairs", BuildGeometryChecker.shortBlockId("minecraft:quartz_stairs[facing=east]"));
    }

    static void parsePlacedCountHandlesJsonAndPlainText() {
        assertEquals(42, BuildGeometryChecker.parsePlacedCount("{\"ok\":true,\"placed\":42}"));
        assertEquals(0, BuildGeometryChecker.parsePlacedCount("玩家取消了本次放置"));
        assertEquals(0, BuildGeometryChecker.parsePlacedCount(null));
    }

    static void stepsHashAndAttachmentDecorationClassification() {
        var stepA = new AgentAction.BuildStep("step1", List.of(new int[]{1, 64, 2}), List.of("stone"));
        var stepB = new AgentAction.BuildStep("step1", List.of(new int[]{1, 64, 2}), List.of("stone"));
        assertEquals(BuildGeometryChecker.stepsHash(List.of(stepA)), BuildGeometryChecker.stepsHash(List.of(stepB)));
        assertTrue(BuildGeometryChecker.isAttachmentDecoration("minecraft:lantern"), "Lantern is attachment");
        assertFalse(BuildGeometryChecker.isAttachmentDecoration("oak_door"), "Door is not attachment");
    }
}
