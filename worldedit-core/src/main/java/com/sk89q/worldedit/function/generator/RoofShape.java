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
import com.sk89q.worldedit.math.BlockVector2;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.Polygonal2DRegion;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Computes the shape of a roof built over a convex base with four corners.
 *
 * <p>
 * Every column (x, z) inside the base gets a level, counted in units from the eave: a unit is
 * a full block in {@link Mode#BLOC} and half a block in {@link Mode#DALLE}. The eave columns
 * are at level 1. The levels are then turned into a shell of blocks, each column extended
 * downwards where its neighbours are lower, so that no gap opens between two neighbouring
 * columns. Columns along an eave reach down to level 1, so that the roof meets the walls.
 * </p>
 *
 * <p>
 * Known limits: the gable ends are left open, stairs are not used and concave bases are
 * rejected.
 * </p>
 */
public final class RoofShape {

    /**
     * The shape of the roof.
     */
    public enum Shape {
        /**
         * Two slopes rising from the two longest opposite sides; the gable ends stay open.
         */
        PIGNON,
        /**
         * Four slopes rising from every side (hip roof).
         */
        CROUPE,
        /**
         * A half-circle vault between the two longest opposite sides.
         */
        ARRONDI,
        /**
         * A single flat layer.
         */
        PLAT
    }

    /**
     * How the roof is built.
     */
    public enum Mode {
        /**
         * Full blocks, slopes rising one block per block (45 degrees).
         */
        BLOC(1, 1.0),
        /**
         * Slabs, slopes rising half a block per block. Needs a block with a "type" property
         * holding "bottom", "top" and "double".
         */
        DALLE(2, 0.5);

        private final int unitsPerBlock;
        private final double pitch;

        Mode(int unitsPerBlock, double pitch) {
            this.unitsPerBlock = unitsPerBlock;
            this.pitch = pitch;
        }

        /**
         * Gets the number of level units in one block.
         *
         * @return 1 for blocks, 2 for slabs
         */
        public int getUnitsPerBlock() {
            return unitsPerBlock;
        }

        /**
         * Gets the rise of a slope, in blocks, per block of horizontal distance.
         *
         * @return the pitch of a slope
         */
        public double getPitch() {
            return pitch;
        }
    }

    /**
     * Which part of a block the roof fills.
     */
    public enum Part {
        /**
         * The whole block: a full block, or a double slab.
         */
        FULL,
        /**
         * The lower half of the block: a bottom slab.
         */
        BOTTOM,
        /**
         * The upper half of the block: a top slab.
         */
        TOP
    }

    private static final double EPSILON = 1e-9;
    private static final int LOWER_HALF = 1;
    private static final int UPPER_HALF = 2;

    private final List<BlockVector2> corners;
    private final Shape shape;
    private final Mode mode;
    private final Map<BlockVector2, Integer> levels;
    private final Set<BlockVector2> eaveColumns;
    private final Map<BlockVector3, Part> blocks;

    private RoofShape(List<BlockVector2> corners, Shape shape, Mode mode) {
        this.corners = corners;
        this.shape = shape;
        this.mode = mode;
        this.eaveColumns = new HashSet<>();
        this.levels = Collections.unmodifiableMap(computeLevels());
        this.blocks = Collections.unmodifiableMap(computeBlocks());
    }

    /**
     * Computes a roof over four corners.
     *
     * @param corners the four corners, in order around the base, clockwise or not
     * @param shape the shape of the roof
     * @param mode blocks or slabs
     * @return the computed roof
     * @throws IllegalArgumentException if there are not four corners, or the base is flat or concave
     */
    public static RoofShape compute(List<BlockVector2> corners, Shape shape, Mode mode) {
        checkNotNull(corners, "corners");
        checkNotNull(shape, "shape");
        checkNotNull(mode, "mode");
        checkArgument(corners.size() == 4, "A roof needs exactly 4 corners, got %s", corners.size());
        List<BlockVector2> copy = ImmutableList.copyOf(corners);
        checkConvex(copy);
        return new RoofShape(copy, shape, mode);
    }

    /**
     * Gets the four corners of the base.
     *
     * @return the corners, in the order given
     */
    public List<BlockVector2> getCorners() {
        return corners;
    }

    /**
     * Gets the shape of the roof.
     *
     * @return the shape
     */
    public Shape getShape() {
        return shape;
    }

    /**
     * Gets the build mode of the roof.
     *
     * @return the mode
     */
    public Mode getMode() {
        return mode;
    }

    /**
     * Gets the level of every column inside the base.
     *
     * <p>
     * The level is counted in units (see {@link Mode#getUnitsPerBlock()}) and is at least 1:
     * level 1 is the lowest unit of the eave layer.
     * </p>
     *
     * @return the level of each column, keyed by (x, z)
     */
    public Map<BlockVector2, Integer> getLevels() {
        return levels;
    }

    /**
     * Gets the blocks of the roof.
     *
     * <p>
     * Positions keep the x and z of the base; their y is an offset from the eave layer, which
     * is 0. Each block says which part of it is filled.
     * </p>
     *
     * @return the filled part of each block of the roof
     */
    public Map<BlockVector3, Part> getBlocks() {
        return blocks;
    }

    private static double cross(BlockVector2 a, BlockVector2 b, BlockVector2 c) {
        // Cross product of (b - a) and (c - b): its sign tells which way the turn at b goes.
        return (double) (b.getX() - a.getX()) * (c.getZ() - b.getZ())
            - (double) (b.getZ() - a.getZ()) * (c.getX() - b.getX());
    }

    private static void checkConvex(List<BlockVector2> points) {
        int positive = 0;
        int negative = 0;
        for (int i = 0; i < 4; i++) {
            double turn = cross(points.get(i), points.get((i + 1) % 4), points.get((i + 2) % 4));
            if (turn > 0) {
                positive++;
            } else if (turn < 0) {
                negative++;
            }
        }
        checkArgument(positive == 4 || negative == 4,
            "The 4 corners must form a convex shape, placed in order around the base");
    }

    private double signedArea() {
        double area = 0;
        for (int i = 0; i < 4; i++) {
            BlockVector2 a = corners.get(i);
            BlockVector2 b = corners.get((i + 1) % 4);
            area += (double) a.getX() * b.getZ() - (double) b.getX() * a.getZ();
        }
        return area / 2;
    }

    private double edgeLength(int edge) {
        BlockVector2 a = corners.get(edge);
        BlockVector2 b = corners.get((edge + 1) % 4);
        return Math.hypot(b.getX() - a.getX(), b.getZ() - a.getZ());
    }

    /**
     * Distance from a point to the line of one edge, positive inside the base, never negative.
     */
    private double distanceToEdge(int edge, int x, int z, double orientation) {
        BlockVector2 a = corners.get(edge);
        BlockVector2 b = corners.get((edge + 1) % 4);
        double dx = b.getX() - a.getX();
        double dz = b.getZ() - a.getZ();
        double crossProduct = dx * (z - a.getZ()) - dz * (x - a.getX());
        return Math.max(0, orientation * crossProduct / edgeLength(edge));
    }

    /**
     * Distance from a column to the nearest eave: every side for a hip or flat roof, the two
     * longest opposite sides otherwise.
     */
    private double distanceToEave(int x, int z, double orientation, int eaveA, int eaveB) {
        if (shape == Shape.CROUPE || shape == Shape.PLAT) {
            double min = Double.MAX_VALUE;
            for (int edge = 0; edge < 4; edge++) {
                min = Math.min(min, distanceToEdge(edge, x, z, orientation));
            }
            return min;
        }
        return Math.min(distanceToEdge(eaveA, x, z, orientation), distanceToEdge(eaveB, x, z, orientation));
    }

    private int level(int x, int z, double orientation, int eaveA, int eaveB) {
        int units = mode.getUnitsPerBlock();
        switch (shape) {
            case CROUPE:
            case PIGNON: {
                // Rounded down: a column on the outline of the selection is less than one block
                // away from its side, so it stays at the eave instead of leaving a gap above the wall.
                double height = distanceToEave(x, z, orientation, eaveA, eaveB) * mode.getPitch();
                return 1 + (int) Math.floor(height * units + EPSILON);
            }
            case ARRONDI: {
                // Half circle over the local width w = dA + dB: its height is sqrt(dA * dB).
                double height = Math.sqrt(distanceToEdge(eaveA, x, z, orientation)
                    * distanceToEdge(eaveB, x, z, orientation));
                return 1 + (int) Math.floor(height * units + 0.5 + EPSILON);
            }
            case PLAT:
            default:
                return 1;
        }
    }

    private Map<BlockVector2, Integer> computeLevels() {
        double orientation = Math.signum(signedArea());
        // The eaves are the longest pair of opposite sides, so the ridge runs along the base.
        boolean evenEdgesLonger = edgeLength(0) + edgeLength(2) >= edgeLength(1) + edgeLength(3);
        int eaveA = evenEdgesLonger ? 0 : 1;
        int eaveB = eaveA + 2;

        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockVector2 corner : corners) {
            minX = Math.min(minX, corner.getX());
            maxX = Math.max(maxX, corner.getX());
            minZ = Math.min(minZ, corner.getZ());
            maxZ = Math.max(maxZ, corner.getZ());
        }

        Map<BlockVector2, Integer> result = new LinkedHashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                // Same membership test as a //sel poly selection, so the roof covers what was selected.
                if (!Polygonal2DRegion.contains(corners, 0, 0, BlockVector3.at(x, 0, z))) {
                    continue;
                }
                BlockVector2 column = BlockVector2.at(x, z);
                result.put(column, level(x, z, orientation, eaveA, eaveB));
                if (distanceToEave(x, z, orientation, eaveA, eaveB) < 1) {
                    eaveColumns.add(column);
                }
            }
        }
        return result;
    }

    private Map<BlockVector3, Part> computeBlocks() {
        int units = mode.getUnitsPerBlock();
        Map<BlockVector3, Integer> halves = new LinkedHashMap<>();
        for (Map.Entry<BlockVector2, Integer> entry : levels.entrySet()) {
            BlockVector2 column = entry.getKey();
            int top = entry.getValue();
            // Along an eave, reach down to the wall; elsewhere, reach down to one unit above the
            // lowest neighbour, so that no gap opens between them.
            int bottom = eaveColumns.contains(column) ? 1 : top;
            for (BlockVector2 neighbour : neighbours(column)) {
                Integer neighbourLevel = levels.get(neighbour);
                if (neighbourLevel != null) {
                    bottom = Math.min(bottom, neighbourLevel + 1);
                }
            }
            for (int unit = bottom; unit <= top; unit++) {
                int yOffset = (unit - 1) / units;
                int half;
                if (units == 1) {
                    half = LOWER_HALF | UPPER_HALF;
                } else {
                    half = (unit - 1) % units == 0 ? LOWER_HALF : UPPER_HALF;
                }
                halves.merge(BlockVector3.at(column.getX(), yOffset, column.getZ()), half, (a, b) -> a | b);
            }
        }

        Map<BlockVector3, Part> result = new LinkedHashMap<>();
        for (Map.Entry<BlockVector3, Integer> entry : halves.entrySet()) {
            Part part;
            switch (entry.getValue()) {
                case LOWER_HALF:
                    part = Part.BOTTOM;
                    break;
                case UPPER_HALF:
                    part = Part.TOP;
                    break;
                default:
                    part = Part.FULL;
                    break;
            }
            result.put(entry.getKey(), part);
        }
        return result;
    }

    private static List<BlockVector2> neighbours(BlockVector2 column) {
        return ImmutableList.of(
            column.add(1, 0),
            column.add(-1, 0),
            column.add(0, 1),
            column.add(0, -1)
        );
    }

}
