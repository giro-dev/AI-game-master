/**
 * GenerateApplication — Standalone popup for Character & Item generation.
 *
 * Wraps GeneratePanel in a dedicated Foundry Application window with its
 * own template, id and title — no shared tab container needed.
 */

import { GeneratePanel } from './generate-panel.js';
import { wireSubtabs } from './panel-utils.js';
import type { PanelContext } from './panel-utils.js';

export class GenerateApplication extends Application {

    private readonly _panel: GeneratePanel;

    constructor(options: any = {}) {
        super(options);
        // eslint-disable-next-line @typescript-eslint/no-this-alias
        const self = this;
        const ctx: PanelContext = {
            get element() { return self.element; },
            render: (force = false) => self.render(force),
            getLastRoll: () => (game as any).aiGM?.featuresApp?.getLastAdventureRoll?.() ?? null,
            getSelectedActorType: () => self._panel?.getSelectedActorType?.() ?? 'character',
            getAdventureSessionId: () => (game as any).aiGM?.featuresApp?.getAdventureSessionId?.() ?? null,
        };
        this._panel = new GeneratePanel(ctx);
    }

    static get defaultOptions(): any {
        return foundry.utils.mergeObject(super.defaultOptions, {
            id: 'ai-gm-generate',
            title: 'AI GM: Generator',
            template: 'modules/ai-gm/templates/generate-panel.hbs',
            width: 680,
            height: 620,
            resizable: true,
            classes: ['ai-gm-panel-window'],
        });
    }

    /** Expose selected actor type for cross-panel context. */
    getSelectedActorType(): string {
        return this._panel.getSelectedActorType();
    }

    async getData(_options: any = {}): Promise<any> {
        try {
            return await this._panel.getData();
        } catch (e) {
            console.warn('[AI-GM] GenerateApplication.getData failed:', e);
            return {};
        }
    }

    activateListeners(html: any): void {
        super.activateListeners(html);
        this._panel.activateListeners(html);
        wireSubtabs(html);
    }
}

