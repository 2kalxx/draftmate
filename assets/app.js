'use strict';
(function () {
  const N = window.Native || null, FILES = ['heroes', 'matchups', 'synergy', 'builds', 'stats_glory'];
  const OVERLAY = location.search.includes('overlay');
  const LANES = [['gold', 'Gold'], ['exp', 'EXP'], ['mid', 'Mid'], ['jungle', 'Jungle'], ['roam', 'Roam']];
  const app = document.getElementById('app');
  const blank = () => ({ me: 0, lane: 'gold', ally: [], foe: [], ban: [], fav: [], tab: OVERLAY ? 'setup' : 'home', look: 0, favOnly: false,
    guess: [], no: [], seq: 0, sure: false, meNew: false, match: 0, game: true, saved: {}, part: [], seen: {}, own: [] });
  let E, S = blank(), picker = null;

  // All text goes through textContent: downloaded data can never become markup.
  function el(tag, cls, ...kids) {
    const n = document.createElement(tag); if (cls) n.className = cls;
    kids.flat().forEach(k => { if (k !== null && k !== undefined && k !== false) n.append(k); }); return n;
  }
  const btn = (cls, fn, ...k) => { const b = el('button', cls, ...k); b.onclick = fn; return b; };
  const H = id => E.byId.get(id), name = id => H(id).name;
  function avatar(id) {
    const h = H(id), a = el('span', 'av', h.name.slice(0, 2));
    if (/^https:\/\/[\w.-]+\.youngjoygame\.com\//.test(h.icon_url)) { const i = new Image(); i.loading = 'lazy'; i.alt = ''; i.onerror = () => i.remove(); i.src = h.icon_url; a.append(i); }
    return a;
  }
  const minis = ids => el('span', 'vs', ids.map(i => { const m = el('span', 'mini', avatar(i)); m.title = name(i); return m; }));
  const pct = v => (v > 0 ? '+' : '') + (v * 100).toFixed(1) + '%';

  function load() { try { Object.assign(S, JSON.parse(localStorage.getItem('dm') || '{}')); } catch (e) { /* first run */ }
    const ok = i => E.byId.has(i); S.me = ok(S.me) ? S.me : 0; S.look = ok(S.look) ? S.look : 0; ['ally', 'foe', 'ban', 'fav', 'guess', 'no'].forEach(k => { S[k] = S[k].filter(ok); });
    if (OVERLAY && S.tab === 'home') S.tab = 'setup'; }
  /* Picks seen on screen. "loading" = names read from the loading screen: certain. "draft" = portraits: a guess you can correct. */
  function merge(d) {
    if (!d || !d.seq || d.seq === S.seq) return false;
    S.seq = d.seq;
    const ok = a => (a || []).filter(i => E.byId.has(i)), foes = ok(d.foes), team = ok(d.allies);
    if (d.phase === 'shop') { // the build that is active in the game right now
      const l = (d.build || []).map(E.itemName).filter(Boolean);
      if (!S.me) return false;
      if (d.own) S.own = d.own;
      const old = S.saved[S.me] || [], keep = b => { S.saved = { ...S.saved, [S.me]: b }; S.part = []; };
      if (l.length >= 6) keep(l.slice(0, 6));
      else if (l.length && !l.every(i => old.includes(i))) { // the list is scrolled: put the parts together
        const all = [...new Set([...S.part, ...l])];
        if (all.length === 6) keep(all); else S.part = all.length > 6 ? l : all;
      }
      return true;
    }
    if (d.phase === 'loading' || d.phase === 'score') {
      if (S.sure && foes.length > 2 && foes.filter(i => S.foe.includes(i)).length < 3) { S.match++; S.ban = []; S.foe = []; S.ally = []; S.seen = {}; S.own = []; S.part = []; } // another match whose draft was not seen
      S.foe = [...foes, ...S.foe.filter(i => !foes.includes(i) && !team.includes(i))].slice(0, foes.length >= 5 ? foes.length : 5);
      if (ok([d.me]).length) { if (S.me !== d.me) { S.me = d.me; const l = E.lanesOf(d.me); if (!l.includes(S.lane)) S.lane = l[0]; } }
      else if (team.length === 5 && !team.includes(S.me)) S.me = 0;
      if (d.phase === 'score') { S.seen = { ...S.seen, ...d.items }; if (d.own && d.own.length) S.own = d.own; }
      S.ally = (team.length ? team : S.ally).filter(i => i !== S.me);
      S.guess = []; S.no = []; S.sure = true; S.meNew = false;
    } else {
      // A new draft clears the last build. One lone hero is not proof enough, it may be a picture in the shop.
      if (S.sure && !d.me && foes.length + team.length < 2) return false;
      if (S.sure) { S.seen = {}; S.own = []; S.part = []; S.foe = []; S.ally = []; S.ban = []; S.no = []; S.guess = []; if (!S.meNew) S.me = 0; S.auto = 0; S.sure = false; S.match++; } // a new draft began
      if (ok([d.me]).length && d.me !== S.auto) { S.me = S.auto = d.me; S.meNew = false; S.ally = S.ally.filter(i => i !== d.me); S.foe = S.foe.filter(i => i !== d.me); const l = E.lanesOf(d.me); if (!l.includes(S.lane)) S.lane = l[0]; }
      const add = foes.filter(i => !S.no.includes(i) && !S.foe.includes(i) && i !== S.me);
      const own = S.foe.filter(i => !S.guess.includes(i)), old = S.foe.filter(i => S.guess.includes(i));
      S.foe = [...own, ...[...old, ...add].slice(-Math.max(0, 5 - own.length) || 99)].slice(0, 5);
      const mates = team.filter(i => !S.no.includes(i) && i !== S.me && !S.foe.includes(i)), keep = S.ally.filter(i => !S.guess.includes(i) && !mates.includes(i));
      S.ally = [...keep, ...mates].slice(0, S.me ? 4 : 5);
      S.guess = [...S.foe.filter(i => foes.includes(i) && !own.includes(i) || old.includes(i)), ...mates];
    }
    return true;
  }
  const pull = () => { if (!N || !N.detected) return; try { if (merge(JSON.parse(N.detected()))) save(); } catch (e) { /* no detection yet */ } };
  function save() { localStorage.setItem('dm', JSON.stringify(S)); }
  function go() { save(); render(); }

  /* ---------- hero picker ---------- */
  const LIMIT = { me: 1, look: 1, ally: 4, foe: 5, ban: 10, fav: 200 };
  const TITLE = { me: 'Your hero', look: 'Look up a hero', ally: 'Allies', foe: 'Enemies', ban: 'Banned heroes', fav: 'Heroes you play' };
  const selected = k => LIMIT[k] === 1 ? (S[k] ? [S[k]] : []) : S[k];
  function open(kind) { picker = { kind, lane: kind === 'me' ? S.lane : '', abc: '' }; render(); }
  function choose(id) {
    const k = picker.kind;
    if (LIMIT[k] === 1) { S[k] = id; if (k === 'me') { S.meNew = true; S.ally = S.ally.filter(x => x !== id); const l = E.lanesOf(id); if (!l.includes(S.lane)) S.lane = l[0]; S.tab = 'setup'; } picker = null; }
    else if (S[k].includes(id)) S[k] = S[k].filter(x => x !== id);
    else if (S[k].length < LIMIT[k]) { S[k].push(id); if (S[k].length === LIMIT[k]) picker = null; }
    go();
  }
  function drawPicker() {
    const p = picker, sel = selected(p.kind), draft = ['me', 'ally', 'foe', 'ban'];
    const taken = new Set(draft.includes(p.kind) ? draft.filter(k => k !== p.kind).flatMap(selected) : []);
    const set = (k, v) => () => { p[k] = p[k] === v ? '' : v; render(); };
    const list = E.heroes.filter(h => (!p.lane || E.lanesOf(h.id).includes(p.lane)) && (!p.abc || h.name[0].toUpperCase() === p.abc)).sort((a, b) => a.name.localeCompare(b.name));
    const letters = [...new Set(E.heroes.map(h => h.name[0].toUpperCase()))].sort();
    return el('div', 'pick',
      el('div', 'top', el('b', '', TITLE[p.kind] + (LIMIT[p.kind] > 1 && p.kind !== 'fav' ? ` ${sel.length}/${LIMIT[p.kind]}` : '')),
        LANES.map(([k, t]) => btn('chip' + (p.lane === k ? ' on' : ''), set('lane', k), t)), btn('pri', () => { picker = null; go(); }, 'Done')),
      el('div', 'abc', letters.map(c => btn(p.abc === c ? 'on' : '', set('abc', c), c))),
      el('div', 'grid', list.map(h => { const off = taken.has(h.id);
        return btn('h' + (sel.includes(h.id) ? ' sel' : '') + (off ? ' off' : ''), () => { if (!off) choose(h.id); }, el('span', 'slot', avatar(h.id)), h.name); }),
        list.length ? null : el('p', 'dim', 'No hero matches. Clear the lane or letter.')));
  }

  /* ---------- draft column ---------- */
  function slots(kind, n, cls) {
    return el('div', 'row', Array.from({ length: n }, (_, i) => { const id = S[kind][i];
      const b = btn('slot ' + cls + (id ? ' full' : '') + (S.guess.includes(id) ? ' maybe' : ''), () => { if (id) { if (S.guess.includes(id)) { S.no.push(id); S.guess = S.guess.filter(x => x !== id); } S[kind] = S[kind].filter(x => x !== id); go(); } else open(kind); }, id ? avatar(id) : '+');
      b.setAttribute('aria-label', id ? 'Remove ' + name(id) : 'Add to ' + TITLE[kind].toLowerCase()); return b; }));
  }
  function drawDraft() {
    return el('div', 'draft',
      el('div', 'meRow', btn('slot big me' + (S.me ? ' full' : ''), () => open('me'), S.me ? avatar(S.me) : '+'),
        el('div', '', el('b', '', S.me ? name(S.me) : 'Your hero'), el('span', 'dim', S.me ? 'Tap to change' : 'Tap to choose'))),
      S.guess.length ? el('div', 'lab note', 'Yellow = guessed from the picture. Tap to remove a wrong one.') : null,
      el('div', 'lab', 'Lane'), el('div', 'row', LANES.map(([k, t]) => btn('chip' + (S.lane === k ? ' on' : ''), () => { S.lane = k; go(); }, t))),
      el('div', 'lab', 'Enemies'), slots('foe', 5, 'foe'), el('div', 'lab', 'Allies'), slots('ally', 4, 'me'),
      N ? btn('act wide', () => N.detect(), JSON.parse(N.status()).detect ? 'Look at screen again' : 'Detect picks from screen') : null,
      N ? btn('act wide', () => { N.toggleBar(); render(); }, JSON.parse(N.status()).bar ? 'Item bar: on' : 'Item bar: off') : null,
      el('div', 'lab', ''), el('div', 'row', btn('act', () => open('ban'), `Bans ${S.ban.length}`), btn('act', () => { S.me = 0; S.ally = []; S.foe = []; S.ban = []; S.guess = []; S.no = []; S.seen = {}; S.own = []; S.part = []; S.sure = false; S.match++; S.tab = 'pick'; go(); }, 'New draft')));
  }

  /* ---------- result views ---------- */
  const itemKey = n => n.toLowerCase().replace(/[^a-z0-9]/g, '');
  function itemPic(n) { const i = new Image(); i.className = 'ip'; i.alt = ''; i.onerror = () => i.remove(); i.src = 'items/' + itemKey(n) + '.webp'; return i; }
  const tabOf = n => (window.ITEM_TABS || {})[itemKey(n)] || '';
  const real = () => ({ build: S.saved[S.me], seen: S.seen, own: S.own });
  /* The shopping list for the bar over the game. */
  function sendItems() {
    if (!N || !N.items) return;
    const s = S.me ? E.setup(S.me, S.lane, S.foe, S.game, real()) : null, it = n => ({ name: n, key: itemKey(n), tab: tabOf(n) });
    N.items(JSON.stringify({ match: S.match + '-' + S.me, game: !!S.game, ready: S.foe.length > 0, known: !!(s && s.mine), part: S.part.length > 0, own: S.own, items: s ? s.items.map(it) : [],
      swaps: s ? s.swaps.map(x => ({ from: x.replaces, fromKey: itemKey(x.replaces), ...it(x.item) })) : [] }));
  }
  function setupBody(s, foes) {
    const fresh = new Map(s.swaps.map(x => [x.item, x]));
    const bought = foes.filter(i => (S.seen[i] || []).length), out = [el('h2', '', s.build), el('div', 'dim', foes.length ? 'Adjusted for ' + foes.map(name).join(', ') : 'Standard setup. Add enemies and it adjusts to them.'),
      el('h3', '', 'Items, in buying order'),
      el('div', 'dim hint', `Fit: how often ${name(s.hero)}'s recommended builds use it.` + (foes.length ? ' Counter: strength against these enemies, 100 = best counter item in the game.' : '')),
      el('div', 'items', s.items.map((it, i) => { const c = fresh.get(it), w = s.notes[it];
        return el('div', 'it' + (c ? ' new' : ''), el('span', 'n', String(i + 1)), itemPic(it), el('div', '', el('b', '', it), el('small', '', [tabOf(it) && tabOf(it) + ' tab', 'Fit ' + s.scores[it].fit, s.scores[it].counter !== null && 'Counter ' + s.scores[it].counter].filter(Boolean).join(' · ')),
          c ? el('small', 'w', c.text || 'Counter item', minis(c.vs)) : w ? el('small', '', w.text, minis(w.vs)) : s.core.includes(it) ? el('small', '', 'core') : null,
          c ? el('small', '', 'instead of ' + c.replaces) : null)); })),
      el('h3', '', s.emblem),
      el('div', 'kv', s.talents.map(t => { const c = s.runeChanges.find(x => x.to === t);
        return el('div', 'it' + (c ? ' new' : ''), el('div', '', el('b', '', t), c ? el('small', 'w', c.text, minis(c.vs)) : null, c ? el('small', '', 'instead of ' + c.from) : null)); })),
      el('h3', '', 'Battle spell'),
      el('div', 'kv', el('div', 'it' + (s.spell.from ? ' new' : ''), el('div', '', el('b', '', s.spell.name), s.spell.from ? el('small', 'w', s.spell.text, minis(s.spell.vs)) : null, s.spell.from ? el('small', '', 'instead of ' + s.spell.from) : null)))];
    const bad = s.threats.filter(t => t.delta < 0);
    if (bad.length) out.push(el('h3', '', 'Dangerous for you'), ...bad.map(t => heroLine(t.id, 'Your win rate against this hero', pct(t.delta), 'r')));
    if (bought.length && s.hero === S.me) out.push(el('h3', '', 'Enemy items, from the scoreboard'), ...bought.map(i => el('div', 'li', el('span', 'slot', avatar(i)), el('div', 't', el('b', '', name(i))), el('div', 'row', S.seen[i].map(k => itemPic(k))))));
    if (s.optional.length) out.push(el('h3', '', 'If the match changes'), ...s.optional.map(f => el('div', 'li', el('div', 't', el('b', '', f.item), el('small', '', f.trigger)))));
    return out;
  }
  function heroLine(id, sub, right, cls, fn) {
    return btn('li', fn || (() => { S.look = id; S.tab = 'counters'; go(); }), el('span', 'slot', avatar(id)), el('div', 't', el('b', '', name(id)), el('small', '', sub)), el('b', cls, right));
  }
  const views = {
    setup() {
      if (!S.me && S.ally.length) return [el('h2', '', 'Which hero are you?'), el('div', 'dim', 'Your team was detected. Tap your hero to get the setup.'),
        ...S.ally.map(i => heroLine(i, H(i).roles.join(', '), 'This is me', 'g', () => { S.me = i; S.ally = S.ally.filter(x => x !== i); S.guess = S.guess.filter(x => x !== i); S.meNew = !S.sure; const l = E.lanesOf(i); if (!l.includes(S.lane)) S.lane = l[0]; go(); })), btn('act', () => open('me'), 'Another hero')];
      if (!S.me) return [el('h2', '', 'Choose your hero'), el('p', 'dim', 'Then add each enemy as they lock in. Items, emblem, talents and spell adjust after every pick.'), btn('pri', () => open('me'), 'Choose hero')];
      const s = E.setup(S.me, S.lane, S.foe, S.game, real()), chip = (v, t) => btn('chip' + (!!S.game === v ? ' on' : ''), () => { S.game = v; go(); }, t);
      const mode = [el('div', 'row', chip(true, 'The game buys for me'), chip(false, 'I buy myself'))];
      if (S.game) mode.push(el('div', 'it change', el('div', '',
        el('b', '', !S.foe.length ? 'Save this build in the game' : s.swaps.length ? `Change ${s.swaps.length} item${s.swaps.length > 1 ? 's' : ''} in your build` : 'No changes, your build fits'),
        el('small', '', s.mine ? 'Compared with your build, read from the shop.' : 'Open the shop in the match once (Recommended page) so DraftMate can read your real build. Until then this assumes the standard build.'),
        !S.foe.length ? el('small', '', 'Save these six items in this order for ' + name(S.me) + '. In each match you only change what is shown here.')
          : s.swaps.map(x => el('div', 'row', itemPic(x.replaces), el('span', '', x.replaces + ' \u2192 '), itemPic(x.item), el('b', '', x.item))))));
      return [...mode, ...setupBody(s, S.foe)]; },
    pick() {
      const l = E.picks(S.lane, S.ally, S.foe, S.ban, S.favOnly && S.fav.length ? S.fav : null).slice(0, 15), lane = LANES.find(x => x[0] === S.lane)[1];
      return [el('h2', '', `Best ${lane} picks`), el('div', 'dim', S.foe.length ? 'Ranked against ' + S.foe.map(name).join(', ') : 'Ranked by current win rate. Add enemies for counter picks.'),
        el('div', 'row', btn('chip' + (S.favOnly ? ' on' : ''), () => { S.favOnly = !S.favOnly; if (S.favOnly && !S.fav.length) open('fav'); go(); }, 'Only heroes I play'), btn('chip', () => open('fav'), `Edit list (${S.fav.length})`)),
        ...l.map(p => heroLine(p.id, [p.good.length && 'beats ' + p.good.map(name).join(', '), p.withA.length && 'fits ' + p.withA.map(name).join(', '), p.bad.length && 'weak to ' + p.bad.map(name).join(', ')].filter(Boolean).join(' · ') || 'no strong matchup either way',
          pct(p.score), p.score >= 0 ? 'g' : 'r', () => { S.me = p.id; S.tab = 'setup'; go(); })), l.length ? null : el('p', 'dim', 'None of your heroes fit this lane.')];
    },
    ban() { return [el('h2', '', 'Best bans'), el('div', 'dim', S.me ? 'Weighted toward heroes that beat ' + name(S.me) : 'Choose your hero for personal bans.'),
      ...E.bans(S.me, S.ally, [...S.ban, ...S.foe]).slice(0, 12).map(b => heroLine(b.id, (b.hurts.length ? 'beats ' + b.hurts.map(name).join(', ') + ' · ' : '') + `banned in ${(b.ban * 100).toFixed(0)}% of games`, 'Mark banned', 'dim', () => { if (S.ban.length < 10) S.ban.push(b.id); go(); }))]; },
    counters() {
      const id = S.look || S.me; if (!id) return [el('h2', '', 'Counters for every hero'), el('p', 'dim', 'Choose any hero to see who beats them and how to build against those heroes.'), btn('pri', () => open('look'), 'Choose hero')];
      const c = E.counters(id), foes = c.weak.map(x => x.id), s = E.setup(id, E.lanesOf(id).includes(S.lane) ? S.lane : E.lanesOf(id)[0], foes);
      return [el('div', 'meRow', el('span', 'slot big full', avatar(id)), el('div', '', el('b', '', name(id)), el('span', 'dim', H(id).roles.join(', '))), btn('act', () => open('look'), 'Other hero')),
        el('div', 'two', el('div', '', el('h3', '', `Counter ${name(id)} with`), c.weak.map(x => heroLine(x.id, 'win rate against ' + name(id), pct(-x.d), 'g'))),
          el('div', '', el('h3', '', `${name(id)} is strong against`), c.strong.map(x => heroLine(x.id, 'win rate for ' + name(id), pct(x.d), 'g')))),
        el('h3', '', `Playing ${name(id)} into these counters`), ...setupBody(s, foes)];
    },
    home() {
      const st = JSON.parse(N.status()), step = (done, t, sub, label, fn) => el('div', 'step', el('div', '', el('b', '', t), el('small', '', sub)), done ? el('b', 'g', 'On') : btn('pri', fn, label));
      return [el('h2', '', 'Run DraftMate over the game'),
        step(st.overlay, 'Show over other apps', 'Needed for the floating button. If Android blocks it: App info, menu, Allow restricted settings.', 'Allow', () => N.askOverlay()),
        step(st.usage, 'Start with Mobile Legends', 'Lets DraftMate see which app is open, so it appears by itself when the game starts and hides when you leave.', 'Allow', () => N.askUsage()),
        step(st.battery, 'Keep running in the background', 'Stops Android from closing DraftMate to save battery.', 'Allow', () => N.askBattery()),
        el('div', 'step', el('div', '', el('b', '', 'Detect picks when the game starts'), el('small', '', 'Android asks to share the screen each time the game starts. Tap yes and choose the whole screen. Pictures stay on your phone.' + (st.look ? ` Last look: ${st.look}.` : ''))),
          btn(st.autoDetect ? 'pri' : 'act', () => { N.toggleDetect(); render(); }, st.autoDetect ? 'On' : 'Off')),
        el('div', 'step', el('div', '', el('b', '', 'Background helper'), el('small', '', st.running ? 'Running. It waits for Mobile Legends and also starts after a reboot.' : 'Stopped. Start it once and it stays on.')),
          btn(st.running ? 'act' : 'pri', () => { st.running ? N.stop() : N.start(); setTimeout(render, 500); }, st.running ? 'Stop' : 'Start')),
        el('div', 'step', el('div', '', el('b', '', 'Updates'), el('small', '', `DraftMate ${st.version}. Game patch ${E.patch}, ${E.heroes.length} heroes, data from ${E.updated.slice(0, 10)}.`)), btn('pri', () => N.sync(), 'Update now')),
        el('div', 'step', el('div', '', el('b', '', 'Update automatically'), el('small', '', st.auto && !st.install ? 'Needs your permission to install updates.' : 'Checks each time Mobile Legends starts and installs new versions on Wi-Fi, never during a match. Android may ask you to confirm.')),
          st.auto && !st.install ? btn('pri', () => N.askInstall(), 'Allow') : btn(st.auto ? 'pri' : 'act', () => { N.toggleAuto(); render(); }, st.auto ? 'On' : 'Off')),
        el('p', 'dim', 'You confirm items, emblem and spell in the game yourself. Mobile Legends has no official way for other apps to set them. Unofficial, not affiliated with Moonton.')];
    }
  };
  const TABS = [['setup', 'Setup'], ['pick', 'Pick'], ['ban', 'Ban'], ['counters', 'Counters']];
  function render() {
    if (!N && S.tab === 'home') S.tab = 'setup';
    sendItems();
    if (picker) { const g = app.querySelector('.grid'), y = g ? g.scrollTop : 0; app.replaceChildren(drawPicker()); app.querySelector('.grid').scrollTop = y; return; }
    const tabs = N && !OVERLAY ? [['home', 'Start'], ...TABS] : TABS;
    app.replaceChildren(el('header', '', tabs.map(([k, t]) => btn('tab' + (S.tab === k ? ' on' : ''), () => { S.tab = k; go(); }, t)), el('span', 'sp'), OVERLAY && N ? btn('act', () => N.close(), 'Close') : null),
      el('main', '', S.tab === 'home' ? null : drawDraft(), el('div', 'out', views[S.tab]())));
  }

  async function boot() {
    const read = async () => { const raw = {}; for (const f of FILES) raw[f] = N ? JSON.parse(N.data(f)) : await (await fetch('data/' + f + '.json')).json(); return raw; };
    try { E = Engine.create(await read()); }
    catch (err) { if (!N) throw err; N.resetData(); E = Engine.create(await read()); } // broken download: use the bundled copy
    load(); pull(); render();
  }
  // Called from Android when a view becomes visible or new data has arrived.
  window.dmRefresh = () => { if (!E) return; load(); pull(); picker = null; render(); };
  window.dmMerge = d => { const r = merge(d); go(); return r; };
  window.dmReload = () => location.reload();
  window.dmBack = () => { if (picker) { picker = null; render(); return true; } return false; };
  boot();
})();
