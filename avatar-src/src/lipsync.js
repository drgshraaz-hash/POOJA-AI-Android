// Pure lip-sync planning logic for the POOJA 3D avatar.
// No DOM / Three.js dependencies, so it can be unit-tested in Bun/Node.
//
// The schedule is derived from the real text sent to Android TextToSpeech for
// viseme SHAPE. The mouth-opening ENVELOPE can now be driven by measured RMS
// from the real synthesized PCM audio (Kotlin synthesizeToFile -> WavPcm ->
// AudioTrack); if synthesis-to-file is unavailable, the text schedule remains
// gated by actual TTS playback events. The mouth never runs without active audio.

export const VISEME_SHAPES = {
  aa: { viseme_aa: 0.95, jawOpen: 0.62, mouthLowerDownLeft: 0.12, mouthLowerDownRight: 0.12 },
  E: { viseme_E: 0.90, jawOpen: 0.32, mouthStretchLeft: 0.22, mouthStretchRight: 0.22 },
  I: { viseme_I: 0.90, jawOpen: 0.17, mouthSmileLeft: 0.20, mouthSmileRight: 0.20, mouthStretchLeft: 0.10, mouthStretchRight: 0.10 },
  O: { viseme_O: 0.92, jawOpen: 0.42, mouthFunnel: 0.48, mouthPucker: 0.20 },
  U: { viseme_U: 0.92, jawOpen: 0.16, mouthPucker: 0.62, mouthFunnel: 0.25 },
  PP: { viseme_PP: 0.95, jawOpen: 0.05, mouthPressLeft: 0.28, mouthPressRight: 0.28 },
  FF: { viseme_FF: 0.92, jawOpen: 0.10, mouthRollLower: 0.40, mouthLowerDownLeft: 0.08, mouthLowerDownRight: 0.08 },
  TH: { viseme_TH: 0.88, jawOpen: 0.24, tongueOut: 0.10, mouthLowerDownLeft: 0.10, mouthLowerDownRight: 0.10 },
  DD: { viseme_DD: 0.88, jawOpen: 0.22, mouthStretchLeft: 0.12, mouthStretchRight: 0.12 },
  kk: { viseme_kk: 0.90, jawOpen: 0.27 },
  nn: { viseme_nn: 0.88, jawOpen: 0.17, mouthSmileLeft: 0.08, mouthSmileRight: 0.08 },
  RR: { viseme_RR: 0.88, jawOpen: 0.19, mouthPucker: 0.24, mouthFunnel: 0.16 },
  SS: { viseme_SS: 0.90, jawOpen: 0.10, mouthStretchLeft: 0.22, mouthStretchRight: 0.22, mouthSmileLeft: 0.10, mouthSmileRight: 0.10 },
  CH: { viseme_CH: 0.90, jawOpen: 0.21, mouthFunnel: 0.38, mouthPucker: 0.38 },
};

export const FACIAL_SHAPES = [
  'browDownLeft', 'browDownRight', 'browInnerUp', 'browOuterUpLeft', 'browOuterUpRight',
  'cheekSquintLeft', 'cheekSquintRight',
  'eyeBlinkLeft', 'eyeBlinkRight',
  'eyeLookDownLeft', 'eyeLookDownRight', 'eyeLookInLeft', 'eyeLookInRight',
  'eyeLookOutLeft', 'eyeLookOutRight', 'eyeLookUpLeft', 'eyeLookUpRight',
  'eyeSquintLeft', 'eyeSquintRight', 'eyeWideLeft', 'eyeWideRight',
  'jawOpen', 'mouthClose', 'mouthFrownLeft', 'mouthFrownRight', 'mouthFunnel',
  'mouthLowerDownLeft', 'mouthLowerDownRight', 'mouthPressLeft', 'mouthPressRight',
  'mouthPucker', 'mouthRollLower', 'mouthRollUpper', 'mouthSmileLeft', 'mouthSmileRight',
  'mouthStretchLeft', 'mouthStretchRight',
];

// Union of every morph shape the avatar renderer is allowed to drive.
export const DRIVEN_SHAPES = Array.from(new Set([
  ...FACIAL_SHAPES,
  ...Object.values(VISEME_SHAPES).flatMap((w) => Object.keys(w)),
]));

const DEV_VOWEL = {
  'अ': 'aa', 'आ': 'aa', 'ऑ': 'O', 'ऍ': 'E', 'इ': 'I', 'ई': 'I', 'उ': 'U', 'ऊ': 'U',
  'ऋ': 'RR', 'ए': 'E', 'ऐ': 'E', 'ओ': 'O', 'औ': 'O',
};

const DEV_MATRA = {
  'ा': 'aa', 'ि': 'I', 'ी': 'I', 'ु': 'U', 'ू': 'U', 'ृ': 'RR',
  'े': 'E', 'ै': 'E', 'ो': 'O', 'ौ': 'O', 'ॉ': 'O', 'ॅ': 'E',
};

const DEV_CONS = {
  'क': 'kk', 'ख': 'kk', 'ग': 'kk', 'घ': 'kk', 'ङ': 'kk',
  'च': 'CH', 'छ': 'CH', 'ज': 'CH', 'झ': 'CH', 'ञ': 'nn', 'श': 'CH',
  'ट': 'DD', 'ठ': 'DD', 'ड': 'DD', 'ढ': 'DD', 'ण': 'nn', 'ळ': 'DD',
  'त': 'DD', 'थ': 'TH', 'द': 'DD', 'ध': 'DD', 'न': 'nn',
  'प': 'PP', 'फ': 'PP', 'ब': 'PP', 'भ': 'PP', 'म': 'PP',
  'य': 'I', 'र': 'RR', 'ल': 'DD', 'व': 'FF',
  'स': 'SS', 'ष': 'SS', 'ह': 'aa',
  'क़': 'kk', 'ख़': 'kk', 'ग़': 'kk', 'ज़': 'CH', 'ड़': 'DD', 'ढ़': 'DD', 'फ़': 'FF',
};

const LATIN = {
  a: 'aa', e: 'E', i: 'I', y: 'I', o: 'O', u: 'U', w: 'U',
  p: 'PP', b: 'PP', m: 'PP', f: 'FF', v: 'FF',
  t: 'DD', d: 'DD', n: 'nn', l: 'DD', s: 'SS', z: 'SS', x: 'SS',
  c: 'kk', k: 'kk', q: 'kk', g: 'kk', j: 'CH', r: 'RR', h: 'aa',
};

const DIGIT = {
  '0': 'O', '1': 'I', '2': 'U', '3': 'E', '4': 'aa', '5': 'PP',
  '6': 'kk', '7': 'E', '8': 'aa', '9': 'I',
};

const SILENCE = new Set([' ', '\t', '\n', '\r', '\u00a0']);
const PAUSE_STRONG = new Set(['.', '!', '?', '।', '॥', '…']);
const PAUSE_SOFT = new Set([',', ';', ':', '—', '–', '-', '"', "'", '(', ')', '[', ']', '{', '}', '/', '|']);
const SKIP = new Set(['\u200d', '\u200c', '\u094d']); // ZWJ, ZWNJ, halant

/** Returns { kind: 'viseme'|'sil'|'pause'|'skip', viseme, dur } for one character at rate 1.0. */
export function classifyChar(ch) {
  if (!ch) return { kind: 'skip', viseme: null, dur: 0 };
  if (SILENCE.has(ch)) return { kind: 'sil', viseme: null, dur: 0.055 };
  if (PAUSE_STRONG.has(ch)) return { kind: 'pause', viseme: null, dur: 0.28 };
  if (PAUSE_SOFT.has(ch)) return { kind: 'pause', viseme: null, dur: 0.15 };
  if (SKIP.has(ch)) return { kind: 'skip', viseme: null, dur: 0 };
  if (ch === 'ं' || ch === 'ँ' || ch === 'ः' || ch === '़') {
    return { kind: 'viseme', viseme: 'nn', dur: 0.045 };
  }
  if (DEV_VOWEL[ch]) return { kind: 'viseme', viseme: DEV_VOWEL[ch], dur: 0.095 };
  if (DEV_MATRA[ch]) return { kind: 'viseme', viseme: DEV_MATRA[ch], dur: 0.055 };
  if (DEV_CONS[ch]) return { kind: 'viseme', viseme: DEV_CONS[ch], dur: 0.062 };
  if (DIGIT[ch]) return { kind: 'viseme', viseme: DIGIT[ch], dur: 0.09 };
  const lower = ch.toLowerCase();
  if (LATIN[lower]) {
    const v = LATIN[lower];
    const vowel = 'aeiou'.includes(lower);
    return { kind: 'viseme', viseme: v, dur: vowel ? 0.085 : 0.058 };
  }
  // Unknown letter/symbol: mild generic articulation (keeps mouth alive for emoji etc.)
  return { kind: 'viseme', viseme: 'DD', dur: 0.06 };
}

/**
 * Builds a viseme timeline for text at speechRate = 1.0.
 * Each item: { charStart, charEnd, t0, t1, viseme, kind }.
 */
export function buildSchedule(rawText, maxChars = 1600) {
  const text = String(rawText == null ? '' : rawText).slice(0, maxChars);
  const items = [];
  let t = 0;
  let i = 0;
  let prevKind = null;
  while (i < text.length) {
    const ch = text[i];
    const info = classifyChar(ch);
    // Collapse runs of whitespace and runs of soft punctuation so pauses stay natural.
    if (info.kind === 'sil' && prevKind === 'sil') {
      const last = items[items.length - 1];
      last.charEnd = i + 1;
      i += 1;
      continue;
    }
    if (info.kind === 'pause' && prevKind === 'pause') {
      const last = items[items.length - 1];
      last.charEnd = i + 1;
      last.t1 = t = Math.min(last.t1 + info.dur * 0.5, last.t0 + 0.42);
      i += 1;
      continue;
    }
    if (info.kind === 'skip' || info.dur <= 0) {
      i += 1;
      continue;
    }
    const t0 = t;
    t += info.dur;
    items.push({
      charStart: i,
      charEnd: i + 1,
      t0,
      t1: t,
      kind: info.kind,
      viseme: info.viseme,
    });
    prevKind = info.kind;
    i += 1;
  }
  return {
    text,
    items,
    total: t,
    seed: text.length % 7,
  };
}

function weightsFor(viseme) {
  return VISEME_SHAPES[viseme] || {};
}

/** Blends two viseme weight sets; ratio k in [0,1] favours b. */
export function blendWeights(a, b, k) {
  const out = {};
  const kk = Math.max(0, Math.min(1, k));
  for (const key of Object.keys(a)) {
    out[key] = (a[key] || 0) * (1 - kk);
  }
  for (const key of Object.keys(b)) {
    out[key] = (out[key] || 0) + (b[key] || 0) * kk;
  }
  return out;
}

/**
 * Maps measured PCM RMS (0..1, from WavPcm.rmsEnvelope in Kotlin) to the
 * avatar's mouth-opening envelope. This is a fixed, deterministic gain curve
 * on real audio energy — never random, and exactly 0 during digital silence
 * or below the noise gate.
 */
export function amplitudeToEnvelope(rms) {
  const v = Number(rms);
  if (!(v > 0.004)) return 0;
  return Math.max(0, Math.min(1, Math.pow(Math.min(1, v) * 2.8, 0.75)));
}

/**
 * When speech came from the PCM-amplitude path, replace the text-schedule
 * envelope with the measured audio amplitude while keeping the scheduled
 * viseme shape. Text-fallback speech leaves the sample unchanged.
 */
export function applyRealAmplitude(sample, realAudio, amplitude) {
  if (!sample) return sample;
  if (!realAudio) return sample;
  return { ...sample, envelope: amplitudeToEnvelope(amplitude) };
}

const SUSTAIN_CYCLE = ['aa', 'E', 'O', 'nn', 'I', 'DD', 'U', 'aa', 'PP', 'aa', 'kk', 'E', 'RR', 'aa'];
const SUSTAIN_STEP = 0.105; // seconds per mouth shape when speech outlasts our estimate

/**
 * Stateful cursor over a schedule. All times are in seconds from performance.now().
 * `start`, `reanchor` and `sample` must share the same clock.
 */
export class VisemeTrack {
  constructor(schedule) {
    this.schedule = schedule;
    this.rate = 1;
    this.active = false;
    this.startTime = 0;
    this._lastIndex = 0;
  }

  start(rate, now, charStart = 0) {
    this.rate = Math.max(0.5, Math.min(2, Number(rate) || 1));
    this.active = true;
    this._reset(now, charStart);
  }

  _reset(now, charStart = 0) {
    this.startTime = now - this.timeAtChar(charStart) / this.rate;
    this._lastIndex = 0;
  }

  timeAtChar(charStart) {
    const items = this.schedule.items;
    const target = Number(charStart) || 0;
    for (let i = 0; i < items.length; i++) {
      if (items[i].charStart >= target) return items[i].t0;
    }
    return this.schedule.total;
  }

  /** Aligns the schedule to a real TTS onRangeStart word offset. */
  reanchor(now, charStart) {
    if (!this.active) return;
    const target = Number(charStart);
    if (!(target >= 0)) return;
    const desired = now - this.timeAtChar(target) / this.rate;
    // Ignore tiny corrections to avoid visible jitter.
    if (Math.abs(desired - this.startTime) > 0.025) {
      this.startTime = desired;
      this._lastIndex = 0;
    }
  }

  setRate(rate, now) {
    const next = Math.max(0.5, Math.min(2, Number(rate) || 1));
    if (!this.active) {
      this.rate = next;
      return;
    }
    const elapsed = (now - this.startTime) * this.rate;
    this.rate = next;
    this.startTime = now - elapsed / next;
  }

  stop() {
    this.active = false;
  }

  _findItem(elapsed) {
    const items = this.schedule.items;
    if (!items.length) return -1;
    // Most queries advance sequentially; walk forward from cached cursor.
    let idx = Math.min(this._lastIndex, items.length - 1);
    if (elapsed < items[idx].t0) idx = 0;
    while (idx < items.length - 1 && elapsed >= items[idx].t1) idx += 1;
    if (elapsed >= items[idx].t1) return items.length; // past the end
    if (elapsed < items[idx].t0) return -1;
    this._lastIndex = idx;
    return idx;
  }

  _nextVoiced(items, fromIndex) {
    for (let j = fromIndex + 1; j < Math.min(items.length, fromIndex + 5); j++) {
      if (items[j].kind === 'viseme') return items[j];
    }
    return null;
  }

  /**
   * Returns { weights, envelope, viseme, progress, sustained }.
   * weights is null when inactive; envelope is 0 when inactive.
   */
  sample(now) {
    if (!this.active) {
      return { weights: null, envelope: 0, viseme: null, progress: 0, sustained: false };
    }
    const items = this.schedule.items;
    if (!items.length) {
      return { weights: null, envelope: 0, viseme: null, progress: 0, sustained: false };
    }
    const elapsed = (now - this.startTime) * this.rate;
    if (elapsed >= this.schedule.total) {
      // TTS audio is still playing after our text estimate ended: keep moving the mouth
      // with a gentle sustained articulation cycle until onDone/onError arrives.
      const over = elapsed - this.schedule.total;
      const slot = Math.floor(over / SUSTAIN_STEP);
      const viseme = SUSTAIN_CYCLE[(slot + this.schedule.seed) % SUSTAIN_CYCLE.length];
      const fadeIn = Math.min(1, over / 0.12);
      return {
        weights: weightsFor(viseme),
        envelope: 0.55 + 0.35 * fadeIn,
        viseme,
        progress: 0,
        sustained: true,
      };
    }
    if (elapsed < 0) {
      const idx = this._firstVoicedIndex(items);
      return { weights: idx >= 0 ? weightsFor(items[idx].viseme) : {}, envelope: 0.35, viseme: idx >= 0 ? items[idx].viseme : 'sil', progress: 0, sustained: false };
    }
    const idx = this._findItem(elapsed);
    if (idx < 0 || idx >= items.length) {
      return { weights: {}, envelope: 1, viseme: 'sil', progress: 0, sustained: false };
    }
    const item = items[idx];
    if (item.kind !== 'viseme') {
      // Brief silence/punctuation. Co-articulate early with the next voiced shape on the tail.
      const next = this._nextVoiced(items, idx);
      const span = Math.max(0.001, item.t1 - item.t0);
      const p = Math.max(0, Math.min(1, (elapsed - item.t0) / span));
      if (next && p > 0.72) {
        const k = (p - 0.72) / 0.28 * 0.35;
        return { weights: blendWeights({}, weightsFor(next.viseme), k), envelope: 1, viseme: next.viseme, progress: p, sustained: false };
      }
      return { weights: {}, envelope: 1, viseme: 'sil', progress: p, sustained: false };
    }
    const span = Math.max(0.001, item.t1 - item.t0);
    const p = Math.max(0, Math.min(1, (elapsed - item.t0) / span));
    let weights = weightsFor(item.viseme);
    const next = this._nextVoiced(items, idx);
    if (next && p > 0.7 && span > 0.042) {
      const k = Math.min(1, (p - 0.7) / 0.3) * 0.45;
      weights = blendWeights(weights, weightsFor(next.viseme), k);
    }
    return { weights, envelope: 1, viseme: item.viseme, progress: p, sustained: false };
  }

  _firstVoicedIndex(items) {
    for (let j = 0; j < items.length; j++) if (items[j].kind === 'viseme') return j;
    return -1;
  }
}
