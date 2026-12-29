/** SceneApplication — Standalone popup for scene generation. GM only. */

import { ScenePanel } from './scene-panel.js';

export class SceneApplication extends Application {

    private readonly _panel: ScenePanel;

    constructor(options: any = {}) {
        super(options);
        // eslint-disable-next-line @typescript-eslint/no-this-alias
        const self = this;
        this._panel = new ScenePanel({
            get element() { return self.element; },
            render: (force = false) => { self.render(force); },
        });
    }

    static get defaultOptions(): any {
        return foundry.utils.mergeObject(super.defaultOptions, {
            id: 'ai-gm-scenes',
            title: 'AI GM: Scene Studio',
            template: 'modules/ai-gm/templates/scene-panel.hbs',
            width: 760,
            height: 820,
            resizable: true,
            classes: ['ai-gm-panel-window'],
        });
    }

    async getData(_options: any = {}): Promise<any> {
        return this._panel.getData();
    }

    activateListeners(html: any): void {
        super.activateListeners(html);
        this._panel.activateListeners(html);
    }
}
