package dev.agiro.masterserver.scene.render;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.SceneDefinition.Cell;
import dev.agiro.masterserver.scene.domain.SceneDefinition.RoomArea;
import dev.agiro.masterserver.scene.domain.SceneDefinition.Wall;
import dev.agiro.masterserver.scene.domain.SceneDefinition.WallKind;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * Where a map is worn, dirty or stained. Everything is worked out in cells from the walls and rooms,
 * so the wear follows the layout and is the same each time the same scene is drawn.
 */
final class Weathering {

    /** Pixels between two computed values; the rest is interpolated. */
    private static final int STEP = 3;

    interface PixelValue {
        void accept(int index, double value);
    }

    private interface CellFunction {
        double at(double x, double y);
    }

    /** Values over the whole map, computed on a coarse lattice because they change slowly. */
    static final class Field {
        private final float[][] values;

        private Field(SceneDefinition scene, CellFunction function) {
            double s = scene.grid().cellSize();
            values = new float[scene.grid().rows() * scene.grid().cellSize() / STEP + 2][scene.grid().columns() * scene.grid().cellSize() / STEP + 2];
            IntStream.range(0, values.length).parallel().forEach(j -> {
                for (int i = 0; i < values[j].length; i++) values[j][i] = (float) function.at(i * STEP / s, j * STEP / s);
            });
        }

        void forEach(int width, int height, PixelValue action) {
            for (int y = 0; y < height; y++) {
                float[] top = values[y / STEP];
                float[] low = values[y / STEP + 1];
                double fy = (double) (y % STEP) / STEP;
                for (int x = 0; x < width; x++) {
                    int i = x / STEP;
                    double fx = (double) (x % STEP) / STEP;
                    action.accept(y * width + x, (top[i] * (1 - fx) + top[i + 1] * fx) * (1 - fy) + (low[i] * (1 - fx) + low[i + 1] * fx) * fy);
                }
            }
        }
    }

    private final SceneDefinition scene;
    private final Map<Cell, RoomArea> rooms = new HashMap<>();
    /** Unit wall pieces by the grid corner they start at. */
    private final Set<Cell> across = new HashSet<>();
    private final Set<Cell> down = new HashSet<>();

    Weathering(SceneDefinition scene) {
        this.scene = scene;
        // Indoor rooms last: they win where a building stands on an open-air area.
        for (boolean outdoor : new boolean[]{true, false}) {
            for (RoomArea room : scene.rooms()) {
                if (room.outdoor() == outdoor) for (Cell c : room.cells()) rooms.put(c, room);
            }
        }
        for (Wall w : scene.walls()) {
            if (w.kind() == WallKind.DOOR || w.kind() == WallKind.LOCKED_DOOR) continue;
            for (int x = w.x1(); x < w.x2(); x++) across.add(new Cell(x, w.y1()));
            for (int y = w.y1(); y < w.y2(); y++) down.add(new Cell(w.x1(), y));
        }
    }

    /** Covers the cells with a border that wanders in and out, except towards other areas, where it would leave a gap. */
    Field raggedEdge(Set<Cell> cells, String ground, double raggedness) {
        Predicate<Cell> open = c -> !cells.contains(c) && (!rooms.containsKey(c) || rooms.get(c).floor().equals(ground));
        return new Field(scene, (x, y) -> {
            double outside = distance(x, y, 1.5, cells::contains);
            if (outside >= 1.5) return 0;
            double inside = outside > 0 ? 0 : distance(x, y, 1.5, open);
            if (inside >= 1.5) return 1;
            double reach = 0.2 + raggedness * (1.1 * clouds(x, y, 0.45, 11) + 0.3 * clouds(x, y, 5, 12));
            return smooth((reach + inside - outside) / (0.08 + 0.12 * raggedness) + 0.5);
        });
    }

    /** Bare earth around buildings and at their doors, only where the open ground is that floor. */
    Field trodden(String ground) {
        List<double[]> doors = new ArrayList<>();
        for (Wall w : scene.walls()) {
            if (w.kind() == WallKind.DOOR || w.kind() == WallKind.LOCKED_DOOR) {
                doors.add(new double[]{(w.x1() + w.x2()) / 2.0, (w.y1() + w.y2()) / 2.0});
            }
        }
        return new Field(scene, (x, y) -> {
            RoomArea room = rooms.get(new Cell((int) Math.floor(x), (int) Math.floor(y)));
            if (room != null && !(room.outdoor() && room.floor().equals(ground))) return 0;
            double wall = wallDistance(x, y);
            double door = 9;
            for (double[] at : doors) door = Math.min(door, Math.hypot(x - at[0], y - at[1]));
            if (wall >= 1 && door >= 3) return 0;
            double fray = 0.5 * clouds(x, y, 0.7, 21) + 0.35 * clouds(x, y, 4, 22);
            double byWall = smooth((0.42 + fray * 0.9 - wall) / 0.35) * 0.85;
            double byDoor = smooth((1.25 + fray * 1.3 - door) / 0.6) * 0.95;
            return Math.max(byWall, byDoor);
        });
    }

    /** Dirt that brooms do not reach. Inside only; outside, trodden earth does that work. */
    Field grime() {
        return new Field(scene, (x, y) -> {
            RoomArea room = rooms.get(new Cell((int) Math.floor(x), (int) Math.floor(y)));
            if (room == null || room.outdoor()) return 0;
            double wall = wallDistance(x, y);
            double fray = 0.5 * clouds(x, y, 0.9, 31) + 0.3 * clouds(x, y, 5, 32);
            return Math.max(smooth((0.62 + fray * 0.9 - wall) / 0.75), smooth(clouds(x, y, 0.45, 33) * 1.6 - 0.45) * 0.45);
        });
    }

    /** From -1 to 1, in patches of a few cells. */
    Field stains(int seed) {
        return new Field(scene, (x, y) -> clouds(x, y, 0.23, 40 + seed));
    }

    /** Distance to the closest cell that matches, or max when there is none closer. */
    private static double distance(double x, double y, double max, Predicate<Cell> matches) {
        int col = (int) Math.floor(x);
        int row = (int) Math.floor(y);
        double best = max;
        for (int i = col - 2; i <= col + 2; i++) {
            for (int j = row - 2; j <= row + 2; j++) {
                double dx = Math.max(0, Math.max(i - x, x - i - 1));
                double dy = Math.max(0, Math.max(j - y, y - j - 1));
                double d = Math.hypot(dx, dy);
                if (d < best && matches.test(new Cell(i, j))) best = d;
            }
        }
        return best;
    }

    /** Up to one cell. */
    private double wallDistance(double x, double y) {
        int col = (int) Math.floor(x);
        int row = (int) Math.floor(y);
        double best = 1;
        for (int i = col - 1; i <= col + 1; i++) {
            for (int j = row - 1; j <= row + 2; j++) {
                double d = Math.hypot(Math.max(0, Math.max(i - x, x - i - 1)), y - j);
                if (d < best && across.contains(new Cell(i, j))) best = d;
            }
        }
        for (int i = col - 1; i <= col + 2; i++) {
            for (int j = row - 1; j <= row + 1; j++) {
                double d = Math.hypot(x - i, Math.max(0, Math.max(j - y, y - j - 1)));
                if (d < best && down.contains(new Cell(i, j))) best = d;
            }
        }
        return best;
    }

    // ── Noise ────────────────────────────────────────────────────────────

    /** Three octaves of smooth noise, roughly from -1 to 1. */
    private static double clouds(double x, double y, double frequency, int seed) {
        double total = 0;
        double weight = 0.57;
        for (int o = 0; o < 3; o++) {
            total += weight * noise(x * frequency, y * frequency, seed * 31 + o);
            weight *= 0.5;
            frequency *= 2.03;
        }
        return total;
    }

    private static double noise(double x, double y, int seed) {
        int i = (int) Math.floor(x);
        int j = (int) Math.floor(y);
        double fx = smooth(x - i);
        double fy = smooth(y - j);
        return (value(i, j, seed) * (1 - fx) + value(i + 1, j, seed) * fx) * (1 - fy)
                + (value(i, j + 1, seed) * (1 - fx) + value(i + 1, j + 1, seed) * fx) * fy;
    }

    private static double value(int i, int j, int seed) {
        int h = i * 374761393 + j * 668265263 + seed * 1274126177;
        h = (h ^ h >>> 13) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xffff) / 32767.5 - 1;
    }

    private static double smooth(double t) {
        double k = Math.max(0, Math.min(1, t));
        return k * k * (3 - 2 * k);
    }
}
