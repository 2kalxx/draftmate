'use strict';
/* DraftMate engine: turns hero data + the current draft into a setup, pick and ban advice. No DOM here. */
(function (root) {
  // What each item answers. Values are strength against a threat, 0..1.
  const ITEM = {
    'Sea Halberd': { heal: 1.2, tank: .15 }, 'Glowing Wand': { heal: 1.2, tank: .25 }, 'Dominance Ice': { heal: 1, marksman: .35, phys: .2 },
    "Athena's Shield": { magicBurst: 1.2, magic: .4 }, 'Radiant Armor': { magic: .8, magicBurst: .2 },
    'Rose Gold Meteor': { magicBurst: .8, physBurst: .35 }, 'Wind of Nature': { physBurst: 1, marksman: .7 },
    'Winter Crown': { physBurst: .8, magicBurst: .8 }, 'Immortality': { physBurst: .35, magicBurst: .35 },
    'Antique Cuirass': { phys: .7, physBurst: .5 }, 'Blade Armor': { marksman: 1, phys: .15 }, 'Chastise Pauldron': { marksman: .9, phys: .2 },
    'Tough Boots': { cc: .8, magic: .25 }, 'Warrior Boots': { phys: .35, marksman: .2 },
    'Malefic Roar': { tank: .9 }, 'Divine Glaive': { tank: .8 }, 'Malefic Gun': { tank: .4 }, 'Demon Hunter Sword': { tank: .4 }, 'Wishing Lantern': { tank: .5 },
    'Brute Force Breastplate': { cc: .3, phys: .15, magic: .15 }, 'Oracle': { magic: .4 }, 'Blood Wings': { physBurst: .25, magicBurst: .25 },
    "Queen's Wings": { physBurst: .35, magicBurst: .25 }, 'Guardian Helmet': { magic: .1, phys: .1 }
  };
  const WHY = {
    heal: 'cuts healing and shields', magicBurst: 'survives magic burst', physBurst: 'survives physical dive', magic: 'reduces magic damage',
    phys: 'reduces physical damage', marksman: 'blunts basic attacks', cc: 'shortens stuns and slows', tank: 'breaks tanky heroes'
  };
  // Healers/shielders that the source data does not tag as "sustain".
  const HEAL_EXTRA = new Set(['Angela', 'Floryn', 'Minotaur', 'Alucard', 'Thamuz', 'Masha', 'Carmilla', 'Lolita', 'Mathilda', 'Harith']);
  const BOOTS = /Boots$/;
  // What enemies bought, by item key as read from the scoreboard. Finished items count 1, parts less.
  const SEEN = {
    antiheal: { seahalberd: 1, glowingwand: 1, dominanceice: 1 },
    armor: { antiquecuirass: 1, bladearmor: 1, chastisepauldron: 1, dominanceice: 1, warriorboots: .4, dreadnaughtarmor: .4, steellegplates: .4, blackiceshield: .4, leatherjerkin: .2 },
    resist: { athenasshield: 1, radiantarmor: 1, oracle: 1, toughboots: .4, silencerobe: .4, magicresistcloak: .2 },
    sustain: { haassclaws: 1, oracle: .7, concentratedenergy: .7, bloodyretribution: .4 }
  };
  // Own items that are mostly healing: worth much less once enemies cut it.
  const LIFESTEAL = { "Haas's Claws": 1, 'Concentrated Energy': .7, 'Oracle': .6 };
  const keyOf = n => n.toLowerCase().replace(/[^a-z0-9]/g, '');
  const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
  const has = (a, ...v) => v.some(x => (a || []).includes(x));

  function create(raw) {
    const heroes = raw.heroes.heroes, byId = new Map(heroes.map(h => [h.id, h]));
    const stats = new Map(raw.stats_glory.stats.map(s => [s.hero_id, s]));
    const builds = new Map(raw.builds.heroes.map(b => [b.hero_id, b.builds]));
    const vs = new Map(), syn = new Map(), key = (a, b) => a * 10000 + b;
    raw.matchups.matchups.forEach(m => vs.set(key(m.hero_id, m.vs_hero_id), clamp(m.delta, -.05, .05)));
    raw.synergy.pairs.forEach(p => { const d = clamp(p.delta, -.05, .05); syn.set(key(p.hero_a, p.hero_b), d); syn.set(key(p.hero_b, p.hero_a), d); });
    if (heroes.length < 50 || builds.size < 50 || vs.size < 100) throw new Error('hero data incomplete');

    const delta = (a, b) => vs.get(key(a, b)) || 0, synergy = (a, b) => syn.get(key(a, b)) || 0;

    function traits(h) {
      const r = h.roles, s = h.specialities, t = h.tags, mag = h.damage_type === 'magic', mm = has(r, 'Marksman');
      const dive = has(r, 'Assassin') ? 1 : has(s, 'Chase', 'Charge') && has(r, 'Fighter') ? .6 : 0;
      const burst = clamp(Math.max(dive, has(s, 'Burst') ? .7 : 0) * (has(r, 'Tank', 'Support') ? .5 : 1), 0, 1);
      const dmg = has(r, 'Tank', 'Support') ? .4 : 1;
      return {
        phys: mag ? 0 : dmg, magic: mag ? dmg : 0, physBurst: mag ? 0 : burst, magicBurst: mag ? burst : 0,
        marksman: mm ? 1 : 0, heal: t.includes('sustain') || HEAL_EXTRA.has(h.name) ? 1 : 0,
        cc: has(t, 'cc') || has(s, 'Crowd Control', 'Control', 'Initiator') ? 1 : 0,
        tank: has(r, 'Tank') ? 1 : t.includes('frontline') ? .5 : 0
      };
    }

    /* Enemies that beat your hero count up to 3x, so one hard counter is enough to change the setup. */
    function analyse(heroId, enemies, seen) {
      const need = {}, by = {};
      const threats = enemies.map(id => {
        const d = delta(heroId, id), w = 1 + clamp(-d * 45, -.4, 2), t = traits(byId.get(id));
        for (const k in t) if (t[k]) { need[k] = (need[k] || 0) + t[k] * w; (by[k] = by[k] || []).push({ id, v: t[k] * w }); }
        return { id, delta: d, weight: w };
      }).sort((a, b) => a.delta - b.delta);
      let antiheal = 0; const cut = [], mag = byId.get(heroId).damage_type === 'magic';
      enemies.forEach(id => { // items on the scoreboard
        const l = [...new Set((seen || {})[id] || [])], sum = k => l.reduce((v, i) => v + (SEEN[k][i] || 0), 0);
        const wall = sum(mag ? 'resist' : 'armor'), life = sum('sustain'), a = sum('antiheal');
        const add = (k, v) => { need[k] = (need[k] || 0) + v; (by[k] = by[k] || []).push({ id, v }); };
        if (wall) add('tank', wall * .7);
        if (life) add('heal', life * .7);
        if (a) { antiheal = Math.min(1, antiheal + .6 * a); cut.push(id); }
      });
      for (const k in by) { const one = new Map(); by[k].forEach(x => one.set(x.id, (one.get(x.id) || 0) + x.v)); by[k] = [...one].map(([id, v]) => ({ id, v })).sort((a, b) => b.v - a.v); }
      return { need, by, threats, antiheal, cut };
    }

    // Diminishing returns: a second anti-heal item is worth far less than the first.
    function coverage(items, need) {
      const c = {};
      items.forEach(i => { const p = ITEM[i]; if (p) for (const k in p) c[k] = (c[k] || 0) + p[k]; });
      let v = 0; for (const k in c) v += (need[k] || 0) * (1 - Math.exp(-c[k]));
      return v;
    }
    function reason(item, an) {
      const p = ITEM[item]; if (!p) return null;
      const k = Object.keys(p).sort((a, b) => p[b] * (an.need[b] || 0) - p[a] * (an.need[a] || 0))[0];
      if (!an.need[k]) return null;
      return { need: k, text: WHY[k], vs: an.by[k].slice(0, 3).map(x => x.id) };
    }
    function generic(h, b) {
      const spare = b.items.filter(i => !BOOTS.test(i) && !b.core_items.includes(i)).pop();
      const boots = b.items.find(i => BOOTS.test(i)), out = [];
      const tanky = has(h.roles, 'Tank') || has(h.roles, 'Support') && h.tags.includes('frontline');
      const list = tanky ? ['Dominance Ice', "Athena's Shield", 'Antique Cuirass', 'Blade Armor']
        : h.damage_type === 'magic' ? ['Glowing Wand', 'Winter Crown', "Athena's Shield"]
        : ['Sea Halberd', 'Wind of Nature', 'Rose Gold Meteor'];
      if (spare) list.forEach(item => out.push({ item, replaces: spare, own: true }));
      if (boots) ['Tough Boots', 'Warrior Boots'].forEach(item => out.push({ item, replaces: boots, own: true }));
      return out;
    }

    /* How well an item suits a hero, 0..1: how often this hero's own recommended builds use it. Same lane counts double. */
    function fitOf(id, lane) {
      const f = {}; let total = 0;
      (builds.get(id) || []).forEach(b => {
        const w = b.lane === lane ? 2 : 1, seen = {}; total += w;
        b.flex_items.forEach(x => { seen[x.item] = .5; });
        b.items.forEach(i => { seen[i] = b.core_items.includes(i) ? 1 : .8; });
        for (const i in seen) f[i] = (f[i] || 0) + w * seen[i];
      });
      return item => total ? (f[item] || 0) / total : 0;
    }
    /* How well an item answers this enemy team, 0..1, compared with the best counter item in the game. */
    function counterOf(an) {
      const best = Math.max(...Object.keys(ITEM).map(i => coverage([i], an.need)));
      return item => best > 0 ? coverage([item], an.need) / best : 0;
    }

    function adapt(h, b, an, fixed) {
      const fit = fitOf(h.id, b.lane);
      let items = b.items.slice(); const swaps = [], used = new Set();
      const names = an.threats.map(t => ({ id: t.id, name: byId.get(t.id).name, w: t.weight }));
      const opts = b.flex_items.concat(generic(h, b));
      for (let round = 0; round < 3 && names.length; round++) {
        const base = coverage(items, an.need); let best = null;
        for (const f of opts) {
          if (used.has(f.replaces) || !items.includes(f.replaces) || items.includes(f.item)) continue;
          if (BOOTS.test(f.item) !== BOOTS.test(f.replaces)) continue;
          if (f.own && b.core_items.includes(f.replaces)) continue;
          const named = f.trigger && ITEM[f.item] ? names.filter(n => f.trigger.includes(n.name)) : [];
          const gain = coverage(items.map(i => i === f.replaces ? f.item : i), an.need) - base
            + named.reduce((s, n) => s + .5 * n.w, 0) + (BOOTS.test(f.item) ? .3 : .6) * (fit(f.item) - fit(f.replaces)) // any hero can use any boots
            - (f.own ? fit(f.item) ? .1 : BOOTS.test(f.item) ? .3 : .5 : 0);
          if (gain > .75 && (!best || gain > best.gain)) best = { f, gain, named };
        }
        if (!best) break;
        const f = best.f; items = items.map(i => i === f.replaces ? f.item : i); used.add(f.replaces); used.add(f.item);
        const why = reason(f.item, an);
        swaps.push({ item: f.item, replaces: f.replaces, gain: best.gain, tip: f.trigger || '', text: why ? why.text : '',
          vs: [...new Set([...best.named.map(n => n.id), ...(why ? why.vs : [])])].slice(0, 3) });
      }
      // Buy counter items right after the core instead of last.
      const late = swaps.filter(s => !BOOTS.test(s.item) && !b.core_items.includes(s.replaces)).map(s => s.item);
      if (late.length && !fixed) { // a build saved in the game keeps its order, so each change is one slot
        const rest = items.filter(i => !late.includes(i));
        const at = Math.max(...rest.map((i, n) => b.core_items.includes(i) || BOOTS.test(i) ? n : -1)) + 1;
        rest.splice(at, 0, ...late); items = rest;
      }
      return { items, swaps, score: coverage(items, an.need) };
    }

    /* The player's real build, read from the game's shop. Every change must improve one total score, so a build that was already changed is left alone. */
    function adaptSaved(h, b, saved, an, owned) {
      const fit = fitOf(h.id, b.lane), flex = new Map();
      b.flex_items.forEach(f => { const v = an.threats.filter(t => f.trigger && ITEM[f.item] && f.trigger.includes(byId.get(t.id).name)); if (v.length) flex.set(f.item, v); });
      const worth = i => (BOOTS.test(i) ? .3 : .6) * fit(i) - (fit(i) ? 0 : BOOTS.test(i) ? .3 : .5) + (flex.get(i) || []).reduce((s, t) => s + .5 * t.weight, 0) - 1.2 * an.antiheal * (LIFESTEAL[i] || 0);
      const total = l => coverage(l, an.need) + l.reduce((s, i) => s + worth(i), 0);
      const cand = new Set(b.flex_items.map(f => f.item).concat(generic(h, b).map(f => f.item)));
      if (an.antiheal) (builds.get(h.id) || []).forEach(x => { if (x.lane === b.lane) x.items.forEach(i => { if (!LIFESTEAL[i]) cand.add(i); }); });
      const has2 = i => owned.includes(keyOf(i)), swaps = [], used = new Set(); let items = saved.slice();
      for (let round = 0; round < 3 && an.threats.length; round++) {
        const base = total(items); let best = null;
        for (const from of items) {
          if (used.has(from) || has2(from)) continue; // never sell what is already bought
          if (b.core_items.includes(from) && !(an.antiheal && LIFESTEAL[from])) continue;
          for (const item of cand) {
            if (items.includes(item) || used.has(item) || BOOTS.test(item) !== BOOTS.test(from)) continue;
            const gain = total(items.map(i => i === from ? item : i)) - base;
            if (gain > .75 && (!best || gain > best.gain)) best = { item, from, gain };
          }
        }
        if (!best) break;
        items = items.map(i => i === best.from ? best.item : i); used.add(best.from); used.add(best.item);
        const why = reason(best.item, an), cutBy = an.antiheal && LIFESTEAL[best.from];
        swaps.push({ item: best.item, replaces: best.from, gain: best.gain, tip: '', text: cutBy ? 'enemies cut your healing' : why ? why.text : '',
          vs: cutBy ? an.cut.slice(0, 3) : [...new Set([...(flex.get(best.item) || []).map(t => t.id), ...(why ? why.vs : [])])].slice(0, 3) });
      }
      return { items, swaps, score: coverage(items, an.need) };
    }

    function runes(h, lane, b, an) {
      const t = b.emblem.talents.slice(), n = an.need, ch = [];
      const burst = (n.physBurst || 0) + (n.magicBurst || 0), tough = has(h.roles, 'Tank', 'Fighter') || h.tags.includes('frontline');
      const top = k => (an.by[k] || []).slice(0, 2).map(x => x.id);
      const burstBy = () => [...top('physBurst'), ...top('magicBurst')].slice(0, 3);
      const set = (i, to, text, vsIds) => { if (t[i] && t[i] !== to) { ch.push({ from: t[i], to, text, vs: vsIds }); t[i] = to; } };
      if (burst >= 2.2 && burst >= (n.tank || 0)) set(0, 'Firmness', 'extra defense against burst', burstBy());
      else if ((n.tank || 0) >= 2.5 && !has(h.roles, 'Tank', 'Support') && t[0] !== 'Swift') set(0, 'Rupture', 'penetration against tanks', top('tank'));
      if (lane !== 'jungle' && t[1] !== 'Seasoned Hunter') {
        if (tough && burst >= 2.8) set(1, 'Tenacity', 'less damage taken at low HP', burstBy());
        else if (!tough && ((n.cc || 0) >= 2.5 || burst >= 3.5)) set(1, 'Pull Yourself Together', 'escape spell is ready sooner', (n.cc || 0) >= 2.5 ? top('cc') : burstBy());
      }
      return { talents: t, changes: ch };
    }
    function spell(h, lane, b, all, an) {
      if (lane === 'jungle') return { name: 'Retribution', from: null };
      const n = an.need, known = new Set(all.map(x => x.spell)), squishy = !has(h.roles, 'Tank') && ['gold', 'mid'].includes(lane);
      let to = b.spell, text = '', by = [];
      if ((n.cc || 0) >= 2.4 && (squishy || known.has('Purify'))) { to = 'Purify'; text = 'breaks out of chain control'; by = an.by.cc; }
      else if (squishy && (n.physBurst || 0) + (n.magicBurst || 0) >= 2 && !['Flicker', 'Purify', 'Aegis'].includes(to)) {
        to = known.has('Aegis') ? 'Aegis' : 'Flicker'; text = 'survives the first dive'; by = (an.by.physBurst || []).concat(an.by.magicBurst || []);
      }
      return { name: to, from: to === b.spell ? null : b.spell, text, vs: by.slice(0, 3).map(x => x.id) };
    }

    function lanesOf(id) {
      const l = []; (builds.get(id) || []).forEach(b => { if (!l.includes(b.lane)) l.push(b.lane); });
      const main = byId.get(id).lanes; return l.sort((a, b) => main.includes(b) - main.includes(a));
    }

    /* fixed: always start from the hero's standard build, the one the player saved in the game.
       real: what was read from the screen: { build: item names from the shop, seen: { enemy id: item keys }, own: item keys }. */
    function setup(heroId, lane, enemies, fixed, real) {
      real = real || {};
      const h = byId.get(heroId), all = builds.get(heroId) || [];
      let pool = all.filter(b => b.lane === lane); if (!pool.length) pool = all.filter(b => b.lane === (lanesOf(heroId)[0]));
      if (!pool.length) return null;
      const useLane = pool[0].lane, an = analyse(heroId, enemies, real.seen), mine = fixed && real.build && real.build.length > 4 ? real.build : null;
      const same = x => x.items.filter(i => mine.includes(i)).length;
      if (mine) pool = pool.slice().sort((x, y) => same(y) - same(x));
      const ranked = (fixed ? pool.slice(0, 1) : pool).map((b, i) => { const a = mine ? adaptSaved(h, b, mine, an, real.own || []) : adapt(h, b, an, fixed); return { b, a, s: a.score - i * .8 - a.swaps.length * .15 }; }).sort((x, y) => y.s - x.s);
      const { b, a } = ranked[0], r = runes(h, useLane, b, an), sp = spell(h, useLane, b, pool, an);
      const fit = fitOf(heroId, useLane), ctr = counterOf(an);
      return {
        scores: Object.fromEntries(a.items.map(i => [i, { fit: Math.round(100 * fit(i)), counter: enemies.length ? Math.round(100 * ctr(i)) : null }])),
        notes: Object.fromEntries(a.items.map(i => [i, reason(i, an)])), hero: heroId, lane: useLane, build: mine ? 'Your build in the game' : b.name, mine: !!mine, items: a.items, core: b.core_items, swaps: a.swaps,
        emblem: b.emblem.name, talents: r.talents, runeChanges: r.changes, spell: sp, threats: an.threats, need: an.need,
        optional: b.flex_items.filter(f => !a.items.includes(f.item))
      };
    }

    const strength = id => { const s = stats.get(id); return s ? (s.win_rate - .5) * s.pick_rate / (s.pick_rate + .004) : 0; };
    function picks(lane, allies, enemies, banned, pool) {
      const out = new Set([...allies, ...enemies, ...banned]);
      return heroes.filter(h => !out.has(h.id) && lanesOf(h.id).includes(lane) && (!pool || pool.includes(h.id))).map(h => {
        const good = [], bad = []; let s = strength(h.id);
        enemies.forEach(e => { const d = delta(h.id, e); s += d; if (d > 0) good.push(e); if (d < 0) bad.push(e); });
        const withA = allies.filter(a => synergy(h.id, a) > 0); allies.forEach(a => { s += synergy(h.id, a); });
        return { id: h.id, score: s, good, bad, withA };
      }).sort((a, b) => b.score - a.score);
    }
    function bans(heroId, allies, taken) {
      const mine = [heroId, ...allies].filter(Boolean), out = new Set([...taken, ...mine]);
      return heroes.filter(h => !out.has(h.id)).map(h => {
        const st = stats.get(h.id) || { ban_rate: 0 }, hurts = mine.filter(m => delta(m, h.id) < 0);
        const s = strength(h.id) + st.ban_rate * .03 + mine.reduce((v, m) => v - delta(m, h.id) * (m === heroId ? 1.5 : 1), 0);
        return { id: h.id, score: s, hurts, ban: st.ban_rate };
      }).sort((a, b) => b.score - a.score);
    }
    function counters(id) {
      const l = heroes.map(h => ({ id: h.id, d: delta(id, h.id) })).filter(x => x.d).sort((a, b) => a.d - b.d);
      return { weak: l.filter(x => x.d < 0).slice(0, 5), strong: l.filter(x => x.d > 0).reverse().slice(0, 5) };
    }
    const names = new Map(); // item key -> name
    builds.forEach(l => l.forEach(b => [...b.items, ...b.flex_items.map(f => f.item)].forEach(i => names.set(keyOf(i), i)))); Object.keys(ITEM).forEach(i => names.set(keyOf(i), i));
    return { itemName: k => names.get(k) || '', heroes, byId, stats, setup, picks, bans, counters, lanesOf, delta, analyse, patch: raw.builds.current_patch, updated: raw.heroes.generated_at };
  }
  const api = { create, ITEM };
  if (typeof module !== 'undefined') module.exports = api; else root.Engine = api;
})(typeof window === 'undefined' ? globalThis : window);
