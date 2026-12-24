// Pure procedural animation controller for the POOJA 3D avatar.
// No DOM / Three.js dependencies: the renderer applies the returned bone
// rotations and shape weights to the loaded GLB rig, and the tests exercise
// every state, transition, blink, breath, gaze, nod and TTS-gated mouth frame.

import { DRIVEN_SHAPES } from './lipsync.js';

export const AVATAR_STATES = Object.freeze(['idle', 'listening', 'thinking', 'speaking', 'error']);

// Phase 3 facial expressions layered on top of the five assistant states.
// All shapes are verified GLB morph targets (DRIVEN_SHAPES); no expression
// adds jawOpen/viseme/mouth-open shapes, so mouth movement remains gated by
// real TTS playback only.
export const AVATAR_EXPRESSIONS = Object.freeze([
  'neutral', 'happy', 'shy', 'romantic', 'playful', 'laugh',
  'serious', 'attentive', 'empathetic',
]);

const EXPRESSION_SPECS = Object.freeze({
  neutral: Object.freeze({ shapes: Object.freeze({}), pose: Object.freeze({}) }),
  happy: Object.freeze({
    shapes: Object.freeze({
      mouthSmileLeft: 0.34, mouthSmileRight: 0.34,
      cheekSquintLeft: 0.28, cheekSquintRight: 0.28,
      eyeSquintLeft: 0.16, eyeSquintRight: 0.16,
      browOuterUpLeft: 0.08, browOuterUpRight: 0.08,
    }),
    pose: Object.freeze({ roll: 0.012, pitch: -0.010 }),
  }),
  shy: Object.freeze({
    shapes: Object.freeze({
      mouthSmileLeft: 0.26, mouthSmileRight: 0.26,
      cheekSquintLeft: 0.24, cheekSquintRight: 0.24,
      eyeSquintLeft: 0.10, eyeSquintRight: 0.10,
      eyeLookDownLeft: 0.22, eyeLookDownRight: 0.22,
      browInnerUp: 0.12,
    }),
    pose: Object.freeze({ roll: 0.028, pitch: 0.022, yaw: -0.018 }),
  }),
  romantic: Object.freeze({
    shapes: Object.freeze({
      mouthSmileLeft: 0.30, mouthSmileRight: 0.30,
      cheekSquintLeft: 0.20, cheekSquintRight: 0.20,
      eyeSquintLeft: 0.14, eyeSquintRight: 0.14,
      browInnerUp: 0.08, browOuterUpLeft: 0.05, browOuterUpRight: 0.05,
    }),
    pose: Object.freeze({ roll: 0.022, pitch: -0.006, yaw: 0.012 }),
  }),
  playful: Object.freeze({
    shapes: Object.freeze({
      mouthSmileLeft: 0.42, mouthSmileRight: 0.42,
      cheekSquintLeft: 0.32, cheekSquintRight: 0.32,
      eyeSquintLeft: 0.12, eyeSquintRight: 0.12,
      browOuterUpLeft: 0.16, browOuterUpRight: 0.10, browInnerUp: 0.06,
    }),
    pose: Object.freeze({ roll: -0.020, pitch: -0.012, yaw: 0.016 }),
  }),
  laugh: Object.freeze({
    shapes: Object.freeze({
      mouthSmileLeft: 0.58, mouthSmileRight: 0.58,
      cheekSquintLeft: 0.46, cheekSquintRight: 0.46,
      eyeSquintLeft: 0.38, eyeSquintRight: 0.38,
      browOuterUpLeft: 0.12, browOuterUpRight: 0.12, browInnerUp: 0.10,
    }),
    pose: Object.freeze({ bob: 0.018 }),
  }),
  serious: Object.freeze({
    shapes: Object.freeze({
      browDownLeft: 0.24, browDownRight: 0.24,
      mouthPressLeft: 0.26, mouthPressRight: 0.26,
      mouthFrownLeft: 0.08, mouthFrownRight: 0.08,
      eyeSquintLeft: 0.10, eyeSquintRight: 0.10,
    }),
    pose: Object.freeze({ pitch: 0.012 }),
  }),
  attentive: Object.freeze({
    shapes: Object.freeze({
      browInnerUp: 0.12, browOuterUpLeft: 0.12, browOuterUpRight: 0.12,
      eyeWideLeft: 0.14, eyeWideRight: 0.14,
      mouthSmileLeft: 0.10, mouthSmileRight: 0.10,
    }),
    pose: Object.freeze({ pitch: -0.006 }),
  }),
  empathetic: Object.freeze({
    shapes: Object.freeze({
      browInnerUp: 0.26,
      mouthFrownLeft: 0.10, mouthFrownRight: 0.10,
      mouthSmileLeft: 0.06, mouthSmileRight: 0.06,
      cheekSquintLeft: 0.10, cheekSquintRight: 0.10,
    }),
    pose: Object.freeze({ roll: 0.025, pitch: 0.014, yaw: -0.010 }),
  }),
});

const VALID_EXPRESSIONS = new Set(AVATAR_EXPRESSIONS);

export function expressionPose(expression) {
  return EXPRESSION_SPECS[expression] || EXPRESSION_SPECS.neutral;
}

// All numeric. Amplitudes are radians (bones) or morph weights (face).
// `yaw/pitch/roll` are subtle idle motion amplitudes; `bias*` is a steady pose;
// `lean*` bends the spine chain; `breath` scales chest/shoulder breathing.
export const STATE_MOODS = Object.freeze({
  idle: Object.freeze({
    yaw: 0.040, pitch: 0.018, roll: 0.014, biasYaw: 0, biasPitch: 0, biasRoll: 0,
    leanPitch: 0, leanRoll: 0, sway: 0.010, breath: 1.0,
    browUp: 0.04, browSad: 0.04, browDown: 0, smile: 0.16, frown: 0,
    eyeWide: 0, press: 0.03, squint: 0.04, cheek: 0.04,
    gazeUp: 0, gazeSide: 0, gazeWander: 0.75, gazeSpeed: 7.0,
    blinkRate: 1.0, nodRate: 1.0,
  }),
  listening: Object.freeze({
    yaw: 0.026, pitch: 0.020, roll: 0.032, biasYaw: 0, biasPitch: 0.010, biasRoll: 0.028,
    leanPitch: 0.018, leanRoll: 0.006, sway: 0.007, breath: 0.92,
    browUp: 0.24, browSad: 0, browDown: 0, smile: 0.18, frown: 0,
    eyeWide: 0.16, press: 0, squint: 0.05, cheek: 0.05,
    gazeUp: 0.02, gazeSide: 0, gazeWander: 0.26, gazeSpeed: 8.5,
    blinkRate: 0.95, nodRate: 1.0,
  }),
  thinking: Object.freeze({
    yaw: 0.020, pitch: 0.014, roll: 0.028, biasYaw: -0.032, biasPitch: -0.016, biasRoll: 0.034,
    leanPitch: -0.008, leanRoll: 0.014, sway: 0.005, breath: 0.82,
    browUp: 0.08, browSad: 0.10, browDown: 0.28, smile: 0.04, frown: 0,
    eyeWide: 0, press: 0.22, squint: 0.22, cheek: 0.02,
    gazeUp: 0.48, gazeSide: 0.32, gazeWander: 0.10, gazeSpeed: 6.0,
    blinkRate: 0.85, nodRate: 0.7,
  }),
  speaking: Object.freeze({
    yaw: 0.032, pitch: 0.020, roll: 0.016, biasYaw: 0, biasPitch: 0, biasRoll: 0,
    leanPitch: 0.012, leanRoll: 0, sway: 0.012, breath: 0.90,
    browUp: 0.16, browSad: 0, browDown: 0, smile: 0.20, frown: 0,
    eyeWide: 0.04, press: 0, squint: 0.08, cheek: 0.10,
    gazeUp: 0, gazeSide: 0, gazeWander: 0.36, gazeSpeed: 7.5,
    blinkRate: 1.05, nodRate: 1.0,
  }),
  error: Object.freeze({
    yaw: 0.012, pitch: 0.012, roll: 0.018, biasYaw: 0, biasPitch: 0.026, biasRoll: 0.045,
    leanPitch: 0.010, leanRoll: 0.012, sway: 0.003, breath: 1.08,
    browUp: 0.06, browSad: 0.62, browDown: 0.06, smile: 0, frown: 0.34,
    eyeWide: 0, press: 0.08, squint: 0.12, cheek: 0,
    gazeUp: -0.20, gazeSide: 0.06, gazeWander: 0.12, gazeSpeed: 5.5,
    blinkRate: 1.15, nodRate: 0.6,
  }),
});

export const MOOD_KEYS = Object.freeze(Object.keys(STATE_MOODS.idle));
const VALID_STATES = new Set(AVATAR_STATES);

export function clamp(v, lo, hi) {
  return Math.max(lo, Math.min(hi, v));
}

function clamp01(v) {
  return v <= 0 ? 0 : v >= 1 ? 1 : v;
}

export function createAnimState() {
  return {
    state: 'idle',
    expression: 'neutral',
    time: 0,
    intensity: 1.0,
    mood: { ...STATE_MOODS.idle },
    shapes: Object.create(null),
    mouthEnv: 0,
    blink: { start: -1, dur: 0.21, next: 2.1, second: false },
    gaze: { x: 0, y: 0, tx: 0, ty: 0, next: 0.7 },
    nod: { start: -10, dur: 0.55, amp: 0.02, next: 1.4 },
    lastBlink: 0,
    lastBreath: 0,
    lastNod: 0,
    lastSpeechPulse: 0,
  };
}

export function currentMood(anim) {
  return STATE_MOODS[anim.state] || STATE_MOODS.idle;
}

/** Switches the target state; mood/pose values blend smoothly in updateMood(). */
export function setAnimState(anim, state) {
  const next = VALID_STATES.has(state) ? state : 'idle';
  if (anim.state === next) return false;
  anim.state = next;
  anim.gaze.next = Math.min(anim.gaze.next, anim.time + 0.18);
  if (next === 'listening' || next === 'speaking') {
    anim.nod.next = Math.min(anim.nod.next, anim.time + 0.22);
  }
  return true;
}

/** Switches the facial expression; unknown values safely fall back to neutral. */
export function setAnimExpression(anim, expression) {
  const next = typeof expression === 'string'
    ? expression.trim().toLowerCase()
    : '';
  const resolved = VALID_EXPRESSIONS.has(next) ? next : 'neutral';
  if (anim.expression === resolved) return false;
  anim.expression = resolved;
  return true;
}

/** Exponential easing towards the active state's target pose/mood. */
export function updateMood(anim, dt) {
  const target = currentMood(anim);
  const k = 1 - Math.exp(-Math.max(0, dt) * 4.2);
  const mood = anim.mood;
  for (let i = 0; i < MOOD_KEYS.length; i++) {
    const key = MOOD_KEYS[i];
    mood[key] += (target[key] - mood[key]) * k;
  }
  return mood;
}

// ---------------------------------------------------------------------------
// Breathing (torso/chest bones + shoulder rise)
// ---------------------------------------------------------------------------

const BREATH_OMEGA = 1.18; // ~0.19 Hz, relaxed breathing

export function breathCurve(time) {
  const primary = Math.sin(time * BREATH_OMEGA);
  const secondary = Math.sin(time * BREATH_OMEGA * 0.5 + 0.4);
  return {
    primary,
    secondary,
    value: clamp(0.82 * primary + 0.18 * secondary, -1, 1),
  };
}

// ---------------------------------------------------------------------------
// Blink (ARKit eyelid morph targets; the GLB also has orbicularis bones)
// ---------------------------------------------------------------------------

/** 0..1 eyelid closure over normalized blink progress (fast close, slower open). */
export function blinkEnvelope(p) {
  if (!(p > 0) || p >= 1) return 0;
  if (p < 0.30) {
    const x = p / 0.30;
    return 1 - Math.pow(1 - x, 3);
  }
  if (p < 0.43) return 1;
  const x = (p - 0.43) / 0.57;
  return 1 - x * x * (3 - 2 * x);
}

export function updateBlink(anim, rand = Math.random) {
  const b = anim.blink;
  const mood = currentMood(anim);
  const rate = mood.blinkRate || 1;
  if (anim.time >= b.next && b.start < 0) {
    b.start = anim.time;
    b.dur = 0.21;
    b.second = rand() < 0.17;
    b.next = anim.time + (2.5 + rand() * 3.6) / rate;
  }
  if (b.start < 0) return 0;
  const elapsed = anim.time - b.start;
  if (elapsed < 0) return 0;
  if (elapsed <= b.dur) return blinkEnvelope(elapsed / b.dur);
  if (b.second) {
    b.second = false;
    b.start = anim.time + 0.075;
    b.next = anim.time + (2.6 + rand() * 3.6) / rate;
  } else {
    b.start = -1;
  }
  return 0;
}

// ---------------------------------------------------------------------------
// Gaze (8 eyeLook* morph targets on the eyes/high-poly mesh)
// ---------------------------------------------------------------------------

export function updateGaze(anim, dt, rand = Math.random) {
  const g = anim.gaze;
  const mood = currentMood(anim);
  if (anim.time >= g.next) {
    const wander = mood.gazeWander;
    g.tx = clamp((rand() * 2 - 1) * wander + mood.gazeSide, -1, 1);
    g.ty = clamp((rand() * 2 - 1) * wander * 0.55 + mood.gazeUp, -1, 1);
    g.next = anim.time + 1.0 + rand() * 2.1;
  }
  const k = 1 - Math.exp(-Math.max(0, dt) * (mood.gazeSpeed || 7));
  g.x += (g.tx - g.x) * k;
  g.y += (g.ty - g.y) * k;
  if (Math.abs(g.x) < 1e-4) g.x = 0;
  if (Math.abs(g.y) < 1e-4) g.y = 0;
  g.x = clamp(g.x, -1, 1);
  g.y = clamp(g.y, -1, 1);
  return g;
}

// ---------------------------------------------------------------------------
// Listening / thinking / speaking head nods
// ---------------------------------------------------------------------------

export function scheduleNextNod(anim, speechActive = false, rand = Math.random) {
  const st = anim.state;
  const nd = anim.nod;
  const t = anim.time;
  const rate = currentMood(anim).nodRate || 1;

  if (st === 'listening') {
    nd.start = t;
    nd.dur = 0.55;
    nd.amp = 0.035 + rand() * 0.028;
    nd.next = t + (2.2 + rand() * 2.4) / rate;
    return true;
  }
  if (st === 'speaking' && speechActive) {
    nd.start = t;
    nd.dur = 0.42;
    nd.amp = 0.014 + rand() * 0.016;
    nd.next = t + (1.1 + rand() * 1.8) / rate;
    return true;
  }
  if (st === 'idle') {
    if (rand() < 0.32) {
      nd.start = t;
      nd.dur = 0.55;
      nd.amp = 0.010 + rand() * 0.006;
    }
    nd.next = t + (5.2 + rand() * 4.6) / rate;
    return false;
  }
  if (st === 'thinking') {
    if (rand() < 0.22) {
      nd.start = t;
      nd.dur = 0.50;
      nd.amp = 0.008 + rand() * 0.006;
    }
    nd.next = t + (3.0 + rand() * 2.4) / rate;
    return false;
  }
  // Speaking without real audio, or error: no expressive nod.
  nd.next = t + (st === 'speaking' ? 0.35 : 2.6);
  return false;
}

export function updateNod(anim, speechActive = false, rand = Math.random) {
  const nd = anim.nod;
  if (anim.time >= nd.next) scheduleNextNod(anim, speechActive, rand);
  const elapsed = anim.time - nd.start;
  if (elapsed >= 0 && elapsed <= nd.dur) {
    const p = elapsed / nd.dur;
    return Math.pow(Math.sin(p * Math.PI), 2) * nd.amp;
  }
  return 0;
}

// ---------------------------------------------------------------------------
// Procedural bone pose (applied to verified torso/neck/head/ponytail bones)
// ---------------------------------------------------------------------------

export function computeBonePose(anim, opts = {}) {
  const K = anim.intensity;
  const t = anim.time;
  const m = anim.mood;
  const g = anim.gaze;
  const breath = clamp(
    (opts.breath !== undefined ? opts.breath : breathCurve(t).value) * (m.breath || 1),
    -1.2, 1.2
  );
  const nodAngle = opts.nodAngle || 0;
  const speechEnv = clamp(opts.speechEnv || 0, 0, 1) * K;
  const expr = expressionPose(anim.expression);
  const exprPose = expr.pose || {};
  const exprRoll = (exprPose.roll || 0) * K;
  const exprPitch = (exprPose.pitch || 0) * K;
  const exprYaw = (exprPose.yaw || 0) * K;
  const exprBob = (exprPose.bob || 0) * Math.sin(t * 8.8) * K;

  const yaw = m.biasYaw * K +
    (Math.sin(t * 0.42) * 0.7 + Math.sin(t * 0.19 + 1.7) * 0.3) * m.yaw * 2.0 * K +
    g.x * 0.030 * K;
  const pitch = m.biasPitch * K +
    (Math.sin(t * 0.53 + 0.6) * 0.65 + Math.sin(t * 0.23 + 0.2) * 0.35) * m.pitch * 2.0 * K +
    nodAngle * K + speechEnv * 0.006;
  const roll = m.biasRoll * K +
    Math.sin(t * 0.31 + 2.1) * m.roll * 2.0 * K +
    speechEnv * Math.sin(t * 4.1 + 0.5) * 0.004;

  // In this rig, inhale extends/lifts the torso on negative local X through
  // Spine -> Spine1 -> Spine2 (head world Y rises; verified against the GLB),
  // and the shoulder bones rise with it via shoulderY.
  const chestLift = -breath;
  const leanPitch = (m.leanPitch || 0) * K;
  const leanRoll = (m.leanRoll || 0) * K;
  const sway = (m.sway || 0) * K;

  // Ponytail follow-through (down-chain): lagged sway from head motion + breath.
  const tailLag = 0.75;
  const tailWave = Math.sin(t * 1.35 - tailLag) * 0.015 * K;
  const tailSide = Math.sin(t * 1.05 - 0.5) * 0.020 * K + yaw * 0.35;
  const tailNod = -(nodAngle * 0.45) * K - pitch * 0.35;

  return {
    spine: {
      x: chestLift * 0.007 + leanPitch * 0.30,
      y: yaw * 0.05,
      z: roll * 0.06 + leanRoll * 0.30,
    },
    chestLower: {
      x: chestLift * 0.011 + leanPitch * 0.35 + pitch * 0.04,
      y: yaw * 0.08,
      z: roll * 0.10 + leanRoll * 0.35,
    },
    chestUpper: {
      x: chestLift * 0.016 + leanPitch * 0.35 + pitch * 0.10 + speechEnv * 0.004,
      y: yaw * 0.12,
      z: roll * 0.12 + leanRoll * 0.35,
    },
    neck: {
      x: pitch * 0.30 + leanPitch * 0.15 + exprPitch * 0.30 + exprBob * 0.35,
      y: yaw * 0.30 + exprYaw * 0.35,
      z: roll * 0.30 + exprRoll * 0.35,
    },
    head: {
      x: pitch * 0.62 + speechEnv * Math.sin(t * 8.6) * 0.006 + exprPitch * 0.62 + exprBob,
      y: yaw * 0.64 + exprYaw * 0.65,
      z: roll * 0.62 + exprRoll * 0.65,
    },
    shoulderY: breath * 0.0032,
    ponytailRoot: {
      x: tailWave * 0.55 + tailNod,
      y: 0,
      z: tailSide,
    },
    ponytail1: {
      x: tailWave * 0.85 + tailNod * 0.55,
      y: 0,
      z: tailSide * 0.75 + sway * 0.4,
    },
    ponytail2: {
      x: Math.sin(t * 1.35 - tailLag * 2.3) * 0.021 * K + tailNod * 0.35,
      y: 0,
      z: Math.sin(t * 1.05 - 1.1) * 0.026 * K + yaw * 0.28 + sway * 0.5,
    },
    ponytail3: {
      x: Math.sin(t * 1.35 - tailLag * 3.6) * 0.025 * K + tailNod * 0.22,
      y: 0,
      z: Math.sin(t * 1.05 - 1.7) * 0.030 * K + yaw * 0.22 + sway * 0.55,
    },
  };
}

// ---------------------------------------------------------------------------
// Speech-gated mouth + facial expressions
// ---------------------------------------------------------------------------

/** Mouth-activation envelope: rises only while real TTS playback is active. */
export function updateMouthEnvelope(anim, dt, talking) {
  const target = talking ? 1 : 0;
  const rate = talking ? 24 : 14;
  anim.mouthEnv += (target - anim.mouthEnv) * (1 - Math.exp(-Math.max(0, dt) * rate));
  if (!talking && anim.mouthEnv < 0.0015) anim.mouthEnv = 0;
  return anim.mouthEnv;
}

/**
 * Returns target weights for all facial shapes for this frame.
 * Mouth shapes are added ONLY when `talking` is true (real TTS active +
 * voiceSync enabled + active viseme track) and `sample` carries visemes.
 */
export function computeFaceTargets(anim, opts = {}) {
  const blink = clamp(opts.blink || 0, 0, 1);
  const talking = !!opts.talking;
  const sample = opts.sample || null;
  const t = anim.time;
  const m = anim.mood;
  const g = anim.gaze;
  const E = 0.5 + 0.5 * anim.intensity;
  const G = 0.6 + 0.4 * anim.intensity;
  const targets = Object.create(null);
  const add = (name, value) => {
    if (value > 0) targets[name] = (targets[name] || 0) + value;
  };

  const speechPulse = talking && sample
    ? anim.mouthEnv * clamp(sample.envelope || 0, 0, 1)
    : 0;
  const talkWave = speechPulse > 0 ? 0.5 + 0.5 * Math.sin(t * 9.0) : 0;

  // Blink is full-strength (not scaled by intensity) for a natural eyelid.
  add('eyeBlinkLeft', blink);
  add('eyeBlinkRight', blink);

  // Eye gaze via verified eyeLook* morph targets (no double rotation).
  const gAmt = 0.58 * G;
  if (g.x >= 0) {
    add('eyeLookOutLeft', g.x * gAmt);
    add('eyeLookInRight', g.x * gAmt);
  } else {
    add('eyeLookInLeft', -g.x * gAmt);
    add('eyeLookOutRight', -g.x * gAmt);
  }
  if (g.y >= 0) {
    add('eyeLookUpLeft', g.y * gAmt * 0.9);
    add('eyeLookUpRight', g.y * gAmt * 0.9);
  } else {
    add('eyeLookDownLeft', -g.y * gAmt * 0.9);
    add('eyeLookDownRight', -g.y * gAmt * 0.9);
  }

  // Brows + cheeks + resting expression.
  add('browInnerUp', (m.browSad * 0.75 + m.browUp * 0.38) * E + talkWave * speechPulse * 0.05);
  add('browOuterUpLeft', m.browUp * 0.62 * E);
  add('browOuterUpRight', m.browUp * 0.62 * E);
  add('browDownLeft', m.browDown * 0.62 * E);
  add('browDownRight', m.browDown * 0.62 * E);
  add('eyeWideLeft', m.eyeWide * E);
  add('eyeWideRight', m.eyeWide * E);
  add('eyeSquintLeft', (m.squint + m.browDown * 0.22 + m.smile * 0.10) * E);
  add('eyeSquintRight', (m.squint + m.browDown * 0.22 + m.smile * 0.10) * E);
  add('cheekSquintLeft', (m.cheek + m.smile * 0.34) * E);
  add('cheekSquintRight', (m.cheek + m.smile * 0.34) * E);
  add('mouthSmileLeft', m.smile * 0.8 * E + talkWave * speechPulse * 0.05);
  add('mouthSmileRight', m.smile * 0.8 * E + talkWave * speechPulse * 0.05);
  add('mouthFrownLeft', m.frown * 0.8 * E);
  add('mouthFrownRight', m.frown * 0.8 * E);
  add('mouthPressLeft', m.press * 0.6 * E);
  add('mouthPressRight', m.press * 0.6 * E);

  // Phase 3 expression layer (smile/shy/romantic/playful/laugh/serious/
  // attentive/empathetic), additive on top of the state's base mood. It never
  // adds jawOpen/viseme/mouth-open shapes, so talking remains TTS-gated.
  const expr = expressionPose(anim.expression);
  const exprShapes = expr.shapes || {};
  for (const name in exprShapes) {
    add(name, exprShapes[name] * E);
  }

  // Real TTS-driven visemes (never added without active playback).
  if (talking && sample && anim.mouthEnv > 0.0005 && sample.envelope > 0 && sample.weights) {
    const env = anim.mouthEnv * sample.envelope;
    for (const name in sample.weights) {
      add(name, sample.weights[name] * env);
    }
  }
  return targets;
}

const MOUTH_SHAPE_NAMES = new Set([
  'jawOpen', 'mouthClose', 'mouthFunnel', 'mouthPucker', 'mouthRollLower',
  'mouthLowerDownLeft', 'mouthLowerDownRight', 'tongueOut',
]);

export function isMouthShape(name) {
  return MOUTH_SHAPE_NAMES.has(name) || name.indexOf('viseme_') === 0;
}

/**
 * Critically-damped-ish smoothing for morph weights. Mouth shapes react fast
 * while talking and fade gently when audio stops; blinks stay crisp.
 */
export function smoothFaceShapes(anim, targets, dt, talking) {
  const step = Math.max(0, dt);
  const alphaFast = 1 - Math.exp(-step * 26);
  const alphaSlow = 1 - Math.exp(-step * 14);
  const alphaBlink = 1 - Math.exp(-step * 34);
  const shapes = anim.shapes;
  for (let i = 0; i < DRIVEN_SHAPES.length; i++) {
    const name = DRIVEN_SHAPES[i];
    const target = clamp01(targets[name] || 0);
    const cur = shapes[name] || 0;
    const rate = name.startsWith('eyeBlink')
      ? alphaBlink
      : (talking && isMouthShape(name) ? alphaFast : alphaSlow);
    let value = cur + (target - cur) * rate;
    if (value < 0.002 && target === 0) value = 0;
    shapes[name] = value;
  }
  return shapes;
}

/** Convenience used by tests and by debug metrics: sum of mouth-shape weights. */
export function mouthWeightSum(shapes) {
  let sum = 0;
  if (!shapes) return 0;
  for (const name in shapes) {
    if (isMouthShape(name)) sum += shapes[name] || 0;
  }
  return sum;
}
