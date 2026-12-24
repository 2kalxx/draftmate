const assert = require('assert'), fs = require('fs'), path = require('path');
const E = require('../assets/engine.js'), raw = {};
for (const f of ['heroes', 'matchups', 'synergy', 'builds', 'stats_glory']) raw[f] = JSON.parse(fs.readFileSync(path.join(__dirname, '../assets/data', f + '.json')));
const e = E.create(raw), id = n => { const h = e.heroes.find(h => h.name === n); assert(h, n); return h.id; }, nm = i => e.byId.get(i).name;
const show = (hero, lane, en) => { const s = e.setup(id(hero), lane, en.map(id));
  console.log(`\n${hero} vs ${en.join(', ') || '-'}\n  ${s.build} | ${s.emblem}: ${s.talents.join(' / ')} | ${s.spell.name}\n  ${s.items.join(' > ')}`);
  s.swaps.forEach(x => console.log(`   * ${x.item} for ${x.replaces}: ${x.text} (${x.vs.map(nm)}) ${x.gain.toFixed(2)}`));
  s.runeChanges.forEach(x => console.log(`   ~ ${x.to} for ${x.from}: ${x.text} (${x.vs.map(nm)})`)); return s; };
const base = show('Obsidia', 'gold', []); assert.equal(base.swaps.length + base.runeChanges.length, 0);
const one = show('Obsidia', 'gold', ['Helcurt']); assert(one.items.includes('Wind of Nature')); assert(one.runeChanges.length);
const heal = show('Obsidia', 'gold', ['Estes', 'Uranus', 'Esmeralda']); assert(heal.items.includes('Sea Halberd'));
const mag = show('Obsidia', 'gold', ['Eudora', 'Gusion', 'Kagura']); assert(mag.items.includes('Rose Gold Meteor')); assert(!mag.items.includes('Wind of Nature'));
const cc = show('Obsidia', 'gold', ['Tigreal', 'Khufra', 'Atlas']); assert.equal(cc.spell.name, 'Purify'); assert(cc.items.includes('Tough Boots'));
show('Obsidia', 'gold', ['Helcurt', 'Yin', 'Estes', 'Eudora', 'Bruno']);
show('Eudora', 'mid', ['Helcurt', 'Estes', 'Khufra']); show('Tigreal', 'roam', ['Miya', 'Estes', 'Gord', 'Gusion', 'Yu Zhong']); show('Ling', 'jungle', ['Khufra', 'Saber', 'Uranus']);
console.log('\npicks', e.picks('gold', [], [id('Helcurt'), id('Yin')], []).slice(0, 5).map(p => nm(p.id) + ' ' + p.score.toFixed(3)));
console.log('bans', e.bans(id('Obsidia'), [], []).slice(0, 6).map(p => nm(p.id)));
// Invariants over every hero, every lane, 40 random enemy teams each.
let n = 0, changed = 0, seed = 7; const rnd = m => (seed = seed * 48271 % 2147483647) % m;
for (const h of e.heroes) for (const lane of e.lanesOf(h.id)) for (let k = 0; k < 40; k++) {
  const en = new Set(); while (en.size < 1 + k % 5) { const x = e.heroes[rnd(e.heroes.length)].id; if (x !== h.id) en.add(x); }
  const s = e.setup(h.id, lane, [...en]); n++;
  assert.equal(s.items.length, 6); assert.equal(new Set(s.items).size, 6, h.name + s.items); assert(s.items.filter(i => /Boots$/.test(i)).length <= 1);
  s.items.forEach(i => { const c = s.scores[i]; assert(c.fit >= 0 && c.fit <= 100 && c.counter >= 0 && c.counter <= 100); });
  assert.equal(s.lane, lane); assert.equal(s.talents.length, 3); assert(s.spell.name); if (lane === 'jungle') assert.equal(s.spell.name, 'Retribution');
  s.swaps.forEach(x => { assert(s.items.includes(x.item)); assert(!s.items.includes(x.replaces)); }); if (s.swaps.length) changed++;
}
console.log(`\nOK: ${n} random drafts, ${(100 * changed / n).toFixed(0)}% changed at least one item`);
for (const h of e.heroes) { const c = e.counters(h.id); assert(c.weak.length && c.strong.length, 'no counters: ' + h.name); assert(e.lanesOf(h.id).length); assert(!e.bans(h.id, [], []).some(b => b.id === h.id));
  assert(e.setup(h.id, e.lanesOf(h.id)[0], c.weak.map(x => x.id))); }
const w = e.heroes.map(h => { const s = e.setup(h.id, e.lanesOf(h.id)[0], e.counters(h.id).weak.map(x => x.id)); return s.swaps.length + s.runeChanges.length + (s.spell.from ? 1 : 0); });
console.log(`OK: all ${e.heroes.length} heroes have counters; setup changes against their own counters for ${w.filter(Boolean).length}; min weak list ${Math.min(...e.heroes.map(h => e.counters(h.id).weak.length))}`);
// Build saved in the game: every change is one slot, nothing else moves.
let one1 = 0, tot = 0;
for (const h of e.heroes) for (const lane of e.lanesOf(h.id)) { const b = e.setup(h.id, lane, [], true).items;
  for (let k = 0; k < 10; k++) { const en = new Set(); while (en.size < 5) { const x = e.heroes[rnd(e.heroes.length)].id; if (x !== h.id) en.add(x); }
    const s = e.setup(h.id, lane, [...en], true), want = b.slice(); s.swaps.forEach(x => { want[want.indexOf(x.replaces)] = x.item; });
    assert.deepEqual(s.items, want, h.name); assert(s.swaps.length <= 3); tot++; if (s.swaps.length <= 2) one1++; } }
for (const [n, l] of [['Ixia', 'gold'], ['Obsidia', 'gold'], ['Floryn', 'roam']]) { const s = e.setup(id(n), l, ['Estes', 'Hylos', 'Khufra', 'Alice', 'Marcel'].map(id), true); console.log(n, e.setup(id(n), l, [], true).items.join(' > '), '|', s.swaps.map(x => x.replaces + ' -> ' + x.item).join(', ') || 'no change'); }
console.log(`OK: saved builds keep their order in ${tot} drafts; ${(100 * one1 / tot).toFixed(0)}% need two changes or fewer`);

// The build read from the shop: real match from a phone (Hanzo), then no advice loops over random drafts.
{ const foes = ['Aamon', 'Natalia', 'Xavier', 'Paquito', 'Wanwan'].map(id), shop = ['Rapid Boots', 'Sky Piercer', 'Golden Staff', 'Corrosion Scythe', 'Demon Hunter Sword', 'Malefic Roar'];
  const seen = { [foes[3]]: ['hunterstrike', 'aresbelt', 'vitalitycrystal'], [foes[4]]: ['corrosionscythe', 'expertgloves'] };
  const show2 = (t, r) => { const s = e.setup(id('Hanzo'), 'jungle', foes, true, r); console.log('Hanzo', t, s.swaps.map(x => `${x.replaces} -> ${x.item} (${x.text})`).join(', ') || 'no change'); return s; };
  const a = show2('real shop build:', { build: shop, seen }); assert(a.mine); a.swaps.forEach(x => assert(shop.includes(x.replaces)));
  const o = show2('owning Sky Piercer:', { build: shop, seen, own: ['skypiercer'] }); assert(o.items.includes('Sky Piercer'));
  assert.equal(show2('after changing it:', { build: a.items, seen }).swaps.length, 0);
  const g = show2('foes with anti-heal:', { build: ["Haas's Claws", ...shop.filter(i => i !== 'Golden Staff')], seen: { [foes[0]]: ['glowingwand'], [foes[3]]: ['seahalberd'] } }); assert(!g.items.includes("Haas's Claws"));
  const m = e.analyse(id('Hanzo'), foes, { [foes[3]]: ['antiquecuirass', 'bladearmor'] }), m0 = e.analyse(id('Hanzo'), foes); assert(m.need.tank > (m0.need.tank || 0)); }
{ // second real match: Obsidia with her build from the shop
  const f = ['Belerick', 'Nolan', 'Argus', 'Hanabi', 'Vexana'].map(id), k = [['rapidboots', 'leatherjerkin', 'magicresistcloak'], ['toughboots', 'furyhammer', 'dagger'], ['toughboots', 'knife'], ['swiftboots', 'swiftcrossbow'], ['arcaneboots', 'exoticveil']];
  const s = e.setup(id('Obsidia'), 'gold', f, true, { build: ['Warrior Boots', 'Windtalker', "Haas's Claws", 'Sky Piercer', "Berserker's Fury", 'Malefic Gun'], seen: Object.fromEntries(f.map((x, i) => [x, k[i]])), own: ['warriorboots', 'roguemeteor', 'knife'] });
  assert(s.mine && s.items.includes('Warrior Boots')); console.log('Obsidia real match:', s.swaps.map(x => `${x.replaces} -> ${x.item} (${x.text})`).join(', ') || 'no change'); }
let loops = 0, real = 0, few = 0, most = 0; const parts = ['seahalberd', 'glowingwand', 'antiquecuirass', 'athenasshield', 'haassclaws', 'oracle', 'knife', 'rapidboots', 'bladearmor'];
for (const h of e.heroes) for (const lane of e.lanesOf(h.id)) { const all = e.setup(h.id, lane, [], true).items;
  for (let k = 0; k < 10; k++) { const en = new Set(); while (en.size < 5) { const x = e.heroes[rnd(e.heroes.length)].id; if (x !== h.id) en.add(x); }
    const seen = {}; en.forEach(i => { seen[i] = [parts[rnd(parts.length)], parts[rnd(parts.length)]]; });
    const own = [all[rnd(6)]].map(i => i.toLowerCase().replace(/[^a-z0-9]/g, '')), start = k % 2 ? e.setup(h.id, lane, [[...en][0]], true).items : all;
    const s = e.setup(h.id, lane, [...en], true, { build: start, seen, own }), again = e.setup(h.id, lane, [...en], true, { build: s.items, seen, own }); real++;
    assert.equal(new Set(s.items).size, 6); assert(s.items.filter(i => /Boots$/.test(i)).length <= 1); start.forEach(i => { if (own.includes(i.toLowerCase().replace(/[^a-z0-9]/g, ''))) assert(s.items.includes(i)); });
    if (again.swaps.length) { loops++; assert(!again.swaps.some(x => s.swaps.some(y => y.item === x.replaces && y.replaces === x.item)), 'undoes its own advice: ' + h.name); } if (s.swaps.length <= 2) few++; most = Math.max(most, s.swaps.length); } }
console.log(`OK: ${real} shop builds with enemy items; ${(100 * few / real).toFixed(0)}% need two changes or fewer, ${(100 * loops / real).toFixed(1)}% get further advice after the change`);
