package dev.agiro.masterserver.scene.domain;

import java.util.List;

/**
 * Canonical, Foundry-independent scene. All positions are in grid cells with the origin at
 * the top-left corner, so they stay valid whatever the pixel size of the image is.
 */
public record SceneDefinition(
        String schemaVersion,
        String id,
        String name,
        String description,
        String environment,
        double darkness,
        boolean globalLight,
        Grid grid,
        List<RoomArea> rooms,
        List<Wall> walls,
        List<Light> lights,
        List<PlacedProp> props,
        List<Token> tokens,
        List<Cell> partyStart) {

    public static final String SCHEMA_VERSION = "1.0";

    /** @param cellSize pixels per cell in the rendered image */
    public record Grid(int columns, int rows, int cellSize) {
    }

    public record Cell(int col, int row) {
    }

    /** @param dark stays dark even when daylight fills the rest of the scene */
    public record RoomArea(String id, String name, String description, String floor,
                           boolean outdoor, boolean corridor, boolean dark, List<Cell> cells) {
    }

    public enum WallKind {
        WALL, WINDOW, DOOR, LOCKED_DOOR, SECRET_DOOR;

        public boolean isDoor() {
            return this == DOOR || this == LOCKED_DOOR || this == SECRET_DOOR;
        }
    }

    /** Segment on grid lines: always horizontal or vertical, from (x1,y1) to (x2,y2). */
    public record Wall(String id, int x1, int y1, int x2, int y2, WallKind kind) {
    }

    /** Radii in cells. */
    public record Light(String id, double x, double y, double bright, double dim, String color, String animation) {
    }

    /**
     * @param rotation side the back of the prop faces: 0 top, 90 right, 180 bottom, 270 left
     * @param cover    also blocks movement and sight in play
     * @param coverInset cells between the edge of the prop and the part that is cover
     */
    public record PlacedProp(String type, String roomId, int col, int row, int width, int height,
                             int rotation, boolean blocking, boolean cover, double coverInset) {
    }

    public record Token(String id, String name, String roomId, int col, int row, int size,
                        String disposition, boolean hidden) {
    }
}
