package cn.shabaoai.companion.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

import static cn.shabaoai.companion.ai.PureUnitTestRunner.*;

public final class ShapeExpanderTest {

    public static void runAll() {
        dirOfDerivesAllFourDirections(); recordPass();
        clearShapeNeedsNoMaterialAndEmitsTwoSentinels(); recordPass();
        missingMaterialThrowsExplicitError(); recordPass();
        stairShapesRejectNonStairBlock(); recordPass();
        spiralGeneratesContiguousOrthogonalStepsAndClearance(); recordPass();
        floorRejectsFourByFourHoleAndAcceptsTwoByTwoHole(); recordPass();
        doorAddsUpperAndLowerAndOutsideAirClearance(); recordPass();
        parseBlocksArrayWarnsWhenRawStairsFacingMismatchesMovement(); recordPass();
    }

    static void dirOfDerivesAllFourDirections() {
        assertEquals("north", ShapeExpander.dirOf(0, -1));
        assertEquals("south", ShapeExpander.dirOf(0, 1));
        assertEquals("east", ShapeExpander.dirOf(1, 0));
        assertEquals("west", ShapeExpander.dirOf(-1, 0));
    }

    static void clearShapeNeedsNoMaterialAndEmitsTwoSentinels() {
        JsonObject step = JsonParser.parseString(
                "{\"name\":\"平地\",\"shape\":\"clear\",\"x1\":10,\"z1\":20,\"x2\":14,\"z2\":24}").getAsJsonObject();
        List<int[]> offsets = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        ShapeExpander.expandShape(step, offsets, ids, new ArrayList<>(), new ArrayList<>());
        assertEquals(2, offsets.size());
        assertEquals(List.of("#CLEAR#", "#CLEAR#"), ids);
    }

    static void missingMaterialThrowsExplicitError() {
        JsonObject step = JsonParser.parseString(
                "{\"shape\":\"wall\",\"x1\":0,\"y1\":64,\"z1\":0,\"x2\":4,\"y2\":67,\"z2\":4}").getAsJsonObject();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ShapeExpander.expandShape(step, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
        assertTrue(ex.getMessage().contains("E_NO_MATERIAL"), "Expected E_NO_MATERIAL");
    }

    static void stairShapesRejectNonStairBlock() {
        JsonObject step = JsonParser.parseString(
                "{\"shape\":\"spiral\",\"x\":0,\"y\":65,\"z\":0,\"height\":4,\"block\":\"quartz_block\"}").getAsJsonObject();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ShapeExpander.expandShape(step, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
        assertTrue(ex.getMessage().contains("E_BAD_STAIR_MATERIAL"), "Expected E_BAD_STAIR_MATERIAL");
    }

    static void spiralGeneratesContiguousOrthogonalStepsAndClearance() {
        JsonObject step = JsonParser.parseString(
                "{\"shape\":\"spiral\",\"x\":10,\"y\":65,\"z\":20,\"height\":4,\"block\":\"oak_stairs\"}").getAsJsonObject();
        List<int[]> offsets = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        List<int[]> airOffsets = new ArrayList<>();
        List<String> airIds = new ArrayList<>();
        ShapeExpander.expandShape(step, offsets, ids, airOffsets, airIds);
        assertEquals(4, offsets.size());
        assertEquals("oak_stairs[facing=north]", ids.get(0));
        assertEquals("oak_stairs[facing=east]", ids.get(1));
        assertEquals("oak_stairs[facing=south]", ids.get(2));
        assertEquals("oak_stairs[facing=west]", ids.get(3));
        assertFalse(airOffsets.isEmpty(), "Expected headroom air offsets");
        assertTrue(airIds.stream().allMatch("air"::equals), "Expected all headroom blocks to be air");
    }

    static void floorRejectsFourByFourHoleAndAcceptsTwoByTwoHole() {
        JsonObject badFloor = JsonParser.parseString(
                "{\"shape\":\"floor\",\"x1\":0,\"y1\":68,\"z1\":0,\"x2\":10,\"z2\":10,"
                        + "\"hx1\":2,\"hz1\":2,\"hx2\":5,\"hz2\":5,\"block\":\"oak_planks\"}").getAsJsonObject();
        String err = ShapeExpander.verifyStepGeometry(badFloor);
        assertNotNull(err, "Expected 4x4 hole rejection");
        assertEquals("HOLE", ShapeExpander.geomErrorCode(err));

        JsonObject okFloor = JsonParser.parseString(
                "{\"shape\":\"floor\",\"x1\":0,\"y1\":68,\"z1\":0,\"x2\":6,\"z2\":6,"
                        + "\"hx1\":2,\"hz1\":2,\"hx2\":3,\"hz2\":3,\"block\":\"oak_planks\"}").getAsJsonObject();
        assertNull(ShapeExpander.verifyStepGeometry(okFloor), "Expected valid 2x2 floor hole");
        List<int[]> offsets = new ArrayList<>();
        ShapeExpander.expandShape(okFloor, offsets, new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        assertEquals(49 - 4, offsets.size());
    }

    static void doorAddsUpperAndLowerAndOutsideAirClearance() {
        JsonObject step = JsonParser.parseString(
                "{\"shape\":\"door\",\"x1\":5,\"y1\":64,\"z1\":5,\"facing\":\"south\",\"hinge\":\"right\",\"block\":\"oak_door\"}").getAsJsonObject();
        List<int[]> offsets = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        List<int[]> airOffsets = new ArrayList<>();
        ShapeExpander.expandShape(step, offsets, ids, airOffsets, new ArrayList<>());
        assertEquals(2, offsets.size());
        assertEquals(List.of("oak_door[facing=south,hinge=right]", "oak_door[facing=south,hinge=right]"), ids);
        assertEquals(2, airOffsets.size());
        assertArrayEquals(new int[]{5, 64, 4}, airOffsets.get(0));
        assertArrayEquals(new int[]{5, 65, 4}, airOffsets.get(1));
    }

    static void parseBlocksArrayWarnsWhenRawStairsFacingMismatchesMovement() {
        JsonObject obj = new JsonObject();
        JsonArray blocks = JsonParser.parseString(
                "[[0,64,0,\"oak_stairs[facing=south]\"],[0,65,-1,\"oak_stairs[facing=south]\"]]").getAsJsonArray();
        obj.add("blocks", blocks);
        List<String> warns = ShapeExpander.parseBlocksArray(obj, new ArrayList<>(), new ArrayList<>());
        assertEquals(1, warns.size());
        assertTrue(warns.get(0).contains("facing=south"), "Expected facing=south in warning");
        assertTrue(warns.get(0).contains("north"), "Expected expected north direction in warning");
    }
}
