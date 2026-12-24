'use strict';
// The page for phones. This phone has a key of its own, made here, which cannot be copied out of it. Whatever its person
// says yes to is signed with that key. The machine that serves this page shows things and carries what was signed.

const main = document.getElementById('main');
const tabs = document.getElementById('tabs');
const sheet = document.getElementById('sheet');
const note = document.getElementById('note');
const text = new TextEncoder();
let me = null;       // {person, key, house, machine, privateKey}
let who = null;      // what the house says of this person
let tab = 'house';
let own = false;     // whether the house made its certificate itself
let framed = null;   // the page of a program's own that is shown now, if one is: its frame, and whose it is
const STRANGER = /does not know this phone/;
let timer = 0;
let turns = 0;

// ── small things ──

/** An element with properties and children. Text goes in as text, never as markup. */
function el(kind, props, ...children) {
  const e = document.createElement(kind);
  for (const [k, v] of Object.entries(props || {})) {
    if (k === 'on') e.addEventListener('click', v);
    else if (k in e && k !== 'list') e[k] = v;
    else e.setAttribute(k, v);
  }
  for (const c of children.flat()) if (c !== null && c !== undefined && c !== false) e.append(c);
  return e;
}

function say(s) {
  note.textContent = s;
  note.hidden = false;
  clearTimeout(say.t);
  say.t = setTimeout(() => { note.hidden = true; }, 5000);
}

/** Put this on the page. What is there already stays, so that nobody loses their place when nothing has changed. */
function show(...all) {
  const next = el('main', {}, ...all.flat(2));
  if (next.innerHTML !== main.innerHTML) main.replaceChildren(...next.childNodes);
}

const b64 = bytes => btoa(String.fromCharCode(...new Uint8Array(bytes)));
const unb64 = s => Uint8Array.from(atob(s), c => c.charCodeAt(0));
const hex = bytes => [...new Uint8Array(bytes)].map(b => b.toString(16).padStart(2, '0')).join('');
const sha256 = data => crypto.subtle.digest('SHA-256', data);
const joined = parts => new Uint8Array(parts.flatMap(p => [...p]));

/** A text or bytes as hermod signs them: the length in four bytes, and then the bytes. */
function field(v) {
  const b = typeof v === 'string' ? text.encode(v) : new Uint8Array(v);
  return joined([[b.length >>> 24 & 255, b.length >>> 16 & 255, b.length >>> 8 & 255, b.length & 255], b]);
}

function moment(ms) {
  const d = new DataView(new ArrayBuffer(8));
  d.setUint32(0, Math.floor(ms / 2 ** 32));
  d.setUint32(4, ms >>> 0);
  return new Uint8Array(d.buffer);
}

// ── what is kept on this phone ──

function store(mode, work) {
  return new Promise((ok, no) => {
    const o = indexedDB.open('hermod', 1);
    o.onupgradeneeded = () => o.result.createObjectStore('me');
    o.onerror = () => no(o.error);
    o.onsuccess = () => {
      const t = o.result.transaction('me', mode);
      const r = work(t.objectStore('me'));
      t.oncomplete = () => { o.result.close(); ok(r.result); };
      t.onerror = () => no(t.error);
    };
  });
}
const recall = () => store('readonly', s => s.get('me'));
const keep = v => store('readwrite', s => s.put(v, 'me'));
const forget = () => store('readwrite', s => s.delete('me'));

// ── asking ──

async function post(path, body) {
  let r;
  try {
    r = await fetch(path, {method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body)});
  } catch (e) {
    throw Object.assign(new Error('The house cannot be reached. Is this phone on the home network?'), {unreached: true});
  }
  const o = await r.json();
  if (o.error) throw new Error(o.error.charAt(0).toUpperCase() + o.error.slice(1));
  return o;
}

const pause = ms => new Promise(r => setTimeout(r, ms));

/** Go on with something that was begun. A phone that was asleep for a moment, or between two rooms, asks again. */
async function goOn(body) {
  for (let tries = 1; ; tries++) {
    try { return await post('/talk', body); } catch (e) { if (!e.unreached || tries === 10) throw e; }
    await pause(2000);
  }
}

const sign = async data => b64(await crypto.subtle.sign('Ed25519', me.privateKey, data));

/**
 * Ask the house something. If it takes a signature, this phone gives it: the person has said yes before this is called.
 * With `more`, and `pieces` among what is asked, an answer is read as it is written: `more` is given what was written
 * since it was last called. The answer at the end is the whole, and is what counts.
 */
async function call(what, args, more) {
  const a = JSON.stringify(args || {});
  const at = Date.now();
  const nonce = hex(crypto.getRandomValues(new Uint8Array(16)));
  const bytes = joined([field('hermod/3'), field('page'), field(me.house), field(me.machine), field(me.person), field(me.key), moment(at), field(nonce), field(what), field(await sha256(text.encode(a)))]);
  let o = await post('/call', {person: me.person, key: me.key, what, args: a, at, nonce, signature: await sign(bytes)});
  while (o.sign || o.wait) {
    if (o.more && more) more(o.more);
    o = await goOn(o.sign ? {talk: o.talk, signature: await sign(unb64(o.sign))} : {talk: o.talk});
  }
  return o.data;
}

/** Run something for a button: it waits, and what goes wrong is said. */
async function busy(button, work) {
  if (button) button.disabled = true;
  try { return await work(); } catch (e) { say(e.message); return undefined; } finally { if (button) button.disabled = false; }
}

// ── saying yes ──

function closeSheet() { framed = null; sheet.close(); sheet.replaceChildren(); }

function open(...all) {
  if (framed && !all.flat().some(x => x && x.contains && x.contains(framed.frame))) framed = null; // whatever else is shown, no program's page is behind it
  sheet.replaceChildren(...all.flat().filter(Boolean));
  if (!sheet.open) sheet.showModal();
}

/** Show in sentences what will change, and let this phone sign it when the person says yes. */
async function change(args, done) {
  // This phone also signs what a machine is asked to name a camera of this person's: it says so, because the app does not.
  confirmed(await call('plan', {senses: 'yes', ...args}), done);
}

function confirmed(plan, done) {
  const yes = el('button', {className: 'main', on: () => busy(yes, async () => {
    await call('sign', {plan: plan.plan});
    closeSheet();
    say('Signed');
    await (done || draw)();
  })}, 'Sign');
  open(el('h2', {}, 'This will change'), plan.says.map(s => el('p', {className: s.startsWith('  ') ? 'quiet' : ''}, s.trim().charAt(0).toUpperCase() + s.trim().slice(1))),
    el('div', {className: 'buttons'}, yes, el('button', {on: closeSheet}, 'Leave it')));
}

// ── the house ──

const KIND = {free: 'free', lent: 'lent', busy: 'busy', 'coming back': 'coming'};

let proposals = {at: 0, all: []}; // asked for less often: they come from each machine where this person's programs live

let told = {at: 0, all: []}; // what programs have told this person and ask them: it waits on the machines where those programs live

async function drawHouse() {
  if (Date.now() - proposals.at > 60000) {
    const p = await call('proposals').catch(() => ({proposals: []}));
    proposals = {at: Date.now(), all: p.proposals, silent: p.silent};
  }
  if (Date.now() - told.at > 30000) told = {at: Date.now(), all: (await call('told').catch(() => ({told: []}))).told};
  const s = await call('status');
  const machines = [...s.machines].sort((a, b) => (b.offers.length > 0) - (a.offers.length > 0) || b.there - a.there || a.name.localeCompare(b.name));
  return [el('h1', {}, who.house),
    // A program's own words, and so in another dress than anything that the house itself says or asks to have signed.
    told.all.map(t => el('div', {className: 'card told'},
      el('h3', {}, (t.answers ? 'A question from ' : 'A note from ') + t.program), el('p', {className: 'quiet'}, 'In its own words, not the house\u2019s:'), el('p', {className: 'own'}, t.text),
      el('div', {className: 'buttons'},
        t.answers ? t.answers.map(a => el('button', {on: () => answering(t, a)}, a)) : null,
        t.opens ? el('button', {on: e => busy(e.currentTarget, async () => talk(t.program, await call('say', {program: t.program, frame: t.opens, keep: 'yes'})))}, 'Open ' + t.program) : null,
        el('button', {className: 'no', on: e => busy(e.currentTarget, async () => { await call('told-done', {machine: t.machine, id: t.id}); told.at = 0; await draw(); })}, t.answers ? 'No answer' : 'Put away')))),
    proposals.all.map(x => el('div', {className: 'card asks'},
      el('h3', {}, x.program + ' asks'), el('p', {}, x.says),
      // What is done at a computer is shown here, and done there by somebody who could have typed it.
      // Somebody asks for a camera or a microphone of this person's. There is no no: not to answer is one.
      x.asking ? el('p', {className: 'quiet'}, 'Not to answer is no. They are told nothing either way.') : null,
      x.where === 'computer' ? el('p', {className: 'quiet'}, 'This is done at a computer: at ' + x.machine + ', hermod yes ' + x.number) : null,
      el('div', {className: 'buttons'},
        x.where === 'computer' ? null : el('button', {className: 'main', on: e => busy(e.currentTarget, () => looked(x))}, 'Look at it'),
        x.asking ? null : el('button', {className: 'no', on: e => busy(e.currentTarget, () => answered(x))}, 'No')))),
    (proposals.silent || []).length ? el('p', {className: 'quiet'}, 'Gave no answer that could be used, so what waits there for you is not known: ' + proposals.silent.join(', ')) : null,
    machines.length ? machines.map(machine) : el('p', {className: 'quiet'}, 'There is nothing here for you yet.')];
}

/**
 * An answer to a program's question, before it is signed: the program's words once more, and the answer chosen. This
 * phone signs exactly those, the answers that were offered and the moment; the program is handed that. Nothing in the
 * house changes by it, and it looks like nothing that the house asks to have signed.
 */
function answering(t, chosen) {
  const yes = el('button', {className: 'main', on: () => busy(yes, async () => {
    const at = Date.now();
    const bytes = joined([field('hermod/3'), field('answer'), field(me.house), field(t.programId), field(me.person), field(me.key), field(t.id), field(t.text), field(t.answers.join('\n')), field(chosen), moment(at)]);
    await call('answer', {machine: t.machine, id: t.id, chosen, at: String(at), signature: await sign(bytes)});
    closeSheet();
    say('Answered, and signed');
    told.at = 0;
    await draw();
  })}, 'Sign my answer');
  open(el('div', {className: 'told'}, el('h2', {tabIndex: -1, autofocus: true}, 'A question from ' + t.program), el('p', {className: 'quiet'}, 'In its own words, not the house\u2019s:'), el('p', {className: 'own'}, t.text),
    el('p', {}, 'Your answer: ', el('strong', {}, chosen)),
    el('p', {className: 'quiet'}, 'This phone signs the question and your answer, and ' + t.program + ' is handed that. Nothing in the house changes by it.'),
    el('div', {className: 'buttons'}, yes, el('button', {on: closeSheet}, 'Leave it'))));
}

/** What a program proposed, looked at: a change to the house's list is said in the house's words and signed; an invitation is shown to whoever it is for. */
async function looked(x) {
  if (x.change === 'invite') {
    await call('decline', {machine: x.machine, number: x.number, done: 'yes'});
    proposals.at = 0;
    return picture({invite: 'yes', name: x.args.name, groups: x.args.groups || '', for: x.args.for || ''}, x.args.name + ' scans this', 'With the camera of their own phone, on the home network');
  }
  // What a machine does for itself is asked of that machine, and the proposal is done.
  if (x.change === 'update' || x.change === 'restart') {
    return itself(x.args.machine, x.change, !!x.args.all, async () => { await call('decline', {machine: x.machine, number: x.number, done: 'yes'}); proposals.at = 0; await draw(); });
  }
  return change({change: x.change || 'allow', ...x.args}, () => answered(x, 'signed'));
}

/** Signed or not, the proposal is done with: the program that made it can ask what became of it. */
async function answered(x, how) {
  await call('decline', how ? {machine: x.machine, number: x.number, [how]: 'yes'} : {machine: x.machine, number: x.number});
  proposals.at = 0;
  await draw();
}

function machine(m) {
  const rows = m.offers.map(o => el('div', {className: 'row'}, el('span', {}, o.what), el('span', {className: 'state ' + KIND[o.state]}, o.state)));
  const title = el('div', {className: 'row'}, el('h3', {}, m.name), m.there ? (rows.length ? '' : el('span', {className: 'state here'}, 'here')) : el('span', {className: 'state away'}, 'away'));
  const buttons = m.there && m.hand ? el('div', {className: 'buttons'},
    el('button', {on: () => mineFor(m)}, 'Mine now'),
    el('button', {on: e => busy(e.currentTarget, async () => { say((await call('mine', {machine: m.name, release: 'yes'})).text); await draw(); })}, 'Give back'),
    el('button', {on: e => busy(e.currentTarget, async () => { const l = await call('look', {machine: m.name}); open(el('h2', {}, m.name), el('p', {className: 'said'}, l.text), el('div', {className: 'buttons'}, el('button', {on: closeSheet}, 'Close'))); })}, 'How is it?')) : null;
  // A machine that gives rooms says so among what it offers, to whoever may have one.
  const rooms = m.there && m.offers.some(o => o.kind === 'service' && o.what === 'rooms') ? el('div', {className: 'buttons'}, el('button', {on: e => busy(e.currentTarget, () => room(m.name, undefined, m.offers.some(o => o.kind === 'card')))}, 'Your room')) : null;
  // A program of the house that answers its people is among what its machine offers, to whoever may talk with it.
  const programs = m.there ? m.offers.filter(o => o.kind === 'service' && o.what.startsWith('program ')).map(o => o.what.slice(8)) : [];
  const talks = programs.length ? el('div', {className: 'buttons'}, programs.map(name => el('button', {on: () => talk(name)}, 'Talk with ' + name))) : null;
  // A machine that was told to brings itself up to date and starts again when it is asked: it says so among what it offers, to whoever was given that.
  const upkeep = m.there && m.offers.some(o => o.kind === 'service' && o.what === 'upkeep') ? el('div', {className: 'buttons'},
    el('button', {on: () => itself(m.name, 'update')}, 'Bring up to date'), el('button', {on: () => itself(m.name, 'restart')}, 'Start again')) : null;
  return el('section', {className: 'card'}, title, m.there ? rows : (m.heard ? el('p', {className: 'quiet'}, 'Last heard ' + m.heard) : null), buttons, rooms, talks, upkeep);
}

/**
 * A machine is asked to bring itself up to date, or to start again. Said once more before it is asked: it cannot be
 * taken back. The machine's own door decides, and writes down who asked.
 */
function itself(machine, what, all, after) {
  const yes = el('button', {className: 'main', on: () => busy(yes, async () => {
    const r = await call(what, all ? {machine, all: 'yes'} : {machine});
    closeSheet();
    say(machine + ': ' + r.text);
    await (after || draw)();
  })}, what === 'update' ? 'Bring it up to date' : 'Start it again');
  open(el('h2', {tabIndex: -1, autofocus: true}, what === 'update' ? 'Bring ' + machine + ' up to date' : 'Start ' + machine + ' again'),
    el('p', {}, what === 'restart' ? 'This ends whatever runs on ' + machine + ', also what the house does there. Work on its cards is given its notice first.'
      : all ? 'It asks its archives for news and brings up to date everything that is installed on it, also the kernel, the drivers, docker and systemd. Work on its cards is given its notice first.'
      : 'It asks its archives for news and brings up to date what is installed on it. The kernel, the drivers, docker and systemd are left out.'),
    el('div', {className: 'buttons'}, yes, el('button', {on: closeSheet}, 'Leave it')));
}

/**
 * Talking with a program of the house. What is said goes to it as this phone's person, signed by this phone like any
 * other question; what it answers is its own words, and is shown as that.
 */
function talk(name, answer) {
  const words = el('textarea', {rows: 3, autocapitalize: 'sentences', 'aria-label': 'Say to ' + name});
  const go = el('button', {className: 'main', on: () => busy(go, async () => {
    if (!words.value.trim()) return;
    // What the program writes is read as it writes it, if it answers in pieces; its answer takes the place of that when it is whole.
    const growing = el('p', {className: 'said'});
    words.before(growing);
    try { talk(name, await call('say', {program: name, text: words.value.trim(), keep: 'yes', pieces: 'yes'}, more => { growing.textContent += more; })); } finally { growing.remove(); }
  })}, 'Say');
  framed = null;
  let shown = null;
  if (answer && answer.frame) {
    // A page of the program's own. It is shut in before it is fetched: it runs its scripts and can do nothing else.
    const frame = document.createElement('iframe');
    frame.setAttribute('sandbox', 'allow-scripts');
    frame.setAttribute('referrerpolicy', 'no-referrer');
    frame.title = 'A page of ' + name + "'s own";
    frame.src = '/frame/' + answer.frame;
    framed = {frame, name, busy: false};
    shown = el('div', {className: 'framed'}, el('p', {className: 'bar'}, 'A page of ' + name + "'s own. The house asks you for nothing in here: no PIN, and nothing to sign."), frame);
  }
  open(el('h2', {tabIndex: -1, autofocus: true}, name), el('p', {className: 'quiet'}, 'A program of the house. What it answers is its own.'),
    answer && answer.text ? el('p', {className: 'said'}, answer.text) : null, shown,
    words, el('div', {className: 'buttons'}, go, el('button', {on: closeSheet}, 'Close')));
}

// What a program's page says, it says to its program and to nobody else: as this phone's person, one thing at a time.
// It comes from the frame that is shown and from no other window; what is here cannot be reached from in there.
window.addEventListener('message', async e => {
  const f = framed;
  if (!f || e.source !== f.frame.contentWindow) return;
  const m = e.data;
  if (!m || typeof m.say !== 'string' || typeof m.id !== 'number') return;
  const back = a => { if (framed === f && f.frame.contentWindow) f.frame.contentWindow.postMessage(Object.assign({id: m.id}, a), '*'); };
  if (f.busy) { back({failed: 'one thing at a time'}); return; }
  if (!m.say || m.say.length > 100000) { back({failed: m.say ? 'that is too much to say at once' : 'there is nothing said'}); return; }
  f.busy = true;
  try {
    const a = await call('say', {program: f.name, frame: m.say, keep: 'yes'});
    if (framed !== f) return;
    if (a.frame) talk(f.name, a); else back({text: a.text || ''});
  } catch (x) {
    back({failed: x.message});
  } finally {
    f.busy = false;
  }
});

/**
 * Somebody's own room on a machine: opening it with the key for SSH of the computer that they will come in from, where
 * it is and how to come in, and stopping it. A room is taken away at a computer.
 *
 * @param card whether that machine has a card that might come with the room
 */
async function room(machine, said, card) {
  const m = (await call('room', {machine, ...said})).machines[0];
  const memory = m.megabytes % 1024 === 0 ? m.megabytes / 1024 + ' GB' : m.megabytes + ' MB';
  const way = 'ssh -p ' + m.port + ' ' + m.user + '@' + m.address;
  const away = m.outside ? 'ssh -p ' + m.port + ' ' + m.user + '@' + m.outside : ''; // a second address of the machine, for whoever is not at home
  const lines = []; // one list: a sheet takes what it is given, and lists in it, and no lists within those
  const opens = label => {
    const key = el('textarea', {rows: 3, placeholder: 'ssh-ed25519 AAAA…', autocomplete: 'off', autocapitalize: 'none', spellcheck: false, 'aria-label': 'Your public key for SSH'});
    lines.push(el('p', {}, 'Whoever has the key that you put here comes into the room. It is the public key for SSH of the computer that you will come in from. There, this shows it, in one line:'),
      el('p', {className: 'code'}, 'cat ~/.ssh/id_ed25519.pub'), key,
      el('div', {className: 'buttons'}, el('button', {className: 'main', on: e => busy(e.currentTarget, () => room(machine, {key: key.value.trim()}, card))}, label),
        card ? el('button', {on: e => busy(e.currentTarget, () => room(machine, {key: key.value.trim(), card: ''}, card))}, label + ', with the card of ' + machine) : null));
  };
  if (!m.room) {
    lines.push(el('p', {}, 'You have no room on ' + machine + (m.free > 0 ? '.' : ', and all of its rooms are taken.')));
    if (m.free > 0) opens('Open a room');
  } else {
    lines.push(el('p', {}, (m.runs ? 'It runs: ' : 'It is stopped, and what is in it is still there. It has ') + m.cpus + ' processors, ' + memory + ' of memory, ' + m.gigabytes + ' GB of disk' + (m.card ? ', and the card of ' + machine : '') + '.'));
    if (!m.runs) opens('Start it again');
  }
  if (m.room && m.runs) lines.push(el('p', {}, 'To come in, from that computer:'), el('p', {className: 'code'}, way), copies(way),
    away ? el('p', {}, 'When you are not at home:') : null, away ? el('p', {className: 'code'}, away) : null, away ? copies(away) : null,
    m.key ? el('p', {className: 'quiet'}, 'The first time, ssh shows the key of what answers. Yours is ' + m.key) : null,
    el('p', {className: 'quiet'}, 'It reaches the internet, and nothing of the house. Whoever runs ' + machine + ' can see what runs in it. It is taken away at a computer: hermod room --drop'));
  open(el('h2', {tabIndex: -1, autofocus: true}, 'Your room on ' + machine), lines,
    el('div', {className: 'buttons'},
      m.room && m.runs ? el('button', {className: 'no', on: () => open(el('h2', {}, 'Stop your room on ' + machine + '?'), el('p', {}, 'What runs in it ends. What is in it stays, and it can be started again.'),
        el('div', {className: 'buttons'}, el('button', {className: 'no', on: e => busy(e.currentTarget, () => room(machine, {close: 'yes'}, card))}, 'Stop it'), el('button', {on: () => room(machine, undefined, card)}, 'Leave it')))}, 'Stop the room') : null,
      el('button', {on: closeSheet}, 'Close')));
}

function mineFor(m) {
  const choose = (label, minutes) => el('button', {on: e => busy(e.currentTarget, async () => { const r = await call('mine', {machine: m.name, minutes}); closeSheet(); say(r.text.charAt(0).toUpperCase() + r.text.slice(1)); await draw(); })}, label);
  const midnight = new Date();
  midnight.setHours(24, 0, 0, 0);
  open(el('h2', {}, 'Keep ' + m.name + ' for yourself'), el('p', {className: 'quiet'}, 'Nothing new begins on it. What runs for others gets its minute to finish.'),
    el('div', {className: 'buttons'}, choose('2 hours', 120), choose('Until midnight', Math.max(1, Math.round((midnight - Date.now()) / 60000))), choose('12 hours', 720), el('button', {on: closeSheet}, 'Leave it')));
}

// ── asking a model ──

const asked = []; // gone when the page is closed: what was asked is written down nowhere
let begun = '';   // a question that is being typed, while somebody looks at another tab

async function drawAsk() {
  const {models} = await call('models');
  const question = el('textarea', {id: 'q', placeholder: 'What would you like to know?', value: begun});
  question.addEventListener('input', () => { begun = question.value; });
  const model = el('select', {id: 'm'}, models.length > 1 ? el('option', {value: ''}, 'Any that is free') : null, models.map(m => el('option', {value: m}, m)));
  const answers = el('div', {id: 'answers'});
  const redraw = (at = document.getElementById('answers')) => at && at.replaceChildren(...asked.map(a => el('section', {className: 'card'}, el('p', {className: 'quiet'}, a.q), el('p', {className: 'said'}, a.a || 'Working on it…'))));
  const go = el('button', {className: 'main', on: () => {
    const q = question.value.trim();
    if (!q) return;
    const a = {q, a: ''};
    asked.unshift(a);
    question.value = begun = '';
    redraw();
    // It is read as it is written; the whole takes its place when it is there.
    call('ask', {prompt: q, model: model.value, pieces: 'yes'}, more => { a.a += more; redraw(); }).then(r => { a.a = r.text; }, e => { a.a = e.message; }).finally(() => redraw());
  }}, 'Ask');
  redraw(answers);
  return [el('h1', {}, 'Ask a model'),
    models.length ? [el('label', {htmlFor: 'q'}, 'Your question'), question, el('label', {htmlFor: 'm'}, 'Model'), model, el('div', {className: 'buttons'}, go)]
      : el('p', {className: 'quiet'}, 'There is no model in the house now that you may use.'), answers];
}

// ── sharing ──

async function drawSharing() {
  const [can, gave, people, senses] = await Promise.all([call('can'), call('gave', {senses: 'yes'}), who.letsIn || who.lends ? call('people') : null, call('senses').then(s => s.senses, () => [])]);
  const lines = (all, none, button) => all.length ? el('ul', {className: 'lines card'}, all.map(l => el('li', {}, el('span', {}, l.text), button && button(l)))) : el('p', {className: 'quiet'}, none);
  return [el('h1', {}, 'Sharing'),
    who.lends || senses.length ? el('div', {className: 'buttons'}, el('button', {className: 'main', on: e => busy(e.currentTarget, () => lend(people, senses))}, 'Lend something'), who.lends && who.letsIn ? el('button', {on: () => invite(people)}, 'Invite somebody') : null) : null,
    // A camera or a microphone is one person's own: they see here that it is there, and who has it now. Nobody else is told.
    senses.length ? [el('h2', {}, 'Your cameras and microphones'), el('ul', {className: 'lines card'}, senses.map(s => el('li', {}, el('span', {}, s.name + ', a ' + s.sort + ' of ' + s.machine, el('br'),
      el('small', {}, s.person ? s.person + ' has it now, at ' + s.personsMachine + ', until ' + s.until : s.state)))))] : null,
    el('h2', {}, 'What you gave others'),
    lines(gave.lines, 'Nothing yet.', l => el('button', {className: 'no', 'aria-label': 'Stop: ' + l.text, on: e => busy(e.currentTarget, () => change({change: 'stop', id: l.id}))}, 'Stop')),
    el('h2', {}, 'What you may use'),
    lines(can.lines, 'Nothing that is somebody else\'s.'),
    people ? [el('h2', {}, 'Who is in the house'), el('ul', {className: 'lines card'}, people.people.map(p => el('li', {}, el('span', {}, p.name, el('br'), el('small', {}, (p.groups.join(', ') || 'in no group') + ' \u00b7 ' + fours(p.digits)), p.twin ? el('small', {}, el('br'), 'Somebody else has this name too, or one that looks the same') : null, p.confirmed || p.program ? null : el('small', {}, el('br'), 'Not confirmed by the house, so nothing of a camera or a microphone can be given to them yet')), who.letsIn ? el('button', {'aria-label': 'Groups of ' + p.name, on: () => groups(p, people)}, 'Groups') : null)))] : null];
}

/** The digits by which the house knows somebody, in fours: the same that a computer shows with 'hermod people'. */
const fours = digits => digits.replace(/(.{4})(?=.)/g, '$1 ');

const allGroups = people => [...new Set(['household', 'friends', 'guests', ...people.people.flatMap(p => p.groups)])].filter(g => g !== 'admins').sort();

function groups(p, people) {
  open(el('h2', {}, p.name), el('p', {className: 'quiet'}, 'What somebody may do comes from the groups they are in.'),
    el('ul', {className: 'lines'}, allGroups(people).map(g => el('li', {}, g, p.groups.includes(g)
      ? el('button', {className: 'no', 'aria-label': 'Take ' + p.name + ' out of ' + g, on: e => busy(e.currentTarget, () => change({change: 'group-remove', group: g, person: 'id:' + p.person, named: p.name}))}, 'Take out')
      : el('button', {'aria-label': 'Put ' + p.name + ' in ' + g, on: e => busy(e.currentTarget, () => change({change: 'group-add', group: g, person: 'id:' + p.person, named: p.name}))}, 'Put in')))),
    el('div', {className: 'buttons'}, el('button', {on: closeSheet}, 'Close')));
}

async function lend(people, senses) {
  const s = await call('status');
  // Whoever lends nothing of the house and lets nobody in is not told who is in it: they type whom they mean.
  const to = people ? el('select', {id: 'to'}, el('option', {value: 'everyone'}, 'everyone in the house'), allGroups(people).map(g => el('option', {value: 'group:' + g}, 'whoever is in ' + g)), people.people.filter(p => p.name !== who.name).map(p => el('option', {value: 'person:id:' + p.person}, p.name + (p.twin ? ' (' + fours(p.digits) + ')' : ''))))
    : el('input', {id: 'to', autocomplete: 'off', placeholder: 'their name'});
  // A camera or a microphone is given by its owner to one person: with all that its machine said of it, so that what is signed is that one and no other.
  const mine = senses.map((x, i) => el('option', {value: 'own ' + i}, x.machine + ': your ' + x.sort + ' ' + x.name));
  const what = el('select', {id: 'what'}, mine, !who.lends ? null : el('option', {value: 'models', selected: true}, 'any model'), !who.lends ? null : s.machines.flatMap(m => [...new Set(m.offers.map(o => o.kind))].map(k => el('option', {value: m.name + '/' + (k === 'storage' ? k : k + 's')}, m.name + ': its ' + (k === 'storage' ? k : k + 's')))));
  const day = el('select', {id: 'day'}, [['', 'every day'], ['mon,tue,wed,thu,fri', 'weekdays'], ['sat,sun', 'weekends'], ['mon', 'Mondays'], ['tue', 'Tuesdays'], ['wed', 'Wednesdays'], ['thu', 'Thursdays'], ['fri', 'Fridays'], ['sat', 'Saturdays'], ['sun', 'Sundays']].map(d => el('option', {value: d[0]}, d[1])));
  const from = el('input', {id: 'from', type: 'time'});
  const till = el('input', {id: 'till', type: 'time'});
  const lasts = el('select', {id: 'lasts'}, [...(senses.length ? [['once', 'ten minutes, a camera or a microphone']] : []), ['3h', 'three hours'], ['1d', 'a day'], ['7d', 'a week'], ['30d', 'a month'], ['', 'a year']].map(d => el('option', {value: d[0], selected: d[0] === '7d'}, d[1])));
  const tokens = el('input', {id: 'tokens', inputMode: 'numeric', placeholder: 'no limit'});
  // A camera or a microphone is given for ten minutes unless its owner says otherwise.
  const usual = () => { lasts.value = what.value.startsWith('own ') ? 'once' : '7d'; };
  what.addEventListener('change', usual);
  usual();
  const go = el('button', {className: 'main', on: () => busy(go, async () => {
    const meant = what.value.startsWith('own ') ? senses[Number(what.value.slice(4))] : null;
    // What a grant of it says is asked for now, and not each time that this page is looked at.
    const its = meant && (await call('senses', {give: 'yes'})).senses.find(s => s.machine === meant.machine && s.name === meant.name);
    if (meant && !its) throw new Error(meant.machine + ' does not say now what ' + meant.name + ' is');
    // With the name that stood here: it is under the signature, and what is signed opens nothing to anybody whom the house calls otherwise.
    const read = people && people.people.find(p => to.value === 'person:id:' + p.person);
    const a = {change: 'allow', who: to.value.trim(), ...(read ? {named: read.name} : {}), ...(its ? its.args : {what: what.value})};
    if (its && lasts.value === 'once') { a.once = 'yes'; if (from.value || till.value || day.value) throw new Error('Ten minutes are from now: leave the days and the hours out'); return change(a); }
    if (Boolean(from.value) !== Boolean(till.value)) throw new Error('Say both from when and until when, or neither');
    if (from.value) a.when = (day.value || 'daily') + ' ' + from.value + '-' + till.value;
    else if (day.value) a.when = day.value + ' all-day';
    if (lasts.value === 'once') throw new Error('Ten minutes are for a camera or a microphone');
    if (lasts.value) a.for = lasts.value;
    else if (its) a.for = '365d'; // how long a camera is given is always said
    if (tokens.value.trim()) a.tokens = tokens.value.replace(/[^0-9]/g, '');
    await change(a);
  })}, 'Go on');
  open(el('h2', {}, 'Lend something'), el('label', {htmlFor: 'to'}, 'To'), to, el('label', {htmlFor: 'what'}, 'What'), what, el('label', {htmlFor: 'day'}, 'On'), day,
    el('div', {className: 'two'}, el('div', {}, el('label', {htmlFor: 'from'}, 'From'), from), el('div', {}, el('label', {htmlFor: 'till'}, 'Until'), till)),
    el('label', {htmlFor: 'lasts'}, 'For'), lasts, who.lends ? [el('label', {htmlFor: 'tokens'}, 'At most so many tokens a day'), tokens] : null,
    el('div', {className: 'buttons'}, go, el('button', {on: closeSheet}, 'Leave it')));
}

function invite(people) {
  const name = el('input', {id: 'name', autocomplete: 'off'});
  const group = el('select', {id: 'group'}, el('option', {value: ''}, 'no group yet'), allGroups(people).map(g => el('option', {value: g, selected: g === 'household'}, g)));
  const lasts = el('select', {id: 'lasts'}, [['1d', 'a day'], ['3d', 'three days'], ['7d', 'a week'], ['30d', 'a month'], ['', 'a year']].map(d => el('option', {value: d[0], selected: d[0] === ''}, d[1])));
  const outside = el('input', {id: 'outside', type: 'checkbox'});
  const go = el('button', {className: 'main', on: () => busy(go, () => picture({invite: 'yes', name: name.value, groups: group.value, for: lasts.value, ...(outside.checked ? {outside: 'yes'} : {})}, name.value + ' scans this', outside.checked ? 'With the camera of their own phone, which can reach the house from where it is' : 'With the camera of their own phone, on the home network'))}, 'Show the QR code');
  open(el('h2', {}, 'Invite somebody'), el('label', {htmlFor: 'name'}, 'What are they called?'), name, el('label', {htmlFor: 'group'}, 'Put them in'), group, el('label', {htmlFor: 'lasts'}, 'For'), lasts, el('label', {className: 'check'}, outside, 'They are not at home'), el('div', {className: 'buttons'}, go, el('button', {on: closeSheet}, 'Leave it')));
  name.focus();
}

/** Show a QR code, and when a phone has answered it, sign for that phone. */
async function picture(args, title, how) {
  const p = await call('pair', args);
  const [size, path] = [p.picture.slice(0, p.picture.indexOf(' ')), p.picture.slice(p.picture.indexOf(' ') + 1)];
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  for (const [k, v] of Object.entries({viewBox: '0 0 ' + size + ' ' + size, class: 'picture', role: 'img', 'aria-label': 'QR code'})) svg.setAttribute(k, v);
  const d = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  d.setAttribute('d', path);
  svg.append(d);
  open(el('h2', {}, title), svg, el('p', {className: 'quiet'}, how + ', within ten minutes. It is the same as opening ' + p.url), el('div', {className: 'buttons'}, el('button', {on: closeSheet}, 'Leave it')));
  while (sheet.open && svg.isConnected) {
    await pause(1500);
    const a = await call('paired', {pairing: p.pairing});
    if (a.answered && sheet.open && svg.isConnected) { confirmed(a); return; }
  }
}

// ── this phone ──

/** How long something ran, in the words of a clock. */
const lasted = seconds => { const m = Math.floor(seconds / 60); return m === 0 ? 'less than a minute' : m < 60 ? m + ' min' : Math.floor(m / 60) + ' h' + (m % 60 ? ' ' + m % 60 + ' min' : ''); };

async function drawPhone() {
  const [{phones, first}, {used}] = await Promise.all([call('phones'), call('used').catch(() => ({used: []}))]);
  const mine_ = used.find(u => u.me);
  const mine = phones.find(p => p.this);
  // The program that reads the key and writes this comes from the machine with the page, which could write other digits here:
  // so nobody is confirmed by this page.
  return [el('h1', {}, who.name), el('p', {className: 'quiet'}, 'The house knows you by ' + fours(me.person.slice(0, 16)) + '. ' + (who.confirmed ? 'It has confirmed you.' : 'It has not confirmed you yet.')),
    el('p', {className: 'quiet'}, 'These digits tell two people apart.' + (who.confirmed ? '' : ' A camera or a microphone is given only to somebody whom the house has confirmed, and that takes the app: this page cannot do it, and a page that offers to read a picture for the app is not the app. If you joined on this page, ask for a new invitation for the app, which confirms you at once. Coming back there with the words from this page is not enough, because the machine that this page comes from could know them.')), el('p', {className: 'quiet'}, (who.groups.length ? 'In ' + who.groups.join(', ') : 'In no group') + (mine_ ? '. This month: ' + mine_.tokens.toLocaleString() + ' tokens of models' + (mine_.room ? ', and a room for ' + lasted(mine_.room) : '') : '')),
    el('div', {className: 'card'}, el('h3', {}, mine ? mine.name : 'This phone'),
      el('p', {}, 'It has a key of its own that cannot be copied out of it, and signs whatever you say yes to.'),
      mine ? el('p', {className: 'quiet'}, 'Good until ' + mine.until + '. If you lose it, at the computer: hermod phone remove ' + mine.id + ' --lost') : el('p', {className: 'quiet'}, 'It is the only place where your key is, besides the 24 words on your paper.')),
    el('div', {className: 'card'}, el('h3', {}, 'Folders'), el('p', {}, 'Pictures or papers of this phone, kept on a machine of the house as well, and the same on your other devices. The machine cannot read them.'),
      el('div', {className: 'buttons'}, el('button', {on: e => busy(e.currentTarget, () => folders())}, 'Folders'))),
    standalone() ? null : el('div', {className: 'card'}, el('h3', {}, 'Put it on the home screen'), el('p', {}, 'From the menu of the browser. Then it opens like an app.')),
    own ? el('div', {className: 'card'}, el('h3', {}, 'No more warnings'), el('p', {}, 'The browser warns because this house made its certificate itself. If this phone trusts the house, it stops, and nobody can stand in between unseen. The certificate can vouch for this one address and for nothing else.'), el('p', {}, el('a', {href: '/hermod.crt'}, 'The certificate of this page')),
      iPhone ? el('p', {className: 'quiet'}, 'Then: Settings, General, VPN & Device Management, install it; and Settings, General, About, Certificate Trust Settings, switch it on.') : el('p', {className: 'quiet'}, 'On Android then: Settings, Security, Install a certificate, CA certificate.')) : null,
    first || phones.some(p => !p.this) ? [el('h2', {}, 'Your other phones'), phones.some(p => !p.this) ? el('ul', {className: 'lines card'}, phones.filter(p => !p.this).map(p => el('li', {}, p.name, el('small', {}, 'until ' + p.until)))) : null,
      first ? el('div', {className: 'buttons'}, el('button', {on: e => busy(e.currentTarget, () => picture({}, 'Scan this with the other phone', 'With its camera, on the home network'))}, 'Add another')) : null] : null];
}

// ── folders that this person's devices carry to a machine of the house ──

const size = b => b >= 1e9 ? (b / 1e9).toFixed(1) + ' GB' : (b / 1e6).toFixed(1) + ' MB';

function copies(what) {
  return el('button', {on: async e => { await navigator.clipboard.writeText(what).then(() => say('Copied'), () => say('Mark it and copy it by hand')); }}, 'Copy');
}

async function folders(said) {
  let all;
  try { all = await call('folders', said || {}); } catch (e) {
    if (said) throw e; // something that was said is refused: the sheet stays, and why is said
    open(el('h2', {}, 'Folders'), el('p', {}, e.message[0].toUpperCase() + e.message.slice(1) + '.'), el('div', {className: 'buttons'}, el('button', {on: closeSheet}, 'Close')));
    return;
  }
  const app = iPhone ? 'Synctrain' : 'Syncthing-Fork';
  // Whatever can take the cursor first in a sheet gets it, and a field would bring the keyboard up over half of this one.
  open(el('h2', {tabIndex: -1, autofocus: true}, 'Folders'), all.machines.map(m => {
    const mine = el('input', {placeholder: 'The id of this phone, from the app', autocapitalize: 'characters', autocomplete: 'off', spellcheck: false, 'aria-label': 'The id of this phone'});
    return el('div', {}, el('p', {}, m.machine + ' keeps folders of your devices, locked. You keep ' + size(m.kept) + (m.may > 9e18 ? '' : ' of the ' + size(m.may) + ' that you may') + ' there.'),
      m.folders.length ? el('ul', {className: 'lines card'}, m.folders.flatMap(f => [
        el('li', {}, el('span', {}, f.label || 'A folder', el('small', {}, ' ' + (f.stopped ? 'stopped' : size(f.bytes) + (f.wants ? ', ' + size(f.wants) + ' still to come' : '')))),
          el('button', {on: () => give(m, f)}, 'Give')),
        ...(f.given || []).map(g => el('li', {}, el('span', {}, 'given to ' + g.name, el('small', {}, ' until ' + g.until)),
          el('button', {className: 'no', on: e => busy(e.currentTarget, () => change({change: 'stop', id: g.id}, () => folders()))}, 'End it')))])) : null,
      (m.shared || []).length ? [el('p', {}, 'Given to you by others:'), el('ul', {className: 'lines card'}, m.shared.map(g => el('li', {}, el('span', {}, 'A folder of ' + g.of, el('small', {}, g.joined ? ' on a device of yours' : ' not on a device of yours yet')))))] : null,
      (m.shared || []).filter(g => !g.joined).map(g => el('div', {}, el('p', {className: 'said'}, 'To have the folder of ' + g.of + ': in the app on your device, add a folder with this id, for this machine as an untrusted device, and type the password that ' + g.of + ' tells you.'), el('p', {className: 'code'}, g.id), copies(g.id))),
      m.folders.some(f => f.stopped) || m.refused.some(r => /taken away/.test(r.why)) ? el('div', {}, el('p', {className: 'said'}, m.folders.some(f => f.stopped) ? 'What your devices say they have of a folder does not fit, and the list alone took too much, so it was stopped. Take things out of it on your device first.' : 'A folder that you had taken away is not taken again by itself.'),
        el('div', {className: 'buttons'}, el('button', {on: e => busy(e.currentTarget, () => folders({machine: m.machine, again: 'yes'}))}, 'Try again'))) : null,
      m.refused.map(r => el('p', {className: 'said'}, 'Not taken: ' + (r.label || 'a folder') + '. ' + r.why[0].toUpperCase() + r.why.slice(1) + '.')),
      m.waiting ? el('p', {className: 'said'}, size(m.waiting.wants) + ' wants to come, and you may keep ' + size(m.waiting.room) + ' more. Nothing of it comes until it fits.') : null,
      m.devices.length ? el('ul', {className: 'lines card'}, m.devices.map(d => el('li', {}, el('span', {}, d.id.slice(0, 7) + '…', el('small', {}, d.here ? ' here now' : ' not here now')),
        el('button', {className: 'no', on: e => busy(e.currentTarget, () => folders({machine: m.machine, forget: d.id}))}, 'Forget')))) : null,
      el('ol', {className: 'card'},
        el('li', {}, 'Get the app ' + app + '. In it, copy the id of this phone, and put it here:', mine,
          el('div', {className: 'buttons'}, el('button', {on: e => busy(e.currentTarget, () => folders({machine: m.machine, device: mine.value}))}, 'This device is mine'))),
        el('li', {}, 'In the app, add a device with this id, and mark it there as an untrusted device:', el('p', {className: 'code'}, m.id), copies(m.id), el('p', {}, 'and with this address:'), el('p', {className: 'code'}, m.at), copies(m.at)),
        el('li', {}, 'In the app, share a folder with that device, and type a password where the app asks for an encryption password for it. Keep the password: with it, a new phone gets everything back.')));
  }), el('div', {className: 'buttons'}, el('button', {on: closeSheet}, 'Close')));
}

/**
 * Give a folder of one's own to somebody else of the house: a line for the house list, signed like any other. The
 * machine then lets their devices have it; the password they hear from its owner, and from nobody else.
 */
function give(m, f) {
  const who = el('input', {placeholder: 'Their name in the house', autocomplete: 'off', 'aria-label': 'To whom'});
  const long = el('select', {'aria-label': 'For how long'}, [['a week', '7d'], ['a day', '1d'], ['a month', '30d'], ['a year', '']].map(([words, time]) => el('option', {value: time}, words)));
  open(el('h2', {tabIndex: -1, autofocus: true}, 'Give ' + (f.label || 'a folder') + ' to somebody'),
    el('p', {}, 'Their devices then have it too, through ' + m.machine + '. You tell them the id of the folder, as your app shows it, and its password. Whoever has the password reads and changes what is in it.'),
    el('p', {className: 'quiet'}, 'When you end it, nothing new comes to them. What they have by then stays on their devices.'),
    who, long,
    el('div', {className: 'buttons'},
      el('button', {className: 'main', on: e => busy(e.currentTarget, () => change({change: 'allow', who: who.value.trim(), what: 'folder:' + f.folder, ...(long.value ? {for: long.value} : {})}, () => folders()))}, 'Read what would be signed'),
      el('button', {on: e => busy(e.currentTarget, () => folders())}, 'Back')));
}

// ── a phone that the house does not know yet ──

const iPad = /iPad/.test(navigator.userAgent) || /Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1; // it says that it is a Mac
const iPhone = iPad || /iPhone/.test(navigator.userAgent);
const standalone = () => navigator.standalone === true || matchMedia('(display-mode: standalone)').matches;

/**
 * What an iPhone keeps for a page on the home screen is apart from what it keeps in the browser, and the browser forgets
 * after a week. So there the page goes to the home screen first, with the code in its address, and is paired from there.
 */
function homeScreenFirst(code) {
  document.querySelector('link[rel=manifest]').remove(); // it would open the page without the code
  show(el('h1', {}, 'First, the home screen'), el('p', {}, 'On an iPhone this must be on the home screen, or it forgets who you are after a week.'),
    el('ol', {className: 'card'}, el('li', {}, 'Tap \u2026 at the bottom, then Share. On an older iPhone the share button is there itself'), el('li', {}, 'Add to Home Screen'), el('li', {}, 'Open Hermod from there')),
    el('p', {className: 'quiet'}, 'If it asks for a link there, it is this one: ' + location.href),
    el('div', {className: 'buttons'}, el('button', {on: () => begin(code)}, 'Go on in the browser')));
}

async function begin(code) {
  try { await pairing(code); } catch (e) { show(el('h1', {}, 'That did not work'), el('p', {}, e.message), el('div', {className: 'buttons'}, el('button', {on: () => { history.replaceState(null, '', '/'); location.reload(); }}, 'Back'))); }
}

/** The house has been asked to take this phone in, and somebody signs for it, or does not. Its key is kept until its person says otherwise. */
async function untilKnown() {
  const until = Date.now() + 25 * 60000;
  show(el('h1', {}, 'Almost there'), el('p', {}, me.first ? 'Now whoever invited you signs for it.' : 'Now sign for it where you showed the QR code.'), el('p', {className: 'quiet'}, 'If an app asks there whether this phone shows digits: it uses a browser, and has none that would prove anything.'), el('p', {className: 'quiet'}, 'Waiting…'));
  for (;;) {
    try {
      await call('me');
      break;
    } catch (e) {
      if (!e.unreached && !STRANGER.test(e.message)) throw e;
    }
    if (Date.now() > until) {
      show(el('h1', {}, 'Nobody has signed yet'), el('p', {}, 'Ask them to. If they have shown another QR code since, begin again with that.'),
        el('div', {className: 'buttons'}, el('button', {className: 'main', on: () => untilKnown()}, 'Wait longer'), beginAgain()));
      return;
    }
    await pause(2000);
  }
  delete me.waits;
  await keep(me);
  history.replaceState(null, '', '/');
  await start();
}

const beginAgain = () => el('button', {className: 'no', on: async () => { await forget(); location.reload(); }}, 'Begin again');

async function pairing(code) {
  const id = hex(await sha256(text.encode('hermod pairing ' + code)));
  const p = await post('/pairing', {id});
  const isPhone = p.kind === 'phone';
  const guess = iPad ? 'iPad' : iPhone ? 'iPhone' : /Android/.test(navigator.userAgent) ? 'phone' : 'browser';
  const name = el('input', {id: 'name', maxLength: 60, value: isPhone ? p.person + '\'s ' + guess : p.name, readOnly: !isPhone});
  const go = el('button', {className: 'main', on: () => busy(go, async () => {
    if (!name.value.trim()) throw new Error('It needs a name');
    let made;
    if (isPhone) {
      made = await crypto.subtle.generateKey({name: 'Ed25519'}, false, ['sign', 'verify']);
      made = {privateKey: made.privateKey, spki: new Uint8Array(await crypto.subtle.exportKey('spki', made.publicKey))};
    } else {
      made = await newPerson();
    }
    const key = hex(await sha256(made.spki));
    const seal = await crypto.subtle.importKey('raw', text.encode(code), {name: 'HMAC', hash: 'SHA-256'}, false, ['sign']);
    const person = isPhone ? p.personId : key;
    const proof = await crypto.subtle.sign('Ed25519', made.privateKey, joined([field('hermod/3'), field('this key belongs to'), field(person)]));
    await post('/pair', {id, key: b64(made.spki), name: name.value.trim(), seal: b64(await crypto.subtle.sign('HMAC', seal, joined([made.spki, [0], text.encode(name.value.trim())]))), proof: b64(proof)});
    me = {person, key, house: p.houseId, machine: p.machineId, privateKey: made.privateKey, first: !isPhone, waits: id};
    await keep(me);
    await untilKnown();
  })}, isPhone ? 'Make it mine' : 'Join');
  show(el('h1', {}, p.house), el('p', {}, isPhone ? 'Make this phone one of ' + p.person + '\'s?' : p.person + ' invites you, ' + p.name + '.'),
    el('label', {htmlFor: 'name'}, isPhone ? 'What is it called?' : 'Your name'), name, el('div', {className: 'buttons'}, go));
}

/**
 * Somebody whose only device is this phone: a secret, which they write down as 24 words, and the key that comes from it.
 * The secret is one whose keys this browser can make, all that bringing it back will ask for: one engine cannot take
 * in one key in 256 (see keyFrom), and nobody is to write down words that their own browser could never bring back.
 */
async function newPerson() {
  let root, made;
  for (let tries = 0; !made; tries++) {
    root = crypto.getRandomValues(new Uint8Array(32));
    try { await keyFrom(root, 'hermod house key'); made = await personFrom(root); } catch (e) { if (!e.unmade || tries > 20) throw e; }
  }
  const list = (await (await fetch('/words.txt')).text()).trim().split('\n');
  const all = joined([root, new Uint8Array(await sha256(root)).slice(0, 1)]);
  const words = [];
  for (let i = 0; i < 24; i++) {
    let n = 0;
    for (let b = i * 11; b < i * 11 + 11; b++) n = n << 1 | all[b >> 3] >> 7 - b % 8 & 1;
    words.push(list[n]);
  }
  await new Promise(ok => {
    const check = 1 + crypto.getRandomValues(new Uint8Array(1))[0] % 24;
    const typed = el('input', {id: 'word', autocomplete: 'off', autocapitalize: 'none', spellcheck: false});
    show(el('h1', {}, 'Write these words on paper'), el('p', {}, 'They are the only thing that brings your key back if this phone is lost. Whoever has them can do all you can. They are not shown again.'),
      el('ol', {className: 'words card'}, words.map(w => el('li', {}, w))),
      el('label', {htmlFor: 'word'}, 'When you have them: what is word ' + check + '?'), typed,
      el('div', {className: 'buttons'}, el('button', {className: 'main', on: () => { if (typed.value.trim().toLowerCase() === words[check - 1]) ok(); else say('That is not word ' + check); }}, 'I have them')));
  });
  return made;
}

/**
 * The key that a secret brings back: the same as hermod makes of it on a computer. WebKit where it is not Apple's
 * (on Linux) refuses a key that begins with a zero byte, one in 256 of them; said then in words that somebody can
 * act on, and marked, so that a new person is given another secret.
 */
async function keyFrom(root, what) {
  const mac = await crypto.subtle.importKey('raw', root, {name: 'HMAC', hash: 'SHA-256'}, false, ['sign']);
  const seed = new Uint8Array(await crypto.subtle.sign('HMAC', mac, text.encode(what)));
  const pkcs8 = joined([unb64('MC4CAQAwBQYDK2VwBCIEIA=='), seed]);
  let open;
  try { open = await crypto.subtle.importKey('pkcs8', pkcs8, {name: 'Ed25519'}, true, ['sign']); }
  catch (e) { throw e.name === 'DataError' ? Object.assign(new Error('This browser cannot make the key that belongs to these words. Another browser can'), {unmade: true}) : e; }
  const x = (await crypto.subtle.exportKey('jwk', open)).x.replace(/-/g, '+').replace(/_/g, '/');
  return {privateKey: await crypto.subtle.importKey('pkcs8', pkcs8, {name: 'Ed25519'}, false, ['sign']), spki: joined([unb64('MCowBQYDK2VwAyEA'), unb64(x + '=')])};
}

const personFrom = root => keyFrom(root, 'hermod person key');

/** Somebody who was let in with only a phone has another one now, and their paper. */
function restoring() {
  const typed = el('textarea', {id: 'words', autocomplete: 'off', autocapitalize: 'none', spellcheck: false});
  const go = el('button', {className: 'main', on: () => busy(go, async () => {
    const list = (await (await fetch('/words.txt')).text()).trim().split('\n');
    const given = typed.value.toLowerCase().split(/[^a-z]+/).filter(Boolean);
    if (given.length !== 24) throw new Error('There are 24 words, and these are ' + given.length);
    const all = new Uint8Array(33);
    given.forEach((w, i) => {
      const n = list.indexOf(w);
      if (n < 0) throw new Error('\'' + w + '\' is not one of the words that there are');
      for (let b = 0; b < 11; b++) if (n >> 10 - b & 1) all[i * 11 + b >> 3] |= 128 >> (i * 11 + b) % 8;
    });
    const root = all.slice(0, 32);
    if (new Uint8Array(await sha256(root))[0] !== all[32]) throw new Error('One of the words is wrong, or two are the wrong way round');
    const about = await post('/about', {});
    if (hex(await sha256((await keyFrom(root, 'hermod house key')).spki)) === about.houseId) throw new Error('These are the words of the house itself. They do not belong in a phone: at the computer, hermod phone add');
    const made = await personFrom(root);
    const key = hex(await sha256(made.spki));
    me = {person: key, key, house: about.houseId, machine: about.machineId, privateKey: made.privateKey, first: true};
    try { who = await call('me'); } catch (e) { me = null; throw new Error('The house does not know whoever these words belong to'); }
    await keep(me);
    await start();
  })}, 'Bring it back');
  show(el('h1', {}, 'Your 24 words'), el('p', {}, 'The ones that you wrote down when you joined.'), el('label', {htmlFor: 'words'}, 'All of them, in their order'), typed, el('div', {className: 'buttons'}, go, el('button', {on: () => location.reload()}, 'Back')));
}

function nobodyYet() {
  const link = el('input', {id: 'link', autocomplete: 'off', autocapitalize: 'none', spellcheck: false});
  const go = el('button', {className: 'main', on: () => busy(go, async () => {
    if (/^hermod:/.test(link.value.trim())) throw new Error('That picture is for the Hermod app. No page needs it, and one that asks for it is not the app');
    const code = link.value.trim().replace(/^.*#/, '').replace(/\..*$/, ''); // what follows the code is for an app, which can check a certificate
    if (!/^[A-Za-z0-9_-]{22}$/.test(code)) throw new Error('That is not a link from hermod');
    await begin(code);
  })}, 'Go on');
  show(el('h1', {}, 'Hermod'), el('p', {}, 'This phone does not belong to the house yet. At a computer of the house, type'), el('p', {className: 'card'}, 'hermod phone add'), el('p', {}, 'and scan the picture with the camera. If you are new here, ask somebody to invite you.'),
    el('label', {htmlFor: 'link'}, 'Or paste the link here'), link, el('div', {className: 'buttons'}, go, el('button', {on: restoring}, 'I have my 24 words')));
}

// ── beginning ──

const DRAW = {house: drawHouse, ask: drawAsk, sharing: drawSharing, phone: drawPhone};

async function draw() {
  clearTimeout(timer);
  for (const b of tabs.children) if (b.dataset.tab === tab) b.setAttribute('aria-current', 'page'); else b.removeAttribute('aria-current');
  const turn = ++turns;
  try {
    const all = await DRAW[tab]();
    if (turn === turns) show(...all); // somebody who was quicker looks at another tab by now
  } catch (e) {
    if (STRANGER.test(e.message)) return stranger();
    if (turn === turns) show(el('h1', {}, 'Not now'), el('p', {}, e.message), el('div', {className: 'buttons'}, el('button', {className: 'main', on: draw}, 'Try again')));
  }
  if (tab === 'house') timer = setTimeout(() => { if (document.hidden || sheet.open) timer = setTimeout(draw, 5000); else draw(); }, 10000);
}

function stranger() {
  tabs.hidden = true;
  show(el('h1', {}, 'The house does not know this phone any more'), me.first
    ? [el('p', {}, 'You were put out, or your year has ended. Whoever let you in can do it again, at a computer of the house: hermod let-in ' + (who ? who.name : 'and your name')), el('p', {className: 'quiet'}, 'Your key is only here and on your paper, so it is kept.')]
    : [el('p', {}, 'It was taken out, or its year has ended. To bring it back, at the computer: hermod phone add')],
    el('div', {className: 'buttons'}, el('button', {className: 'main', on: start}, 'Try again'), me.first ? null : beginAgain()));
}

/** @param code a QR code that was just scanned: a phone whose key the house knows no more takes that instead of complaining */
async function start(code) {
  try {
    who = await call('me');
    own = (await post('/about', {})).own;
    if (navigator.storage && navigator.storage.persist) navigator.storage.persist(); // so that the key is not thrown away when the phone is full
  } catch (e) {
    if (STRANGER.test(e.message) && code && !me.first) return 'again';
    if (STRANGER.test(e.message)) return stranger();
    show(el('h1', {}, 'Not now'), el('p', {}, e.message), el('div', {className: 'buttons'}, el('button', {className: 'main', on: start}, 'Try again')));
    return;
  }
  tabs.hidden = false;
  await draw();
}

tabs.addEventListener('click', e => { if (e.target.dataset.tab) { tab = e.target.dataset.tab; scrollTo(0, 0); draw(); } });
// A sheet that was closed otherwise than by this page, with the key for it, is emptied too. A browser says that a sheet was closed a moment
// after it was; if the sheet is open again by then, that word is for what it showed before, and what it shows now stays.
sheet.addEventListener('close', () => { if (!sheet.open) { framed = null; sheet.replaceChildren(); } });
document.addEventListener('visibilitychange', () => { if (!document.hidden && me && tab === 'house' && !sheet.open) draw(); });

(async () => {
  if (!window.isSecureContext || !crypto.subtle) { show(el('h1', {}, 'This needs https'), el('p', {}, 'Open it with the QR code.')); return; }
  try { await crypto.subtle.generateKey({name: 'Ed25519'}, false, ['sign', 'verify']); }
  catch (e) { show(el('h1', {}, 'This browser is too old'), el('p', {}, 'It cannot make the kind of key that the house uses. Update it, or the phone.')); return; }
  me = await recall();
  const code = location.hash.slice(1).replace(/\..*$/, '');
  if (me && me.waits) {
    try { await untilKnown(); } catch (e) { show(el('h1', {}, 'That did not work'), el('p', {}, e.message), el('div', {className: 'buttons'}, el('button', {className: 'main', on: () => location.reload()}, 'Try again'), beginAgain())); }
    return;
  }
  if (me && await start(code) === 'again') { // its key is worth nothing any more, and it is not what its person is made from
    await forget();
    me = null;
  }
  if (me) {
    if (code) history.replaceState(null, '', '/');
  } else if (code && iPhone && !standalone()) homeScreenFirst(code);
  else if (code) await begin(code);
  else nobodyYet();
})();
