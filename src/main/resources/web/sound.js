// Sound effects: little 8-bit noises, made here rather than loaded. Each is worked out sample by sample at a low rate
// (RATE) and squashed to a few loudness steps (LEVELS), so it sounds like an old console's chip, then kept. A craft's
// jingle grows from the same seed as its skill's picture (sprites.skillSeed), so a skill looks and sounds the same to
// everyone. The browser only lets a page make sound once you've clicked or pressed something, so nothing plays before that.
import { fnv } from './sprites.js';

export const RATE = 11025;      // samples a second: a lot fewer than a CD's, so it's gritty
export const LEVELS = 16;       // loudness steps (4 bits), like an old sound chip

let ctx = null, master = null;
const buffers = new Map();
let loop = null;         // the train's chugging, while you ride
/** How loud, 0 (off) to 1: set by the game from its settings. */
export const sound = { level: () => 0.6 };

const unlockListeners = [];
/** {@code fn()} once sound can start (straight away if it already can): the music waits for this. */
export function onUnlock(fn) {
  if (ctx) fn(); else unlockListeners.push(fn);
}
/** The page's audio, or null before the first click / tap / key. */
export function audio() {
  return ctx;
}

/**
 * Starts the sound once the browser allows it (on the first click, tap or key), and again whenever it's been stopped
 * (iOS "interrupts" it when you switch apps). iOS also wants something actually played during the tap itself before
 * it lets the page make sound, so each one plays a silent blip.
 */
function unlock() {
  if (!ctx) {
    const Ctx = window.AudioContext || window.webkitAudioContext;
    if (!Ctx) return;
    ctx = new Ctx();
    master = ctx.createGain();
    master.connect(ctx.destination);
    refresh();
    for (const fn of unlockListeners.splice(0)) { try { fn(); } catch (e) { /* the rest still start */ } }
  }
  if (ctx.state !== 'running') {
    ctx.resume().catch(() => {});
    try {
      const blip = ctx.createBufferSource();
      blip.buffer = ctx.createBuffer(1, 1, ctx.sampleRate);
      blip.connect(ctx.destination);
      blip.start(0);
    } catch (e) { /* nothing to unlock with */ }
  }
}
for (const type of ['pointerdown', 'touchstart', 'touchend', 'click', 'keydown']) window.addEventListener(type, unlock, { capture: true, passive: true });

/** Puts a change of volume into effect at once (for the train, mid-ride). */
export function refresh() {
  if (!master) return;
  const level = sound.level();
  master.gain.value = level * level * 0.5;   // squared: how loud sounds to the ear
}

function ready() {
  if (!ctx || sound.level() <= 0) return false;
  // the click that woke the sound up may still be starting it: what's played now comes out once it has
  if (ctx.state !== 'running') ctx.resume().catch(() => {});
  return true;
}

// ---- making the samples -------------------------------------------------------------------------------------------

/**
 * A sound {@code seconds} long, {@code sample(t)} giving -1..1 at t seconds; made once per {@code key}. Worked out at
 * RATE, then each sample held for as long as it lasts at the device's own rate (not handed over at RATE: iOS won't
 * always take a sound that slow), so it's just as gritty either way.
 */
function make(key, seconds, sample) {
  let buffer = buffers.get(key);
  if (buffer) return buffer;
  const n = Math.max(1, Math.round(seconds * RATE));
  const low = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const v = Math.max(-1, Math.min(1, sample(i / RATE, i)));
    low[i] = Math.round(v * (LEVELS / 2 - 1)) / (LEVELS / 2 - 1);
  }
  const rate = ctx.sampleRate, out = Math.max(1, Math.round(n * rate / RATE));
  buffer = ctx.createBuffer(1, out, rate);
  const data = buffer.getChannelData(0);
  for (let i = 0; i < out; i++) data[i] = low[Math.min(n - 1, Math.floor(i * RATE / rate))];
  buffers.set(key, buffer);
  return buffer;
}

function play(buffer, gain = 1, loops = false) {
  const source = ctx.createBufferSource();
  source.buffer = buffer;
  source.loop = loops;
  let out = source;
  if (gain !== 1) {
    const g = ctx.createGain();
    g.gain.value = gain;
    source.connect(g);
    out = g;
  }
  out.connect(master);
  source.start();
  return source;
}

const frac = x => x - Math.floor(x);
export const square = (phase, duty = 0.5) => frac(phase) < duty ? 1 : -1;
export const triangle = phase => 1 - 4 * Math.abs(frac(phase) - 0.5);
export const note = midi => 440 * Math.pow(2, (midi - 69) / 12);

/** A phase that follows a changing frequency (so sweeps don't click). */
export function oscillator() {
  let phase = 0, last = 0;
  return (t, hz) => { phase += hz * (t - last); last = t; return phase; };
}

/** Noise like a sound chip's: a 15-bit shift register, stepped {@code hz} times a second (lower = rumblier). */
export function noise() {
  let reg = 1, next = 0, value = 1;
  return (t, hz) => {
    while (t >= next) {
      const bit = (reg ^ (reg >> 1)) & 1;
      reg = (reg >> 1) | (bit << 14);
      value = reg & 1 ? 1 : -1;
      next += 1 / hz;
    }
    return value;
  };
}

/** Up in {@code attack} seconds, then down to nothing by {@code length}. */
export function envelope(t, attack, length) {
  if (t < 0 || t >= length) return 0;
  return t < attack ? t / attack : 1 - (t - attack) / (length - attack);
}

/** Numbers from a seed, the same everywhere (mulberry32 started from FNV-1a). */
export function random(seed) {
  let a = fnv(seed);
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** Notes one after another: [midi, seconds] each, in {@code voice(phase)}, with a short tail. */
function tune(notes, voice, { gap = 0, slide = 0, vibrato = 0 } = {}) {
  const starts = [];
  let total = 0;
  for (const [, len] of notes) { starts.push(total); total += len + gap; }
  const osc = oscillator();
  return [total, t => {
    let k = starts.length - 1;
    while (k > 0 && t < starts[k]) k--;
    const [midi, len] = notes[k], u = t - starts[k];
    if (u >= len) return 0;
    const hz = note(midi + slide * (u / len)) * (1 + vibrato * Math.sin(t * 2 * Math.PI * 7));
    return voice(osc(t, hz)) * envelope(u, 0.005, len);
  }];
}

// ---- the sounds ---------------------------------------------------------------------------------------------------

// A craft's notes: its lowest (a MIDI note: 48 = C3) is CRAFT_LOWEST plus 0 to CRAFT_BASES - 1, and the rest climb
// a pentatonic scale from there, never more than CRAFT_SCALE's top step (16 semitones) above it. Notes go from about
// 131 Hz to 620 Hz (MIDI 48 to 75): low enough not to grate when it plays every couple of seconds.
const CRAFT_LOWEST = 48, CRAFT_BASES = 12;
const CRAFT_SCALE = [0, 2, 4, 7, 9, 12, 14, 16];
const STEPS_PER_OCTAVE = 5;

/** Something made: a short jingle of 2 to 4 notes, its voice, notes and speed all from the skill's seed. */
export function craft(seed) {
  if (!ready()) return;
  play(buffers.get('craft/' + seed) || craftBuffer(seed), 0.45);
}

function craftBuffer(seed) {
  const r = random('sound/' + seed);
  const pick = list => list[Math.floor(r() * list.length)];
  // the soft voices twice over: a thin 12.5% pulse was too sharp for something heard this often
  const voices = [p => square(p, 0.25), p => square(p, 0.5), triangle, triangle];
  const voice = pick(voices);
  const base = CRAFT_LOWEST + Math.floor(r() * CRAFT_BASES);
  const count = 2 + Math.floor(r() * 3);
  const len = 0.04 + r() * 0.04;
  const shape = pick(['up', 'down', 'hop']);
  let step = Math.floor(r() * 4);
  const notes = [];
  for (let i = 0; i < count; i++) {
    // past the top of the scale: an octave down, so a climb keeps moving instead of sticking on one note
    let at = step;
    while (at >= CRAFT_SCALE.length) at -= STEPS_PER_OCTAVE;
    notes.push([base + CRAFT_SCALE[at], len]);
    step += shape === 'up' ? 1 + Math.floor(r() * 2) : shape === 'down' ? -1 - Math.floor(r() * 2) : Math.floor(r() * 5) - 2;
    if (step < 0) step += 4;
  }
  notes[notes.length - 1][1] *= 1.8;   // the last note rings a little
  const [seconds, sample] = tune(notes, voice, { slide: r() < 0.3 ? (r() < 0.5 ? 2 : -2) : 0 });
  return make('craft/' + seed, seconds, sample);
}

/** Your swing lands: a bright scrape of noise falling fast, over a quick zap. */
export function slice() {
  if (!ready()) return;
  const hiss = noise(), osc = oscillator();
  play(make('slice', 0.13, t => {
    const sweep = 1 - t / 0.13;
    return 0.7 * hiss(t, 2500 + 7000 * sweep) * envelope(t, 0.003, 0.11)
      + 0.4 * square(osc(t, 300 + 1500 * sweep * sweep), 0.25) * envelope(t, 0.002, 0.07);
  }), 0.6);
}

/** Your swing misses: a dull, low thump. */
export function thud() {
  if (!ready()) return;
  const rumble = noise(), osc = oscillator();
  play(make('thud', 0.14, t => 0.8 * triangle(osc(t, 55 + 110 * (1 - t / 0.14))) * envelope(t, 0.004, 0.14)
    + 0.35 * rumble(t, 500) * envelope(t, 0.002, 0.04)), 0.8);
}

/** A monster hits you: a low, crunchy bump. */
export function hurt() {
  if (!ready()) return;
  const crunch = noise(), osc = oscillator();
  play(make('hurt', 0.16, t => 0.5 * square(osc(t, 90 + 220 * (1 - t / 0.16)), 0.5) * envelope(t, 0.003, 0.16)
    + 0.5 * crunch(t, 1200) * envelope(t, 0.002, 0.06)), 0.5);
}

/** A monster misses you: a soft tick. */
export function dodge() {
  if (!ready()) return;
  const hiss = noise();
  play(make('dodge', 0.05, t => hiss(t, 4000) * envelope(t, 0.002, 0.05)), 0.25);
}

/** A level up: a quick climb, then a held note with a wobble. */
export function levelUp() {
  if (!ready()) return;
  const [seconds, sample] = tune([[72, 0.06], [76, 0.06], [79, 0.06], [84, 0.3]], p => square(p, 0.25), { vibrato: 0.006 });
  play(make('levelUp', seconds, sample), 0.5);
}

/** A new skill in the world: a shimmering run up. */
export function discovery() {
  if (!ready()) return;
  const [seconds, sample] = tune([[67, 0.07], [69, 0.07], [71, 0.07], [73, 0.07], [75, 0.07], [77, 0.07], [79, 0.4]],
    p => 0.6 * triangle(p) + 0.4 * square(p * 2, 0.125), { vibrato: 0.01 });
  play(make('discovery', seconds, sample), 0.5);
}

/** Prestige: a bigger fanfare. */
export function prestige() {
  if (!ready()) return;
  const [seconds, sample] = tune([[67, 0.08], [72, 0.08], [76, 0.08], [79, 0.16], [76, 0.08], [79, 0.08], [84, 0.5]],
    p => square(p, 0.5), { gap: 0.01, vibrato: 0.008 });
  play(make('prestige', seconds, sample), 0.4);
}

/** Knocked out: a long wobbly fall. */
export function knockedOut() {
  if (!ready()) return;
  const osc = oscillator();
  play(make('knockedOut', 0.8, t => square(osc(t, (80 + 500 * Math.pow(1 - t / 0.8, 2)) * (1 + 0.06 * Math.sin(t * 2 * Math.PI * 9))), 0.5)
    * envelope(t, 0.01, 0.8)), 0.4);
}

/** A whisper for you: two soft blips. */
export function whisper() {
  if (!ready()) return;
  const [seconds, sample] = tune([[81, 0.05], [88, 0.08]], triangle, { gap: 0.03 });
  play(make('whisper', seconds, sample), 0.4);
}

// ---- the train ----------------------------------------------------------------------------------------------------

/** One chuff of steam: a burst of rumbly noise. */
function chuff(hiss, t, start, strength) {
  const u = t - start;
  if (u < 0 || u > 0.14) return 0;
  return strength * hiss(t, 900 + 1400 * (1 - u / 0.14)) * envelope(u, 0.004, 0.14);
}

/** The whistle: two notes a sixth apart, square, with a wobble. */
function whistle(t, length, oscA, oscB) {
  if (t >= length) return 0;
  const wobble = 1 + 0.01 * Math.sin(t * 2 * Math.PI * 6);
  return 0.3 * (square(oscA(t, 698 * wobble), 0.5) + square(oscB(t, 880 * wobble), 0.5)) * envelope(t, 0.03, length);
}

const CYCLE = 0.72;   // seconds for 4 chuffs at full speed

/** All aboard: the whistle, the train pulling out (chuffs getting faster), then chugging until it pulls in. */
export function trainStart() {
  stopTrain();
  if (!ready()) return;
  const hiss = noise(), oscA = oscillator(), oscB = oscillator();
  // pulling out: each gap a bit shorter, down to the cycle's
  const chuffs = [];
  for (let at = 0.5, gap = 0.5; at < 2.6; gap = Math.max(CYCLE / 4, gap * 0.82), at += gap) chuffs.push(at);
  const startLength = chuffs[chuffs.length - 1] + CYCLE / 4;
  const start = make('trainStart', startLength, t => whistle(t, 0.55, oscA, oscB)
    + chuffs.reduce((sum, at, i) => sum + chuff(hiss, t, at, i === 0 ? 0.9 : 0.6), 0));
  const loopHiss = noise();
  const steady = make('trainLoop', CYCLE, t => [0, 1, 2, 3].reduce((sum, k) => sum + chuff(loopHiss, t, k * CYCLE / 4, k === 0 ? 0.65 : 0.4), 0));
  const first = play(start, 0.6);
  const ride = { first, chug: null };
  loop = ride;
  first.onended = () => { if (loop === ride) ride.chug = play(steady, 0.6, true); };
}

/** The train pulls in: the chugging stops with a hiss of brakes and a short whistle. */
export function trainArrive() {
  const wasRiding = !!loop;
  stopTrain();
  if (!ready() || !wasRiding) return;
  const hiss = noise(), oscA = oscillator(), oscB = oscillator();
  play(make('trainArrive', 0.9, t => 0.5 * hiss(t, 6000) * envelope(t, 0.02, 0.6) + whistle(t - 0.45, 0.35, oscA, oscB)), 0.6);
}

/** Stops the chugging (logged out, or off the train). */
export function stopTrain() {
  if (!loop) return;
  const ride = loop;
  loop = null;
  for (const source of [ride.first, ride.chug]) {
    if (!source) continue;
    try { source.onended = null; source.stop(); } catch (e) { /* already stopped */ }
  }
}
