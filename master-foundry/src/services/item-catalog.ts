/**
 * The ready-made items (skills, spells, weapons...) that the world's compendia offer for a character, so that the AI
 * chooses among them instead of making up its own.
 */

import type { CatalogField, ExampleItem, ItemCatalog, ItemList } from '../types/index.js';
import type { SchemaExtractor } from '../schema/schema-extractor.js';
import { normalizeKey } from '../schema/system-data-builder.js';

/** With fewer entries than this, a type only has samples: nothing to choose from. */
const MIN_ENTRIES = 5;
const MAX_ENTRIES_PER_TYPE = 500;
/** Values listed for every entry (a skill's base, a spell's level...). */
const MAX_VALUES_PER_ENTRY = 3;
const MAX_EXAMPLES = 5;
const MAX_EXAMPLE_ITEMS = 100;

interface Source {
    title: string;
    entries: Array<{ uuid: string; name: string; type: string; system?: any }>;
}

export async function buildItemCatalog(actorType: string, reference: any | null, extractor: SchemaExtractor): Promise<ItemCatalog | null> {
    const fields = new Map(extractor.getItemTypes().map(type => [type, numericFields(extractor, type)]));
    const sources = await readSources([...new Set([...fields.values()].flat().map(field => field.path))], extractor);
    const labels = extractor.getItemTypeLabels();
    const example = reference?.items?.length ? reference.items : await shippedExample(actorType);
    const lists: ItemList[] = [];

    for (const [type, typeFields] of fields) {
        const samples = example.filter((item: any) => item?.type === type);
        const seen = new Set<string>();
        const found = sources.map(source => ({
            title: source.title,
            entries: source.entries.filter(entry => {
                const key = normalizeKey(entry.name);
                if (entry.type !== type || !key || seen.has(key) || seen.size >= MAX_ENTRIES_PER_TYPE) return false;
                seen.add(key);
                return true;
            })
        }));
        if (seen.size < MIN_ENTRIES) continue;
        for (const { title, entries } of found) {
            if (entries.length) lists.push(describeList(type, labels[type], title, entries, typeFields, samples));
        }
    }
    if (!lists.length) return null;

    const types = new Set(lists.map(list => list.type));
    return { lists, example: describeExample(example.filter((item: any) => types.has(item?.type)), fields) };
}

function numericFields(extractor: SchemaExtractor, type: string): CatalogField[] {
    return extractor.extractItemType(type).fields
        .filter(field => field.type === 'number' || field.type === 'any')
        .map(field => ({ path: field.path, label: field.label }));
}

async function readSources(paths: string[], extractor: SchemaExtractor): Promise<Source[]> {
    const world = (Array.from(game.items ?? []) as any[]).filter(item => extractor.isTrusted('Item', item));
    const sources: Source[] = [{
        title: game.world?.title ?? 'World',
        entries: world.map(item => ({ uuid: item.uuid, name: item.name, type: item.type, system: item.toObject().system }))
    }];
    for (const pack of packs('Item')) {
        try {
            sources.push({ title: pack.title, entries: Array.from(await pack.getIndex({ fields: paths })) });
        } catch (e) {
            console.warn(`[AI-GM] Could not read the compendium "${pack.title}":`, e);
        }
    }
    return sources;
}

const packs = (documentName: string): any[] =>
    (Array.from(game.packs ?? []) as any[]).filter(pack => pack.documentName === documentName && pack.visible !== false);

/**
 * What tells entries apart (a skill's base, a spell's level...) is part of each item: it is shown, not changed. The
 * fields where all the entries are equal are the ones left for the character, unless there are none.
 * A field with a value here that is always empty in an existing character is one that the game works out by itself.
 */
function describeList(type: string, label: string, source: string, entries: Source['entries'], fields: CatalogField[], samples: any[]): ItemList {
    const varies = (path: string): boolean => new Set(entries.map(entry => JSON.stringify(valueAt(entry, path)))).size > 1;
    const own = fields.filter(field => varies(field.path));
    const workedOut = (field: CatalogField): boolean =>
        field.value !== null && samples.length > 0 && samples.every(item => valueAt(item, field.path) === null);
    const shared = fields.filter(field => !own.includes(field))
        .map(field => ({ ...field, value: valueAt(entries[0], field.path) }))
        .filter(field => !workedOut(field));
    return {
        type,
        label,
        source,
        fields: shared.length ? shared : own,
        entries: entries.map(entry => ({ uuid: entry.uuid, name: entry.name, values: valuesOf(entry, own.slice(0, MAX_VALUES_PER_ENTRY)) }))
    };
}

/** An actor of this type that comes with the system shows which items its characters have. */
async function shippedExample(actorType: string): Promise<any[]> {
    let best: any[] = [];
    let read = 0;
    for (const pack of packs('Actor')) {
        try {
            for (const entry of Array.from(await pack.getIndex()) as any[]) {
                if (entry.type !== actorType || read >= MAX_EXAMPLES) continue;
                read++;
                const items = (await pack.getDocument(entry._id))?.toObject().items ?? [];
                if (items.length > best.length) best = items;
            }
        } catch (e) {
            console.warn(`[AI-GM] Could not read the compendium "${pack.title}":`, e);
        }
    }
    return best;
}

function describeExample(items: any[], fields: Map<string, CatalogField[]>): ExampleItem[] {
    return items.slice(0, MAX_EXAMPLE_ITEMS)
        .map(item => ({ type: item.type, name: item.name, values: valuesOf(item, fields.get(item.type) ?? []) }));
}

function valuesOf(item: any, fields: CatalogField[]): Record<string, any> {
    return Object.fromEntries(fields
        .map(field => [field.path.replace(/^system\./, ''), valueAt(item, field.path)])
        .filter(([, value]) => value !== null && value !== ''));
}

function valueAt(item: any, path: string): any {
    const value = path.split('.').reduce((current, key) => current?.[key], item);
    return value === undefined || typeof value === 'object' ? null : value;
}
