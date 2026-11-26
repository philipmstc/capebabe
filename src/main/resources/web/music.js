// Background music: a slow, spacey loop for each town, made in the page on the same "sound chip" as the effects
// (sound.js: worked out at RATE, squashed to LEVELS loudness steps). A town's song grows from the world's name and its
// bank's id, so everyone hears the same song there, and a new town brings a new one. Players pick one in Settings
// (Track), or let it follow the nearest town.
//
// How a song is made (each step's knobs are the constants below):
//   1. pick a tempo, a key (root note) and a mode (MODES): the mode sets the mood more than anything else
//   2. pick a progression of PROGRESSION chords (DEGREE_WEIGHTS), each a chord flavour (FLAVOURS) built from the mode's
//      own notes, then voiced open and spread (voice(): PAD_LOWEST, MIN_GAP)
//   3. play it SECTIONS times through, each chord CHORD_BEATS long, in five layers:
//        drone  -- the chord's root, low, held, breathing slowly            (BASS_*)
//        pad    -- the chord, slow swells of two slightly detuned voices    (PAD_*)
//        arp    -- the chord's notes in a pattern, thin and plucked         (ARP_*)
//        stars  -- now and then a high, wobbly note from the mode           (STAR_*)
//        wind   -- soft noise that swells and fades                         (WIND_*)
//      the arp and stars go through an echo (ECHO_*): most of the "space" is that echo
//   4. mix, scale to fill the loudness steps, and squash to LEVELS steps like the effects
// Everything wraps round the end of the loop (swells and echoes ringing past the end come in at the start), so it
// loops with no seam.
import { RATE, LEVELS, onUnlock, audio, square, triangle, note, noise, random } from './sound.js';

// ---- tempo and key ------------------------------------------------------------------------------------------------

/** Beats a minute, picked between these: slow, so a chord has time to swell and the echoes to hang. */
const TEMPO_MIN = 56, TEMPO_MAX = 72;
/** The key's root (a MIDI note) is ROOT_LOWEST plus 0 to ROOT_RANGE - 1: C2 to G2, so the drone sits low. */
const ROOT_LOWEST = 36, ROOT_RANGE = 8;

/**
 * The modes: each is the 7 notes of its scale, in semitones above the root, with how often it's picked. All the
 * chords and melody notes come from these, so this is the main lever on mood.
 *   lydian     major with a raised 4th: floating, wide-eyed wonder -- the classic film sci-fi sound
 *   dorian     minor with a bright 6th: wistful but open, never fully sad
 *   aeolian    natural minor: dark, lonely, cold
 *   mixolydian major with a flat 7th: warm, but never quite resolves
 *   phrygian   minor with a flat 2nd: alien, uneasy -- kept rare
 */
const MODES = [
  { name: 'lydian', steps: [0, 2, 4, 6, 7, 9, 11], weight: 3 },
  { name: 'dorian', steps: [0, 2, 3, 5, 7, 9, 10], weight: 3 },
  { name: 'aeolian', steps: [0, 2, 3, 5, 7, 8, 10], weight: 2 },
  { name: 'mixolydian', steps: [0, 2, 4, 5, 7, 9, 10], weight: 1 },
  { name: 'phrygian', steps: [0, 1, 3, 5, 7, 8, 10], weight: 1 },
];

// ---- chords -------------------------------------------------------------------------------------------------------

/** Chords in the loop; it always starts on the mode's own chord (degree 0), so the key's clear from the first bar. */
const PROGRESSION = 4;
/**
 * Which scale degree (0 = the root's chord, 1 = the next note up's...) each later chord is built on, and how often.
 * Modal music sounds most "itself" moving between the root's chord and its neighbours: degree 1 (lydian's bright
 * II, dorian's IV-ish lift), 6 (the flat VII "drift down" in dorian, mixolydian, aeolian) and 5. A chord never
 * repeats the one before it.
 */
const DEGREE_WEIGHTS = [[1, 3], [2, 1], [3, 2], [4, 2], [5, 3], [6, 3]];
/**
 * Chord flavours: which notes of the mode stack up from the chord's degree (in scale steps: 0 = the degree's note,
 * 2 = a third up, 4 = a fifth, 6 = a seventh, 8 = a ninth...), and how often each is picked.
 *   sus2     root, 2nd, 5th: no third, so neither major nor minor -- open, unsettled, very "space"
 *   add9     a triad with the 9th on top: shimmering, a little sweet
 *   seventh  a 7th chord: lush, jazzy, the most "chord-like" of them
 *   quartal  stacked 4ths: hollow and modern (think 70s sci-fi soundtracks)
 *   fifths   root, 5th, 9th: bare and vast
 */
const FLAVOURS = [
  { name: 'sus2', steps: [0, 1, 4], weight: 3 },
  { name: 'add9', steps: [0, 2, 4, 8], weight: 3 },
  { name: 'seventh', steps: [0, 2, 4, 6], weight: 2 },
  { name: 'quartal', steps: [0, 3, 6, 9], weight: 3 },
  { name: 'fifths', steps: [0, 4, 8], weight: 2 },
];
/**
 * Voicing: the pad's lowest note is at or just above PAD_LOWEST semitones over the key's root (an octave up), and
 * each note above is at least MIN_GAP semitones over the one below (lifted an octave if not). Wide gaps ("open
 * voicing") keep a chord airy instead of muddy, especially on a buzzy chip.
 */
const PAD_LOWEST = 12, MIN_GAP = 3;

// ---- form ---------------------------------------------------------------------------------------------------------

/** Beats each chord lasts (2 bars of 4), and times through the progression: the second time the arp's busier and there are more stars. */
const CHORD_BEATS = 8, SECTIONS = 2;

// ---- the layers ---------------------------------------------------------------------------------------------------

/** Drone: the chord's root, an octave below the pad, on a triangle (the softest voice); swells in and out over BASS_BREATH beats. */
const BASS_LEVEL = 0.30, BASS_ATTACK = 0.8, BASS_RELEASE = 1.5, BASS_BREATH = 4;
/**
 * Pad: each chord note on a triangle plus a quieter 50% square, the two PAD_DETUNE apart (a fraction of the pitch),
 * so they beat against each other slowly -- a chip's version of a chorus. Slow attack and long release make the
 * chords swell and overlap rather than change.
 */
const PAD_LEVEL = 0.09, PAD_SQUARE = 0.45, PAD_DETUNE = 0.004, PAD_ATTACK = 2.5, PAD_RELEASE = 3;
/**
 * Arp: the chord's notes an octave over the pad, ARP_STEPS a beat, on a thin 12.5% pulse (glassy), each a short
 * pluck. Each step plays with a chance (ARP_DENSITY, by section) so it's sparse and drifting, not a sequencer.
 * Patterns: up, down, up-down, or random.
 */
const ARP_LEVEL = 0.16, ARP_STEPS = 2, ARP_DECAY = 0.3, ARP_DUTY = 0.125;
const ARP_DENSITY = [0.3, 0.65];
/**
 * Stars: a chance each beat (STAR_CHANCE, by section) of one high note -- the chord's degree plus one of
 * STAR_STEPS in the mode, STAR_OCTAVES octaves over the pad -- on a triangle with a vibrato, ringing out.
 */
const STAR_LEVEL = 0.11, STAR_CHANCE = [0.1, 0.22], STAR_STEPS = [0, 2, 4, 7, 9], STAR_OCTAVES = 2;
const STAR_DECAY = 1.4, STAR_VIBRATO = 0.008, STAR_VIBRATO_HZ = 5;
/** Wind: chip noise stepped WIND_RATE times a second (lower = rumblier), swelling WIND_SWELLS times a loop. */
const WIND_LEVEL = 0.045, WIND_RATE = [350, 900], WIND_SWELLS = 4;
/**
 * Echo on the arp and stars: repeats ECHO_BEATS after (0.75: a dotted eighth, the classic ambient delay, which
 * lands between the arp's notes), each ECHO_FEEDBACK as loud as the last.
 */
const ECHO_BEATS = 0.75, ECHO_FEEDBACK = 0.5;
/** How loud the loudest moment is before squashing to LEVELS steps (a little under 1, so nothing clips). */
const PEAK = 0.9;

/** Song names: one of each, from the song's seed. */
const NAME_FIRST = ['Drifting', 'Silent', 'Distant', 'Hollow', 'Cold', 'Slow', 'Pale', 'Quiet', 'Lost', 'Far', 'Last', 'Low'];
const NAME_SECOND = ['Nebula', 'Orbit', 'Signal', 'Horizon', 'Comet', 'Moon', 'Relay', 'Tide', 'Static', 'Light', 'Station', 'Dust'];

// ---- making a song ------------------------------------------------------------------------------------------------

function weighted(r, list) {
  const total = list.reduce((sum, item) => sum + (item.weight ?? item[1]), 0);
  let x = r() * total;
  for (const item of list) {
    x -= item.weight ?? item[1];
    if (x < 0) return item;
  }
  return list[list.length - 1];
}

/** The song's name, e.g. "Drifting Nebula". */
export function trackName(seed) {
  const r = random('music-name/' + seed);
  return NAME_FIRST[Math.floor(r() * NAME_FIRST.length)] + ' ' + NAME_SECOND[Math.floor(r() * NAME_SECOND.length)];
}

/** Spreads a chord's notes out (see PAD_LOWEST, MIN_GAP). */
function voice(notes, lowest) {
  const out = [];
  for (let n of notes) {
    while (n < lowest) n += 12;
    if (out.length) while (n < out[out.length - 1] + MIN_GAP) n += 12;
    out.push(n);
  }
  return out;
}

/** The song as samples at RATE, one loop long. */
function compose(seed) {
  const r = random('music/' + seed);
  const bpm = TEMPO_MIN + r() * (TEMPO_MAX - TEMPO_MIN), beat = 60 / bpm;
  const root = ROOT_LOWEST + Math.floor(r() * ROOT_RANGE);
  const mode = weighted(r, MODES).steps;
  const tone = step => root + mode[((step % 7) + 7) % 7] + 12 * Math.floor(step / 7);

  const chords = [];
  for (let i = 0; i < PROGRESSION; i++) {
    let degree = 0;
    if (i > 0) do { degree = weighted(r, DEGREE_WEIGHTS)[0]; } while (degree === chords[i - 1].degree);
    const flavour = weighted(r, FLAVOURS);
    chords.push({ degree, notes: voice(flavour.steps.map(s => tone(degree + s)), root + PAD_LOWEST) });
  }
  const arpPattern = ['up', 'down', 'updown', 'random'][Math.floor(r() * 4)];
  const windRate = WIND_RATE[0] + r() * (WIND_RATE[1] - WIND_RATE[0]);

  const totalBeats = PROGRESSION * CHORD_BEATS * SECTIONS;
  const n = Math.round(totalBeats * beat * RATE);
  const dry = new Float32Array(n), wet = new Float32Array(n);
  // adds a note from {@code start} seconds, {@code length} long, {@code sample(u)} at u seconds into it; wraps round
  const add = (bus, start, length, sample) => {
    const from = Math.round(start * RATE), count = Math.round(length * RATE);
    for (let k = 0; k < count; k++) bus[(from + k) % n] += sample(k / RATE);
  };
  // up over attack, held, then down over release once the note's held length is over
  const swell = (u, attack, held, release) => u < attack ? u / attack : u < held ? 1 : Math.max(0, 1 - (u - held) / release);

  for (let section = 0; section < SECTIONS; section++) {
    chords.forEach((chord, c) => {
      const start = (section * PROGRESSION + c) * CHORD_BEATS * beat, held = CHORD_BEATS * beat;
      // drone
      let bass = chord.notes[0];
      while (bass >= root + 12) bass -= 12;
      const bassHz = note(bass);
      add(dry, start, held + BASS_RELEASE, u => BASS_LEVEL * swell(u, BASS_ATTACK, held, BASS_RELEASE)
        * (0.85 + 0.15 * Math.sin(2 * Math.PI * u / (BASS_BREATH * beat))) * triangle(u * bassHz));
      // pad
      for (const midi of chord.notes) {
        const hz = note(midi);
        add(dry, start, held + PAD_RELEASE, u => PAD_LEVEL * swell(u, PAD_ATTACK, held, PAD_RELEASE)
          * (triangle(u * hz * (1 - PAD_DETUNE)) + PAD_SQUARE * square(u * hz * (1 + PAD_DETUNE), 0.5)));
      }
      // arp
      const arpNotes = chord.notes.map(m => m + 12);
      const steps = CHORD_BEATS * ARP_STEPS;
      for (let s = 0; s < steps; s++) {
        if (r() >= ARP_DENSITY[Math.min(section, ARP_DENSITY.length - 1)]) continue;
        const k = arpNotes.length, cycle = 2 * k - 2;
        const index = arpPattern === 'up' ? s % k : arpPattern === 'down' ? k - 1 - (s % k)
          : arpPattern === 'updown' ? (cycle > 0 ? (s % cycle < k ? s % cycle : cycle - (s % cycle)) : 0)
          : Math.floor(r() * k);
        const hz = note(arpNotes[index]);
        add(wet, start + s * beat / ARP_STEPS, ARP_DECAY, u => ARP_LEVEL * (1 - u / ARP_DECAY) ** 2 * square(u * hz, ARP_DUTY));
      }
      // stars
      for (let b = 0; b < CHORD_BEATS; b++) {
        if (r() >= STAR_CHANCE[Math.min(section, STAR_CHANCE.length - 1)]) continue;
        const midi = tone(chord.degree + STAR_STEPS[Math.floor(r() * STAR_STEPS.length)]) + 12 * (STAR_OCTAVES + 1);
        const hz = note(midi);
        add(wet, start + b * beat, STAR_DECAY, u => STAR_LEVEL * Math.min(1, u / 0.04) * (1 - u / STAR_DECAY) ** 2
          * triangle(u * hz + STAR_VIBRATO * hz / (2 * Math.PI * STAR_VIBRATO_HZ) * -Math.cos(2 * Math.PI * STAR_VIBRATO_HZ * u)));
      }
    });
  }
  // wind, over the whole loop
  const hiss = noise(), loopSeconds = n / RATE;
  for (let i = 0; i < n; i++) {
    const t = i / RATE, wave = 0.5 - 0.5 * Math.cos(2 * Math.PI * WIND_SWELLS * t / loopSeconds);
    dry[i] += WIND_LEVEL * wave * hiss(t, windRate);
  }
  // echo, round and round the loop until it's died away (ECHO_FEEDBACK ** 4 is under 7%)
  const delay = Math.max(1, Math.round(ECHO_BEATS * beat * RATE));
  const echoed = Float32Array.from(wet);
  for (let k = 0; k < 4 * n; k++) {
    const i = k % n;
    echoed[i] = wet[i] + ECHO_FEEDBACK * echoed[(i - delay + n) % n];
  }
  // mix, fill the loudness range, squash to the chip's steps
  let peak = 0;
  for (let i = 0; i < n; i++) { dry[i] += echoed[i]; peak = Math.max(peak, Math.abs(dry[i])); }
  const scale = peak > 0 ? PEAK / peak : 1, steps = LEVELS / 2 - 1;
  for (let i = 0; i < n; i++) dry[i] = Math.round(dry[i] * scale * steps) / steps;
  return dry;
}

// ---- playing ------------------------------------------------------------------------------------------------------

/** How loud, 0 (off) to 1: set by the game from its settings. */
export const music = { level: () => 0.3 };

let out = null;           // the music's own volume, into the speakers
let playing = null;       // { seed, source, fade }
let wanted = null;        // the song that should be playing (a seed)
const songs = new Map();  // seed -> AudioBuffer: the last couple made, so going back and forth doesn't remake them
const FADE = 3;           // seconds to fade a song in or out

function ensureOut(ctx) {
  if (!out) {
    out = ctx.createGain();
    out.connect(ctx.destination);
  }
  const level = music.level();
  out.gain.value = level * level * 0.5;   // squared: how loud sounds to the ear (as the effects)
}

/** The song as a buffer the device can play: each RATE sample held at the device's own rate (as sound.js does). */
function song(ctx, seed) {
  let buffer = songs.get(seed);
  if (buffer) return buffer;
  const low = compose(seed), rate = ctx.sampleRate, count = Math.round(low.length * rate / RATE);
  buffer = ctx.createBuffer(1, count, rate);
  const data = buffer.getChannelData(0);
  for (let i = 0; i < count; i++) data[i] = low[Math.min(low.length - 1, Math.floor(i * RATE / rate))];
  songs.set(seed, buffer);
  while (songs.size > 2) songs.delete(songs.keys().next().value);
  return buffer;
}

function fadeOut(ctx, track) {
  const now = ctx.currentTime;
  track.fade.gain.cancelScheduledValues(now);
  track.fade.gain.setValueAtTime(track.fade.gain.value, now);
  track.fade.gain.linearRampToValueAtTime(0, now + FADE);
  try { track.source.stop(now + FADE + 0.1); } catch (e) { /* already stopped */ }
}

function start() {
  const ctx = audio();
  if (!ctx || !wanted || music.level() <= 0) return;
  ensureOut(ctx);
  if (playing && playing.seed === wanted) return;
  if (playing) { fadeOut(ctx, playing); playing = null; }
  const seed = wanted;
  // made a moment later, so the tap / tick that asked for it isn't held up by the work
  setTimeout(() => {
    if (wanted !== seed || (playing && playing.seed === seed) || music.level() <= 0) return;
    const source = ctx.createBufferSource(), fade = ctx.createGain();
    source.buffer = song(ctx, seed);
    source.loop = true;
    fade.gain.setValueAtTime(0, ctx.currentTime);
    fade.gain.linearRampToValueAtTime(1, ctx.currentTime + FADE);
    source.connect(fade);
    fade.connect(out);
    source.start();
    playing = { seed, source, fade };
  }, 50);
}
onUnlock(start);

/** Play this song (a seed: see trackName), fading over from whatever's playing; null for none. */
export function playSong(seed) {
  wanted = seed;
  const ctx = audio();
  if (!seed) { if (ctx && playing) { fadeOut(ctx, playing); playing = null; } return; }
  start();
}

/** Puts a change of music volume (or Music on / off) into effect. */
export function refreshMusic() {
  const ctx = audio();
  if (!ctx) return;
  ensureOut(ctx);
  if (music.level() <= 0) {
    if (playing) { try { playing.source.stop(); } catch (e) { /* already stopped */ } playing = null; }
  } else {
    start();
  }
}

/** Stops the music at once (logged out). */
export function stopMusic() {
  wanted = null;
  if (playing) { try { playing.source.stop(); } catch (e) { /* already stopped */ } playing = null; }
}

/** For tests and tweaking: the song's samples at RATE (see compose). */
export const composeSong = compose;
