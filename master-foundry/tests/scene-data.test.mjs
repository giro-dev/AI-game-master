import test from 'node:test';
import assert from 'node:assert/strict';
import { buildSceneData, darkRegions, tokenPlacement } from '../dist/services/scene-data.js';
import { initials } from '../dist/services/token-art.js';

const scene = {
    schemaVersion: '1.0', id: 'abc', name: 'Crypt', description: '', environment: 'dungeon', darkness: 0.85, globalLight: false,
    grid: { columns: 10, rows: 8, cellSize: 100 }, rooms: [], props: [{ type: 'pillar', cover: true, coverInset: 0.2, col: 5, row: 5, width: 1, height: 1 }, { type: 'tree', cover: true, coverInset: 0.65, col: 7, row: 5, width: 2, height: 2 }, { type: 'table', cover: false, col: 1, row: 1, width: 2, height: 2 }], tokens: [],
    walls: ['WALL', 'WINDOW', 'DOOR', 'LOCKED_DOOR', 'SECRET_DOOR'].map((kind, i) => ({ id: `w${i}`, x1: i, y1: 2, x2: i + 1, y2: 2, kind })),
    lights: [{ id: 'l', x: 2.5, y: 3.8, bright: 4, dim: 8, color: '#ffa04d', animation: 'torch' }],
    partyStart: [{ col: 1, row: 1 }],
};
const metric = { distance: 1.5, units: 'm' };

test('background and lighting go where each Foundry generation expects them', () => {
    const v14 = buildSceneData(scene, 'map.jpg', 14, metric);
    assert.equal(v14.levels[0].background.src, 'map.jpg');
    assert.equal(v14.background, undefined);
    assert.equal(v14.environment.darknessLevel, 0.85);

    const v12 = buildSceneData(scene, 'map.jpg', 12, metric);
    assert.equal(v12.background.src, 'map.jpg');
    assert.equal(v12.levels, undefined);
    assert.equal(v12.environment.darknessLevel, 0.85);

    const v11 = buildSceneData(scene, 'map.jpg', 11, metric);
    assert.equal(v11.darkness, 0.85);
    assert.equal(v11.environment, undefined);
});

test('walls line up with the image and light radii use game units', () => {
    const data = buildSceneData(scene, 'map.jpg', 14, metric);
    assert.equal(data.padding, 0);
    assert.deepEqual([data.width, data.height], [1000, 800]);
    assert.deepEqual(data.walls[1].c, [100, 200, 200, 200]);
    assert.deepEqual(data.walls.slice(0, 5).map(w => [w.door, w.ds]), [[0, 0], [0, 0], [1, 0], [1, 2], [2, 0]]);
    // Four sides around the pillar and the tree trunk, none around the table.
    assert.equal(data.walls.length, 5 + 4 + 4);
    assert.deepEqual(data.walls[5].c, [520, 520, 580, 520]);
    assert.deepEqual(data.walls[9].c, [765, 565, 835, 565]);
    assert.deepEqual([data.walls[1].sight, data.walls[1].move], [0, 20]);
    assert.deepEqual([data.lights[0].x, data.lights[0].y, data.lights[0].config.dim], [250, 380, 12]);
});

test('tokens land on their cell', () => {
    const t = tokenPlacement({ col: 3, row: 4, size: 2, disposition: 'hostile', hidden: true }, 100);
    assert.deepEqual(t, { x: 300, y: 400, hidden: true, disposition: -1 });
    assert.deepEqual([initials('Capità Ferran'), initials('goblin')], ['CF', 'GO']);
});

test('dark rooms stay dark in daylight', () => {
    const cells = [{ col: 1, row: 1 }, { col: 2, row: 1 }, { col: 4, row: 1 }, { col: 1, row: 2 }];
    const day = { ...scene, globalLight: true, rooms: [{ name: 'Cellar', dark: true, cells }, { name: 'Hall', dark: false, cells: [] }] };
    const [region, ...rest] = darkRegions(day);
    assert.equal(rest.length, 0);
    assert.deepEqual(region.shapes.map(s => [s.x, s.y, s.width]), [[100, 100, 200], [400, 100, 100], [100, 200, 100]]);
    assert.deepEqual(darkRegions({ ...day, globalLight: false }), []);
});
