package dev.agiro.masterserver.scene.pack;

import java.util.List;

/**
 * A prop of a world pack.
 *
 * @param width     cells along its back
 * @param depth     cells from back to front
 * @param cover     blocks movement and sight in Foundry (pillars and tree trunks, not furniture)
 * @param coverInset cells between the edge of the prop and the part that is cover
 * @param symmetric repeated ones are mirrored around the room
 * @param rotates   false keeps it facing the bottom of the map (tombstones in a row)
 * @param mounted   hangs on the wall, so its light sits next to it
 * @param images    interchangeable variants; when empty, {@code draw} is used
 */
public record PropSpec(String key, int width, int depth, Place place, boolean blocking, boolean cover, double coverInset,
                       boolean symmetric, boolean rotates, boolean mounted, LightSpec light, BuiltinProp draw, List<String> images) {

    public enum Place {WALL, CENTER, CORNER, ANY}

    /** Radii in cells. */
    public record LightSpec(double bright, double dim, String color, String animation) {
    }

    public boolean emitsLight() {
        return light != null;
    }
}
