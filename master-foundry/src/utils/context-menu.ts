/**
 * Actor directory context-menu entries across Foundry generations.
 *
 *  - v11/v12: hook `getActorDirectoryEntryContext`, callbacks receive jQuery.
 *  - v13:     hook `getActorContextOptions`, callbacks receive an HTMLElement.
 *  - v14+:    same hook; entry fields renamed to label / visible / onClick.
 */

export interface ActorMenuEntry {
    label: string;
    icon: string;
    visible: (actor: any) => boolean;
    onClick: (actor: any) => void | Promise<void>;
}

/** Actor behind a directory row (jQuery in v11/v12, HTMLElement in v13+). */
function actorFromRow(row: any): any {
    const el: HTMLElement | undefined = row instanceof HTMLElement ? row : row?.[0];
    const id = el?.dataset?.entryId ?? el?.dataset?.documentId;
    return id ? game.actors.get(id) : undefined;
}

/** Convert an entry to the shape the running Foundry generation expects. */
export function toContextMenuEntry(entry: ActorMenuEntry, generation: number): any {
    const isVisible = (row: any): boolean => {
        const actor = actorFromRow(row);
        return !!actor && entry.visible(actor);
    };
    const run = (row: any): void => {
        const actor = actorFromRow(row);
        if (actor) void entry.onClick(actor);
    };

    return generation >= 14
        ? { label: entry.label, icon: entry.icon, visible: isVisible, onClick: (_event: Event, row: HTMLElement) => run(row) }
        : { name: entry.label, icon: entry.icon, condition: isVisible, callback: run };
}

/** Add entries to the actor directory context menu on any supported version. */
export function registerActorContextEntries(entries: ActorMenuEntry[]): void {
    const extend = (app: any, options: any[]): void => {
        // v13+ also fires this hook for Actor compendiums; these actions are for world actors.
        if (app?.collection && app.collection !== game.actors) return;
        const generation = Number(game.release?.generation ?? 12);
        options.push(...entries.map(e => toContextMenuEntry(e, generation)));
    };
    Hooks.on('getActorDirectoryEntryContext', extend); // v11/v12
    Hooks.on('getActorContextOptions', extend);        // v13+
}
