package dev.agiro.masterserver.scene.render;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.SceneDefinition.*;
import dev.agiro.masterserver.scene.pack.PropSpec;
import dev.agiro.masterserver.scene.pack.ScenePack;
import dev.agiro.masterserver.scene.pack.ScenePack.*;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.*;

/**
 * Draws the top-down map from the same data Foundry receives as walls and lights, so art and
 * geometry cannot disagree. Secret doors are drawn as plain wall on purpose.
 */
public final class SceneRenderer {

    private static final Color ROCK = new Color(0x1d1b20);

    private final SceneDefinition scene;
    private final ScenePack pack;
    private final Map<String, BufferedImage> shadows = new HashMap<>();
    private final int s;
    private final BufferedImage image;
    private Graphics2D g;
    private Weathering weathering;

    private SceneRenderer(SceneDefinition scene, ScenePack pack) {
        this.scene = scene;
        this.pack = pack;
        this.s = scene.grid().cellSize();
        this.image = new BufferedImage(scene.grid().columns() * s, scene.grid().rows() * s, BufferedImage.TYPE_INT_RGB);
        this.g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    public static BufferedImage render(SceneDefinition scene, ScenePack pack) {
        SceneRenderer r = new SceneRenderer(scene, pack);
        try {
            r.ground();
            r.scene.rooms().stream().filter(RoomArea::outdoor).forEach(r::floor);
            r.trodden();
            r.scene.rooms().stream().filter(a -> !a.outdoor()).forEach(r::floor);
            if (!pack.finish().none()) r.weather();
            r.wallShade();
            r.scene.props().stream().filter(p -> !p.blocking()).forEach(r::prop);
            r.scene.props().stream().filter(PlacedProp::blocking).forEach(r::prop);
            r.walls();
        } finally {
            r.g.dispose();
        }
        r.grain();
        if (!pack.ambient().neutral()) r.grade(pack.ambient());
        return r.image;
    }

    // ── Surfaces ─────────────────────────────────────────────────────────

    private void ground() {
        Rectangle all = all();
        if (rock()) {
            g.setColor(ROCK);
            g.fill(all);
            speckle(all, new Color(255, 255, 255, 9), 1.2, 0.35);
        } else {
            surface(all, pack.ground());
        }
    }

    private void floor(RoomArea room) {
        Area area = new Area();
        for (Cell c : room.cells()) area.add(new Area(new Rectangle(c.col() * s, c.row() * s, s, s)));
        Shape shape = area;
        if (room.outdoor()) {
            // Soft, irregular edge: an outdoor area has no wall to end at.
            if (room.floor().equals(pack.ground()) && !rock()) return;
            if (pack.finish().edges() > 0) {
                masked(room.floor(), weathering().raggedEdge(new HashSet<>(room.cells()), pack.ground(), pack.finish().edges()));
                return;
            }
            shape = new BasicStroke(s * 0.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND).createStrokedShape(area);
            Area soft = new Area(area);
            soft.add(new Area(shape));
            shape = soft;
        }
        Shape old = g.getClip();
        g.setClip(shape);
        surface(shape.getBounds(), room.floor());
        g.setClip(old);
    }

    private Rectangle all() {
        return new Rectangle(0, 0, image.getWidth(), image.getHeight());
    }

    private boolean rock() {
        return scene.environment().equals("dungeon") || scene.environment().equals("cave");
    }

    private Weathering weathering() {
        if (weathering == null) weathering = new Weathering(scene);
        return weathering;
    }

    /** Ground worn down to earth along the outside of buildings and in front of their doors. */
    private void trodden() {
        String worn = pack.finish().worn();
        if (worn == null || rock() || pack.ground().equals(worn)) return;
        masked(worn, weathering().trodden(pack.ground()));
    }

    /** Paints a floor over the image through a mask from 0 to 1. */
    private void masked(String floor, Weathering.Field mask) {
        BufferedImage layer = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D map = g;
        g = layer.createGraphics();
        g.setRenderingHints(map.getRenderingHints());
        surface(all(), floor);
        g.dispose();
        g = map;
        int[] over = pixels(layer);
        int[] px = pixels(image);
        int w = image.getWidth();
        mask.forEach(w, image.getHeight(), (i, a) -> {
            if (a <= 0) return;
            double k = Math.min(1, a);
            int p = px[i];
            int o = over[i];
            px[i] = blend(p >> 16, o >> 16, k) << 16 | blend(p >> 8, o >> 8, k) << 8 | blend(p, o, k);
        });
    }

    /** Before furniture, so that only surfaces get stained. */
    private void weather() {
        int[] px = pixels(image);
        ScenePack.Finish f = pack.finish();
        Weathering wear = weathering();
        // Stains change the light and, less, the warmth.
        wear.stains(1).forEach(image.getWidth(), image.getHeight(), (i, v) -> px[i] = tint(px[i], 1 + v * 0.34 * f.variation(), v * 0.05 * f.variation()));
        wear.stains(2).forEach(image.getWidth(), image.getHeight(), (i, v) -> px[i] = tint(px[i], 1, v * 0.12 * f.variation()));
        wear.grime().forEach(image.getWidth(), image.getHeight(), (i, v) -> {
            if (v > 0) px[i] = tint(px[i], 1 - v * 0.6 * f.dirt(), v * 0.08 * f.dirt());
        });
    }

    private static int tint(int p, double k, double warmth) {
        return channel(p >> 16, k * (1 + warmth)) << 16 | channel(p >> 8, k) << 8 | channel(p, k * (1 - warmth));
    }

    private static int blend(int under, int over, double k) {
        return (int) ((under & 0xff) * (1 - k) + (over & 0xff) * k);
    }

    private static int[] pixels(BufferedImage image) {
        return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
    }

    private void surface(Rectangle b, String floor) {
        FloorStyle style = pack.floors().get(floor);
        if (style.texture() != null) {
            double size = style.cells() * s;
            g.setPaint(new TexturePaint(pack.image(style.texture()), new Rectangle2D.Double(0, 0, size, size)));
            g.fill(b);
            return;
        }
        switch (style.draw()) {
            case WOOD -> planks(b);
            case STONE -> tiles(b, new Color(0x77747a), s, 0.10);
            case MARBLE -> tiles(b, new Color(0xc9c5bd), s * 2, 0.06);
            case GRASS -> {
                fill(b, new Color(0x55703c));
                speckle(b, new Color(0x3f, 0x5a, 0x2c, 90), 5, 0.16);
                speckle(b, new Color(0x86, 0xa0, 0x55, 70), 1.5, 0.07);
            }
            case SAND -> {
                fill(b, new Color(0xc9ad78));
                speckle(b, new Color(0x9c, 0x80, 0x50, 60), 3, 0.08);
            }
            case SNOW -> {
                fill(b, new Color(0xdfe6ea));
                speckle(b, new Color(0xa9, 0xbb, 0xc6, 60), 2, 0.18);
            }
            case CAVE -> {
                fill(b, new Color(0x5d554d));
                speckle(b, new Color(0x3c, 0x36, 0x31, 90), 3, 0.13);
                speckle(b, new Color(0x8b, 0x80, 0x73, 60), 2, 0.07);
            }
            case DIRT -> {
                fill(b, new Color(0x7d6243));
                speckle(b, new Color(0x55, 0x40, 0x29, 80), 3, 0.09);
                speckle(b, new Color(0xa5, 0x86, 0x5f, 60), 2, 0.05);
            }
        }
    }

    private void fill(Rectangle b, Color c) {
        g.setColor(c);
        g.fill(b);
    }

    private void planks(Rectangle b) {
        int h = Math.max(8, s / 4);
        for (int y = b.y / h * h; y < b.y + b.height; y += h) {
            int row = y / h;
            Random r = new Random(row * 7919L);
            for (int x = -r.nextInt(s * 3); x < b.x + b.width; ) {
                int len = s * 2 + r.nextInt(s * 2);
                Color c = shade(new Color(0x8a6138), (r.nextDouble() - 0.5) * 0.22);
                if (x + len > b.x) {
                    g.setColor(c);
                    g.fillRect(x, y, len, h);
                    g.setStroke(new BasicStroke(1f));
                    g.setColor(new Color(40, 22, 8, 40));
                    for (int k = 1; k < 4; k++) g.drawLine(x + 4, y + h * k / 4, x + len - r.nextInt(s), y + h * k / 4);
                    g.setColor(new Color(35, 20, 8, 150));
                    g.drawRect(x, y, len, h);
                }
                x += len;
            }
        }
    }

    private void tiles(Rectangle b, Color base, int size, double variation) {
        int x0 = Math.floorDiv(b.x, size);
        int y0 = Math.floorDiv(b.y, size);
        double inset = Math.max(1, s * 0.015);
        for (int i = x0; i * size < b.x + b.width; i++) {
            for (int j = y0; j * size < b.y + b.height; j++) {
                Random r = new Random(i * 73856093L ^ j * 19349663L);
                g.setColor(shade(base, -0.35));
                g.fillRect(i * size, j * size, size, size);
                g.setColor(shade(base, (r.nextDouble() - 0.5) * 2 * variation));
                g.fill(new RoundRectangle2D.Double(i * size + inset, j * size + inset,
                        size - 2 * inset, size - 2 * inset, s * 0.08, s * 0.08));
                if (r.nextInt(9) == 0) {
                    g.setColor(new Color(0, 0, 0, 55));
                    g.setStroke(new BasicStroke(Math.max(1, s * 0.012f)));
                    double cx = i * size + size * r.nextDouble();
                    double cy = j * size + size * 0.2;
                    Path2D crack = new Path2D.Double();
                    crack.moveTo(cx, cy);
                    for (int k = 0; k < 4; k++) {
                        cx += (r.nextDouble() - 0.5) * size * 0.3;
                        cy += size * 0.15;
                        crack.lineTo(cx, cy);
                    }
                    g.draw(crack);
                }
            }
        }
    }

    private void speckle(Rectangle b, Color c, double radius, double density) {
        Random r = new Random(b.x * 31L + b.y * 17L + c.getRGB());
        double unit = s / 100.0;
        int n = (int) (b.getWidth() * b.getHeight() / (100 * unit * unit) * density);
        g.setColor(c);
        for (int i = 0; i < n; i++) {
            double d = radius * unit * (0.5 + r.nextDouble() * 1.8);
            g.fill(new Ellipse2D.Double(b.x + r.nextDouble() * b.width, b.y + r.nextDouble() * b.height, d * 1.6, d));
        }
    }

    // ── Walls ────────────────────────────────────────────────────────────

    /** Contact shadow at the foot of every wall. */
    private void wallShade() {
        if (pack.wall(scene.environment()).texture() != null) {
            WallPainter.shadow(g, scene, s, pack.wall(scene.environment()));
            return;
        }
        for (int i = 6; i >= 1; i--) {
            g.setColor(new Color(0, 0, 0, 20));
            g.setStroke(new BasicStroke(s * (0.14f + i * 0.1f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (Wall w : scene.walls()) if (!w.kind().isDoor() || w.kind() == WallKind.SECRET_DOOR) g.draw(line(w));
        }
    }

    private void walls() {
        WallStyle style = pack.wall(scene.environment());
        if (!style.pieces().isEmpty()) {
            wallPieces(style.pieces());
            return;
        }
        if (style.texture() != null) {
            new WallPainter(g, scene, s, style, pack.image(style.texture())).paint();
            return;
        }
        Color base = style.color();
        float width = (float) (s * style.width());
        int cap = style.round() ? BasicStroke.CAP_ROUND : BasicStroke.CAP_SQUARE;
        // A square cap would cover part of the door next to it, so walls end flat beside doors.
        strokeWalls(new Color(0x15, 0x11, 0x0e), width * 1.3f, cap);
        strokeWalls(base, width, cap);
        strokeWalls(shade(base, 0.22), width * 0.35f, cap);
        for (Wall w : scene.walls()) {
            if (w.kind() == WallKind.WINDOW) window(w);
            if (w.kind() == WallKind.DOOR || w.kind() == WallKind.LOCKED_DOOR) door(w);
        }
    }

    /**
     * Assembles walls from one-cell images centred on the grid lines: a straight piece per cell and,
     * where lines meet, an end, corner, tee or cross. Pieces are drawn lying along the horizontal,
     * with the open arms of a joint to the right, then down, then left.
     */
    private void wallPieces(Map<String, String> pieces) {
        // Bits: 1 right, 2 down, 4 left, 8 up.
        Map<Point, Integer> joints = new LinkedHashMap<>();
        for (Wall w : scene.walls()) {
            boolean horizontal = w.y1() == w.y2();
            String piece = switch (w.kind()) {
                case WINDOW -> "window";
                case DOOR -> "door";
                case LOCKED_DOOR -> "locked_door";
                default -> "straight";
            };
            int length = horizontal ? w.x2() - w.x1() : w.y2() - w.y1();
            for (int i = 0; i < length; i++) {
                double x = horizontal ? w.x1() + i + 0.5 : w.x1();
                double y = horizontal ? w.y1() : w.y1() + i + 0.5;
                piece(pieces.get(piece), x, y, horizontal ? 0 : 1);
                if (!piece.equals("straight")) continue;
                joints.merge(horizontal ? new Point(w.x1() + i, w.y1()) : new Point(w.x1(), w.y1() + i), horizontal ? 1 : 2, (m, n) -> m | n);
                joints.merge(horizontal ? new Point(w.x1() + i + 1, w.y1()) : new Point(w.x1(), w.y1() + i + 1), horizontal ? 4 : 8, (m, n) -> m | n);
            }
        }
        joints.forEach((at, arms) -> {
            String piece = switch (Integer.bitCount(arms)) {
                case 1 -> "end";
                case 2 -> arms == 5 || arms == 10 ? null : "corner";
                case 3 -> "tee";
                default -> "cross";
            };
            if (piece == null) return;
            int pattern = switch (piece) {
                case "end" -> 1;
                case "corner" -> 3;
                case "tee" -> 7;
                default -> 15;
            };
            int turns = 0;
            while ((pattern << turns | pattern >> 4 - turns & 15) % 16 != arms) turns++;
            piece(pieces.get(piece), at.x, at.y, turns);
        });
    }

    private void piece(String reference, double x, double y, int quarterTurns) {
        AffineTransform t = AffineTransform.getTranslateInstance(x * s, y * s);
        t.quadrantRotate(quarterTurns);
        t.translate(-s / 2.0, -s / 2.0);
        BufferedImage piece = pack.image(reference);
        t.scale((double) s / piece.getWidth(), (double) s / piece.getHeight());
        g.drawImage(piece, t, null);
    }

    private void strokeWalls(Color c, float width, int cap) {
        g.setColor(c);
        for (Wall w : scene.walls()) {
            boolean solid = w.kind() == WallKind.WALL || w.kind() == WallKind.SECRET_DOOR;
            if (!solid) continue;
            g.setStroke(new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
            g.draw(line(w));
            // Close corners by hand.
            for (int[] p : new int[][]{{w.x1(), w.y1()}, {w.x2(), w.y2()}}) {
                double d = width;
                Shape joint = cap == BasicStroke.CAP_ROUND
                        ? new Ellipse2D.Double(p[0] * s - d / 2, p[1] * s - d / 2, d, d)
                        : new Rectangle2D.Double(p[0] * s - d / 2, p[1] * s - d / 2, d, d);
                g.fill(joint);
            }
        }
    }

    private Line2D line(Wall w) {
        return new Line2D.Double(w.x1() * s, w.y1() * s, w.x2() * s, w.y2() * s);
    }

    private void window(Wall w) {
        butt(w, new Color(0x2a1d13), 0.2f, 0);
        butt(w, new Color(0x9fc4d6), 0.1f, 0.12);
        butt(w, new Color(255, 255, 255, 120), 0.03f, 0.2);
    }

    private void door(Wall w) {
        butt(w, new Color(0x15110e), 0.22f, 0.02);
        butt(w, new Color(0x9a6a3a), 0.14f, 0.1);
        butt(w, new Color(0xc08f57), 0.04f, 0.16);
    }

    private void butt(Wall w, Color c, float width, double inset) {
        double dx = Math.signum(w.x2() - w.x1()) * inset;
        double dy = Math.signum(w.y2() - w.y1()) * inset;
        g.setColor(c);
        g.setStroke(new BasicStroke(s * width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.draw(new Line2D.Double((w.x1() + dx) * s, (w.y1() + dy) * s, (w.x2() - dx) * s, (w.y2() - dy) * s));
    }

    // ── Props ────────────────────────────────────────────────────────────

    /** Draws in a local space where the back of the prop is up and one unit is one cell. */
    private void prop(PlacedProp p) {
        PropSpec type = pack.require(p.type());
        AffineTransform saved = g.getTransform();
        g.translate((p.col() + p.width() / 2.0) * s, (p.row() + p.height() / 2.0) * s);
        g.rotate(Math.toRadians(p.rotation()));
        g.scale(s, s);
        double w = type.width();
        double d = type.depth();
        g.translate(-w / 2, -d / 2);
        Random r = new Random(p.col() * 341L + p.row() * 7L);
        if (!type.images().isEmpty()) {
            String reference = type.images().get(Math.floorMod(p.col() * 31 + p.row() * 17, type.images().size()));
            if (type.blocking()) {
                // The shadow falls the same way whatever side the prop faces.
                double a = Math.toRadians(-p.rotation());
                stamp(shadows.computeIfAbsent(reference, k -> silhouette(pack.image(k))), w, d,
                        0.05 * Math.cos(a) - 0.06 * Math.sin(a), 0.05 * Math.sin(a) + 0.06 * Math.cos(a));
            }
            stamp(pack.image(reference), w, d, 0, 0);
            g.setTransform(saved);
            return;
        }
        Color oak = new Color(0x7b4f2b);
        Color dark = new Color(0x4a2e18);
        Color stone = new Color(0x9a979c);
        switch (type.draw()) {
            case TABLE -> {
                for (double[] c : new double[][]{{0.5, 0.22}, {1.5, 0.22}, {0.5, 1.78}, {1.5, 1.78}}) disc(c[0], c[1], 0.17, dark);
                box(0.25, 0.4, 1.5, 1.2, oak, 0.12);
                disc(0.7, 0.8, 0.12, new Color(0xc9b38c));
                disc(1.35, 1.15, 0.08, new Color(0xb08d57));
            }
            case LONG_TABLE -> {
                box(0.3, 0.08, 3.4, 0.26, dark, 0.05);
                box(0.3, 1.66, 3.4, 0.26, dark, 0.05);
                box(0.15, 0.5, 3.7, 1.0, oak, 0.08);
                for (int i = 0; i < 4; i++) disc(0.6 + i * 0.9, 0.8 + (i % 2) * 0.4, 0.11, new Color(0xc9b38c));
            }
            case BAR -> {
                box(0.08, 0.2, 3.84, 0.6, oak, 0.08);
                box(0.08, 0.62, 3.84, 0.14, shade(oak, 0.25), 0.04);
                for (int i = 0; i < 5; i++) disc(0.5 + i * 0.72, 0.4, 0.08, new Color(0xc2a05a));
            }
            case BED -> {
                box(0.1, 0.05, 0.8, 1.85, dark, 0.06);
                box(0.15, 0.12, 0.7, 1.7, new Color(0xd9d2c3), 0.08);
                box(0.15, 0.62, 0.7, 1.2, new Color(r.nextBoolean() ? 0x7d2f2f : 0x34557a), 0.08);
                box(0.22, 0.17, 0.56, 0.32, new Color(0xf3efe6), 0.12);
            }
            case CHEST -> {
                box(0.14, 0.14, 0.72, 0.5, new Color(0x6b4423), 0.08);
                box(0.14, 0.32, 0.72, 0.06, new Color(0xb08d3f), 0);
                box(0.44, 0.3, 0.12, 0.14, new Color(0xe0bd5c), 0.03);
            }
            case BARREL -> {
                disc(0.5, 0.5, 0.36, new Color(0x5b3a1f));
                ring(0.5, 0.5, 0.34, 0.05, new Color(0x8d8f93));
                disc(0.5, 0.5, 0.26, new Color(0x8a5c33));
            }
            case CRATE -> {
                box(0.12, 0.12, 0.76, 0.76, new Color(0x94703f), 0.02);
                stroke(0.05, dark);
                g.draw(new Line2D.Double(0.17, 0.17, 0.83, 0.83));
                g.draw(new Line2D.Double(0.83, 0.17, 0.17, 0.83));
            }
            case BOOKSHELF -> {
                box(0.05, 0.05, 1.9, 0.42, dark, 0.02);
                int[] books = {0x7a2e2e, 0x2e4d6b, 0x3f6137, 0xa07b34, 0x5a3b66};
                for (double x = 0.1; x < 1.85; x += 0.1) {
                    g.setColor(new Color(books[r.nextInt(books.length)]));
                    g.fill(new Rectangle2D.Double(x, 0.1, 0.08, 0.26 + r.nextDouble() * 0.06));
                }
            }
            case DESK -> {
                disc(1, 0.8, 0.17, dark);
                box(0.1, 0.08, 1.8, 0.58, oak, 0.05);
                box(0.6, 0.18, 0.4, 0.3, new Color(0xe8dcc0), 0.02);
                disc(1.5, 0.3, 0.07, new Color(0x2b2b33));
            }
            case WARDROBE -> {
                box(0.08, 0.05, 1.84, 0.55, new Color(0x5f3c20), 0.04);
                stroke(0.03, new Color(0x2a180a));
                g.draw(new Line2D.Double(1, 0.05, 1, 0.6));
            }
            case WEAPON_RACK -> {
                box(0.08, 0.05, 1.84, 0.28, dark, 0.03);
                stroke(0.05, new Color(0xc3c8cf));
                for (int i = 0; i < 4; i++) g.draw(new Line2D.Double(0.3 + i * 0.45, 0.1, 0.42 + i * 0.45, 0.62));
            }
            case ANVIL -> {
                box(0.3, 0.3, 0.4, 0.45, dark, 0.05);
                box(0.18, 0.38, 0.64, 0.25, new Color(0x5a5d63), 0.08);
            }
            case THRONE -> {
                box(0.12, 0.05, 0.76, 0.8, new Color(0x8f6d2c), 0.08);
                box(0.24, 0.25, 0.52, 0.52, new Color(0x7a1f2b), 0.1);
            }
            case ALTAR -> {
                box(0.08, 0.1, 1.84, 0.8, stone, 0.05);
                box(0.65, 0.1, 0.7, 0.8, new Color(0x6f1d2a), 0);
                disc(0.3, 0.3, 0.07, new Color(0xf2d98a));
                disc(1.7, 0.3, 0.07, new Color(0xf2d98a));
                disc(1, 0.5, 0.14, new Color(0xd2ae4b));
            }
            case STATUE -> {
                box(0.12, 0.12, 0.76, 0.76, shade(stone, -0.2), 0.05);
                disc(0.5, 0.52, 0.27, shade(stone, 0.12));
                disc(0.5, 0.45, 0.14, shade(stone, 0.35));
            }
            case PILLAR -> {
                disc(0.5, 0.5, 0.42, shade(stone, -0.25));
                disc(0.5, 0.5, 0.33, stone);
                disc(0.47, 0.47, 0.2, shade(stone, 0.18));
            }
            case SARCOPHAGUS -> {
                box(0.08, 0.08, 0.84, 1.84, shade(stone, -0.15), 0.06);
                box(0.18, 0.18, 0.64, 1.64, shade(stone, 0.1), 0.2);
                stroke(0.05, shade(stone, -0.35));
                g.draw(new Line2D.Double(0.5, 0.45, 0.5, 1.2));
                g.draw(new Line2D.Double(0.32, 0.68, 0.68, 0.68));
            }
            case CAGE -> {
                box(0.12, 0.12, 1.76, 1.76, new Color(0x3a342d), 0.02);
                stroke(0.06, new Color(0x8b8f96));
                for (int i = 0; i <= 5; i++) {
                    g.draw(new Line2D.Double(0.15 + i * 0.34, 0.15, 0.15 + i * 0.34, 1.85));
                }
                g.draw(new Rectangle2D.Double(0.15, 0.15, 1.7, 1.7));
            }
            case WELL -> basin(0.78, 0.52, new Color(0x1f3a47));
            case FOUNTAIN -> {
                basin(0.92, 0.74, new Color(0x4d8fa8));
                disc(1, 1, 0.24, stone);
                disc(1, 1, 0.12, new Color(0xbfe3ee));
            }
            case CART -> {
                box(0.2, 0.05, 0.4, 0.14, dark, 0.03);
                box(0.2, 0.81, 0.4, 0.14, dark, 0.03);
                box(1.0, 0.05, 0.4, 0.14, dark, 0.03);
                box(1.0, 0.81, 0.4, 0.14, dark, 0.03);
                box(0.08, 0.18, 1.45, 0.64, oak, 0.04);
                box(1.5, 0.46, 0.45, 0.08, dark, 0.02);
                disc(0.45, 0.42, 0.18, new Color(0xc4b083));
                disc(0.85, 0.58, 0.2, new Color(0xb39a69));
            }
            case TENT -> {
                Color canvas = new Color(r.nextBoolean() ? 0xb59a6a : 0x8d6a4a);
                shadow(new Rectangle2D.Double(0.1, 0.1, 1.8, 1.8));
                poly(canvas, 0.1, 0.1, 1, 0.1, 1, 1.9, 0.1, 1.9);
                poly(shade(canvas, -0.22), 1, 0.1, 1.9, 0.1, 1.9, 1.9, 1, 1.9);
                poly(new Color(0x2a1d12), 0.75, 1.9, 1, 1.35, 1.25, 1.9);
            }
            case TREE -> {
                Color leaf = shade(new Color(0x3d6a2f), (r.nextDouble() - 0.5) * 0.25);
                g.setColor(new Color(0, 0, 0, 70));
                g.fill(new Ellipse2D.Double(0.18, 0.22, 1.85, 1.85));
                for (int i = 0; i < 9; i++) {
                    double a = i * Math.PI * 2 / 9;
                    flat(1 + Math.cos(a) * 0.55, 1 + Math.sin(a) * 0.55, 0.36 + r.nextDouble() * 0.08, shade(leaf, -0.18));
                }
                for (int i = 0; i < 7; i++) {
                    double a = i * Math.PI * 2 / 7 + 0.4;
                    flat(0.96 + Math.cos(a) * 0.32, 0.96 + Math.sin(a) * 0.32, 0.32, leaf);
                }
                flat(0.86, 0.84, 0.3, shade(leaf, 0.16));
            }
            case ROCK -> {
                blob(r, 0.5, 0.5, 0.4, new Color(0x6e6b69));
                blob(r, 0.44, 0.42, 0.22, new Color(0x8f8b88));
            }
            case BUSH -> {
                for (int i = 0; i < 6; i++) {
                    flat(0.5 + (r.nextDouble() - 0.5) * 0.4, 0.5 + (r.nextDouble() - 0.5) * 0.4, 0.22,
                            shade(new Color(0x4c7a36), (r.nextDouble() - 0.5) * 0.4));
                }
            }
            case RUG -> {
                Color rug = new Color(new int[]{0x7a2430, 0x2f4a6e, 0x4e5a2c}[r.nextInt(3)]);
                g.setColor(shade(rug, -0.3));
                g.fill(new Rectangle2D.Double(0.1, 0.1, w - 0.2, d - 0.2));
                g.setColor(new Color(0xc9a45a));
                g.fill(new Rectangle2D.Double(0.2, 0.2, w - 0.4, d - 0.4));
                g.setColor(rug);
                g.fill(new Rectangle2D.Double(0.27, 0.27, w - 0.54, d - 0.54));
                poly(new Color(0xc9a45a), w / 2, 0.45, w / 2 + 0.7, d / 2, w / 2, d - 0.45, w / 2 - 0.7, d / 2);
                poly(rug, w / 2, 0.6, w / 2 + 0.48, d / 2, w / 2, d - 0.6, w / 2 - 0.48, d / 2);
            }
            case POOL -> {
                g.setColor(new Color(20, 30, 30, 120));
                g.fill(new Ellipse2D.Double(0.05, 0.05, w - 0.1, d - 0.1));
                g.setColor(new Color(0x2f6478));
                g.fill(new Ellipse2D.Double(0.14, 0.14, w - 0.28, d - 0.28));
                g.setColor(new Color(150, 205, 220, 70));
                g.fill(new Ellipse2D.Double(0.5, 0.35, w * 0.4, d * 0.3));
            }
            case STAIRS -> {
                for (int i = 0; i < 6; i++) {
                    g.setColor(shade(stone, 0.15 - i * 0.12));
                    g.fill(new Rectangle2D.Double(0.05, 0.95 - (i + 1) * 0.15, 1.9, 0.15));
                    g.setColor(new Color(0, 0, 0, 90));
                    g.fill(new Rectangle2D.Double(0.05, 0.95 - (i + 1) * 0.15, 1.9, 0.02));
                }
            }
            case BONES -> {
                for (int i = 0; i < 5; i++) {
                    double a = r.nextDouble() * Math.PI;
                    double x = 0.3 + r.nextDouble() * 0.4;
                    double y = 0.3 + r.nextDouble() * 0.4;
                    stroke(0.05, new Color(0xd8d0bb));
                    g.draw(new Line2D.Double(x - Math.cos(a) * 0.16, y - Math.sin(a) * 0.16,
                            x + Math.cos(a) * 0.16, y + Math.sin(a) * 0.16));
                }
                flat(0.62, 0.4, 0.12, new Color(0xe6dfcc));
            }
            case DEBRIS -> {
                for (int i = 0; i < 9; i++) {
                    flat(0.2 + r.nextDouble() * 0.6, 0.2 + r.nextDouble() * 0.6, 0.04 + r.nextDouble() * 0.07,
                            shade(new Color(0x77716b), (r.nextDouble() - 0.5) * 0.4));
                }
            }
            case HEARTH -> {
                box(0.05, 0.02, 1.9, 0.75, new Color(0x6d6a6c), 0.05);
                box(0.35, 0.18, 1.3, 0.5, new Color(0x1b1412), 0.04);
                fire(1, 0.45, 0.24);
            }
            case BRAZIER -> {
                disc(0.5, 0.5, 0.32, new Color(0x3b3b40));
                fire(0.5, 0.5, 0.2);
            }
            case CAMPFIRE -> {
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    disc(0.5 + Math.cos(a) * 0.36, 0.5 + Math.sin(a) * 0.36, 0.1, new Color(0x76726f));
                }
                fire(0.5, 0.5, 0.24);
            }
            case CAULDRON -> {
                disc(0.5, 0.5, 0.36, new Color(0x2b2b30));
                disc(0.5, 0.5, 0.27, new Color(0x5f9e47));
                flat(0.42, 0.45, 0.06, new Color(0x9fd77f));
            }
            case CANDELABRA -> {
                disc(0.5, 0.5, 0.12, new Color(0xa98438));
                for (int i = 0; i < 3; i++) {
                    double a = i * Math.PI * 2 / 3 - Math.PI / 2;
                    flat(0.5 + Math.cos(a) * 0.18, 0.5 + Math.sin(a) * 0.18, 0.06, new Color(0xffe6a3));
                }
            }
            case TORCH -> {
                box(0.45, 0.02, 0.1, 0.2, dark, 0.02);
                fire(0.5, 0.22, 0.1);
            }
            case GLOWING_MUSHROOMS -> {
                for (int i = 0; i < 6; i++) {
                    double x = 0.25 + r.nextDouble() * 0.5;
                    double y = 0.25 + r.nextDouble() * 0.5;
                    flat(x, y, 0.13, new Color(90, 220, 200, 60));
                    flat(x, y, 0.07, new Color(0x8ff0de));
                }
            }
        }
        g.setTransform(saved);
    }

    private void stamp(BufferedImage image, double w, double d, double dx, double dy) {
        AffineTransform t = AffineTransform.getTranslateInstance(dx, dy);
        t.scale(w / image.getWidth(), d / image.getHeight());
        g.drawImage(image, t, null);
    }

    private static BufferedImage silhouette(BufferedImage image) {
        BufferedImage shadow = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                shadow.setRGB(x, y, (int) ((image.getRGB(x, y) >>> 24) * 0.38) << 24);
            }
        }
        return shadow;
    }

    private void shadow(Shape shape) {
        AffineTransform t = g.getTransform();
        g.translate(0.05, 0.06);
        g.setColor(new Color(0, 0, 0, 90));
        g.fill(shape);
        g.setTransform(t);
    }

    private void box(double x, double y, double w, double h, Color c, double round) {
        Shape shape = new RoundRectangle2D.Double(x, y, w, h, round * 2, round * 2);
        shadow(shape);
        g.setPaint(new GradientPaint((float) x, (float) y, shade(c, 0.12), (float) x, (float) (y + h), shade(c, -0.12)));
        g.fill(shape);
        stroke(0.025, shade(c, -0.5));
        g.draw(shape);
    }

    private void disc(double x, double y, double radius, Color c) {
        Shape shape = new Ellipse2D.Double(x - radius, y - radius, radius * 2, radius * 2);
        shadow(shape);
        g.setColor(c);
        g.fill(shape);
        stroke(0.02, shade(c, -0.45));
        g.draw(shape);
    }

    private void flat(double x, double y, double radius, Color c) {
        g.setColor(c);
        g.fill(new Ellipse2D.Double(x - radius, y - radius, radius * 2, radius * 2));
    }

    private void ring(double x, double y, double radius, double width, Color c) {
        stroke(width, c);
        g.draw(new Ellipse2D.Double(x - radius, y - radius, radius * 2, radius * 2));
    }

    private void basin(double outer, double inner, Color water) {
        disc(1, 1, outer, new Color(0x8b888c));
        ring(1, 1, (outer + inner) / 2, 0.03, new Color(0x5d5a5e));
        disc(1, 1, inner, water);
    }

    private void fire(double x, double y, double radius) {
        flat(x, y, radius * 1.5, new Color(255, 120, 30, 70));
        flat(x, y, radius, new Color(0xe8631c));
        flat(x, y, radius * 0.65, new Color(0xffb02e));
        flat(x, y, radius * 0.3, new Color(0xfff0b0));
    }

    private void blob(Random r, double x, double y, double radius, Color c) {
        Path2D path = new Path2D.Double();
        for (int i = 0; i < 9; i++) {
            double a = i * Math.PI * 2 / 9;
            double d = radius * (0.8 + r.nextDouble() * 0.3);
            if (i == 0) path.moveTo(x + Math.cos(a) * d, y + Math.sin(a) * d);
            else path.lineTo(x + Math.cos(a) * d, y + Math.sin(a) * d);
        }
        path.closePath();
        shadow(path);
        g.setColor(c);
        g.fill(path);
    }

    private void poly(Color c, double... xy) {
        Path2D path = new Path2D.Double();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        path.closePath();
        g.setColor(c);
        g.fill(path);
    }

    private void stroke(double width, Color c) {
        g.setColor(c);
        g.setStroke(new BasicStroke((float) width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
    }

    static Color shade(Color c, double amount) {
        double target = amount > 0 ? 255 : 0;
        double k = Math.min(1, Math.abs(amount));
        return new Color((int) (c.getRed() + (target - c.getRed()) * k), (int) (c.getGreen() + (target - c.getGreen()) * k),
                (int) (c.getBlue() + (target - c.getBlue()) * k));
    }

    /** Large soft stains plus fine grain, so flat colours do not look like flat colours. */
    private void grain() {
        int w = image.getWidth();
        int[] px = pixels(image);
        Random r = new Random(42);
        double[][] coarse = new double[scene.grid().columns() / 2 + 3][scene.grid().rows() / 2 + 3];
        for (double[] column : coarse) for (int i = 0; i < column.length; i++) column[i] = r.nextDouble();
        int state = 12345;
        for (int i = 0; i < px.length; i++) {
            double fx = (i % w) / (2.0 * s);
            double fy = (i / w) / (2.0 * s);
            int ix = (int) fx;
            int iy = (int) fy;
            double tx = smooth(fx - ix);
            double ty = smooth(fy - iy);
            double top = coarse[ix][iy] * (1 - tx) + coarse[ix + 1][iy] * tx;
            double bottom = coarse[ix][iy + 1] * (1 - tx) + coarse[ix + 1][iy + 1] * tx;
            state = state * 1103515245 + 12345;
            double k = 0.88 + (top * (1 - ty) + bottom * ty) * 0.2 + ((state >>> 16 & 0xff) / 255.0 - 0.5) * 0.07;
            int p = px[i];
            px[i] = channel(p >> 16, k) << 16 | channel(p >> 8, k) << 8 | channel(p, k);
        }
    }

    private void grade(Ambient a) {
        int[] px = pixels(image);
        double[] tint = {a.tint().getRed() / 255.0, a.tint().getGreen() / 255.0, a.tint().getBlue() / 255.0};
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            double grey = 0.3 * (p >> 16 & 0xff) + 0.59 * (p >> 8 & 0xff) + 0.11 * (p & 0xff);
            int result = 0;
            for (int c = 0; c < 3; c++) {
                double v = p >> 16 - 8 * c & 0xff;
                v = grey + (v - grey) * a.saturation();
                v = 128 + (v - 128) * a.contrast();
                v = v * (1 - a.tintStrength()) + v * tint[c] * a.tintStrength();
                result = result << 8 | (int) Math.max(0, Math.min(255, v));
            }
            px[i] = result;
        }
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }

    private static int channel(int value, double k) {
        return Math.min(255, (int) ((value & 0xff) * k));
    }
}
