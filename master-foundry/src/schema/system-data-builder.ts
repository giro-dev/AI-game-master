/**
 * Turns the system data proposed by the AI into data that Foundry accepts.
 *
 * Every value is matched to a known field, converted to its type and checked with the system's own DataField.
 * One wrong value is left out and reported; it never costs the whole document.
 */

import type { FieldDefinition } from '../types/index.js';
import { choiceEntries, isObject, MAX_SHORT_TEXT, type SchemaLeaf, type TypeSchema } from './field-reader.js';

export interface BuiltSystemData {
    /** Only what the AI provided; Foundry fills in the defaults of the rest. */
    system: Record<string, any>;
    /** Values left out, with the reason. */
    issues: string[];
}

export const normalizeKey = (text: any): string =>
    String(text ?? '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/[^\p{L}\p{N}]/gu, '');

export function buildSystemData(schema: TypeSchema, proposed: any, aliases: Record<string, string> = {}): BuiltSystemData {
    const issues: string[] = [];
    if (!isObject(proposed)) return { system: {}, issues };

    const source = expand(proposed, aliases);
    const values = new Map<string, any>();
    for (const leaf of schema.leaves) {
        const parts = leaf.definition.path.split('.').slice(1);
        const raw = find(source, parts);
        if (raw === undefined || raw === null) continue;
        try {
            const value = convert(raw, leaf);
            if (value !== undefined) values.set(parts.join('.'), value);
        } catch (e: any) {
            issues.push(`${leaf.definition.label} (${leaf.definition.path}): ${e?.message ?? e}`);
        }
    }
    const known = new Set(schema.leaves.map(leaf => normalizeKey(leaf.definition.path.split('.')[1])));
    for (const key of Object.keys(source)) {
        if (!known.has(normalizeKey(key))) issues.push(`system.${key}: this system has no such field`);
    }
    limitToSiblings(values, schema.initial);
    return { system: jointlyValid(schema.model, values, issues), issues };
}

/* ── Matching ── */

function expand(proposed: Record<string, any>, aliases: Record<string, string>): Record<string, any> {
    const result: Record<string, any> = {};
    for (const [key, value] of Object.entries(proposed)) {
        const path = (aliases[key] ?? key).replace(/^system\./, '');
        setPath(result, path, value);
    }
    return result;
}

/** Follows a path, forgiving case and accents, and a plain value where the field is its `value`. */
function find(source: any, parts: string[]): any {
    let current = source;
    for (let i = 0; i < parts.length; i++) {
        if (!isObject(current)) {
            const onlyValueLeft = i === parts.length - 1 && parts[i] === 'value';
            return onlyValueLeft ? current : undefined;
        }
        const wanted = parts[i];
        const key = wanted in current ? wanted : Object.keys(current).find(k => normalizeKey(k) === normalizeKey(wanted));
        if (key === undefined) return undefined;
        current = current[key];
    }
    return current;
}

function setPath(target: Record<string, any>, path: string, value: any): void {
    const parts = path.split('.');
    if (parts.some(p => p === '__proto__')) return;
    const last = parts.pop()!;
    let current = target;
    for (const part of parts) {
        if (!isObject(current[part])) current[part] = {};
        current = current[part];
    }
    current[last] = isObject(value) && isObject(current[last]) ? { ...current[last], ...value } : value;
}

/* ── Conversion ── */

function convert(raw: any, { definition, field }: SchemaLeaf): any {
    if (isObject(raw) && 'value' in raw && definition.type !== 'array') raw = raw.value;
    if (raw === null || raw === undefined) return undefined;

    const value = toType(raw, definition, field);
    if (value === undefined || !field) return value;

    if (Array.isArray(value)) return validElements(value, field);
    return checked(value, field);
}

function checked(value: any, field: any): any {
    const clean = field.clean(value);
    const failure = field.validate(clean);
    if (failure) throw failure;
    return clean;
}

function validElements(values: any[], field: any): any[] {
    const valid = values.filter(value => {
        try {
            checked(foundry.utils.deepClone(value), field.element);
            return true;
        } catch {
            return false;
        }
    });
    if (values.length && !valid.length) throw new Error('no valid elements');
    return checked(valid, field);
}

function toType(raw: any, definition: FieldDefinition, field: any): any {
    switch (definition.type) {
        case 'number': return toNumber(raw, definition);
        case 'boolean': return toBoolean(raw);
        case 'array': return toArray(raw, definition, field);
        case 'any':
            return typeof raw === 'object' || String(raw).length > MAX_SHORT_TEXT ? fail(raw, 'a short value') : numericOrText(raw);
        default: return toChoice(toText(raw), definition, field);
    }
}

function toNumber(raw: any, definition: FieldDefinition): number | undefined {
    if (raw === '') return undefined;
    // "30 ft" and "75%" are numbers with a unit; "1d6" and "2-4" are not numbers.
    const match = String(raw).trim().match(/^([+-]?\d+(?:[.,]\d+)?)(?:\s.*|%)?$/);
    if (typeof raw === 'object' || typeof raw === 'boolean' || !match) return fail(raw, 'a number');
    let value = typeof raw === 'number' ? raw : Number(match[1].replace(',', '.'));
    if (definition.integer) value = Math.round(value);
    if (definition.min !== undefined) value = Math.max(definition.min, value);
    if (definition.max !== undefined) value = Math.min(definition.max, value);
    return value;
}

function toBoolean(raw: any): boolean {
    if (typeof raw === 'boolean') return raw;
    const text = String(raw).trim().toLowerCase();
    if (text === 'true' || text === '1') return true;
    if (text === 'false' || text === '0') return false;
    return fail(raw, 'true or false');
}

function toText(raw: any): string {
    if (Array.isArray(raw) && raw.every(v => typeof v !== 'object')) return raw.join(', ');
    return typeof raw === 'object' ? fail(raw, 'text') : String(raw);
}

function toArray(raw: any, definition: FieldDefinition, field: any): any[] | undefined {
    const values = Array.isArray(raw) ? raw : [raw];
    if (!values.length) return undefined;
    const entries = toEntries(values, definition, field);
    return entries.length ? entries : fail(raw, 'a list of entries like the ones this system uses');
}

function toEntries(values: any[], definition: FieldDefinition, field: any): any[] {
    if (typeof definition.element !== 'string') {
        // With a DataField, Foundry completes and checks the entries. Without one, they must have every key.
        const keys = field || !isObject(definition.element) ? [] : Object.keys(definition.element);
        return values.filter(v => typeof v === 'object' && v !== null && keys.every(key => key in v));
    }
    const element = { ...definition, type: definition.element };
    return values.flatMap(value => {
        try {
            const converted = toType(value, element, field?.element);
            return converted === undefined ? [] : [converted];
        } catch {
            return [];
        }
    });
}

/** The AI may answer with the visible name of a choice instead of its key. */
function toChoice(text: string, definition: FieldDefinition, field: any): string {
    const fromField = choiceEntries(field);
    const entries = fromField.length ? fromField : (definition.choices ?? []).map(c => [c, String(c)] as [any, string]);
    if (!entries.length || text === '') return text;
    const match = entries.find(([key]) => String(key) === text)
        ?? entries.find(([key, label]) => [key, label].some(v => normalizeKey(v) === normalizeKey(text)));
    return match ? match[0] : fail(text, 'one of the allowed choices');
}

const numericOrText = (raw: any): any =>
    typeof raw === 'string' && /^[+-]?\d+(\.\d+)?$/.test(raw.trim()) ? Number(raw) : raw;

function fail(raw: any, expected: string): never {
    throw new Error(`${JSON.stringify(raw)?.slice(0, 80)} is not ${expected}`);
}

/* ── Checks between fields ── */

/** Keeps `x.value` between `x.min` and `x.max`. A maximum of 0 means that the system has yet to work it out. */
function limitToSiblings(values: Map<string, any>, initial: Record<string, any>): void {
    for (const [path, value] of values) {
        if (typeof value !== 'number' || !path.endsWith('.value')) continue;
        const parent = path.slice(0, -'.value'.length);
        const bound = (name: string): any => values.get(`${parent}.${name}`) ?? find(initial, [...parent.split('.'), name]);
        const [min, max] = [bound('min'), bound('max')];
        if (typeof max === 'number' && max > 0 && value > max) values.set(path, max);
        else if (typeof min === 'number' && value < min) values.set(path, min);
    }
}

/** Some models also check fields against each other; then values go in one by one, leaving out the ones that clash. */
function jointlyValid(model: any, values: Map<string, any>, issues: string[]): Record<string, any> {
    const build = (entries: Iterable<[string, any]>): Record<string, any> => {
        const result = {};
        for (const [path, value] of entries) setPath(result, path, value);
        return result;
    };
    const all = build(values);
    if (!model || !jointError(model, all) || jointError(model, {})) return all;

    const accepted: Array<[string, any]> = [];
    for (const entry of values) {
        const error = jointError(model, build([...accepted, entry]));
        if (error) issues.push(`system.${entry[0]}: ${error}`);
        else accepted.push(entry);
    }
    return build(accepted);
}

function jointError(model: any, system: Record<string, any>): string | null {
    try {
        model.validateJoint(model.cleanData(foundry.utils.deepClone(system)));
        return null;
    } catch (e: any) {
        return e?.message ?? String(e);
    }
}
