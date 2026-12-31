/** Creates the Foundry scene, its missing actors and its tokens. */

import type { ScenePackInfo, SceneResult, SceneToken } from '../types/scene.js';
import { MODULE_ID } from '../settings.js';
import { buildSceneData, darkRegions, nameKey, tokenPlacement } from './scene-data.js';
import { drawToken } from './token-art.js';

export interface ImportOutcome {
    scene: any;
    tokens: number;
    createdActors: string[];
    /** Creatures left out because no actor type was chosen to create them. */
    skipped: string[];
}

const picker = (): any => (foundry as any).applications?.apps?.FilePicker?.implementation ?? FilePicker;

const slug = (text: string): string =>
    text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
        .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'scene';

async function upload(blob: Blob, folder: string, fileName: string): Promise<string> {
    let path = `worlds/${game.world.id}`;
    for (const part of folder.split('/')) {
        path += `/${part}`;
        // Fails when the folder is already there; a real problem shows up in the upload below.
        await picker().createDirectory('data', path).catch(() => undefined);
    }
    const result = await picker().upload('data', path, new File([blob], fileName, { type: blob.type }), {}, { notify: false });
    if (!result?.path) throw new Error(`Could not upload ${fileName}`);
    return result.path;
}

export function findImported(sceneId: string): any {
    return game.scenes.find((s: any) => s.getFlag(MODULE_ID, 'sceneId') === sceneId);
}

export function findActor(name: string): any {
    return game.actors.find((a: any) => nameKey(a.name) === nameKey(name));
}

/** @param newActorType actor type for creatures without an actor; empty to leave them out */
export async function importScene(result: SceneResult, newActorType: string): Promise<ImportOutcome> {
    const { scene: definition } = result;
    const bytes = Uint8Array.from(atob(result.image), c => c.charCodeAt(0));
    const imagePath = await upload(new Blob([bytes], { type: result.imageMimeType }), 'ai-gm/scenes',
        `${slug(definition.name)}-${definition.id.slice(0, 8)}.jpg`);

    const generation = Number(game.release?.generation ?? 12);
    const systemGrid = game.system.grid ?? {};
    const data = buildSceneData(definition, imagePath, generation, {
        distance: Number(systemGrid.distance ?? game.system.gridDistance ?? 5) || 5,
        units: String(systemGrid.units ?? game.system.gridUnits ?? 'ft'),
    });
    const scene = await Scene.create(data);
    if (!scene) throw new Error('Foundry did not create the scene');

    try {
        return await populate(scene, result, newActorType, generation);
    } catch (e) {
        // Do not leave half a scene behind: a retry would take it for a finished one.
        await scene.delete().catch(() => undefined);
        throw e;
    }
}

async function populate(scene: any, result: SceneResult, newActorType: string, generation: number): Promise<ImportOutcome> {
    const { scene: definition } = result;
    const outcome: ImportOutcome = { scene, tokens: 0, createdActors: [], skipped: [] };
    const byName = new Map<string, SceneToken[]>();
    for (const token of definition.tokens) {
        const key = nameKey(token.name);
        byName.set(key, [...(byName.get(key) ?? []), token]);
    }

    const tokenData: any[] = [];
    for (const group of byName.values()) {
        const { name } = group[0];
        let actor = findActor(name);
        if (!actor && newActorType) {
            actor = await createActor(group[0], newActorType, result.pack);
            outcome.createdActors.push(name);
        }
        if (!actor) {
            outcome.skipped.push(name);
            continue;
        }
        for (const token of group) {
            const document = await actor.getTokenDocument(tokenPlacement(token, definition.grid.cellSize), { parent: scene });
            tokenData.push(document.toObject());
        }
    }
    if (tokenData.length) outcome.tokens = (await scene.createEmbeddedDocuments('Token', tokenData)).length;

    const regions = darkRegions(definition);
    if (regions.length && generation < 12) {
        ui.notifications.warn('Foundry 11 cannot keep single rooms dark; daylight will light the dark rooms of this scene.');
    } else if (regions.length) {
        try {
            await scene.createEmbeddedDocuments('Region', regions);
        } catch (e) {
            console.warn('[AI-GM] Dark rooms could not be set up:', e);
            ui.notifications.warn('Dark rooms could not be set up; daylight will light them.');
        }
    }

    try {
        const { thumb } = await scene.createThumbnail();
        await scene.update({ thumb });
    } catch (e) {
        console.warn('[AI-GM] Scene thumbnail failed:', e);
    }
    return outcome;
}

async function createActor(token: SceneToken, type: string, pack: ScenePackInfo): Promise<any> {
    const img = await upload(await drawToken(token.name, token.disposition, pack.tokens), 'ai-gm/tokens',
        `${slug(token.name)}-${token.disposition}-${slug(pack.id)}.png`);
    const folderName = 'AI Game Master';
    const folder = game.folders.find((f: any) => f.type === 'Actor' && f.name === folderName)
        ?? await Folder.create({ name: folderName, type: 'Actor' });
    const { disposition } = tokenPlacement(token, 1);
    const actor = await Actor.create({
        name: token.name,
        type,
        img,
        folder: folder?.id ?? null,
        prototypeToken: { name: token.name, width: token.size, height: token.size, disposition, texture: { src: img } },
    });
    if (!actor) throw new Error(`Could not create the actor ${token.name}`);
    return actor;
}
