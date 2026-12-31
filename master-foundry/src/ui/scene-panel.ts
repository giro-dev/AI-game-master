/** ScenePanel — describe a scene, review it and import it. Nothing touches the world before the import. */

import { getServerUrl, MODULE_ID } from '../settings.js';
import { fetchScenePacks, generateScene } from '../services/scene-api.js';
import { findActor, findImported, importScene } from '../services/scene-importer.js';
import type { SceneDefinition, ScenePackList, SceneRequest, SceneResult } from '../types/scene.js';
import { escapeHtml, hideProgress, showProgress, type PanelContext } from './panel-utils.js';

const WALL_COLORS: Record<string, string> = {
    WALL: '#e05050', WINDOW: '#5ec8e8', DOOR: '#58c96b', LOCKED_DOOR: '#f0a03c', SECRET_DOOR: '#d86be0',
};
const TOKEN_COLORS: Record<string, string> = { hostile: '#d8453c', neutral: '#e0b94a', friendly: '#4fae69' };

export class ScenePanel {
    private prompt = '';
    private result: SceneResult | null = null;
    private showOverlay = true;
    private busy = false;
    private newActorType: string | null = null;
    private packs: ScenePackList | null = null;
    /** Empty: the world setting or, failing that, the one for the game system. */
    private packId = '';

    constructor(private readonly ctx: Pick<PanelContext, 'element' | 'render'>) {}

    async getData(): Promise<any> {
        this.packs ??= await fetchScenePacks(getServerUrl(), game.system.id).catch((e: any) => {
            console.warn('[AI-GM ScenePanel] Could not load the world packs:', e);
            return null;
        });
        const selected = this._packId();
        const types: string[] = (game.documentTypes?.Actor ?? []).filter((t: string) => t !== 'base');
        this.newActorType ??= types.includes('npc') ? 'npc' : types[0] ?? '';
        return {
            prompt: this.prompt,
            showOverlay: this.showOverlay,
            packs: this.packs?.packs.map(p => ({ ...p, selected: p.id === selected })) ?? [],
            isDefaultPack: !!selected && selected === this._defaultPack(),
            actorTypes: types.map(id => ({
                id,
                label: game.i18n?.localize(CONFIG.Actor?.typeLabels?.[id] ?? id) ?? id,
                selected: id === this.newActorType,
            })),
            noActors: this.newActorType === '',
        };
    }

    activateListeners(html: any): void {
        html.find('#gm-scene-prompt').on('input', (ev: any) => { this.prompt = ev.target.value; });
        html.find('#gm-scene-pack').on('change', (ev: any) => {
            this.packId = ev.target.value;
            html.find('#gm-scene-pack-default').prop('checked', this.packId === this._defaultPack());
        });
        html.find('#gm-scene-pack-default').on('change', async (ev: any) => {
            await game.settings.set(MODULE_ID, 'scenePack', ev.target.checked ? this._packId() : '');
        });
        html.find('#gm-scene-actor-type').on('change', (ev: any) => { this.newActorType = ev.target.value; this._draw(html); });
        html.find('#gm-scene-overlay').on('change', (ev: any) => { this.showOverlay = ev.target.checked; this._draw(html); });
        html.find('[data-action="generate-scene"]').on('click', () => this._generate(html));
        html.find('[data-action="relayout-scene"]').on('click', () => this._relayout(html));
        html.find('[data-action="import-scene"]').on('click', () => this._import(html));
        this._draw(html);
    }

    private _defaultPack(): string {
        const known = (id: string): boolean => !!this.packs?.packs.some(p => p.id === id);
        const setting = String(game.settings.get(MODULE_ID, 'scenePack') ?? '');
        return known(setting) ? setting : this.packs?.suggested ?? '';
    }

    private _packId(): string {
        return this.packId || this._defaultPack();
    }

    private async _generate(html: any): Promise<void> {
        if (!this.prompt.trim()) return ui.notifications.warn('Describe the scene first.');
        await this._request(html, 'Designing the scene…', { prompt: this.prompt.trim() });
    }

    /** Same content, different floor plan. Does not call the LLM. */
    private async _relayout(html: any): Promise<void> {
        if (this.result) await this._request(html, 'Rearranging the scene…', { plan: this.result.plan });
    }

    private async _request(html: any, message: string, request: SceneRequest): Promise<void> {
        await this._run(html, message, async () => {
            this.result = await generateScene(getServerUrl(), {
                systemId: game.system.id,
                ...request,
                packId: this._packId() || undefined,
                actors: game.actors.map((a: any) => ({
                    name: a.name,
                    size: Math.ceil(Math.max(1, Number(a.prototypeToken?.width ?? 1), Number(a.prototypeToken?.height ?? 1))),
                })),
            });
        });
    }

    private async _import(html: any): Promise<void> {
        const result = this.result;
        if (!result) return;
        if (findImported(result.scene.id)) {
            const again = await Dialog.confirm({
                title: 'Scene already imported',
                content: '<p>This exact scene is already in the world. Import another copy?</p>',
            });
            if (!again) return;
        }
        await this._run(html, 'Creating the scene in Foundry…', async () => {
            const outcome = await importScene(result, this.newActorType ?? '');
            const notes = [`${outcome.tokens} tokens`];
            if (outcome.createdActors.length) notes.push(`new actors: ${outcome.createdActors.join(', ')}`);
            if (outcome.skipped.length) notes.push(`left out: ${outcome.skipped.join(', ')}`);
            ui.notifications.info(`Scene "${outcome.scene.name}" created (${notes.join('; ')}).`);
            await outcome.scene.view();
        });
    }

    private async _run(html: any, message: string, work: () => Promise<void>): Promise<void> {
        if (this.busy) return;
        this.busy = true;
        html.find('button').prop('disabled', true);
        showProgress(html, 'gm-scene', message, 60);
        try {
            await work();
        } catch (e: any) {
            console.error('[AI-GM ScenePanel]', e);
            ui.notifications.error(`Scene failed: ${e.message}`);
        } finally {
            this.busy = false;
            html.find('button').prop('disabled', false);
            hideProgress(html, 'gm-scene');
            this._draw(html);
        }
    }

    private _draw(html: any): void {
        html.find('[data-action="relayout-scene"], [data-action="import-scene"]').toggle(!!this.result);
        html.find('#gm-scene-result').html(this.result ? this._resultHtml(this.result) : '');
    }

    private _resultHtml({ scene, image, imageMimeType, warnings }: SceneResult): string {
        const names = new Map<string, number>();
        for (const t of scene.tokens) names.set(t.name, (names.get(t.name) ?? 0) + 1);
        const creatures = [...names].map(([name, count]) => {
            const status = findActor(name) ? '' : this.newActorType ? ' <em>(new actor)</em>' : ' <em>(left out: no actor)</em>';
            return `<li>${count} × ${escapeHtml(name)}${status}</li>`;
        }).join('');
        const rooms = scene.rooms.filter(r => !r.corridor)
            .map(r => `<li><strong>${escapeHtml(r.name)}</strong> ${escapeHtml(r.description)}</li>`).join('');

        return `
            <div class="result-card">
                <h4><i class="fas fa-map"></i> ${escapeHtml(scene.name)}</h4>
                <p class="hint">${escapeHtml(scene.description)}</p>
                <div class="scene-preview">
                    <img src="data:${escapeHtml(imageMimeType)};base64,${image}" alt="${escapeHtml(scene.name)}" />
                    ${this.showOverlay ? overlay(scene) : ''}
                </div>
                ${warnings.length ? `<div class="validation-warnings"><ul>${
                    warnings.map(w => `<li>${escapeHtml(w)}</li>`).join('')}</ul></div>` : ''}
                <h4 class="section-header">Rooms</h4><ul>${rooms}</ul>
                ${creatures ? `<h4 class="section-header">Creatures</h4><ul>${creatures}</ul>` : ''}
            </div>`;
    }
}

function overlay(scene: SceneDefinition): string {
    const walls = scene.walls.map(w =>
        `<line x1="${w.x1}" y1="${w.y1}" x2="${w.x2}" y2="${w.y2}" stroke="${WALL_COLORS[w.kind]}" stroke-width="0.14" />`);
    const lights = scene.lights.map(l =>
        `<circle cx="${l.x}" cy="${l.y}" r="0.22" fill="#ffe08a" stroke="#6b4c00" stroke-width="0.06" />`);
    const tokens = scene.tokens.map(t =>
        `<circle cx="${t.col + t.size / 2}" cy="${t.row + t.size / 2}" r="${t.size * 0.42}" fill="${TOKEN_COLORS[t.disposition]}"
            fill-opacity="${t.hidden ? 0.35 : 0.8}" stroke="#fff" stroke-width="0.08"><title>${escapeHtml(t.name)}</title></circle>`);
    const party = scene.partyStart.map(c =>
        `<rect x="${c.col + 0.2}" y="${c.row + 0.2}" width="0.6" height="0.6" fill="#fff" fill-opacity="0.75"><title>Party start</title></rect>`);
    return `<svg viewBox="0 0 ${scene.grid.columns} ${scene.grid.rows}" preserveAspectRatio="none">${
        [...walls, ...lights, ...party, ...tokens].join('')}</svg>`;
}
