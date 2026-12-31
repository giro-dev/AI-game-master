import test from 'node:test';
import assert from 'node:assert/strict';
import { dataModel, fields as F, installSystem } from './fake-foundry.mjs';
import { SchemaExtractor } from '../dist/schema/schema-extractor.js';
import { buildSystemData } from '../dist/schema/system-data-builder.js';
import { importActor } from '../dist/services/actor-importer.js';
import { BlueprintGenerator } from '../dist/blueprints/blueprint-generator.js';
import { buildItemCatalog } from '../dist/services/item-catalog.js';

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

    // Items of a generated character are as generated as the character itself.
    const parent = { type: 'hero', flags: { 'ai-gm': { generated: true } } };
    const own = { type: 'gear', parent, toObject: () => ({ system: { notes: 'x' } }) };
    assert.equal(new SchemaExtractor().isTrusted('Item', own), false);
    assert.equal(new SchemaExtractor().isTrusted('Item', { ...own, parent: null }), true);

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

test('the catalogue lists the types that compendia really offer, with what tells their entries apart', async () => {
    installSystem({ template });
    const skill = (name, rank) => ({ uuid: `u-${name}`, name, type: 'skill', system: { rank } });
    const skills = ['Climb', 'Hide', 'Jump', 'Swim', 'Track'].map((name, i) => skill(name, i));
    const example = { type: 'hero', _id: 'a1' };
    game.packs = [
        { documentName: 'Item', title: 'Skills', getIndex: async () => [...skills, { uuid: 'g', name: 'Rope', type: 'gear' }] },
        { documentName: 'Item', title: 'More', getIndex: async () => [skill('climb', 9), skill('Fly', 1)] },
        { documentName: 'Item', title: 'Broken', getIndex: async () => { throw new Error('no'); } },
        {
            documentName: 'Actor', title: 'Heroes', getIndex: async () => [example, { type: 'monster', _id: 'a2' }],
            getDocument: async id => ({ toObject: () => ({ items: id === 'a1' ? [skill('Hide', 4), { type: 'gear', name: 'Rope' }] : [] }) }),
        },
    ];
    const warn = console.warn;
    console.warn = () => {};
    const { lists, example: items } = await buildItemCatalog('hero', null, new SchemaExtractor()).finally(() => { console.warn = warn; });

    assert.deepEqual(lists.map(l => [l.type, l.source, l.entries.length]), [['skill', 'Skills', 5], ['skill', 'More', 1]]);
    assert.deepEqual(lists[0].entries[1], { uuid: 'u-Hide', name: 'Hide', values: { rank: 1 } });
    assert.deepEqual(items, [{ type: 'skill', name: 'Hide', values: { rank: 4 } }]);
    // The rank tells these entries apart, but there is nothing else to change; the bonus is what is left for the character.
    assert.deepEqual(lists[0].fields.map(f => f.path), ['system.rank']);
    game.model.Item.skill.bonus = 0;
    game.packs = [{ documentName: 'Item', title: 'Skills', getIndex: async () => skills }];
    const again = await buildItemCatalog('hero', null, new SchemaExtractor());
    assert.deepEqual(again.lists[0].fields.map(f => f.path), ['system.bonus']);

    game.model.Item.skill.total = -1;
    for (const { system } of skills) Object.assign(system, { bonus: 0, total: -1 });
    const known = { items: [{ type: 'skill', name: 'Hide', system: { rank: 1, bonus: 2, total: null } }] };
    const { lists: [withKnown] } = await buildItemCatalog('hero', known, new SchemaExtractor());
    assert.deepEqual(withKnown.fields.map(f => f.path), ['system.bonus']);
});

test('a chosen item is copied from its compendium, changing only its values', async () => {
    installSystem({ template });
    const created = [];
    globalThis.Actor = { implementation: { create: async data => ({
        name: data.name, items: [], createEmbeddedDocuments: async (_, batch) => { created.push(...batch); },
    }) } };
    foundry.utils.mergeObject = (a, b) => ({ ...a, ...b });
    globalThis.fromUuid = async uuid => (uuid === 'ok' ? { name: 'Hide', type: 'skill', img: 'hide.svg', system: { rank: 1, note: 'n' } } : null);
    game.items = Object.assign([], { fromCompendium: doc => structuredClone({ ...doc, name: doc.name }) });
    const warn = console.warn;
    console.warn = () => {};
    await importActor({
        actor: { name: 'Nora' },
        items: [
            { type: 'skill', name: 'Hide', sourceUuid: 'ok', system: { rank: 5 } },
            { type: 'skill', name: 'Gone', sourceUuid: 'missing', system: { rank: 2 } },
        ],
    }, 'hero', new SchemaExtractor()).finally(() => { console.warn = warn; });
    assert.deepEqual(created, [
        { name: 'Hide', type: 'skill', img: 'hide.svg', system: { rank: 5, note: 'n' } },
        { name: 'Gone', type: 'skill', system: { rank: 2 } },
    ]);
});

test('the AI is told which numbers are whole and what lists contain', () => {
    installSystem({ models: { Actor: { hero: dataModel({
        level: new F.NumberField({ initial: 1, integer: true }),
        traits: new F.ArrayField(new F.StringField()),
    }) } } });
    const [level, traits] = new BlueprintGenerator().generateAIBlueprint('hero').actorFields;
    assert.equal(level.integer, true);
    assert.equal(traits.element, 'string');
});
