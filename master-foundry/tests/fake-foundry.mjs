/** The few parts of Foundry 14 that reading and validating a system's schema needs. */

class DataField {
    constructor(options = {}) { Object.assign(this, { required: false, nullable: false, persisted: true, readonly: false }, options); }
    getInitialValue() { return typeof this.initial === 'function' ? this.initial() : structuredClone(this.initial); }
    clean(value) { return value; }
    validate(value) { try { this.check(value); } catch (e) { return e; } }
    check() {}
}
class SchemaField extends DataField {
    constructor(fields, options) { super(options); this.fields = fields; }
    getInitialValue() { return Object.fromEntries(Object.entries(this.fields).map(([k, f]) => [k, f.getInitialValue()])); }
}
class NumberField extends DataField {
    check(v) {
        if (typeof v !== 'number') throw new Error('must be a number');
        if (v < this.min || v > this.max) throw new Error('out of bounds');
        if (this.choices && !this.choices.includes(v)) throw new Error('not a valid choice');
    }
}
class BooleanField extends DataField {}
class StringField extends DataField {
    check(v) { if (typeof v !== 'string') throw new Error('must be a string'); }
}
class HTMLField extends StringField {}
class FilePathField extends StringField {}
class DocumentIdField extends StringField {}
class DocumentUUIDField extends StringField {}
class JSONField extends StringField {}
class JavaScriptField extends StringField {}
class ColorField extends StringField {}
class ObjectField extends DataField {}
class ArrayField extends DataField {
    constructor(element, options) { super({ initial: [], ...options }); this.element = element; }
}
class SetField extends ArrayField {}
class EmbeddedCollectionField extends ArrayField {}

export const fields = {
    DataField, SchemaField, NumberField, BooleanField, StringField, HTMLField, FilePathField, DocumentIdField, DocumentUUIDField,
    JSONField, JavaScriptField, ColorField, ObjectField, ArrayField, SetField, EmbeddedCollectionField,
};

export const dataModel = (schemaFields, validateJoint = () => {}) =>
    ({ schema: new SchemaField(schemaFields), cleanData: data => data, validateJoint });

/** @param system templates (template.json), models (DataModel) and translations of a made-up game system */
export function installSystem({ template = {}, models = {}, translations = {}, actors = [] }) {
    const types = name => ['base', ...Object.keys(template[name] ?? {}), ...Object.keys(models[name] ?? {})];
    globalThis.foundry = { data: { fields }, utils: { deepClone: structuredClone } };
    globalThis.CONFIG = { Actor: { dataModels: models.Actor ?? {} }, Item: { dataModels: models.Item ?? {} } };
    globalThis.game = {
        system: { id: 'test', version: '1' },
        model: template,
        documentTypes: { Actor: types('Actor'), Item: types('Item') },
        i18n: { localize: key => translations[key] ?? key, has: key => key in translations },
        actors,
    };
}
