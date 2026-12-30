package dev.agiro.masterserver.scene.render;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.SceneDefinition.Wall;
import dev.agiro.masterserver.scene.domain.SceneDefinition.WallKind;
import dev.agiro.masterserver.scene.pack.ScenePack.WallStyle;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;

import static dev.agiro.masterserver.scene.render.SceneRenderer.shade;

/**
 * Walls with material and volume: a texture along each stretch, a post or block at every joint, light
 * from the top left and a shadow that falls the other way, like the ones of the props.
 */
final class WallPainter {

    private static final Color OAK = new Color(0x74512f);
    /** Lighter than any wall: players have to find the doors at a glance. */
    private static final Color LEAF = new Color(0xb07f48);
    private static final Color IRON = new Color(0x3b3a3c);

    private final Graphics2D g;
    private final SceneDefinition scene;
    private final int s;
    private final WallStyle style;
    private final BufferedImage strip;
    private final double thickness;

    WallPainter(Graphics2D g, SceneDefinition scene, int s, WallStyle style, BufferedImage strip) {
        this.g = g;
        this.scene = scene;
        this.s = s;
        this.style = style;
        this.strip = strip;
        this.thickness = style.width() * s;
    }

    /** Under the furniture: a soft contact shadow all around and a longer one away from the light. */
    static void shadow(Graphics2D g, SceneDefinition scene, int s, WallStyle style) {
        AffineTransform saved = g.getTransform();
        for (int i = 5; i >= 1; i--) {
            Shape shape = outline(scene, s, style.width() + i * 0.08, style.round());
            g.setColor(new Color(0, 0, 0, 17));
            g.fill(shape);
            g.translate(0.11 * s, 0.13 * s);
            g.setColor(new Color(0, 0, 0, 22));
            g.fill(shape);
            g.setTransform(saved);
        }
    }

    void paint() {
        Map<Point, Integer> joints = new LinkedHashMap<>();
        for (Wall w : scene.walls()) {
            if (!solid(w)) continue;
            boolean flat = w.y1() == w.y2();
            // Different walls start at different points of the strip.
            int offset = Math.floorMod(w.x1() * 5 + w.y1() * 3, style.cells());
            stretch(new Rectangle2D.Double(0, -thickness / 2, w.x2() - w.x1() + w.y2() - w.y1(), thickness), w.x1(), w.y1(), flat, offset);
            joints.merge(new Point(w.x1(), w.y1()), flat ? 1 : 2, (a, b) -> a | b);
            joints.merge(new Point(w.x2(), w.y2()), flat ? 4 : 8, (a, b) -> a | b);
        }
        // Where a wall ends in the middle of another one, that other wall also passes through the joint.
        for (Wall w : scene.walls()) {
            if (!solid(w)) continue;
            joints.replaceAll((p, arms) -> p.x > w.x1() && p.x < w.x2() && p.y == w.y1() ? arms | 5
                    : p.y > w.y1() && p.y < w.y2() && p.x == w.x1() ? arms | 10 : arms);
        }
        volume(outline(scene, s, style.width(), style.round()), 1);
        for (Wall w : scene.walls()) {
            if (w.kind() == WallKind.WINDOW) window(w);
            if (w.kind() == WallKind.DOOR || w.kind() == WallKind.LOCKED_DOOR) door(w);
        }
        if (style.round()) return;
        joints.forEach((p, arms) -> {
            if (arms != 5 && arms != 10) post(p);
        });
    }

    private static boolean solid(Wall w) {
        return w.kind() == WallKind.WALL || w.kind() == WallKind.SECRET_DOOR;
    }

    /** Paints with the strip along the wall, whatever its direction. The length is in cells. */
    private void stretch(Rectangle2D area, int x, int y, boolean flat, double offset) {
        AffineTransform saved = g.getTransform();
        g.translate(x * s, y * s);
        if (!flat) {
            // Mirrored and not turned, so that the lit side of the strip is on the left.
            g.transform(new AffineTransform(0, 1, 1, 0, 0, 0));
        }
        g.setPaint(new TexturePaint(strip, new Rectangle2D.Double(-offset * s, -thickness / 2, style.cells() * s, thickness)));
        double length = area.getWidth() * s;
        if (style.round()) {
            g.fill(new RoundRectangle2D.Double(-thickness / 2, -thickness / 2, length + thickness, thickness, thickness, thickness));
        } else {
            g.fill(new Rectangle2D.Double(0, -thickness / 2, length, thickness));
        }
        g.setTransform(saved);
    }

    /** The end of a beam or a corner stone, a little wider than the wall. */
    private void post(Point p) {
        double side = thickness * 1.16;
        Shape shape = new RoundRectangle2D.Double(p.x * s - side / 2, p.y * s - side / 2, side, side, side * 0.16, side * 0.16);
        int offset = Math.floorMod(p.x * 7 + p.y * 11, style.cells() * 4);
        g.setPaint(new TexturePaint(strip, new Rectangle2D.Double(p.x * s - side / 2 - offset * s / 4.0, p.y * s - side / 2, style.cells() * s, side)));
        g.fill(shape);
        volume(shape, 1.25);
    }

    /** Dark outline, light on the edges that face the top left and shade on the others. */
    private void volume(Shape shape, double strength) {
        double rim = Math.max(1.5, s * 0.028);
        rim(shape, rim, new Color(255, 240, 214, (int) (62 * strength)));
        rim(shape, -rim, new Color(0, 0, 0, (int) (96 * strength)));
        g.setColor(new Color(0x16, 0x10, 0x0b, 190));
        g.setStroke(new BasicStroke(Math.max(1f, s * 0.014f), BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
        g.draw(shape);
    }

    private void rim(Shape shape, double offset, Color c) {
        Area rim = new Area(shape);
        rim.subtract(new Area(AffineTransform.getTranslateInstance(offset, offset).createTransformedShape(shape)));
        g.setColor(c);
        g.fill(rim);
    }

    private static Area outline(SceneDefinition scene, int s, double width, boolean round) {
        Area area = new Area();
        double d = width * s;
        for (Wall w : scene.walls()) {
            if (!solid(w) && w.kind() != WallKind.WINDOW) continue;
            // Joints are closed, except beside a door: there the wall ends flat.
            double x = w.x1() * s;
            double y = w.y1() * s;
            Rectangle2D box = w.y1() == w.y2()
                    ? new Rectangle2D.Double(x, y - d / 2, (w.x2() - w.x1()) * s, d)
                    : new Rectangle2D.Double(x - d / 2, y, d, (w.y2() - w.y1()) * s);
            area.add(new Area(box));
            if (w.kind() == WallKind.WINDOW) continue;
            for (int[] p : new int[][]{{w.x1(), w.y1()}, {w.x2(), w.y2()}}) {
                Rectangle2D joint = new Rectangle2D.Double(p[0] * s - d / 2, p[1] * s - d / 2, d, d);
                area.add(new Area(round ? new Ellipse2D.Double(joint.getX(), joint.getY(), d, d) : joint));
            }
        }
        return area;
    }

    // ── Openings ─────────────────────────────────────────────────────────

    /** Works along the opening: x from 0 to its length, y across the wall, in pixels. */
    private double along(Wall w) {
        g.translate(w.x1() * s, w.y1() * s);
        if (w.x1() == w.x2()) g.transform(new AffineTransform(0, 1, 1, 0, 0, 0));
        return (w.x2() - w.x1() + w.y2() - w.y1()) * s;
    }

    private void window(Wall w) {
        AffineTransform saved = g.getTransform();
        double length = along(w);
        double t = thickness;
        block(0, -t / 2, length, t, shade(OAK, -0.35));
        g.setPaint(new GradientPaint(0, (float) (-t * 0.2), new Color(0xb4cdd6), 0, (float) (t * 0.2), new Color(0x6d8c9a)));
        g.fill(new Rectangle2D.Double(t * 0.35, -t * 0.2, length - t * 0.7, t * 0.4));
        g.setColor(new Color(255, 255, 255, 110));
        g.fill(new Rectangle2D.Double(t * 0.35, -t * 0.2, length - t * 0.7, t * 0.1));
        int panes = (int) Math.max(2, Math.round(length / s * 2));
        for (int i = 1; i < panes; i++) block(length * i / panes - t * 0.05, -t * 0.2, t * 0.1, t * 0.4, shade(OAK, -0.35));
        g.setTransform(saved);
    }

    private void door(Wall w) {
        AffineTransform saved = g.getTransform();
        double length = along(w);
        double t = thickness;
        g.setColor(new Color(0x1a140f));
        g.fill(new Rectangle2D.Double(0, -t / 2, length, t));
        double y = -t * 0.4;
        double height = t * 0.8;
        double from = t * 0.42;
        double leaf = length - 2 * from;
        block(from, y, leaf, height, LEAF);
        g.setColor(new Color(0x2a, 0x1a, 0x0c, 120));
        g.setStroke(new BasicStroke(Math.max(1f, s * 0.01f)));
        for (int i = 1; i < 3; i++) g.draw(new Line2D.Double(from, y + height * i / 3, from + leaf, y + height * i / 3));
        for (double at : new double[]{0.16, 0.76}) block(from + leaf * at, y, leaf * 0.07, height, IRON);
        block(0, -t * 0.56, from, t * 1.12, shade(OAK, -0.3));
        block(length - from, -t * 0.56, from, t * 1.12, shade(OAK, -0.3));
        g.setTransform(saved);
    }

    private void block(double x, double y, double w, double h, Color c) {
        Shape shape = new Rectangle2D.Double(x, y, w, h);
        g.setPaint(new GradientPaint((float) x, (float) y, shade(c, 0.16), (float) x, (float) (y + h), shade(c, -0.2)));
        g.fill(shape);
        g.setColor(shade(c, -0.6));
        g.setStroke(new BasicStroke(Math.max(1f, s * 0.01f)));
        g.draw(shape);
    }
}
