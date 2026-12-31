import test from 'node:test';
import assert from 'node:assert/strict';
import { dataModel, fields as F, installSystem } from './fake-foundry.mjs';
import { SchemaExtractor } from '../dist/schema/schema-extractor.js';
import { buildSystemData } from '../dist/schema/system-data-builder.js';
import { importActor } from '../dist/services/actor-importer.js';

const paths = (extractor, type) => extractor.extractActorType(type).fields.map(f => f.path);
const build = (type, proposed) => buildSystemData(new SchemaExtractor().getTypeSchema('Actor', type), proposed);

const template = {
    Actor: {
        hero: {
            bio: '', stats: { str: { label: 'T.STR', value: 1, min: 0, max: 12 } }, hp: { value: 10, max: 10 },
            age: null, tags: [],
        },
    },
    Item: { skill: { rank: 0 }, gear: { notes: '' } },
};

test('template.json systems expose their fields without needing an existing actor', () => {
    installSystem({ template, translations: { 'T.STR': 'Strength' } });
    const extractor = new SchemaExtractor();
    assert.deepEqual(extractor.getActorTypes(), ['hero']);
    assert.equal(extractor.getDefaultActorType(), 'hero');
    assert.deepEqual(paths(extractor, 'hero'),
        ['system.bio', 'system.stats.str.value', 'system.stats.str.max', 'system.hp.value', 'system.hp.max', 'system.age']);
    assert.equal(extractor.extractActorType('hero').fields[1].label, 'Strength');
});

test('examples complete what a template leaves open', () => {
    const learn = (system, extra) => {
        installSystem({ template, actors: [{ type: 'hero', items: [], toObject: () => ({ system }), ...extra }] });
        return new Map(new SchemaExtractor().extractActorType('hero').fields.map(f => [f.path, f]));
    };
    const good = learn({ age: '30', tags: [{ title: 'Trait', value: 'brave' }] });
    assert.equal(good.get('system.age').type, 'number');
    assert.deepEqual(good.get('system.tags').element, { title: 'string', value: 'string' });
    assert.deepEqual(build('hero', { tags: ['brave', { title: 'a' }] }).system, {});
    assert.deepEqual(build('hero', { tags: ['brave', { title: 'a', value: 'b' }] }).system, { tags: [{ title: 'a', value: 'b' }] });

    // Nothing is learnt from plain texts, from generated characters or from ones with foreign data.
    assert.equal(learn({ tags: ['brave'] }).has('system.tags'), false);
    const tags = [{ title: 'Trait' }];
    assert.equal(learn({ tags }, { flags: { 'ai-gm': { generated: true } } }).has('system.tags'), false);
    assert.equal(learn({ tags, concept: 'x' }).has('system.tags'), false);
});

test('loose answers are converted and wrong ones are reported', () => {
    installSystem({ template });
    const { system, issues } = build('hero', {
        Bio: ['Tall', 'quiet'], stats: { STR: '99' }, hp: { value: '45 points', max: 45 }, age: { years: 3 }, biography: 'x',
    });
    assert.deepEqual(system, { bio: 'Tall, quiet', stats: { str: { value: 12 } }, hp: { value: 45, max: 45 } });
    assert.equal(issues.length, 2);
});

test('data models: subclasses, keyed objects, choices and unsupported fields', () => {
    class FormulaField extends F.StringField {}
    class MappingField extends F.ObjectField { constructor(model, options) { super(options); this.model = model; } }
    const ability = new F.SchemaField({ value: new F.NumberField({ initial: 10, min: 1, max: 20, integer: true }) });
    installSystem({ models: { Actor: { agent: dataModel({
        abilities: new MappingField(ability, { initial: { str: { value: 10 }, dex: { value: 10 } } }),
        bonus: new FormulaField({ initial: '' }),
        rank: new F.StringField({ choices: () => ({ nov: 'Novice', exp: 'Expert' }) }),
        languages: new F.SetField(new F.StringField()),
        patron: new F.DocumentIdField(),
        attacks: new F.ArrayField(new F.ObjectField()),
    }) } } });
    assert.deepEqual(paths(new SchemaExtractor(), 'agent'),
        ['system.abilities.str.value', 'system.abilities.dex.value', 'system.bonus', 'system.rank', 'system.languages']);

    const { system, issues } = build('agent', { abilities: { str: 25, dex: '14' }, bonus: 2, rank: 'expert', languages: 'Latin' });
    assert.deepEqual(system, { abilities: { str: { value: 20 }, dex: { value: 14 } }, bonus: '2', rank: 'exp', languages: ['Latin'] });
    assert.deepEqual(issues, []);
    assert.equal(build('agent', { rank: 'wizard' }).issues.length, 1);
});

test('values that clash with each other cost only the clashing one', () => {
    const check = ({ low = 0, high = 5 }) => { if (low > high) throw new Error('low above high'); };
    installSystem({ models: { Actor: { a: dataModel({ low: new F.NumberField(), high: new F.NumberField() }, check) } } });
    const { system, issues } = build('a', { low: 3, high: 1 });
    assert.deepEqual(system, { low: 3 });
    assert.equal(issues.length, 1);
});

test('the actor survives bad items, unknown types and a system that rejects its data', async () => {
    installSystem({ template });
    const log = { updates: [], items: [] };
    const actor = {
        name: 'Nora',
        items: [{ id: 'i1', type: 'skill', name: 'Stealth' }, { id: 'i2', type: 'skill', name: 'Art' }],
        update: async data => { log.updates.push(data); },
        updateEmbeddedDocuments: async (_type, data) => { log.items.push(...data); },
        createEmbeddedDocuments: async (_type, data) => {
            if (data.some(d => d.name === 'Broken')) throw new Error('rejected');
            log.items.push(...data);
        },
    };
    globalThis.Actor = { implementation: { create: async data => { if (data.system) throw new Error('rejected'); return actor; } } };
    const warn = console.warn;
    console.warn = () => {};
    const { issues } = await importActor({
        actor: { name: 'Nora', system: { bio: 'x' } },
        items: [
            { type: 'skill', name: 'stealth', system: { rank: '3' } },
            { type: 'skill', name: 'Martial arts', system: { rank: 1 } },
            { type: 'Gear', name: 'Broken', img: 'made/up.png' },
            { type: 'spell', name: 'Fly' },
        ],
    }, 'hero', new SchemaExtractor()).finally(() => { console.warn = warn; });

    assert.deepEqual(log.updates, [{ system: { bio: 'x' } }]);
    assert.deepEqual(log.items, [{ _id: 'i1', system: { rank: 3 } }, { name: 'Martial arts', type: 'skill', system: { rank: 1 } }]);
    assert.equal(issues.length, 2);
});
