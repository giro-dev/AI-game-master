/**
 * Pure translation from the canonical scene to Foundry document data.
 * No Foundry globals here, so it can be tested with plain Node.
 */

import type { SceneDefinition, SceneToken, WallKind } from '../types/scene.js';

export interface GridUnits { distance: number; units: string; }

/** Movement/sense restriction: 0 none, 20 normal. Door: 0 none, 1 door, 2 secret. State: 0 closed, 2 locked. */
const WALLS: Record<WallKind, Record<string, number>> = {
    WALL:        { move: 20, sight: 20, light: 20, sound: 20, door: 0, ds: 0 },
    WINDOW:      { move: 20, sight: 0,  light: 0,  sound: 20, door: 0, ds: 0 },
    DOOR:        { move: 20, sight: 20, light: 20, sound: 20, door: 1, ds: 0 },
    LOCKED_DOOR: { move: 20, sight: 20, light: 20, sound: 20, door: 1, ds: 2 },
    SECRET_DOOR: { move: 20, sight: 20, light: 20, sound: 20, door: 2, ds: 0 },
};

const DISPOSITIONS: Record<string, number> = { hostile: -1, neutral: 0, friendly: 1 };

export function buildSceneData(scene: SceneDefinition, imagePath: string, generation: number, grid: GridUnits): any {
    const px = scene.grid.cellSize;
    const start = scene.partyStart[0] ?? { col: 0, row: 0 };

    const data: any = {
        name: scene.name,
        width: scene.grid.columns * px,
        height: scene.grid.rows * px,
        // Any padding would shift the image but not the wall coordinates.
        padding: 0,
        grid: { type: 1, size: px, distance: grid.distance, units: grid.units },
        tokenVision: true,
        initial: { x: (start.col + 0.5) * px, y: (start.row + 0.5) * px, scale: 0.6 },
        walls: [
            ...scene.walls.map(w => ({ c: [w.x1 * px, w.y1 * px, w.x2 * px, w.y2 * px], ...WALLS[w.kind] })),
            ...scene.props.filter(p => p.cover).flatMap(p => coverWalls(p, px)),
        ],
        lights: scene.lights.map(l => ({
            x: Math.round(l.x * px),
            y: Math.round(l.y * px),
            config: {
                bright: l.bright * grid.distance,
                dim: l.dim * grid.distance,
                color: l.color,
                alpha: 0.35,
                animation: { type: l.animation, speed: 2, intensity: 3 },
            },
        })),
        flags: { 'ai-gm': { sceneId: scene.id, schemaVersion: scene.schemaVersion } },
    };

    // v14 moved the background image from the scene to its levels.
    if (generation >= 14) data.levels = [{ name: scene.name, background: { src: imagePath } }];
    else data.background = { src: imagePath };

    // v12 grouped the lighting settings under `environment`.
    if (generation >= 12) data.environment = { darknessLevel: scene.darkness, globalLight: { enabled: scene.globalLight, darkness: { min: 0, max: 0.5 } } };
    else Object.assign(data, { darkness: scene.darkness, globalLight: scene.globalLight });

    return data;
}

/**
 * Pillars and tree trunks are cover: they stop movement and sight. Other furniture stays passable on purpose, so the
 * table can climb on tables or squeeze past barrels; the layout already leaves a clear way around it.
 */
function coverWalls(p: { col: number; row: number; width: number; height: number; coverInset: number }, px: number): any[] {
    const [left, top] = [p.col + p.coverInset, p.row + p.coverInset];
    const [right, bottom] = [p.col + p.width - p.coverInset, p.row + p.height - p.coverInset];
    const corners = [[left, top], [right, top], [right, bottom], [left, bottom]].map(c => c.map(v => Math.round(v * px)));
    return corners.map((from, i) => ({ c: [...from, ...corners[(i + 1) % 4]], ...WALLS.WALL }));
}

/** Regions (v12+) that keep dark rooms dark while daylight lights the rest of the scene. */
export function darkRegions(scene: SceneDefinition): any[] {
    if (!scene.globalLight) return [];
    const px = scene.grid.cellSize;
    return scene.rooms.filter(r => r.dark).map(room => {
        const rows = new Map<number, number[]>();
        for (const c of room.cells) rows.set(c.row, [...(rows.get(c.row) ?? []), c.col]);
        const shapes: any[] = [];
        for (const [row, cols] of rows) {
            cols.sort((a, b) => a - b);
            for (let i = 0, start = 0; i < cols.length; i++) {
                if (cols[i + 1] === cols[i] + 1) continue;
                shapes.push({ type: 'rectangle', x: cols[start] * px, y: row * px, width: (i - start + 1) * px, height: px });
                start = i + 1;
            }
        }
        return {
            name: `Darkness: ${room.name}`,
            color: '#222233',
            shapes,
            behaviors: [{ name: 'Darkness', type: 'adjustDarknessLevel', system: { mode: 0, modifier: 1 } }],
        };
    });
}

/** Position and state of a token; its appearance and size come from its actor. */
export function tokenPlacement(token: SceneToken, cellSize: number): any {
    return {
        x: token.col * cellSize,
        y: token.row * cellSize,
        hidden: token.hidden,
        disposition: DISPOSITIONS[token.disposition] ?? 0,
    };
}

export const nameKey = (name: string): string => name.trim().toLowerCase();
