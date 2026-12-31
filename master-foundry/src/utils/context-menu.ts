/** Actor directory context-menu entries. */

export interface ActorMenuEntry {
    label: string;
    icon: string;
    visible: (actor: any) => boolean;
    onClick: (actor: any) => void | Promise<void>;
}

const actorFromRow = (row: HTMLElement): any => game.actors.get(row.dataset.entryId);

export function registerActorContextEntries(entries: ActorMenuEntry[]): void {
    Hooks.on('getActorContextOptions', (app: any, options: any[]): void => {
        // This hook also fires for Actor compendiums; these actions are for world actors.
        if (app?.collection && app.collection !== game.actors) return;
        options.push(...entries.map(entry => ({
            label: entry.label,
            icon: entry.icon,
            visible: (row: HTMLElement): boolean => {
                const actor = actorFromRow(row);
                return !!actor && entry.visible(actor);
            },
            onClick: (_event: Event, row: HTMLElement): void => {
                const actor = actorFromRow(row);
                if (actor) void entry.onClick(actor);
            },
        })));
    });
}
