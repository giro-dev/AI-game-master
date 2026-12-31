/**
 * Reads what can be filled in for a document type of the active game system.
 *
 * Foundry 14 systems describe their data in one of two ways, and both end up as the same flat list:
 *  - a DataModel in `CONFIG.<Document>.dataModels[type]`, made of DataField instances;
 *  - a `template.json`, which Foundry exposes as plain default values in `game.model.<Document>[type]`.
 *
 * What neither can tell (values that start as null, free-form objects) is completed with an example document.
 */

import type { FieldDefinition } from '../types/index.js';

export type DocumentName = 'Actor' | 'Item';

export interface SchemaLeaf {
    definition: FieldDefinition;
    /** The DataField that validates the value; null for template.json systems. */
    field: any | null;
}

export interface TypeSchema {
    /** The system's DataModel class; null for template.json systems. */
    model: any | null;
    /** Default system data of a new document. */
    initial: Record<string, any>;
    leaves: SchemaLeaf[];
}

const MAX_CHOICES = 100;
const MAX_DEFAULT_LENGTH = 200;
/** Longest text for a field whose type is unknown: those hold numbers, dice or a word or two. */
export const MAX_SHORT_TEXT = 60;
const LABEL_KEYS = ['label', 'short', 'abbr', 'abbreviation'];

export const isObject = (value: any): value is Record<string, any> =>
    value !== null && typeof value === 'object' && !Array.isArray(value);

export function readTypeSchema(documentName: DocumentName, type: string, example?: Record<string, any>): TypeSchema {
    const model = CONFIG[documentName]?.dataModels?.[type] ?? null;
    const leaves: SchemaLeaf[] = [];
    if (model) {
        const initial = model.schema.getInitialValue({}) ?? {};
        walkFields(model.schema.fields, 'system', initial, example, '', leaves);
        return { model, initial, leaves };
    }
    const initial = foundry.utils.deepClone(game.model?.[documentName]?.[type] ?? {}) as Record<string, any>;
    walkObject(initial, 'system', example, '', leaves);
    return { model, initial, leaves };
}

/* ── DataModel systems ── */

function walkFields(fields: Record<string, any>, path: string, initial: any, example: any, label: string, out: SchemaLeaf[]): void {
    const own = ownLabel(initial) || label;
    for (const [key, field] of Object.entries(fields)) {
        if (isFixed(key, initial)) continue;
        walkField(field, key, `${path}.${key}`, initial?.[key], example?.[key], own, out);
    }
}

function walkField(field: any, key: string, path: string, initial: any, example: any, parentLabel: string, out: SchemaLeaf[]): void {
    const F = (foundry as any).data.fields;
    if (field.persisted === false || field.readonly) return;

    const label = field.label ? localize(field.label) : childLabel(parentLabel, key, path);

    // Subclasses of these (FormulaField, SourceField, HTMLField...) keep the behaviour of their parent.
    if (field instanceof F.SchemaField) {
        walkFields(field.fields, path, initial, example, field.label ? label : '', out);
    } else if (field instanceof F.ObjectField) {
        walkDynamicObject(field, path, initial, example, out);
    } else {
        const type = fieldType(field);
        if (!type) return;
        const definition: FieldDefinition = { path, type, label, required: !!field.required };
        const valueField = type === 'array' ? field.element : field;
        if (type === 'array') definition.element = describeField(field.element);
        const choices = choiceKeys(valueField);
        if (choices) definition.choices = choices;
        if (type === 'number') {
            if (Number.isFinite(field.min)) definition.min = field.min;
            else if (field.positive) definition.min = field.integer ? 1 : 0;
            if (Number.isFinite(field.max)) definition.max = field.max;
            if (field.integer) definition.integer = true;
        }
        setDefault(definition, initial);
        out.push({ definition, field });
    }
}

/**
 * Objects whose keys are not in the schema. Systems either declare the element (`element` in Foundry's
 * TypedObjectField, `model` in the mapping fields many systems define) or leave the content free.
 */
function walkDynamicObject(field: any, path: string, initial: any, example: any, out: SchemaLeaf[]): void {
    const F = (foundry as any).data.fields;
    const element = [field.element, field.model].find(f => f instanceof F.DataField);
    const keys = new Set([...Object.keys(isObject(initial) ? initial : {}), ...Object.keys(isObject(example) ? example : {})]);
    for (const key of keys) {
        if (isGeneratedId(key)) continue;
        const childPath = `${path}.${key}`;
        if (element) {
            const first = out.length;
            walkField(element, key, childPath, initial?.[key] ?? element.getInitialValue({}), example?.[key], '', out);
            // Every entry shares the labels of the element: the key is what tells them apart.
            for (const { definition } of out.slice(first)) definition.label = `${key} – ${definition.label}`;
        }
        else walkValue(initial?.[key], key, childPath, example?.[key], '', out);
    }
}

/** Kind of value a leaf holds, or null when the AI cannot provide it (document ids, file paths, code...). */
function fieldType(field: any): string | null {
    const F = (foundry as any).data.fields;
    const unsupported = ['DocumentIdField', 'DocumentUUIDField', 'FilePathField', 'JSONField', 'JavaScriptField', 'ColorField'];
    if (unsupported.some(name => F[name] && field instanceof F[name])) return null;
    if (field instanceof F.NumberField) return 'number';
    if (field instanceof F.BooleanField) return 'boolean';
    if (field instanceof F.HTMLField) return 'html';
    if (field instanceof F.StringField) return 'string';
    if (field instanceof F.ArrayField && !(field instanceof F.EmbeddedCollectionField) && describeField(field.element)) return 'array';
    return null;
}

/** Compact description of an array element: a type name, or an object of them. */
function describeField(field: any): any {
    const F = (foundry as any).data.fields;
    if (!(field instanceof F.DataField)) return null;
    if (field instanceof F.SchemaField) {
        const entries = Object.entries(field.fields)
            .map(([key, child]) => [key, describeField(child)])
            .filter(([, description]) => description);
        return entries.length ? Object.fromEntries(entries) : null;
    }
    const type = fieldType(field);
    return type === 'array' ? [describeField(field.element)] : type;
}

export function choiceEntries(field: any): Array<[any, string]> {
    let choices = field?.choices;
    try {
        if (typeof choices === 'function') choices = choices.call(field);
    } catch {
        return [];
    }
    if (Array.isArray(choices)) return choices.map(c => [c, String(c)]);
    if (!isObject(choices)) return [];
    return Object.entries(choices).map(([key, value]) => {
        const text = typeof value === 'string' ? value : (value as any)?.label;
        return [key, typeof text === 'string' ? localize(text) : key];
    });
}

function choiceKeys(field: any): any[] | undefined {
    const entries = choiceEntries(field);
    return entries.length && entries.length <= MAX_CHOICES ? entries.map(([key]) => key) : undefined;
}

/* ── template.json systems ── */

function walkObject(value: Record<string, any>, path: string, example: any, label: string, out: SchemaLeaf[]): void {
    const own = ownLabel(value) || label;
    // An empty object is a placeholder that the system fills in at runtime: only an example knows its keys.
    const keys = Object.keys(value).length ? Object.keys(value) : Object.keys(isObject(example) ? example : {});
    for (const key of keys) {
        if (isFixed(key, value) || isGeneratedId(key)) continue;
        walkValue(value[key], key, `${path}.${key}`, example?.[key], own, out);
    }
}

function walkValue(value: any, key: string, path: string, example: any, parentLabel: string, out: SchemaLeaf[]): void {
    const known = value ?? example;
    if (isObject(known)) {
        walkObject(isObject(value) ? value : {}, path, example, '', out);
        return;
    }
    const label = childLabel(parentLabel, key, path);
    if (Array.isArray(known)) {
        // A list that comes filled in is the system's own data (rates, levels...), not the character's.
        if (Array.isArray(value) && value.length) return;
        // An empty one says nothing about its entries. Sheets break on entries of the wrong shape, so it is only
        // asked for when an example shows structured ones; plain texts may just be someone's mistake.
        const sample = Array.isArray(example) ? example[0] : undefined;
        const element = isObject(sample) ? describeValue(sample) : null;
        if (element) out.push({ definition: { path, type: 'array', label, element }, field: null });
        return;
    }
    const type = value === null || value === undefined ? learnedType(example) : describeValue(value);
    const definition: FieldDefinition = { path, type: type ?? 'any', label };
    setDefault(definition, value);
    out.push({ definition, field: null });
}

/** Type of a field that starts out empty. Sheets often store numbers as text, so "50" counts as a number. */
function learnedType(example: any): string | null {
    if (typeof example !== 'string') return describeValue(example);
    if (example === '') return null;
    if (/^[+-]?\d+([.,]\d+)?$/.test(example.trim())) return 'number';
    return example.length > MAX_SHORT_TEXT ? null : 'string';
}

function describeValue(value: any): any {
    if (Array.isArray(value)) return value.length ? [describeValue(value[0])] : null;
    if (isObject(value)) {
        const entries = Object.entries(value).map(([key, child]) => [key, describeValue(child) ?? 'any']);
        return entries.length ? Object.fromEntries(entries) : null;
    }
    return ['number', 'boolean', 'string'].includes(typeof value) ? typeof value : null;
}

/* ── Shared helpers ── */

/** Data that belongs to the system and not to the character: translated labels and lower bounds. */
function isFixed(key: string, siblings: any): boolean {
    const value = siblings?.[key];
    if (key === 'min' && siblings && 'value' in siblings) return true;
    if (typeof value !== 'string' || !value) return false;
    // "decimalLeft" and the like are options in the system's code; other values would not be understood.
    if (/^[a-z]+([A-Z][a-z\d]*)+$/.test(value)) return true;
    return LABEL_KEYS.includes(key) || (/\S\.\S/.test(value) && !!game.i18n?.has?.(value));
}

/** Random document ids used as keys carry no meaning for another character. */
const isGeneratedId = (key: string): boolean => /^[A-Za-z0-9]{16}$/.test(key) && /\d/.test(key) && /[A-Z]/.test(key);

function ownLabel(values: any): string {
    const label = isObject(values) ? values.label : null;
    return typeof label === 'string' && label ? localize(label) : '';
}

function childLabel(parentLabel: string, key: string, path: string): string {
    if (key === 'value') return parentLabel || humanize(path.split('.').slice(-2)[0]);
    return parentLabel ? `${parentLabel} – ${humanize(key)}` : humanize(key);
}

function setDefault(definition: FieldDefinition, value: any): void {
    if (value === undefined || value === null || value === '') return;
    if (typeof value === 'object' || String(value).length > MAX_DEFAULT_LENGTH) return;
    definition.default = value;
}

function localize(text: string): string {
    return game.i18n?.localize?.(text) || text;
}

function humanize(key: string): string {
    return key
        .replace(/([a-z\d])([A-Z])/g, '$1 $2')
        .replace(/_/g, ' ')
        .replace(/^./, c => c.toUpperCase())
        .trim();
}
