package dev.agiro.masterserver.scene.geometry;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.SceneDefinition.*;

import java.util.*;

/**
 * Checks that a finished scene is playable. It only looks at the exported data (walls, props,
 * tokens), never at the engine's internal state, so it catches engine mistakes too.
 */
public final class SceneValidator {

    private SceneValidator() {
    }

    public static List<String> validate(SceneDefinition scene) {
        List<String> errors = new ArrayList<>();
        int cols = scene.grid().columns();
        int rows = scene.grid().rows();

        // Edges that stop movement. vertical[x][y] is the left side of cell (x,y); horizontal[x][y] its top.
        boolean[][] vertical = new boolean[cols + 1][rows + 1];
        boolean[][] horizontal = new boolean[cols + 1][rows + 1];
        for (Wall w : scene.walls()) {
            boolean straight = (w.x1() == w.x2()) != (w.y1() == w.y2());
            if (!straight || w.x1() < 0 || w.y1() < 0 || w.x2() > cols || w.y2() > rows) {
                errors.add("Invalid wall " + w.id());
                continue;
            }
            if (w.kind().isDoor()) continue;
            for (int y = w.y1(); y < w.y2(); y++) vertical[w.x1()][y] = true;
            for (int x = w.x1(); x < w.x2(); x++) horizontal[x][w.y1()] = true;
        }

        boolean[][] solid = new boolean[cols][rows];
        for (PlacedProp p : scene.props()) {
            for (int x = p.col(); x < p.col() + p.width(); x++) {
                for (int y = p.row(); y < p.row() + p.height(); y++) {
                    if (x < 0 || y < 0 || x >= cols || y >= rows) errors.add("Prop outside the scene: " + p.type());
                    else if (p.blocking()) {
                        if (solid[x][y]) errors.add("Overlapping props at " + x + "," + y);
                        solid[x][y] = true;
                    }
                }
            }
        }

        if (scene.partyStart().isEmpty()) {
            errors.add("There is no place for the party to start");
            return errors;
        }
        boolean[][] seen = new boolean[cols][rows];
        Deque<Cell> queue = new ArrayDeque<>();
        for (Cell c : scene.partyStart()) {
            if (solid[c.col()][c.row()]) errors.add("Party start is blocked");
        }
        Cell start = scene.partyStart().get(0);
        seen[start.col()][start.row()] = true;
        queue.add(start);
        while (!queue.isEmpty()) {
            Cell c = queue.poll();
            int x = c.col();
            int y = c.row();
            if (!vertical[x][y]) visit(x - 1, y, solid, seen, queue);
            if (!vertical[x + 1][y]) visit(x + 1, y, solid, seen, queue);
            if (!horizontal[x][y]) visit(x, y - 1, solid, seen, queue);
            if (!horizontal[x][y + 1]) visit(x, y + 1, solid, seen, queue);
        }

        boolean[][] floor = new boolean[cols][rows];
        for (RoomArea room : scene.rooms()) {
            boolean reachable = false;
            for (Cell c : room.cells()) {
                floor[c.col()][c.row()] = true;
                reachable |= seen[c.col()][c.row()];
                if (!solid[c.col()][c.row()] && !seen[c.col()][c.row()]) {
                    errors.add("Unreachable floor in " + room.name() + " at " + c.col() + "," + c.row());
                }
            }
            if (!reachable) errors.add("Room cannot be reached: " + room.name());
        }
        if (scene.environment().equals("dungeon") || scene.environment().equals("cave")) {
            for (int x = 0; x < cols; x++) {
                for (int y = 0; y < rows; y++) {
                    if (seen[x][y] && !floor[x][y]) errors.add("Walls leak into the rock at " + x + "," + y);
                }
            }
        }

        boolean[][] taken = new boolean[cols][rows];
        for (Token t : scene.tokens()) {
            for (int x = t.col(); x < t.col() + t.size(); x++) {
                for (int y = t.row(); y < t.row() + t.size(); y++) {
                    if (x >= cols || y >= rows || !seen[x][y] || solid[x][y]) {
                        errors.add("Token on an invalid cell: " + t.name());
                    } else if (taken[x][y]) {
                        errors.add("Overlapping tokens: " + t.name());
                    } else {
                        taken[x][y] = true;
                    }
                }
            }
        }
        for (Light l : scene.lights()) {
            if (l.x() <= 0 || l.y() <= 0 || l.x() >= cols || l.y() >= rows || l.dim() < l.bright()) {
                errors.add("Invalid light " + l.id());
            }
        }
        return errors;
    }

    private static void visit(int x, int y, boolean[][] solid, boolean[][] seen, Deque<Cell> queue) {
        if (x < 0 || y < 0 || x >= solid.length || y >= solid[0].length || solid[x][y] || seen[x][y]) return;
        seen[x][y] = true;
        queue.add(new Cell(x, y));
    }
}
