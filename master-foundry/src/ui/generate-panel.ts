/**
 * GeneratePanel — Character & Item generation submodule.
 *
 * Encapsulates all state and logic for the Generate tab (characters + items).
 */

import { FieldTreeBuilder } from '../utils/field-tree-builder.js';
import { CharacterGenerationService } from '../services/character-generation-service.js';
import { buildItemCatalog } from '../services/item-catalog.js';
import { importActor } from '../services/actor-importer.js';
import type { FieldDefinition, CharacterData, ValidationError } from '../types/index.js';
import { getServerUrl } from '../settings.js';
import { showProgress, hideProgress, escapeHtml, type PanelContext } from './panel-utils.js';

export class GeneratePanel {

    // ── State ──
    private selectedActorType: string = '';
    private actorFields: FieldDefinition[] = [];
    private selectedFields: Set<string> = new Set();
    private characterData: CharacterData | null = null;
    private validationErrors: ValidationError[] = [];
    private generatePortrait = true;

    private readonly _charService: CharacterGenerationService;

    constructor(private readonly ctx: PanelContext) {
        this._charService = new CharacterGenerationService(getServerUrl);
    }

    getSelectedActorType(): string {
        return this.selectedActorType;
    }

    /* ------------------------------------------------------------------ */
    /*  getData contribution                                                */
    /* ------------------------------------------------------------------ */

    async getData(): Promise<Partial<any>> {
        const ext = game.aiGM?.blueprintGenerator?.schemaExtractor;
        // Not every system has a "character" type.
        if (!this.selectedActorType) this.selectedActorType = ext?.getDefaultActorType() ?? '';
        const reference = this.ctx.getAdventureSessionId() ? null : await this._fetchReferenceCharacter();
        this._ensureFieldsLoaded();

        let actorTypes: string[] = [];
        let actorTypeLabels: Record<string, string> = {};
        let itemTypes: string[] = [];

        try {
            actorTypes = ext?.getActorTypes() ?? [];
            actorTypeLabels = ext?.getActorTypeLabels() ?? {};
            itemTypes = ext?.getItemTypes() ?? [];
        } catch (e) {
            console.warn('[AI-GM GeneratePanel] Schema extraction failed:', e);
        }

        let itemPacks: any[] = [];
        try {
            itemPacks = game.packs
                ?.filter((p: any) => p.documentName === 'Item')
                ?.map((p: any) => ({
                    id: p.collection,
                    label: p.metadata?.label ?? `${p.metadata?.packageName}.${p.metadata?.name}`
                })) ?? [];
        } catch (e) {
            console.warn('[AI-GM GeneratePanel] Pack enumeration failed:', e);
        }

        const referenceCharacter = reference && {
            label: reference.label,
            actorType: reference.actorType,
            itemCount: reference.items?.length ?? 0,
            capturedAt: reference.capturedAt ? new Date(reference.capturedAt).toLocaleString() : null,
        };

        return {
            actorTypes: actorTypes.map(id => ({
                id,
                label: actorTypeLabels[id] ?? id,
                selected: id === this.selectedActorType
            })),
            fieldTreeHTML: FieldTreeBuilder.buildTree(this.actorFields, this.selectedFields),
            itemPacks,
            itemTypeNames: itemTypes,
            generatePortrait: this.generatePortrait,
            referenceCharacter
        };
    }

    /* ------------------------------------------------------------------ */
    /*  activateListeners                                                   */
    /* ------------------------------------------------------------------ */

    activateListeners(html: any): void {
        // Characters section
        html.find('#gm-char-portrait').on('change', (ev: any) => { this.generatePortrait = ev.currentTarget.checked; });
        html.find('#gm-actor-type').on('change', this._onActorTypeChange.bind(this));
        html.find('[data-action="select-all-fields"]').on('click', () => this._toggleAllFields(html, true));
        html.find('[data-action="deselect-all-fields"]').on('click', () => this._toggleAllFields(html, false));
        html.find('#gm-field-tree').on('change', '.field-checkbox', this._onFieldToggle.bind(this));
        html.find('[data-action="generate-character"]').on('click', this._onGenerateCharacter.bind(this));
        html.find('[data-action="view-blueprint"]').on('click', this._onViewBlueprint.bind(this));

        // Dynamic result-card buttons (delegated)
        html.find('#char-result').on('click', '[data-action="create-character"]', this._onCreateCharacter.bind(this));
        html.find('#char-result').on('click', '[data-action="export-json"]', this._onExportJSON.bind(this));

        // Items section
        html.find('[data-action="generate-items"]').on('click', this._onGenerateItems.bind(this));
    }

    /* ================================================================== */
    /*  Characters section                                                  */
    /* ================================================================== */

    private _ensureFieldsLoaded(): void {
        if (this.actorFields.length > 0) return;
        try {
            const schema = game.aiGM?.blueprintGenerator?.schemaExtractor?.extractActorType(this.selectedActorType);
            if (!schema) return;
            this.actorFields = schema.fields;
            this.selectedFields = new Set(this.actorFields.map((f: FieldDefinition) => f.path));
        } catch (e) {
            console.warn('[AI-GM GeneratePanel] Could not load fields:', e);
        }
    }

    private _onActorTypeChange(ev: any): void {
        this.selectedActorType = ev.currentTarget.value;
        try {
            const schema = game.aiGM.blueprintGenerator.schemaExtractor.extractActorType(this.selectedActorType);
            this.actorFields = schema.fields;
            this.selectedFields = new Set(this.actorFields.map((f: FieldDefinition) => f.path));
        } catch (e) {
            console.error('[AI-GM GeneratePanel] Field load error:', e);
        }
        this.ctx.render(false);
    }

    private _toggleAllFields(html: any, selectAll: boolean): void {
        if (selectAll) {
            this.selectedFields = new Set(this.actorFields.map((f: FieldDefinition) => f.path));
        } else {
            this.selectedFields.clear();
        }
        html.find('.field-checkbox').prop('checked', selectAll);
    }

    private _onFieldToggle(ev: any): void {
        const path: string = ev.currentTarget.dataset.fieldPath;
        if (ev.currentTarget.checked) this.selectedFields.add(path);
        else this.selectedFields.delete(path);
    }

    private async _onGenerateCharacter(_ev: any): Promise<void> {
        const html = this.ctx.element;
        const prompt: string = html.find('#gm-char-prompt').val()?.trim();
        const language: string = html.find('#gm-char-lang').val() || 'ca';

        if (!prompt) return ui.notifications.warn('Please enter a character description.');
        // A type without fields of its own can still get a name and items.
        if (this.actorFields.length > 0 && this.selectedFields.size === 0) return ui.notifications.warn('Select at least one field.');

        const btn = html.find('[data-action="generate-character"]');
        btn.prop('disabled', true).html('<i class="fas fa-spinner fa-spin"></i> Generating…');
        showProgress(html, 'char', 'Starting generation…', 5);

        const progressHandler = (data: any): void => {
            if (data?.currentStep) showProgress(html, 'char', data.currentStep, data.progress ?? 50);
        };
        game.aiGM?.wsClient?.on('onCharacterGenerationStarted', progressHandler);

        try {
            // The reference goes first: it completes what the system's schema leaves open.
            const referenceCharacter = await this._fetchReferenceCharacter() ?? this._buildImplicitReferenceCharacter();
            const selectedArr = Array.from(this.selectedFields);
            let blueprint = game.aiGM.blueprintGenerator.generateAIBlueprint(this.selectedActorType, selectedArr);

            if (game.aiGM.postProcessor) blueprint = game.aiGM.postProcessor.enhanceBlueprint(blueprint);

            const itemCatalog = await buildItemCatalog(this.selectedActorType, referenceCharacter, game.aiGM.blueprintGenerator.schemaExtractor);
            const sessionId: string | null = game.aiGM?.wsClient?.getSessionId() ?? null;
            const request = this._charService.buildRequest({
                prompt,
                actorType: this.selectedActorType,
                blueprint,
                language,
                sessionId,
                worldId: game.world?.id ?? null,
                generatePortrait: this.generatePortrait,
                itemCatalog,
                referenceCharacter
            });
            const charData = await this._charService.generateCharacter(request);

            this.characterData = charData;
            this.validationErrors = [];

            if (game.aiGM.postProcessor && this.characterData) {
                this.validationErrors = game.aiGM.postProcessor.validate(this.characterData, blueprint);
            }

            this._renderCharacterResult(html);
            hideProgress(html, 'char');
            ui.notifications.info('Character generated!');
            if (charData.portraitError) ui.notifications.warn(`The portrait could not be generated: ${charData.portraitError}`);
        } catch (e: any) {
            console.error('[AI-GM GeneratePanel] Generation error:', e);
            ui.notifications.error(`Generation failed: ${e.message}`);
            hideProgress(html, 'char');
        } finally {
            game.aiGM?.wsClient?.off('onCharacterGenerationStarted', progressHandler);
            btn.prop('disabled', false).html('<i class="fas fa-magic"></i> Generate Character');
        }
    }

    private _renderCharacterResult(html: any): void {
        const container = html.find('#char-result');
        if (!this.characterData) { container.html(''); return; }

        let warningsHTML = '';
        if (this.validationErrors.length > 0) {
            warningsHTML = `<div class="validation-warnings"><strong>Warnings:</strong><ul>${
                this.validationErrors.map(e => `<li>${escapeHtml(`${e.field}: ${e.message}`)}</li>`).join('')
            }</ul></div>`;
        }

        const { portrait } = this.characterData;
        const portraitHTML = portrait
            ? `<img class="portrait-preview" alt="" src="data:${escapeHtml(portrait.mimeType)};base64,${escapeHtml(portrait.image)}">` : '';

        const items = this.characterData.items ?? [];
        const itemsHTML = items.length
            ? `<details class="hint"><summary>${items.length} items</summary>${escapeHtml(items.map(i => i.name).join(', '))}</details>` : '';

        container.html(`
            <div class="result-card">
                <h4><i class="fas fa-user"></i> ${escapeHtml(this.characterData.actor?.name ?? 'Character')}</h4>
                ${portraitHTML}
                ${itemsHTML}
                ${warningsHTML}
                <div class="btn-row">
                    <button type="button" class="btn btn-success btn-block" data-action="create-character">
                        <i class="fas fa-user-plus"></i> Create in Foundry
                    </button>
                    <button type="button" class="btn" data-action="export-json">
                        <i class="fas fa-download"></i> JSON
                    </button>
                </div>
            </div>
        `);
    }

    private async _onCreateCharacter(): Promise<void> {
        if (!this.characterData) return ui.notifications.warn('Generate a character first.');
        try {
            const { blueprintGenerator, skillRegistry } = game.aiGM;
            const type = this.characterData.actor?.type || this.selectedActorType;
            const { actor, issues } = await importActor(
                this.characterData, type, blueprintGenerator.schemaExtractor, skillRegistry?.getFieldAliases());

            ui.notifications.info(`Created: ${actor.name}`);
            if (issues.length) {
                ui.notifications.warn(`${issues.length} generated value(s) did not fit this system and were left out. See the console (F12).`);
            }
            actor.sheet.render(true);
            this.characterData = null;
            this.ctx.render(false);
        } catch (e: any) {
            console.error('[AI-GM GeneratePanel] Create character failed:', e);
            ui.notifications.error(`Create failed: ${e.message}`);
        }
    }

    private _buildImplicitReferenceCharacter(): any | null {
        const actors = (Array.from(game.actors ?? []) as any[])
            .filter((actor: any) => actor?.type === this.selectedActorType
                && game.aiGM.blueprintGenerator.schemaExtractor.isTrusted('Actor', actor))
            .sort((a: any, b: any) => {
                const itemDiff = (b?.items?.size ?? 0) - (a?.items?.size ?? 0);
                if (itemDiff !== 0) return itemDiff;
                return Object.keys(b?.system ?? {}).length - Object.keys(a?.system ?? {}).length;
            });

        const candidate: any = actors.find((actor: any) => (actor?.items?.size ?? 0) > 0 || Object.keys(actor?.system ?? {}).length > 10);
        if (!candidate) return null;

        try {
            return {
                systemId: game.system.id,
                actorType: candidate.type,
                label: candidate.name,
                actorData: candidate.toObject(),
                items: candidate.items.map((item: any) => item.toObject()),
                capturedAt: Date.now()
            };
        } catch (e) {
            console.warn('[AI-GM GeneratePanel] Failed to build implicit reference character:', e);
            return null;
        }
    }

    private async _fetchReferenceCharacter(): Promise<any | null> {
        try {
            const res = await fetch(
                `${getServerUrl()}/gm/character/reference/${encodeURIComponent(game.system.id)}/${encodeURIComponent(this.selectedActorType)}`
            );
            if (res.ok) {
                const reference = await res.json();
                game.aiGM?.blueprintGenerator?.schemaExtractor?.addReference(reference);
                return reference;
            }
        } catch (_) { /* server unreachable */ }
        return null;
    }

    private _onExportJSON(): void {
        if (!this.characterData) return;
        navigator.clipboard.writeText(JSON.stringify({ actor: this.characterData.actor, items: this.characterData.items }, null, 2));
        ui.notifications.info('Copied to clipboard');
    }

    private _onViewBlueprint(): void {
        const selectedArr = this.selectedFields.size > 0 ? Array.from(this.selectedFields) : null;
        const blueprint = game.aiGM.blueprintGenerator.generateAIBlueprint(this.selectedActorType, selectedArr);
        new Dialog({
            title: `Blueprint: ${this.selectedActorType}`,
            content: `<pre style="max-height:400px;overflow:auto;font-size:0.8rem;">${JSON.stringify(blueprint, null, 2)}</pre>`,
            buttons: {
                copy: {
                    label: 'Copy',
                    callback: () => {
                        navigator.clipboard.writeText(JSON.stringify(blueprint, null, 2));
                        ui.notifications.info('Copied');
                    }
                },
                close: { label: 'Close' }
            }
        }).render(true);
    }

    /* ================================================================== */
    /*  Items section                                                       */
    /* ================================================================== */

    private async _onGenerateItems(_ev: any): Promise<void> {
        const html = this.ctx.element;
        const prompt: string = html.find('#gm-item-prompt').val()?.trim();
        const packId: string = html.find('#gm-item-pack').val();

        if (!prompt) return ui.notifications.warn('Enter an item description.');
        if (!packId) return ui.notifications.warn('Select a compendium pack.');

        const ws = game.aiGM?.wsClient;
        if (!ws?.isConnected()) return ui.notifications.error('WebSocket not connected.');

        const requestId = `${ws.getSessionId()}-${Date.now()}`;
        const ext = game.aiGM?.blueprintGenerator?.schemaExtractor;
        const validItemTypes = ext?.getItemTypes() ?? [];
        ws.generateItems(prompt, { packId, requestId, validItemTypes });
        ui.notifications.info('Item generation sent…');
    }
}
