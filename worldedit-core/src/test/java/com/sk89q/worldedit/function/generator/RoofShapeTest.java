/*
 * WorldEdit, a Minecraft world manipulation toolkit
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldEdit team and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.sk89q.worldedit.function.generator;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Lists;
import com.sk89q.worldedit.function.generator.RoofShape.Mode;
import com.sk89q.worldedit.function.generator.RoofShape.Part;
import com.sk89q.worldedit.function.generator.RoofShape.Shape;
import com.sk89q.worldedit.math.BlockVector2;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.Polygonal2DRegion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("A roof shape")
class RoofShapeTest {

    /** Rectangle 9 x 5: x from 0 to 8, z from 0 to 4. */
    private static final List<BlockVector2> RECTANGLE = corners(0, 0, 8, 0, 8, 4, 0, 4);
    /** Isosceles trapezoid: long side 13, short side 7, depth 7. */
    private static final List<BlockVector2> TRAPEZOID = corners(0, 0, 12, 0, 9, 6, 3, 6);
    /** Parallelogram with no side along an axis. */
    private static final List<BlockVector2> SKEWED = corners(0, 0, 10, 3, 12, 11, 2, 8);
    /** Irregular convex quadrilateral. */
    private static final List<BlockVector2> IRREGULAR = corners(0, 2, 14, 0, 11, 9, 1, 7);

    private static List<BlockVector2> corners(int... coordinates) {
        List<BlockVector2> result = new ArrayList<>();
        for (int i = 0; i < coordinates.length; i += 2) {
            result.add(BlockVector2.at(coordinates[i], coordinates[i + 1]));
        }
        return result;
    }

    static Stream<Arguments> everyBaseShapeAndMode() {
        List<Arguments> arguments = new ArrayList<>();
        for (List<BlockVector2> base : ImmutableList.of(RECTANGLE, Lists.reverse(RECTANGLE), TRAPEZOID,
            SKEWED, IRREGULAR)) {
            for (Shape shape : Shape.values()) {
                for (Mode mode : Mode.values()) {
                    arguments.add(Arguments.of(base, shape, mode));
                }
            }
        }
        return arguments.stream();
    }

    @ParameterizedTest(name = "[{index}] {1} {2} over {0}")
    @MethodSource("everyBaseShapeAndMode")
    @DisplayName("covers every column of the selection, at level 1 or more")
    void coversEveryColumn(List<BlockVector2> base, Shape shape, Mode mode) {
        RoofShape roof = RoofShape.compute(base, shape, mode);

        Set<BlockVector2> expected = new TreeSet<>(BlockVector2.COMPARING_GRID_ARRANGEMENT);
        for (int x = -2; x <= 20; x++) {
            for (int z = -2; z <= 20; z++) {
                if (Polygonal2DRegion.contains(base, 0, 0, BlockVector3.at(x, 0, z))) {
                    expected.add(BlockVector2.at(x, z));
                }
            }
        }
        Set<BlockVector2> actual = new TreeSet<>(BlockVector2.COMPARING_GRID_ARRANGEMENT);
        actual.addAll(roof.getLevels().keySet());
        assertEquals(expected, actual);
        for (BlockVector2 corner : base) {
            assertTrue(actual.contains(corner), "corner " + corner + " is covered");
        }
        roof.getLevels().forEach((column, level) -> assertTrue(level >= 1, column + " has level " + level));
    }

    @ParameterizedTest(name = "[{index}] {1} {2} over {0}")
    @MethodSource("everyBaseShapeAndMode")
    @DisplayName("leaves no hole: each column is a solid run, touching its neighbours")
    void leavesNoHole(List<BlockVector2> base, Shape shape, Mode mode) {
        RoofShape roof = RoofShape.compute(base, shape, mode);
        Map<BlockVector2, TreeSet<Integer>> units = unitsByColumn(roof);

        assertEquals(roof.getLevels().keySet(), units.keySet(), "every column has blocks");
        for (Map.Entry<BlockVector2, TreeSet<Integer>> entry : units.entrySet()) {
            TreeSet<Integer> column = entry.getValue();
            assertEquals(column.last() - column.first() + 1, column.size(),
                entry.getKey() + " is one solid run: " + column);
            assertEquals(roof.getLevels().get(entry.getKey()), column.last(),
                entry.getKey() + " ends at its level");
        }
        for (Map.Entry<BlockVector2, TreeSet<Integer>> entry : units.entrySet()) {
            for (BlockVector2 next : ImmutableList.of(entry.getKey().add(1, 0), entry.getKey().add(0, 1))) {
                TreeSet<Integer> other = units.get(next);
                if (other == null) {
                    continue;
                }
                TreeSet<Integer> column = entry.getValue();
                int highestBottom = Math.max(column.first(), other.first());
                int lowestTop = Math.min(column.last(), other.last());
                assertTrue(highestBottom <= lowestTop + 1,
                    "no gap between " + entry.getKey() + " " + column + " and " + next + " " + other);
            }
        }
    }

    @ParameterizedTest(name = "[{index}] {1} {2} over {0}")
    @MethodSource("everyBaseShapeAndMode")
    @DisplayName("meets the walls: every column along an eave reaches down to the eave layer")
    void meetsTheWallsAlongTheEaves(List<BlockVector2> base, Shape shape, Mode mode) {
        RoofShape roof = RoofShape.compute(base, shape, mode);
        Map<BlockVector2, TreeSet<Integer>> units = unitsByColumn(roof);

        List<Integer> eaves = eaveEdges(base, shape);
        int checked = 0;
        for (Map.Entry<BlockVector2, TreeSet<Integer>> entry : units.entrySet()) {
            BlockVector2 column = entry.getKey();
            for (int edge : eaves) {
                if (distanceToLine(base.get(edge), base.get((edge + 1) % 4), column) < 1) {
                    assertEquals(1, entry.getValue().first(), column + " is along an eave: " + entry.getValue());
                    checked++;
                    break;
                }
            }
        }
        assertTrue(checked > 0, "some columns are along an eave");
    }

    /**
     * The sides a roof rises from: all four for croupe and plat, the longest opposite pair otherwise.
     */
    private static List<Integer> eaveEdges(List<BlockVector2> base, Shape shape) {
        if (shape == Shape.CROUPE || shape == Shape.PLAT) {
            return ImmutableList.of(0, 1, 2, 3);
        }
        double even = base.get(0).distance(base.get(1)) + base.get(2).distance(base.get(3));
        double odd = base.get(1).distance(base.get(2)) + base.get(3).distance(base.get(0));
        return even >= odd ? ImmutableList.of(0, 2) : ImmutableList.of(1, 3);
    }

    private static double distanceToLine(BlockVector2 a, BlockVector2 b, BlockVector2 point) {
        double dx = b.getX() - a.getX();
        double dz = b.getZ() - a.getZ();
        return Math.abs(dx * (point.getZ() - a.getZ()) - dz * (point.getX() - a.getX())) / Math.hypot(dx, dz);
    }

    @Test
    @DisplayName("plat is a single flat layer")
    void flatIsOneLayer() {
        for (Mode mode : Mode.values()) {
            RoofShape roof = RoofShape.compute(TRAPEZOID, Shape.PLAT, mode);
            roof.getLevels().values().forEach(level -> assertEquals(1, level));
            Part expected = mode == Mode.BLOC ? Part.FULL : Part.BOTTOM;
            roof.getBlocks().forEach((position, part) -> {
                assertEquals(0, position.getY());
                assertEquals(expected, part);
            });
        }
    }

    @Test
    @DisplayName("croupe over a 9x5 rectangle is a hip roof with a ridge from x=2 to x=6")
    void hipOverRectangle() {
        RoofShape roof = RoofShape.compute(RECTANGLE, Shape.CROUPE, Mode.BLOC);
        assertEquals(45, roof.getLevels().size());
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 4; z++) {
                int distance = Math.min(Math.min(x, 8 - x), Math.min(z, 4 - z));
                assertEquals(1 + distance, roof.getLevels().get(BlockVector2.at(x, z)), "at " + x + ", " + z);
            }
        }
        // A 45-degree slope never steps more than one block, so the shell is one block thick.
        assertEquals(45, roof.getBlocks().size());
    }

    @Test
    @DisplayName("pignon over a 9x5 rectangle has its ridge along x, at the same level everywhere")
    void gableOverRectangle() {
        RoofShape roof = RoofShape.compute(RECTANGLE, Shape.PIGNON, Mode.BLOC);
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 4; z++) {
                assertEquals(1 + Math.min(z, 4 - z), roof.getLevels().get(BlockVector2.at(x, z)), "at " + x + ", " + z);
            }
        }
    }

    @Test
    @DisplayName("pignon picks the longest sides as eaves, whatever corner comes first")
    void gableRidgeFollowsLongestSide() {
        List<BlockVector2> rotated = ImmutableList.of(RECTANGLE.get(1), RECTANGLE.get(2), RECTANGLE.get(3),
            RECTANGLE.get(0));
        assertEquals(RoofShape.compute(RECTANGLE, Shape.PIGNON, Mode.BLOC).getLevels(),
            RoofShape.compute(rotated, Shape.PIGNON, Mode.BLOC).getLevels());
    }

    @Test
    @DisplayName("arrondi over a 9x5 rectangle is a symmetric vault, highest in the middle")
    void vaultOverRectangle() {
        RoofShape roof = RoofShape.compute(RECTANGLE, Shape.ARRONDI, Mode.BLOC);
        for (int x = 0; x <= 8; x++) {
            assertEquals(1, roof.getLevels().get(BlockVector2.at(x, 0)));
            assertEquals(1, roof.getLevels().get(BlockVector2.at(x, 4)));
            // sqrt(1 * 3) = 1.73 rounds to 2, sqrt(2 * 2) = 2.
            assertEquals(3, roof.getLevels().get(BlockVector2.at(x, 1)));
            assertEquals(3, roof.getLevels().get(BlockVector2.at(x, 2)));
            assertEquals(3, roof.getLevels().get(BlockVector2.at(x, 3)));
        }
    }

    @Test
    @DisplayName("dalle croupe over a rectangle alternates bottom and top slabs at half the pitch")
    void slabHipAlternates() {
        RoofShape roof = RoofShape.compute(RECTANGLE, Shape.CROUPE, Mode.DALLE);
        assertEquals(Part.BOTTOM, roof.getBlocks().get(BlockVector3.at(0, 0, 0)));
        assertEquals(Part.TOP, roof.getBlocks().get(BlockVector3.at(1, 0, 1)));
        assertEquals(Part.BOTTOM, roof.getBlocks().get(BlockVector3.at(4, 1, 2)));
        EnumSet<Part> parts = EnumSet.noneOf(Part.class);
        parts.addAll(roof.getBlocks().values());
        assertEquals(EnumSet.of(Part.BOTTOM, Part.TOP), parts);
    }

    @Test
    @DisplayName("dalle arrondi uses double slabs where the vault gets steep")
    void slabVaultUsesDoubleSlabs() {
        RoofShape roof = RoofShape.compute(RECTANGLE, Shape.ARRONDI, Mode.DALLE);
        assertTrue(roof.getBlocks().containsValue(Part.FULL), "some double slabs");
        assertTrue(roof.getBlocks().containsValue(Part.BOTTOM) || roof.getBlocks().containsValue(Part.TOP));
    }

    @Test
    @DisplayName("croupe over a trapezoid follows the slanted sides")
    void hipOverTrapezoid() {
        RoofShape roof = RoofShape.compute(TRAPEZOID, Shape.CROUPE, Mode.BLOC);
        Map<BlockVector2, Integer> levels = roof.getLevels();
        // Symmetric around x = 6.
        for (Map.Entry<BlockVector2, Integer> entry : levels.entrySet()) {
            BlockVector2 mirror = BlockVector2.at(12 - entry.getKey().getX(), entry.getKey().getZ());
            assertEquals(entry.getValue(), levels.get(mirror), "mirror of " + entry.getKey());
        }
        // Every column on the outline is an eave.
        assertEquals(1, levels.get(BlockVector2.at(0, 0)));
        assertEquals(1, levels.get(BlockVector2.at(6, 6)));
        assertEquals(1, levels.get(BlockVector2.at(12, 0)));
        // The top is in the middle and no higher than the slope from the long side allows.
        int top = levels.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        assertEquals(top, levels.get(BlockVector2.at(6, 3)));
        assertTrue(top <= 1 + 3, "top " + top);
    }

    @Test
    @DisplayName("the order of the corners does not change the roof")
    void cornerOrderDoesNotMatter() {
        for (Shape shape : Shape.values()) {
            for (Mode mode : Mode.values()) {
                Map<BlockVector2, Integer> forward = new TreeMap<>(BlockVector2.COMPARING_GRID_ARRANGEMENT);
                forward.putAll(RoofShape.compute(IRREGULAR, shape, mode).getLevels());
                Map<BlockVector2, Integer> backward = new TreeMap<>(BlockVector2.COMPARING_GRID_ARRANGEMENT);
                backward.putAll(RoofShape.compute(Lists.reverse(IRREGULAR), shape, mode).getLevels());
                assertEquals(forward, backward, shape + " " + mode);
            }
        }
    }

    @Test
    @DisplayName("refuses anything but 4 corners in order around a convex base")
    void refusesBadBases() {
        assertThrows(IllegalArgumentException.class,
            () -> RoofShape.compute(corners(0, 0, 8, 0, 8, 4), Shape.CROUPE, Mode.BLOC));
        assertThrows(IllegalArgumentException.class,
            () -> RoofShape.compute(corners(0, 0, 8, 0, 8, 4, 0, 4, 0, 2), Shape.CROUPE, Mode.BLOC));
        // Corners not in order: the outline crosses itself.
        assertThrows(IllegalArgumentException.class,
            () -> RoofShape.compute(corners(0, 0, 8, 4, 8, 0, 0, 4), Shape.CROUPE, Mode.BLOC));
        // Concave base.
        assertThrows(IllegalArgumentException.class,
            () -> RoofShape.compute(corners(0, 0, 8, 0, 4, 2, 4, 8), Shape.CROUPE, Mode.BLOC));
        // Flat base: three corners on one line.
        assertThrows(IllegalArgumentException.class,
            () -> RoofShape.compute(corners(0, 0, 4, 0, 8, 0, 4, 4), Shape.CROUPE, Mode.BLOC));
    }

    /**
     * Collects, for each column, the units filled by the roof, counted like levels (1 = lowest).
     */
    private static Map<BlockVector2, TreeSet<Integer>> unitsByColumn(RoofShape roof) {
        int perBlock = roof.getMode().getUnitsPerBlock();
        Map<BlockVector2, TreeSet<Integer>> units = new TreeMap<>(BlockVector2.COMPARING_GRID_ARRANGEMENT);
        for (Map.Entry<BlockVector3, Part> entry : roof.getBlocks().entrySet()) {
            BlockVector3 position = entry.getKey();
            TreeSet<Integer> column = units.computeIfAbsent(position.toBlockVector2(), c -> new TreeSet<>());
            int lowest = position.getY() * perBlock + 1;
            if (perBlock == 1) {
                assertEquals(Part.FULL, entry.getValue(), "full blocks only in bloc mode");
                column.add(lowest);
            } else {
                if (entry.getValue() != Part.TOP) {
                    column.add(lowest);
                }
                if (entry.getValue() != Part.BOTTOM) {
                    column.add(lowest + 1);
                }
            }
        }
        return units;
    }

}
