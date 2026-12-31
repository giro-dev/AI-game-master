/** What the active game system offers: its actor and item types, and the fields of each one. */

import type { ActorSchema, FieldDefinition } from '../types/index.js';
import type { SystemSkillRegistry } from '../skills/system-skill.js';
import { MODULE_ID } from '../settings.js';
import { isObject, readTypeSchema, type DocumentName, type TypeSchema } from './field-reader.js';

interface ItemSchemaResult {
    systemId: string;
    systemVersion: string;
    itemTypes: Record<string, FieldDefinition[]>;
    timestamp: number;
}

/** Documents looked at to complete what the schema leaves open. */
const MAX_EXAMPLES = 5;

export class SchemaExtractor {
    public readonly systemId: string = game.system.id;
    public readonly systemVersion: string = game.system.version;

    private skillRegistry: SystemSkillRegistry | null = null;
    /** System data of reference characters, keyed by `Document.type`. */
    private readonly references = new Map<string, Record<string, any>>();

    /** Attach a skill registry for per-system overrides. */
    setSkillRegistry(registry: SystemSkillRegistry): void {
        this.skillRegistry = registry;
    }

    /** Learn from a reference character, which may come from another world. */
    addReference(reference: { actorType?: string; actorData?: any; items?: any[] } | null): void {
        if (reference?.actorType && isObject(reference.actorData?.system)) {
            this.references.set(`Actor.${reference.actorType}`, reference.actorData.system);
        }
        for (const item of reference?.items ?? []) {
            if (item?.type && isObject(item.system)) this.references.set(`Item.${item.type}`, item.system);
        }
    }

    getActorTypes(): string[] {
        return this.types('Actor', this.skillRegistry?.getExtraActorTypes());
    }

    getItemTypes(): string[] {
        return this.types('Item', this.skillRegistry?.getExtraItemTypes());
    }

    getActorTypeLabels(): Record<string, string> {
        return this.labels('Actor', this.getActorTypes());
    }

    getItemTypeLabels(): Record<string, string> {
        return this.labels('Item', this.getItemTypes());
    }

    /** The type to offer first: `character` where it exists, otherwise the system's first one. */
    getDefaultActorType(): string {
        const types = this.getActorTypes();
        return types.includes('character') ? 'character' : types[0] ?? '';
    }

    extractActorType(actorType: string): ActorSchema {
        return { type: actorType, fields: this.fields('Actor', actorType) };
    }

    extractItemType(itemType: string): { fields: FieldDefinition[] } {
        return { fields: this.fields('Item', itemType) };
    }

    extractItemSchemas(): ItemSchemaResult {
        return {
            systemId: this.systemId,
            systemVersion: this.systemVersion,
            itemTypes: Object.fromEntries(this.getItemTypes().map(type => [type, this.fields('Item', type)])),
            timestamp: Date.now()
        };
    }

    /** Fields of a type together with what is needed to validate them. */
    getTypeSchema(documentName: DocumentName, type: string): TypeSchema {
        const schema = readTypeSchema(documentName, type, this.example(documentName, type));
        if (!this.skillRegistry) return schema;

        const overrides = documentName === 'Actor'
            ? this.skillRegistry.getMergedActorOverrides(type)
            : this.skillRegistry.getMergedItemOverrides(type);
        const dataFields = new Map(schema.leaves.map(leaf => [leaf.definition.path, leaf.field]));
        const definitions = this.skillRegistry.applyFieldOverrides(schema.leaves.map(leaf => leaf.definition), overrides);
        return { ...schema, leaves: definitions.map(definition => ({ definition, field: dataFields.get(definition.path) ?? null })) };
    }

    private fields(documentName: DocumentName, type: string): FieldDefinition[] {
        try {
            return this.getTypeSchema(documentName, type).leaves.map(leaf => leaf.definition);
        } catch (e) {
            console.warn(`[AI-GM] Could not read the schema of ${documentName} "${type}":`, e);
            return [];
        }
    }

    private types(documentName: DocumentName, extra: string[] = []): string[] {
        // `base` is Foundry's own placeholder; documents of that type cannot be created by hand.
        const declared = (game.documentTypes?.[documentName] ?? []).filter((type: string) => type !== 'base');
        return [...new Set<string>([...declared, ...extra])];
    }

    private labels(documentName: DocumentName, types: string[]): Record<string, string> {
        return Object.fromEntries(types.map(type => {
            const key = CONFIG[documentName]?.typeLabels?.[type] ?? `TYPES.${documentName}.${type}`;
            const label = game.i18n?.localize(key);
            return [type, label && label !== key ? label : type.charAt(0).toUpperCase() + type.slice(1)];
        }));
    }

    /**
     * Whether a document shows how the system stores its data. Generated ones do not: learning from them would
     * repeat their mistakes. The ones from before they were marked are recognised by keys foreign to the template.
     */
    isTrusted(documentName: DocumentName, document: any): boolean {
        if (document.flags?.[MODULE_ID]?.generated) return false;
        if (document.parent && !this.isTrusted('Actor', document.parent)) return false;
        const template = game.model?.[documentName]?.[document.type];
        if (CONFIG[documentName]?.dataModels?.[document.type] || !template || !Object.keys(template).length) return true;
        return Object.keys(document.toObject().system ?? {}).every(key => key in template);
    }

    private example(documentName: DocumentName, type: string): Record<string, any> | undefined {
        const found: any[] = [];
        const collect = (documents: Iterable<any>): void => {
            for (const document of documents) {
                if (found.length >= MAX_EXAMPLES) return;
                if (document.type === type && this.isTrusted(documentName, document)) found.push(document.toObject().system);
            }
        };
        const reference = this.references.get(`${documentName}.${type}`);
        if (reference) found.push(reference);
        if (documentName === 'Actor') collect(game.actors ?? []);
        else {
            collect(game.items ?? []);
            for (const actor of game.actors ?? []) collect(actor.items ?? []);
        }
        return found.length ? found.reduce((merged, next) => complete(merged, next)) : undefined;
    }
}

/** Fills the gaps of an example (missing keys, nulls and empty arrays) with another one. */
function complete(target: any, source: any): any {
    if (isObject(target) && isObject(source)) {
        const result: Record<string, any> = { ...target };
        for (const [key, value] of Object.entries(source)) result[key] = complete(target[key], value);
        return result;
    }
    const empty = target === null || target === undefined || (Array.isArray(target) && !target.length);
    return empty ? source : target;
}
