package dev.agiro.masterserver.scene.geometry;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.SceneDefinition.*;
import dev.agiro.masterserver.scene.domain.ScenePlan;
import dev.agiro.masterserver.scene.domain.ScenePlan.Connection;
import dev.agiro.masterserver.scene.domain.ScenePlan.Creature;
import dev.agiro.masterserver.scene.domain.ScenePlan.Prop;
import dev.agiro.masterserver.scene.domain.ScenePlan.Room;
import dev.agiro.masterserver.scene.pack.PropSpec;
import dev.agiro.masterserver.scene.pack.ScenePack;

import java.util.*;

/**
 * Deterministic layout: the same plan and seed always give the same scene.
 *
 * <p>Everything derives from one grid that says which room owns each cell. Walls are the
 * borders between owners, so they always close and always match the drawn floor. A layout that
 * fails {@link SceneValidator} is discarded and retried with the next derived seed.
 */
public final class SceneLayoutEngine {

    private static final int MAX_ATTEMPTS = 60;
    private static final int[][] SIDES = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};

    private SceneLayoutEngine() {
    }

    /** @param plan a plan already cleaned by {@link ScenePlanNormalizer} */
    public static SceneDefinition layout(ScenePlan plan, ScenePack pack, long seed, List<String> warnings) {
        String lastProblem = "unknown";
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            List<String> attemptWarnings = new ArrayList<>();
            try {
                SceneDefinition scene = new Attempt(plan, pack, seed, attempt, attemptWarnings).run();
                List<String> errors = SceneValidator.validate(scene);
                if (errors.isEmpty()) {
                    warnings.addAll(attemptWarnings);
                    return scene;
                }
                lastProblem = errors.get(0);
            } catch (LayoutFailed e) {
                lastProblem = e.getMessage();
            }
        }
        throw new IllegalStateException("No playable layout found for this plan: " + lastProblem);
    }

    private static final class LayoutFailed extends RuntimeException {
        LayoutFailed(String message) {
            super(message, null, false, false);
        }
    }

    private record Rect(int x, int y, int w, int h) {
        boolean near(Rect o, int gap) {
            return x < o.x + o.w + gap && o.x < x + w + gap && y < o.y + o.h + gap && o.y < y + h + gap;
        }
    }

    /** Side of a cell. Vertical: left side of (x,y). Horizontal: top side of (x,y). */
    private record Edge(boolean vertical, int x, int y) {
        static Edge of(int x, int y, int[] side) {
            if (side[0] != 0) return new Edge(true, side[0] > 0 ? x + 1 : x, y);
            return new Edge(false, x, side[1] > 0 ? y + 1 : y);
        }

        Edge shifted(int by) {
            return vertical ? new Edge(true, x, y + by) : new Edge(false, x + by, y);
        }
    }

    private static final class Attempt {
        /** Cell owners: room index, corridor index (>= rooms.size()) or VOID. */
        private static final int VOID = -1;

        private final ScenePlan plan;
        private final ScenePack pack;
        private final long seed;
        private final Random rnd;
        private final List<String> warnings;
        private final List<Room> rooms;
        private final Map<String, Integer> index = new HashMap<>();
        private final boolean rock;
        private final boolean cave;
        private int cols;
        private int rows;
        private int[][] owner;
        private int corridors;
        /** Doors, windows and openings; an opening is stored as null. */
        private final Map<Edge, WallKind> openings = new HashMap<>();
        private boolean[][] blocked;
        private boolean[][] used;
        private boolean[][] keepClear;
        private final List<PlacedProp> props = new ArrayList<>();
        private final List<Light> lights = new ArrayList<>();
        private final List<Token> tokens = new ArrayList<>();
        private List<Cell> partyStart = List.of();

        Attempt(ScenePlan plan, ScenePack pack, long seed, int attempt, List<String> warnings) {
            this.plan = plan;
            this.pack = pack;
            this.seed = seed;
            this.rnd = new Random(seed * 1_000_003L + attempt);
            this.warnings = warnings;
            this.rooms = plan.rooms();
            for (int i = 0; i < rooms.size(); i++) index.put(rooms.get(i).id(), i);
            this.cave = plan.environment().equals("cave");
            this.rock = cave || plan.environment().equals("dungeon");
        }

        SceneDefinition run() {
            paint(placeRooms());
            if (cave) for (int i = 0; i < rooms.size(); i++) erode(i);
            for (Connection c : plan.connections()) connect(c);
            openEntrance();
            blocked = new boolean[cols][rows];
            used = new boolean[cols][rows];
            markKeepClear();
            addWindows();
            for (int i = 0; i < rooms.size(); i++) furnish(i);
            for (int i = 0; i < rooms.size(); i++) illuminate(i);
            for (int i = 0; i < rooms.size(); i++) populate(i);
            return export();
        }

        // ── Rooms ────────────────────────────────────────────────────────

        private Rect[] placeRooms() {
            Rect[] placed = new Rect[rooms.size()];
            int baseGap = rock ? 3 : 0;
            int spacing = rock ? 2 : 0;
            for (int i : breadthFirst()) {
                int[] size = sizeOf(rooms.get(i));
                if (Arrays.stream(placed).allMatch(Objects::isNull)) {
                    placed[i] = new Rect(0, 0, size[0], size[1]);
                    continue;
                }
                List<Integer> linked = new ArrayList<>();
                for (int n : neighbours(i)) if (placed[n] != null) linked.add(n);
                Rect best = null;
                for (int gap = baseGap; best == null; gap++) {
                    if (gap > baseGap + 25) throw new LayoutFailed("No space for " + rooms.get(i).name());
                    double bestScore = Double.MAX_VALUE;
                    for (int n : linked) {
                        for (int turn = 0; turn < 2; turn++) {
                            int w = size[turn];
                            int h = size[1 - turn];
                            for (Rect r : around(placed[n], w, h, gap)) {
                                if (Arrays.stream(placed).anyMatch(o -> o != null && r.near(o, spacing))) continue;
                                double score = score(r, placed, linked, gap);
                                if (score < bestScore) {
                                    bestScore = score;
                                    best = r;
                                }
                            }
                        }
                    }
                }
                placed[i] = best;
            }
            return placed;
        }

        private List<Rect> around(Rect p, int w, int h, int gap) {
            List<Rect> result = new ArrayList<>();
            // Keep at least 3 shared cells so there is room for a door away from the corners.
            for (int x = p.x - w + 3; x <= p.x + p.w - 3; x++) {
                result.add(new Rect(x, p.y - h - gap, w, h));
                result.add(new Rect(x, p.y + p.h + gap, w, h));
            }
            for (int y = p.y - h + 3; y <= p.y + p.h - 3; y++) {
                result.add(new Rect(p.x - w - gap, y, w, h));
                result.add(new Rect(p.x + p.w + gap, y, w, h));
            }
            return result;
        }

        /** Lower is better: compact, roughly 4:3 overall and next to every room it connects to. */
        private double score(Rect r, Rect[] placed, List<Integer> linked, int gap) {
            int minX = r.x, minY = r.y, maxX = r.x + r.w, maxY = r.y + r.h;
            for (Rect o : placed) {
                if (o == null) continue;
                minX = Math.min(minX, o.x);
                minY = Math.min(minY, o.y);
                maxX = Math.max(maxX, o.x + o.w);
                maxY = Math.max(maxY, o.y + o.h);
            }
            double w = maxX - minX;
            double h = maxY - minY;
            double score = w + h + Math.abs(w - h * 1.3) * 0.6 + rnd.nextDouble() * 4;
            for (int n : linked) {
                Rect o = placed[n];
                int sharedX = Math.min(r.x + r.w, o.x + o.w) - Math.max(r.x, o.x);
                int sharedY = Math.min(r.y + r.h, o.y + o.h) - Math.max(r.y, o.y);
                boolean touching = r.near(o, gap + 1) && Math.max(sharedX, sharedY) >= 3;
                if (touching) score -= 8;
            }
            return score;
        }

        private int[] sizeOf(Room room) {
            int[] wh = switch (room.size()) {
                case "small" -> new int[]{5, 4};
                case "large" -> new int[]{10, 8};
                case "huge" -> new int[]{14, 11};
                default -> new int[]{7, 6};
            };
            wh[0] += rnd.nextInt(2);
            wh[1] += rnd.nextInt(2);
            int needed = 0;
            for (Prop p : room.props()) {
                PropSpec t = pack.require(p.type());
                if (t.blocking()) needed += p.count() * (t.width() * t.depth() + 2);
            }
            for (Creature c : room.creatures()) needed += c.count() * c.size() * c.size() * 2;
            while (wh[0] * wh[1] * 0.62 < needed && wh[0] < 22) {
                wh[0]++;
                wh[1]++;
            }
            return wh;
        }

        private List<Integer> breadthFirst() {
            LinkedHashSet<Integer> order = new LinkedHashSet<>();
            Deque<Integer> queue = new ArrayDeque<>(List.of(index.get(plan.entranceRoomId())));
            while (!queue.isEmpty()) {
                int i = queue.poll();
                if (order.add(i)) queue.addAll(neighbours(i));
            }
            return List.copyOf(order);
        }

        private List<Integer> neighbours(int i) {
            List<Integer> result = new ArrayList<>();
            for (Connection c : plan.connections()) {
                int a = index.get(c.from());
                int b = index.get(c.to());
                if (a == i) result.add(b);
                if (b == i) result.add(a);
            }
            return result;
        }

        private void paint(Rect[] rects) {
            int margin = plan.environment().equals("outdoor") ? 5 : 4;
            int minX = Arrays.stream(rects).mapToInt(Rect::x).min().orElseThrow() - margin;
            int minY = Arrays.stream(rects).mapToInt(Rect::y).min().orElseThrow() - margin;
            cols = Arrays.stream(rects).mapToInt(r -> r.x + r.w).max().orElseThrow() + margin - minX;
            rows = Arrays.stream(rects).mapToInt(r -> r.y + r.h).max().orElseThrow() + margin - minY;
            if (cols > 90 || rows > 90) throw new LayoutFailed("Layout too large");
            owner = new int[cols][rows];
            for (int[] column : owner) Arrays.fill(column, VOID);
            for (int i = 0; i < rects.length; i++) {
                Rect r = rects[i];
                for (int x = r.x; x < r.x + r.w; x++) {
                    for (int y = r.y; y < r.y + r.h; y++) owner[x - minX][y - minY] = i;
                }
            }
        }

        /** Rounds and nibbles a cave chamber so it does not look like a box. */
        private void erode(int room) {
            List<Cell> cells = cellsOf(room);
            int x0 = cells.stream().mapToInt(Cell::col).min().orElseThrow();
            int x1 = cells.stream().mapToInt(Cell::col).max().orElseThrow();
            int y0 = cells.stream().mapToInt(Cell::row).min().orElseThrow();
            int y1 = cells.stream().mapToInt(Cell::row).max().orElseThrow();
            int[] cut = {1 + rnd.nextInt(2), 1 + rnd.nextInt(2), 1 + rnd.nextInt(2), 1 + rnd.nextInt(2)};
            for (Cell c : cells) {
                int left = c.col() - x0, right = x1 - c.col(), top = c.row() - y0, bottom = y1 - c.row();
                if (left + top < cut[0] || right + top < cut[1] || left + bottom < cut[2] || right + bottom < cut[3]) {
                    owner[c.col()][c.row()] = VOID;
                }
            }
            for (Cell c : cellsOf(room)) {
                boolean border = c.col() == x0 || c.col() == x1 || c.row() == y0 || c.row() == y1;
                if (border && rnd.nextInt(5) == 0) {
                    owner[c.col()][c.row()] = VOID;
                    if (!isConnected(cellsOf(room))) owner[c.col()][c.row()] = room;
                }
            }
            // One-cell nooks are useless in play and look like mistakes.
            boolean changed = true;
            while (changed) {
                changed = false;
                for (Cell c : cellsOf(room)) {
                    int open = 0;
                    for (int[] side : SIDES) if (ownerAt(c.col() + side[0], c.row() + side[1]) == room) open++;
                    if (open <= 1) {
                        owner[c.col()][c.row()] = VOID;
                        changed = true;
                    }
                }
            }
        }

        // ── Connections ──────────────────────────────────────────────────

        private void connect(Connection c) {
            int a = index.get(c.from());
            int b = index.get(c.to());
            WallKind kind = switch (c.type()) {
                case "locked_door" -> WallKind.LOCKED_DOOR;
                case "secret_door" -> WallKind.SECRET_DOOR;
                case "opening" -> null;
                default -> WallKind.DOOR;
            };
            if (sameZone(a, b)) {
                // Two outdoor areas have no wall between them, wherever they are.
                return;
            }
            List<Edge> shared = sharedEdges(a, b);
            if (!shared.isEmpty()) {
                open(middle(shared, 0), shared, kind);
                return;
            }
            if (!rock && (rooms.get(a).outdoor() || rooms.get(b).outdoor())) {
                // Not adjacent: the building just opens onto the open ground.
                List<Edge> outside = sharedEdges(rooms.get(a).outdoor() ? b : a, VOID);
                outside.removeIf(e -> !groundReachesBorder(e));
                if (outside.isEmpty()) throw new LayoutFailed("No way out of " + c.from());
                open(middle(outside, 2), outside, kind);
                return;
            }
            int corridor = carve(a, b);
            List<Edge> near = sharedEdges(a, corridor);
            List<Edge> far = sharedEdges(corridor, b);
            open(middle(near, 0), near, null);
            open(middle(far, 0), far, kind);
        }

        private void openEntrance() {
            int entrance = index.get(plan.entranceRoomId());
            if (rock) {
                int corridor = carve(entrance, VOID);
                List<Edge> edges = sharedEdges(entrance, corridor);
                open(middle(edges, 0), edges, null);
                partyStart = cellsOf(corridor).stream()
                        .sorted(Comparator.comparingInt(c -> Math.min(Math.min(c.col(), cols - 1 - c.col()),
                                Math.min(c.row(), rows - 1 - c.row()))))
                        .limit(6).toList();
                return;
            }
            Cell door;
            if (rooms.get(entrance).outdoor()) {
                door = cellsOf(entrance).stream()
                        .min(Comparator.comparingInt(c -> Math.min(c.col() + 1, cols - c.col()))).orElseThrow();
            } else {
                List<Edge> outside = sharedEdges(entrance, VOID);
                outside.removeIf(e -> !groundReachesBorder(e));
                if (outside.isEmpty()) throw new LayoutFailed("The entrance does not face the outside");
                // Prefer a front door towards the bottom of the map, as most published maps do.
                List<Edge> front = outside.stream().filter(e -> !e.vertical && ownerAt(e.x, e.y) == VOID).toList();
                List<Edge> from = front.isEmpty() ? outside : front;
                Edge edge = middle(from, 1);
                open(edge, from, WallKind.DOOR);
                door = edge.vertical
                        ? new Cell(ownerAt(edge.x, edge.y) == VOID ? edge.x : edge.x - 1, edge.y)
                        : new Cell(edge.x, ownerAt(edge.x, edge.y) == VOID ? edge.y : edge.y - 1);
            }
            List<Cell> ground = new ArrayList<>();
            for (int x = 0; x < cols; x++) {
                for (int y = 0; y < rows; y++) if (zone(owner[x][y]) == VOID) ground.add(new Cell(x, y));
            }
            Set<Cell> free = new HashSet<>(ground);
            LinkedHashSet<Cell> start = new LinkedHashSet<>(List.of(door));
            Deque<Cell> queue = new ArrayDeque<>(start);
            while (!queue.isEmpty() && start.size() < 9) {
                Cell c = queue.poll();
                for (int[] s : SIDES) {
                    Cell n = new Cell(c.col() + s[0], c.row() + s[1]);
                    if (free.contains(n) && start.add(n)) queue.add(n);
                }
            }
            partyStart = start.stream().skip(1).limit(6).toList();
        }

        private void open(Edge edge, List<Edge> candidates, WallKind kind) {
            openings.put(edge, kind);
            // Openings without a door are two cells wide when there is space for it.
            if (kind == null) {
                for (int by : new int[]{1, -1}) {
                    Edge next = edge.shifted(by);
                    if (candidates.contains(next) && !openings.containsKey(next)) {
                        openings.put(next, null);
                        return;
                    }
                }
            }
        }

        /** An edge near the middle of a straight stretch, never in a corner if it can be avoided. */
        private Edge middle(List<Edge> edges, int jitter) {
            Set<Edge> all = new HashSet<>(edges);
            List<Edge> candidates = edges.stream().filter(e -> !openings.containsKey(e)
                    && !openings.containsKey(e.shifted(1)) && !openings.containsKey(e.shifted(-1))).toList();
            return candidates.stream().max(Comparator.comparingDouble(e -> {
                int before = 0, after = 0;
                while (all.contains(e.shifted(-before - 1))) before++;
                while (all.contains(e.shifted(after + 1))) after++;
                return Math.min(before, after) + rnd.nextDouble() * (0.5 + jitter);
            })).orElseThrow(() -> new LayoutFailed("No wall left for a door"));
        }

        /** Digs a corridor from room {@code a} to {@code b}, or to the map border when b is VOID. */
        private int carve(int a, int b) {
            record Step(int x, int y, int dir, int cost, Step previous) {
            }
            PriorityQueue<Step> queue = new PriorityQueue<>(Comparator.comparingInt(Step::cost));
            for (Edge e : sharedEdges(a, VOID)) {
                List<Edge> wall = List.of(e.shifted(1), e.shifted(-1));
                boolean corner = wall.stream().anyMatch(n -> !separates(n, a, VOID)) || nextToOpening(e);
                int x = e.x, y = e.y, dir;
                if (e.vertical) {
                    dir = ownerAt(x, y) == a ? 3 : 1;
                    if (dir == 3) x--;
                } else {
                    dir = ownerAt(x, y) == a ? 0 : 2;
                    if (dir == 0) y--;
                }
                queue.add(new Step(x, y, dir, (corner ? 12 : 0) + rnd.nextInt(3), null));
            }
            boolean[][][] done = new boolean[cols][rows][4];
            while (!queue.isEmpty()) {
                Step s = queue.poll();
                if (done[s.x][s.y][s.dir]) continue;
                done[s.x][s.y][s.dir] = true;
                int nx = s.x + SIDES[s.dir][0];
                int ny = s.y + SIDES[s.dir][1];
                boolean arrived = b == VOID ? !inside(nx, ny) : ownerAt(nx, ny) == b;
                if (arrived) {
                    List<Cell> path = new ArrayList<>();
                    for (Step p = s; p != null; p = p.previous) path.add(new Cell(p.x, p.y));
                    return dig(path);
                }
                for (int d = 0; d < 4; d++) {
                    if (d == (s.dir + 2) % 4) continue;
                    int tx = s.x + SIDES[d][0];
                    int ty = s.y + SIDES[d][1];
                    if (!inside(tx, ty) || owner[tx][ty] != VOID) continue;
                    if (b != VOID && (tx == 0 || ty == 0 || tx == cols - 1 || ty == rows - 1)) continue;
                    queue.add(new Step(tx, ty, d, s.cost + 1 + (d == s.dir ? 0 : 4), s));
                }
            }
            throw new LayoutFailed("No path for a corridor");
        }

        private int dig(List<Cell> path) {
            int id = rooms.size() + corridors++;
            // Two cells wide where the rock allows it: a one-cell corridor makes combat a queue.
            Set<Cell> cells = Set.copyOf(path);
            int[][] corners = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
            for (int[] k : corners) {
                Set<Cell> wide = new HashSet<>();
                for (Cell c : path) {
                    wide.add(c);
                    wide.add(new Cell(c.col() + k[0], c.row()));
                    wide.add(new Cell(c.col(), c.row() + k[1]));
                    wide.add(new Cell(c.col() + k[0], c.row() + k[1]));
                }
                wide.removeIf(c -> !inside(c.col(), c.row()) || owner[c.col()][c.row()] != VOID);
                if (wide.size() > cells.size() && isConnected(List.copyOf(wide))) cells = wide;
            }
            for (Cell c : cells) owner[c.col()][c.row()] = id;
            return id;
        }

        // ── Furniture ────────────────────────────────────────────────────

        private void markKeepClear() {
            keepClear = new boolean[cols][rows];
            for (Edge e : openings.keySet()) {
                for (int d = 0; d < 2; d++) {
                    clear(e.vertical ? e.x + d : e.x, e.vertical ? e.y : e.y + d);
                    clear(e.vertical ? e.x - 1 - d : e.x, e.vertical ? e.y : e.y - 1 - d);
                }
            }
            for (Cell c : partyStart) clear(c.col(), c.row());
        }

        private void clear(int x, int y) {
            if (inside(x, y)) keepClear[x][y] = true;
        }

        private void addWindows() {
            if (rock) return;
            for (int i = 0; i < rooms.size(); i++) {
                if (rooms.get(i).outdoor() || !rooms.get(i).windows()) continue;
                List<Edge> outer = sharedEdges(i, VOID);
                Set<Edge> all = new HashSet<>(outer);
                for (Edge e : outer) {
                    boolean straight = all.contains(e.shifted(1)) && all.contains(e.shifted(-1));
                    boolean spaced = true;
                    for (int d = -2; d <= 2; d++) spaced &= !openings.containsKey(e.shifted(d));
                    if (straight && spaced) openings.put(e, WallKind.WINDOW);
                }
            }
        }

        private void furnish(int room) {
            List<PropSpec> wanted = new ArrayList<>();
            for (Prop p : rooms.get(room).props()) {
                for (int n = 0; n < p.count(); n++) wanted.add(pack.require(p.type()));
            }
            // Big pieces first, loose decoration last.
            wanted.sort(Comparator.comparing((PropSpec t) -> !t.blocking())
                    .thenComparing(t -> -t.width() * t.depth()));
            Map<PropSpec, Integer> missing = new LinkedHashMap<>();
            Map<PropSpec, List<PlacedProp>> placed = new LinkedHashMap<>();
            for (PropSpec type : wanted) {
                List<PlacedProp> same = placed.computeIfAbsent(type, k -> new ArrayList<>());
                PlacedProp p = type.symmetric() ? mirrored(room, type, same) : null;
                if (p == null) p = place(room, type);
                if (p == null) missing.merge(type, 1, Integer::sum);
                else same.add(p);
            }
            missing.forEach((type, n) ->
                    warnings.add("No space for " + n + " x " + type.key() + " in " + rooms.get(room).name()));
        }

        /** Pillars, tombs and the like come in fours, mirrored around the centre of the room. */
        private PlacedProp mirrored(int room, PropSpec type, List<PlacedProp> same) {
            int n = same.size() % 4;
            if (n == 0) return null;
            PlacedProp from = same.get(n == 2 ? same.size() - 2 : same.size() - 1);
            List<Cell> cells = cellsOf(room);
            int spanX = cells.stream().mapToInt(Cell::col).min().orElse(0) + cells.stream().mapToInt(Cell::col).max().orElse(0) + 1;
            int spanY = cells.stream().mapToInt(Cell::row).min().orElse(0) + cells.stream().mapToInt(Cell::row).max().orElse(0) + 1;
            int x = n == 2 ? from.col() : spanX - from.col() - from.width();
            int y = n == 2 ? spanY - from.row() - from.height() : from.row();
            if (!fits(room, type, x, y, from.width(), from.height())) return null;
            PlacedProp p = new PlacedProp(type.key(), from.roomId(), x, y, from.width(), from.height(),
                    from.rotation(), type.blocking(), type.cover(), type.coverInset());
            return commit(room, type, p) ? p : null;
        }

        private boolean commit(int room, PropSpec type, PlacedProp p) {
            if (type.blocking()) {
                fill(blocked, p, true);
                if (!stillWalkable(room)) {
                    fill(blocked, p, false);
                    return false;
                }
            }
            fill(used, p, true);
            props.add(p);
            if (type.emitsLight()) addLight(type, p);
            return true;
        }

        private PlacedProp place(int room, PropSpec type) {
            record Spot(PlacedProp prop, double score) {
            }
            List<Cell> cells = cellsOf(room);
            double cx = cells.stream().mapToInt(Cell::col).average().orElse(0) + 0.5;
            double cy = cells.stream().mapToInt(Cell::row).average().orElse(0) + 0.5;
            List<Spot> spots = new ArrayList<>();
            for (Cell c : cells) {
                for (int side = 0; side < (type.rotates() ? 4 : 1); side++) {
                    int w = side % 2 == 0 ? type.width() : type.depth();
                    int h = side % 2 == 0 ? type.depth() : type.width();
                    if (!fits(room, type, c.col(), c.row(), w, h)) continue;
                    int backed = wallsBehind(c.col(), c.row(), w, h, side, false);
                    int length = side % 2 == 0 ? w : h;
                    if (type.place() == PropSpec.Place.WALL && !rooms.get(room).outdoor()
                            && wallsBehind(c.col(), c.row(), w, h, side, true) < length) continue;
                    int touching = 0;
                    for (int s = 0; s < 4; s++) touching += wallsBehind(c.col(), c.row(), w, h, s, false);
                    double distance = Math.hypot(c.col() + w / 2.0 - cx, c.row() + h / 2.0 - cy);
                    double score = rnd.nextDouble() * 2.5 + switch (type.place()) {
                        case WALL -> -backed * 0.2;
                        case CORNER -> -touching * 3.0;
                        case CENTER -> distance + touching * 1.5;
                        case ANY -> touching * 0.8 + rnd.nextDouble() * 4;
                    };
                    // Spread repeated furniture (tables, torches) instead of piling it up.
                    if (type.place() != PropSpec.Place.CORNER) {
                        for (PlacedProp o : props) {
                            if (!o.type().equals(type.key()) || !o.roomId().equals(rooms.get(room).id())) continue;
                            double d = Math.hypot(o.col() + o.width() / 2.0 - c.col() - w / 2.0,
                                    o.row() + o.height() / 2.0 - c.row() - h / 2.0);
                            score += Math.max(0, 4.5 - d) * 2;
                        }
                    }
                    spots.add(new Spot(new PlacedProp(type.key(), rooms.get(room).id(), c.col(), c.row(), w, h,
                            side * 90, type.blocking(), type.cover(), type.coverInset()), score));
                }
            }
            spots.sort(Comparator.comparingDouble(Spot::score));
            for (Spot spot : spots) {
                if (commit(room, type, spot.prop)) return spot.prop;
            }
            return null;
        }

        private boolean fits(int room, PropSpec type, int x, int y, int w, int h) {
            for (int i = x; i < x + w; i++) {
                for (int j = y; j < y + h; j++) {
                    if (ownerAt(i, j) != room || used[i][j]) return false;
                    if (type.blocking() && keepClear[i][j]) return false;
                }
            }
            return true;
        }

        /** Wall cells along one side of a rectangle; {@code solidOnly} ignores windows. */
        private int wallsBehind(int x, int y, int w, int h, int side, boolean solidOnly) {
            int count = 0;
            int length = side % 2 == 0 ? w : h;
            for (int n = 0; n < length; n++) {
                int cx = side == 1 ? x + w - 1 : side == 3 ? x : x + n;
                int cy = side == 2 ? y + h - 1 : side == 0 ? y : y + n;
                Edge e = Edge.of(cx, cy, SIDES[side]);
                int beyond = ownerAt(cx + SIDES[side][0], cy + SIDES[side][1]);
                boolean wall = !sameZone(owner[cx][cy], beyond)
                        && (!openings.containsKey(e) || (!solidOnly && openings.get(e) == WallKind.WINDOW));
                if (wall) count++;
            }
            return count;
        }

        private boolean stillWalkable(int room) {
            List<Cell> cells = cellsOf(room);
            List<Cell> free = cells.stream().filter(c -> !blocked[c.col()][c.row()]).toList();
            return free.size() >= cells.size() * 0.45 && isConnected(free);
        }

        private void addLight(PropSpec type, PlacedProp p) {
            double x = p.col() + p.width() / 2.0;
            double y = p.row() + p.height() / 2.0;
            if (type.mounted()) {
                int[] side = SIDES[p.rotation() / 90];
                x += side[0] * 0.3;
                y += side[1] * 0.3;
            }
            lights.add(new Light("light-" + (lights.size() + 1), x, y, type.light().bright(),
                    type.light().dim(), type.light().color(), type.light().animation()));
        }

        /** Adds torches, lamps or mushrooms until the room matches the lighting the plan asked for. */
        private void illuminate(int room) {
            Room r = rooms.get(room);
            if (r.lighting().equals("dark") || (r.outdoor() && plan.timeOfDay().equals("day"))) return;
            int area = cellsOf(room).size();
            int wanted = r.lighting().equals("bright") ? Math.max(1, area / 40) : Math.max(1, area / 90);
            PropSpec type = pack.lightFor(plan.environment(), r.outdoor());
            long present = props.stream().filter(p -> p.roomId().equals(r.id())
                    && pack.require(p.type()).emitsLight()).count();
            for (long n = present; n < wanted; n++) if (place(room, type) == null) return;
        }

        // ── Creatures ────────────────────────────────────────────────────

        private void populate(int room) {
            Room r = rooms.get(room);
            boolean[][] taken = new boolean[cols][rows];
            for (Creature creature : r.creatures()) {
                Cell previous = null;
                int missing = 0;
                for (int n = 1; n <= creature.count(); n++) {
                    Cell cell = standingSpot(room, creature, taken, previous);
                    if (cell == null) {
                        missing++;
                        continue;
                    }
                    previous = cell;
                    for (int x = cell.col(); x < cell.col() + creature.size(); x++) {
                        for (int y = cell.row(); y < cell.row() + creature.size(); y++) taken[x][y] = true;
                    }
                    tokens.add(new Token("token-" + (tokens.size() + 1), creature.name(), r.id(), cell.col(), cell.row(),
                            creature.size(), creature.disposition(), creature.hidden()));
                }
                if (missing > 0) {
                    warnings.add("No space for " + missing + " x " + creature.name() + " in " + r.name());
                }
            }
        }

        private Cell standingSpot(int room, Creature creature, boolean[][] taken, Cell previous) {
            int size = creature.size();
            Cell best = null;
            double bestScore = Double.MAX_VALUE;
            for (Cell c : cellsOf(room)) {
                boolean free = true;
                for (int x = c.col(); x < c.col() + size && free; x++) {
                    for (int y = c.row(); y < c.row() + size && free; y++) {
                        free = ownerAt(x, y) == room && !blocked[x][y] && !taken[x][y] && !keepClear[x][y];
                    }
                }
                if (!free) continue;
                double score = rnd.nextDouble() * 5;
                // A group stays together without standing shoulder to shoulder.
                if (previous != null) {
                    double d = Math.hypot(c.col() - previous.col(), c.row() - previous.row());
                    score += Math.abs(d - size - 1) * 1.5;
                }
                if (creature.disposition().equals("hostile")) {
                    double d = partyStart.stream().mapToDouble(p -> Math.hypot(c.col() - p.col(), c.row() - p.row()))
                            .min().orElse(99);
                    score += Math.max(0, 8 - d) * 1.5;
                }
                if (score < bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
            return best;
        }

        // ── Grid helpers ─────────────────────────────────────────────────

        private boolean inside(int x, int y) {
            return x >= 0 && y >= 0 && x < cols && y < rows;
        }

        private int ownerAt(int x, int y) {
            return inside(x, y) ? owner[x][y] : VOID;
        }

        /** Outdoor rooms and the open ground around them are one continuous space. */
        private int zone(int owner) {
            return owner >= 0 && owner < rooms.size() && rooms.get(owner).outdoor() ? VOID : owner;
        }

        private boolean sameZone(int a, int b) {
            return zone(a) == zone(b);
        }

        private boolean separates(Edge e, int a, int b) {
            int one = ownerAt(e.x, e.y);
            int two = e.vertical ? ownerAt(e.x - 1, e.y) : ownerAt(e.x, e.y - 1);
            return (one == a && two == b) || (one == b && two == a);
        }

        private boolean nextToOpening(Edge e) {
            return openings.containsKey(e) || openings.containsKey(e.shifted(1)) || openings.containsKey(e.shifted(-1));
        }

        private List<Edge> sharedEdges(int a, int b) {
            List<Edge> result = new ArrayList<>();
            for (int x = 1; x < cols; x++) {
                for (int y = 1; y < rows; y++) {
                    Edge v = new Edge(true, x, y);
                    Edge h = new Edge(false, x, y);
                    if (separates(v, a, b)) result.add(v);
                    if (separates(h, a, b)) result.add(h);
                }
            }
            return result;
        }

        private boolean groundReachesBorder(Edge e) {
            Cell start = ownerAt(e.x, e.y) == VOID ? new Cell(e.x, e.y)
                    : e.vertical ? new Cell(e.x - 1, e.y) : new Cell(e.x, e.y - 1);
            Set<Cell> seen = new HashSet<>(Set.of(start));
            Deque<Cell> queue = new ArrayDeque<>(seen);
            while (!queue.isEmpty()) {
                Cell c = queue.poll();
                if (c.col() == 0 || c.row() == 0 || c.col() == cols - 1 || c.row() == rows - 1) return true;
                for (int[] s : SIDES) {
                    Cell n = new Cell(c.col() + s[0], c.row() + s[1]);
                    if (zone(owner[n.col()][n.row()]) == VOID && seen.add(n)) queue.add(n);
                }
            }
            return false;
        }

        private List<Cell> cellsOf(int id) {
            List<Cell> cells = new ArrayList<>();
            for (int x = 0; x < cols; x++) {
                for (int y = 0; y < rows; y++) if (owner[x][y] == id) cells.add(new Cell(x, y));
            }
            return cells;
        }

        private static boolean isConnected(List<Cell> cells) {
            if (cells.isEmpty()) return false;
            Set<Cell> left = new HashSet<>(cells);
            Deque<Cell> queue = new ArrayDeque<>(List.of(cells.get(0)));
            left.remove(cells.get(0));
            while (!queue.isEmpty()) {
                Cell c = queue.poll();
                for (int[] s : SIDES) {
                    Cell n = new Cell(c.col() + s[0], c.row() + s[1]);
                    if (left.remove(n)) queue.add(n);
                }
            }
            return left.isEmpty();
        }

        private static void fill(boolean[][] grid, PlacedProp p, boolean value) {
            for (int x = p.col(); x < p.col() + p.width(); x++) {
                for (int y = p.row(); y < p.row() + p.height(); y++) grid[x][y] = value;
            }
        }

        // ── Export ───────────────────────────────────────────────────────

        private SceneDefinition export() {
            List<RoomArea> areas = new ArrayList<>();
            for (int i = 0; i < rooms.size(); i++) {
                Room r = rooms.get(i);
                areas.add(new RoomArea(r.id(), r.name(), r.description(), r.floor(), r.outdoor(), false,
                        !r.outdoor() && r.lighting().equals("dark"), cellsOf(i)));
            }
            String corridorFloor = rooms.get(index.get(plan.entranceRoomId())).floor();
            for (int i = 0; i < corridors; i++) {
                areas.add(new RoomArea("corridor-" + (i + 1), "Corridor " + (i + 1), "", corridorFloor,
                        false, true, false, cellsOf(rooms.size() + i)));
            }
            double darkness = switch (plan.timeOfDay()) {
                case "dusk" -> 0.4;
                case "night" -> 0.75;
                default -> 0;
            };
            boolean daylight = !rock && plan.timeOfDay().equals("day");
            long pixels = (long) cols * rows;
            int cellSize = pixels > 2400 ? 70 : 100;
            return new SceneDefinition(SceneDefinition.SCHEMA_VERSION,
                    UUID.nameUUIDFromBytes((plan + "#" + pack.id() + "#" + seed).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString(),
                    plan.title(), plan.summary(), plan.environment(), rock ? 0.85 : darkness, daylight,
                    new Grid(cols, rows, cellSize), areas, walls(), List.copyOf(lights), List.copyOf(props),
                    List.copyOf(tokens), partyStart);
        }

        private List<Wall> walls() {
            List<Wall> walls = new ArrayList<>();
            for (int x = 0; x <= cols; x++) trace(walls, true, x, rows);
            for (int y = 0; y <= rows; y++) trace(walls, false, y, cols);
            return walls;
        }

        /** Walks one grid line and merges consecutive plain wall edges into a single segment. */
        private void trace(List<Wall> walls, boolean vertical, int line, int length) {
            int start = -1;
            for (int n = 0; n <= length; n++) {
                Edge e = vertical ? new Edge(true, line, n) : new Edge(false, n, line);
                boolean border = n < length && isBorder(e);
                boolean special = border && openings.containsKey(e);
                boolean plain = border && !special;
                if (plain && start < 0) start = n;
                if (!plain && start >= 0) {
                    add(walls, vertical, line, start, n, WallKind.WALL);
                    start = -1;
                }
                if (special && openings.get(e) != null) add(walls, vertical, line, n, n + 1, openings.get(e));
            }
        }

        private boolean isBorder(Edge e) {
            int one = ownerAt(e.x, e.y);
            int two = e.vertical ? ownerAt(e.x - 1, e.y) : ownerAt(e.x, e.y - 1);
            return !sameZone(one, two);
        }

        private static void add(List<Wall> walls, boolean vertical, int line, int from, int to, WallKind kind) {
            String id = "wall-" + (walls.size() + 1);
            walls.add(vertical ? new Wall(id, line, from, line, to, kind) : new Wall(id, from, line, to, line, kind));
        }
    }
}
