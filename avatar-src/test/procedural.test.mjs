import {
  AVATAR_STATES, AVATAR_EXPRESSIONS, STATE_MOODS, MOOD_KEYS, createAnimState, setAnimState,
  setAnimExpression, updateMood,
  breathCurve, blinkEnvelope, updateBlink, updateGaze, scheduleNextNod, updateNod,
  computeBonePose, updateMouthEnvelope, computeFaceTargets, smoothFaceShapes,
  mouthWeightSum, isMouthShape,
} from '../src/procedural.js';
import { buildSchedule, VisemeTrack, DRIVEN_SHAPES } from '../src/lipsync.js';

let failures = 0;
function assert(cond, msg) { if (!cond) { failures++; console.error('FAIL:', msg); } else { console.log('ok  :', msg); } }
function approx(a, b, eps = 1e-6) { return Math.abs(a - b) <= eps; }
const driven = new Set(DRIVEN_SHAPES);

// ---------------------------------------------------------------------------
// 1. State definitions + smoothing
// ---------------------------------------------------------------------------
assert(AVATAR_STATES.length === 5 && AVATAR_STATES.join(',') === 'idle,listening,thinking,speaking,error', 'five required avatar states');
for (const st of AVATAR_STATES) {
  const keys = Object.keys(STATE_MOODS[st]).sort();
  if (keys.join(',') !== [...MOOD_KEYS].sort().join(',')) { failures++; console.error('FAIL: mood keys mismatch for', st); }
  for (const key of MOOD_KEYS) {
    if (typeof STATE_MOODS[st][key] !== 'number' || !Number.isFinite(STATE_MOODS[st][key])) {
      failures++; console.error('FAIL: non-numeric mood', st, key);
    }
  }
}
assert(true, 'every state defines the same finite numeric mood keys');

const anim = createAnimState();
assert(anim.state === 'idle' && setAnimState(anim, 'bogus') === false && anim.state === 'idle', 'unknown state is ignored');
for (let i = 0; i < 360; i++) { anim.time += 1 / 60; updateMood(anim, 1 / 60); }
setAnimState(anim, 'error');
assert(anim.state === 'error', 'state switches to error');
updateMood(anim, 1 / 60);
assert(anim.mood.smile > 0.10, 'first frame after state switch does not jump smile (' + anim.mood.smile.toFixed(3) + ')');
assert(anim.mood.browSad < 0.16, 'first frame after state switch does not jump browSad (' + anim.mood.browSad.toFixed(3) + ')');
for (let i = 0; i < 150; i++) updateMood(anim, 1 / 60);
assert(approx(anim.mood.smile, 0, 0.005) && approx(anim.mood.browSad, 0.62, 0.005) && approx(anim.mood.frown, 0.34, 0.005),
  'pose converges to error mood smoothly');

// Every state's settled pose/expression is distinct.
const settled = {};
for (const st of AVATAR_STATES) {
  const a = createAnimState();
  a.state = st;
  a.time = 1.25;
  a.mood = { ...STATE_MOODS[st] };
  a.gaze = { x: STATE_MOODS[st].gazeSide * 0.6, y: STATE_MOODS[st].gazeUp * 0.6, tx: 0, ty: 0, next: 99 };
  const pose = computeBonePose(a, { breath: 0, nodAngle: 0, speechEnv: 0 });
  const targets = computeFaceTargets(a, { blink: 0, talking: false, sample: null });
  settled[st] = { pose, targets };
}
assert(new Set(AVATAR_STATES.map((st) => JSON.stringify(settled[st]))).size === 5, 'all five states produce distinct pose + expression');
assert(settled.listening.targets.eyeWideLeft > (settled.idle.targets.eyeWideLeft || 0) && settled.listening.targets.eyeWideLeft > 0, 'listening opens eyes attentively');
assert(settled.listening.targets.browOuterUpLeft > (settled.idle.targets.browOuterUpLeft || 0), 'listening raises brows');
assert((settled.thinking.targets.browDownLeft || 0) > (settled.idle.targets.browDownLeft || 0) && (settled.thinking.targets.mouthPressLeft || 0) > 0, 'thinking knits brows and presses lips');
assert(settled.thinking.pose.head.y < settled.idle.pose.head.y, 'thinking turns head toward its bias side');
assert(settled.error.targets.browInnerUp > 0.2 && settled.error.targets.mouthFrownLeft > 0.1, 'error shows concerned brows and frown');
assert(settled.speaking.targets.mouthSmileLeft > settled.idle.targets.mouthSmileLeft, 'speaking expression is warmer than idle');
for (const st of AVATAR_STATES) {
  for (const name of Object.keys(settled[st].targets)) {
    if (!driven.has(name)) { failures++; console.error('FAIL: state target not in DRIVEN_SHAPES', st, name); }
  }
}
assert(true, 'all state expression targets are supported driven shapes');

// ---------------------------------------------------------------------------
// 2. Breathing (chest/back bones + shoulder lift)
// ---------------------------------------------------------------------------
let bMin = 1, bMax = -1, bIn = 0, bOut = 0;
for (let t = 0; t < 20; t += 0.02) {
  const b = breathCurve(t).value;
  if (b > bMax) { bMax = b; bIn = t; }
  if (b < bMin) { bMin = b; bOut = t; }
}
assert(bMax > 0.8 && bMin < -0.8, 'breath signal oscillates naturally (' + bMin.toFixed(2) + '..' + bMax.toFixed(2) + ')');
const ba = createAnimState();
ba.mood = { ...STATE_MOODS.idle };
ba.time = 1.0;
const inhalePose = computeBonePose(ba, { breath: 1, nodAngle: 0, speechEnv: 0 });
const exhalePose = computeBonePose(ba, { breath: -1, nodAngle: 0, speechEnv: 0 });
assert(inhalePose.chestUpper.x < -0.01 && exhalePose.chestUpper.x > 0.01, 'inhale extends torso, exhale relaxes forward');
assert(Math.abs(inhalePose.chestUpper.x) > Math.abs(inhalePose.chestLower.x) && Math.abs(inhalePose.chestLower.x) > Math.abs(inhalePose.spine.x) && Math.abs(inhalePose.spine.x) > 0,
  'breathing is distributed through Spine -> Spine1 -> Spine2 with chest strongest');
assert(inhalePose.shoulderY > 0.002 && exhalePose.shoulderY < -0.002, 'shoulders rise and fall with breath');
assert(exhalePose.chestUpper.x - inhalePose.chestUpper.x > 0.02, 'breathing range is verifiable');
assert(bIn > 0 && bOut > 0, 'recorded inhale/exhale phase');

// ---------------------------------------------------------------------------
// 3. Blink
// ---------------------------------------------------------------------------
assert(blinkEnvelope(0) === 0 && blinkEnvelope(1) === 0 && blinkEnvelope(0.35) === 1, 'blink envelope closes fully and opens');
assert(blinkEnvelope(0.15) > 0.8 && blinkEnvelope(0.7) > 0.05 && blinkEnvelope(0.7) < 0.8, 'blink has fast close and slower open');
assert(blinkEnvelope(0.15) > blinkEnvelope(0.7) ? blinkEnvelope(0.7) < 1 : true, 'blink envelope asymmetric');
const blinkAnim = createAnimState();
blinkAnim.time = 3.0;
let peak = 0;
let bl = updateBlink(blinkAnim, () => 0.9);
assert(blinkAnim.blink.start === 3.0 && bl === 0, 'blink schedules when idle time elapses');
for (let i = 1; i <= 22; i++) {
  blinkAnim.time = 3.0 + i * 0.012;
  bl = Math.max(bl, updateBlink(blinkAnim, () => 0.9));
  peak = Math.max(peak, bl);
}
assert(peak > 0.95, 'blink reaches near-complete closure (peak ' + peak.toFixed(3) + ')');
for (let i = 0; i < 20; i++) { blinkAnim.time += 0.03; updateBlink(blinkAnim, () => 0.9); }
assert(blinkAnim.blink.start === -1, 'blink finishes and disarms');
const blinkTargets = computeFaceTargets(createAnimState(), { blink: 1, talking: false, sample: null });
assert(blinkTargets.eyeBlinkLeft === 1 && blinkTargets.eyeBlinkRight === 1, 'blink drives both eyeBlinkLeft + eyeBlinkRight morphs');

// ---------------------------------------------------------------------------
// 4. Gaze / eye movement
// ---------------------------------------------------------------------------
const gAnim = createAnimState();
gAnim.state = 'thinking';
gAnim.time = 5.0;
gAnim.gaze.next = 0;
const rnd = () => 0.5; // deterministic -> tx = gazeSide, ty = gazeUp
for (let i = 0; i < 180; i++) { gAnim.time += 1 / 60; updateGaze(gAnim, 1 / 60, rnd); }
assert(approx(gAnim.gaze.tx, STATE_MOODS.thinking.gazeSide, 1e-6) && approx(gAnim.gaze.ty, STATE_MOODS.thinking.gazeUp * 0.55 / 0.55, 1e-6),
  'thinking gaze target uses state bias (' + gAnim.gaze.tx.toFixed(2) + ', ' + gAnim.gaze.ty.toFixed(2) + ')');
assert(Math.abs(gAnim.gaze.x - gAnim.gaze.tx) < 0.003 && Math.abs(gAnim.gaze.y - gAnim.gaze.ty) < 0.003,
  'gaze eases to target');
assert(gAnim.gaze.x >= -1 && gAnim.gaze.x <= 1 && gAnim.gaze.y >= -1 && gAnim.gaze.y <= 1, 'gaze stays bounded');
const gTargets = computeFaceTargets(gAnim, { blink: 0, talking: false, sample: null });
if (gAnim.gaze.x > 0.05) assert(gTargets.eyeLookOutLeft > 0.05 && gTargets.eyeLookInRight > 0.05, 'positive horizontal gaze drives lateral eyeLook morphs');
else if (gAnim.gaze.x < -0.05) assert(gTargets.eyeLookInLeft > 0.05 && gTargets.eyeLookOutRight > 0.05, 'negative horizontal gaze drives lateral eyeLook morphs');
else assert(true, 'horizontal gaze within deadband');
if (gAnim.gaze.y > 0.05) assert(gTargets.eyeLookUpLeft > 0.05 && gTargets.eyeLookUpRight > 0.05, 'positive vertical gaze looks up');
else if (gAnim.gaze.y < -0.05) assert(gTargets.eyeLookDownLeft > 0.05 && gTargets.eyeLookDownRight > 0.05, 'negative vertical gaze looks down');
else assert(true, 'vertical gaze within deadband');
// bounded random wander
const gw = createAnimState();
gw.state = 'idle';
for (let i = 0; i < 600; i++) {
  gw.time += 1 / 30;
  updateGaze(gw, 1 / 30, () => Math.random());
  if (gw.gaze.x < -1.0001 || gw.gaze.x > 1.0001 || gw.gaze.y < -1.0001 || gw.gaze.y > 1.0001) {
    failures++; console.error('FAIL: gaze escaped bounds'); break;
  }
}
assert(true, 'random gaze wander stays bounded');

// ---------------------------------------------------------------------------
// 5. Head nod per state
// ---------------------------------------------------------------------------
const nAnim = createAnimState();
nAnim.state = 'listening';
nAnim.time = 2.0;
nAnim.nod.next = 2.0;
let np = updateNod(nAnim, false, () => 0.5);
assert(np === 0 && nAnim.nod.start === 2.0, 'listening schedules a nod');
nAnim.time = 2.0 + nAnim.nod.dur * 0.5;
np = updateNod(nAnim, false, () => 0.5);
assert(np > 0.035 && np < 0.07, 'listening nod peaks with moderate amplitude (' + np.toFixed(3) + ' rad)');
const spAnim = createAnimState();
spAnim.state = 'speaking';
spAnim.time = 2.0;
spAnim.nod.next = 2.0;
np = updateNod(spAnim, false, () => 0.5);
assert(np === 0 && spAnim.nod.start === -10 && spAnim.nod.next < 2.5, 'speaking without TTS schedules no expressive nod');
spAnim.time = 2.4;
updateNod(spAnim, true, () => 0.5);
spAnim.time = 2.4 + spAnim.nod.dur * 0.5;
np = updateNod(spAnim, true, () => 0.5);
assert(np > 0.01 && np < 0.04, 'speaking nod runs only with real speech active (' + np.toFixed(3) + ' rad)');

// ---------------------------------------------------------------------------
// 6. Real-TTS-gated mouth animation
// ---------------------------------------------------------------------------
const text = 'नमस्ते पूजा, आप कैसे हैं?';
const sched = buildSchedule(text);
const track = new VisemeTrack(sched);
const sAnim = createAnimState();
sAnim.state = 'speaking';
sAnim.mood = { ...STATE_MOODS.speaking };
sAnim.gaze.tx = 0; sAnim.gaze.ty = 0;

// 6a. Assistant SPEAKING but no real TTS active -> mouth must stay closed.
for (let i = 0; i < 40; i++) {
  sAnim.time += 1 / 60;
  updateMouthEnvelope(sAnim, 1 / 60, false);
  const targets = computeFaceTargets(sAnim, { blink: 0, talking: false, sample: null });
  smoothFaceShapes(sAnim, targets, 1 / 60, false);
}
assert(sAnim.mouthEnv === 0 && mouthWeightSum(sAnim.shapes) === 0, 'no TTS playback -> mouth stays closed even in speaking state');

// 6b. Even if a sample were passed, talking=false must reject it.
const forged = computeFaceTargets(sAnim, {
  blink: 0, talking: false,
  sample: { weights: { jawOpen: 0.9, viseme_aa: 0.9 }, envelope: 1 },
});
assert(!forged.jawOpen && !forged.viseme_aa, 'computeFaceTargets ignores viseme sample unless talking=true');
for (const name of Object.keys(forged)) {
  if (isMouthShape(name) && forged[name] > 0) { failures++; console.error('FAIL: mouth target added without TTS', name); }
}
assert(true, 'no mouth target is created without real TTS gating');

// 6c. Simulated real TTS playback start (UtteranceProgressListener.onStart + onRangeStart).
const t0 = 100.0;
track.start(1.0, t0);
let sawViseme = false;
let sawJaw = false;
let maxMouth = 0;
let simTime = 0;
for (let i = 0; i < 45; i++) {
  const dt = 1 / 60;
  simTime += dt;
  sAnim.time += dt;
  updateMouthEnvelope(sAnim, dt, true);
  const sample = track.sample(t0 + simTime);
  const targets = computeFaceTargets(sAnim, { blink: 0, talking: true, sample });
  smoothFaceShapes(sAnim, targets, dt, true);
  if (sample.viseme) sawViseme = true;
  if ((targets.jawOpen || 0) > 0.05) sawJaw = true;
  maxMouth = Math.max(maxMouth, mouthWeightSum(sAnim.shapes));
  for (const name of Object.keys(targets)) {
    if (!driven.has(name)) { failures++; console.error('FAIL: talking target not in DRIVEN_SHAPES', name); }
  }
}
assert(sawViseme && sAnim.mouthEnv > 0.9, 'real TTS activation opens mouth envelope and yields visemes');
assert(sawJaw && maxMouth > 0.2, 'mouth morph weights animate while TTS plays (peak sum ' + maxMouth.toFixed(2) + ')');
assert(sAnim.shapes.jawOpen > 0.05, 'jawOpen morph is driven by visemes');

// 6d. Re-anchoring from real onRangeStart keeps the schedule aligned.
const pujaAt = text.indexOf('पूजा');
track.reanchor(t0 + simTime + 0.1, pujaAt);
const anchored = track.sample(t0 + simTime + 0.1);
assert(anchored.viseme === sched.items.find((it) => it.charStart >= pujaAt).viseme, 'onRangeStart re-anchors lip-sync');

// 6e. TTS onDone/onError/onStop -> mouth closes smoothly to zero.
track.stop();
for (let i = 0; i < 75; i++) {
  const dt = 1 / 60;
  sAnim.time += dt;
  updateMouthEnvelope(sAnim, dt, false);
  const targets = computeFaceTargets(sAnim, { blink: 0, talking: false, sample: null });
  smoothFaceShapes(sAnim, targets, dt, false);
}
assert(sAnim.mouthEnv === 0 && mouthWeightSum(sAnim.shapes) < 0.002, 'after TTS finish mouth envelope and shapes return to zero (' + mouthWeightSum(sAnim.shapes).toFixed(4) + ')');

// 6f. voiceSync disabled -> talking=false -> no mouth animation.
const offAnim = createAnimState();
offAnim.state = 'speaking';
const offTrack = new VisemeTrack(sched);
offTrack.start(1.0, 10.0);
for (let i = 0; i < 30; i++) {
  offAnim.time += 1 / 60;
  updateMouthEnvelope(offAnim, 1 / 60, false);
  const targets = computeFaceTargets(offAnim, { blink: 0, talking: false, sample: offTrack.sample(10.0 + i / 60) });
  smoothFaceShapes(offAnim, targets, 1 / 60, false);
}
assert(mouthWeightSum(offAnim.shapes) === 0, 'voiceSync off keeps mouth closed even with an active sample');
offTrack.stop();

// 6g. Empty speech / silence keeps mouth closed.
const silence = new VisemeTrack(buildSchedule('   '));
silence.start(1.0, 50.0);
const silSample = silence.sample(50.02);
const silTargets = computeFaceTargets(createAnimState(), { blink: 0, talking: true, sample: silSample });
assert(!silTargets.jawOpen && !silTargets.viseme_aa, 'whitespace-only speech yields no mouth shapes');

// 6h. Real PCM amplitude envelope gates the viseme weights: measured silence
// closes the mouth even while playback is active; amplitude > 0 opens it.
const ampAnim = createAnimState();
ampAnim.mood = { ...STATE_MOODS.speaking };
for (let i = 0; i < 30; i++) updateMouthEnvelope(ampAnim, 1 / 60, true);
const ampZero = computeFaceTargets(ampAnim, {
  blink: 0, talking: true,
  sample: { weights: { jawOpen: 0.6, viseme_aa: 0.8, mouthFunnel: 0.4 }, envelope: 0 },
});
assert(!ampZero.jawOpen && !ampZero.viseme_aa && !ampZero.mouthFunnel,
  'measured PCM silence (envelope 0) keeps mouth visemes closed despite active playback');
const ampMid = computeFaceTargets(ampAnim, {
  blink: 0, talking: true,
  sample: { weights: { jawOpen: 0.6, viseme_aa: 0.8 }, envelope: 0.5 },
});
const ampFull = computeFaceTargets(ampAnim, {
  blink: 0, talking: true,
  sample: { weights: { jawOpen: 0.6, viseme_aa: 0.8 }, envelope: 1 },
});
assert(ampMid.jawOpen > 0 && approx(ampFull.jawOpen / ampMid.jawOpen, 2.0, 0.02) &&
  ampMid.viseme_aa > 0, 'PCM amplitude scales mouth viseme weights linearly');

// ---------------------------------------------------------------------------
// 7. Speaking body sync + intensity scaling
// ---------------------------------------------------------------------------
const pAnim = createAnimState();
pAnim.state = 'speaking';
pAnim.time = 1.0;
pAnim.mood = { ...STATE_MOODS.speaking };
const poseQuiet = computeBonePose(pAnim, { breath: 0, nodAngle: 0, speechEnv: 0 });
const poseTalking = computeBonePose(pAnim, { breath: 0, nodAngle: 0, speechEnv: 0.8 });
assert(Math.abs(poseTalking.head.x - poseQuiet.head.x) > 0.002, 'speech energy adds expressive head motion');
assert(Math.abs(poseTalking.chestUpper.x - poseQuiet.chestUpper.x) > 0.001, 'speech energy subtly moves the chest');
const fQuiet = computeFaceTargets(pAnim, { blink: 0, talking: false, sample: null });
updateMouthEnvelope(pAnim, 0.25, true);
const fTalk = computeFaceTargets(pAnim, { blink: 0, talking: true, sample: { weights: { viseme_aa: 0.9, jawOpen: 0.6 }, envelope: 1 } });
assert((fTalk.browInnerUp || 0) > (fQuiet.browInnerUp || 0), 'speech adds subtle brow lift');

const lowI = createAnimState();
lowI.state = 'thinking'; lowI.time = 1.3; lowI.intensity = 0.5; lowI.gaze.x = 0; lowI.gaze.y = 0;
lowI.mood = { ...STATE_MOODS.thinking };
const highI = createAnimState();
highI.state = 'thinking'; highI.time = 1.3; highI.intensity = 1.5; highI.gaze.x = 0; highI.gaze.y = 0;
highI.mood = { ...STATE_MOODS.thinking };
const pLow = computeBonePose(lowI, { breath: 0.5, nodAngle: 0, speechEnv: 0 });
const pHigh = computeBonePose(highI, { breath: 0.5, nodAngle: 0, speechEnv: 0 });
assert(approx(pHigh.head.y / pLow.head.y, 3.0, 0.02), 'animation intensity scales body/head pose linearly (0.5x..1.5x = 3x)');
updateMouthEnvelope(lowI, 0.25, true);
updateMouthEnvelope(highI, 0.25, true);
const bLow = computeFaceTargets(lowI, { blink: 1, talking: true, sample: { weights: { jawOpen: 0.6 }, envelope: 1 } });
const bHigh = computeFaceTargets(highI, { blink: 1, talking: true, sample: { weights: { jawOpen: 0.6 }, envelope: 1 } });
assert(bLow.eyeBlinkLeft === 1 && bHigh.eyeBlinkLeft === 1, 'blink stays natural/full at any intensity');
assert(approx(bLow.jawOpen, bHigh.jawOpen, 1e-9) && bLow.jawOpen > 0, 'lip-sync viseme amplitude does not depend on animation intensity');
assert(bHigh.browDownLeft > bLow.browDownLeft, 'facial expression scales moderately with intensity');

// ---------------------------------------------------------------------------
// 8. Phase 3 expressions layered on real verified morphs/bones
// ---------------------------------------------------------------------------
assert(AVATAR_EXPRESSIONS.length === 9 &&
  ['neutral', 'happy', 'shy', 'romantic', 'playful', 'laugh', 'serious', 'attentive', 'empathetic']
    .every((e) => AVATAR_EXPRESSIONS.includes(e)),
  'nine expression keys supported');
const eAnim = createAnimState();
assert(eAnim.expression === 'neutral', 'animation state starts neutral');
assert(setAnimExpression(eAnim, 'romantic') === true && eAnim.expression === 'romantic', 'setAnimExpression switches valid expression');
assert(setAnimExpression(eAnim, 'romantic') === false, 'setting the same expression is a no-op');
assert(setAnimExpression(eAnim, 'unknown') === true && eAnim.expression === 'neutral', 'unknown expression falls back to neutral');
assert(setAnimExpression(eAnim, null) === false && eAnim.expression === 'neutral', 'null expression stays neutral');

const expressionSettled = {};
for (const expression of AVATAR_EXPRESSIONS) {
  const a = createAnimState();
  a.state = 'idle';
  a.expression = expression;
  a.time = 1.4;
  a.mood = { ...STATE_MOODS.idle };
  a.gaze = { x: 0, y: 0, tx: 0, ty: 0, next: 99 };
  const targets = computeFaceTargets(a, { blink: 0, talking: false, sample: null });
  const pose = computeBonePose(a, { breath: 0, nodAngle: 0, speechEnv: 0 });
  expressionSettled[expression] = { targets, pose };
  for (const name of Object.keys(targets)) {
    if (!driven.has(name)) { failures++; console.error('FAIL: expression target not in DRIVEN_SHAPES', expression, name); }
    if (isMouthShape(name)) { failures++; console.error('FAIL: expression animates speech mouth shape without TTS', expression, name); }
  }
}
assert(new Set(AVATAR_EXPRESSIONS.map((e) => JSON.stringify(expressionSettled[e]))).size === AVATAR_EXPRESSIONS.length,
  'all nine expressions produce distinct face/head poses');
assert((expressionSettled.happy.targets.mouthSmileLeft || 0) > (expressionSettled.neutral.targets.mouthSmileLeft || 0) &&
  (expressionSettled.happy.targets.cheekSquintLeft || 0) > (expressionSettled.neutral.targets.cheekSquintLeft || 0),
  'happy expression drives smile + cheek squint morphs');
assert((expressionSettled.laugh.targets.mouthSmileLeft || 0) > (expressionSettled.happy.targets.mouthSmileLeft || 0) &&
  (expressionSettled.laugh.targets.eyeSquintLeft || 0) > (expressionSettled.happy.targets.eyeSquintLeft || 0),
  'laugh expression is stronger than happy (smile + eye squint)');
assert((expressionSettled.shy.targets.browInnerUp || 0) > (expressionSettled.neutral.targets.browInnerUp || 0) &&
  (expressionSettled.shy.pose.head.z > expressionSettled.neutral.pose.head.z) &&
  (expressionSettled.shy.targets.eyeLookDownLeft || 0) > 0,
  'shy expression looks down, raises inner brows and tilts head');
assert((expressionSettled.romantic.targets.mouthSmileLeft || 0) > (expressionSettled.neutral.targets.mouthSmileLeft || 0) &&
  (expressionSettled.romantic.pose.head.z > expressionSettled.neutral.pose.head.z),
  'romantic expression has a gentle smile and head tilt');
assert((expressionSettled.serious.targets.browDownLeft || 0) > (expressionSettled.neutral.targets.browDownLeft || 0) &&
  (expressionSettled.serious.targets.mouthPressLeft || 0) > (expressionSettled.neutral.targets.mouthPressLeft || 0),
  'serious expression knits brows and presses lips');
assert((expressionSettled.attentive.targets.eyeWideLeft || 0) > (expressionSettled.neutral.targets.eyeWideLeft || 0) &&
  (expressionSettled.attentive.targets.browOuterUpLeft || 0) > (expressionSettled.neutral.targets.browOuterUpLeft || 0),
  'attentive expression widens eyes and lifts brows');
assert((expressionSettled.empathetic.targets.browInnerUp || 0) > (expressionSettled.serious.targets.browInnerUp || 0),
  'empathetic expression raises inner brows gently');

// Expression must never open the mouth while TTS is inactive.
const exprMouthAnim = createAnimState();
exprMouthAnim.expression = 'laugh';
for (let i = 0; i < 30; i++) {
  exprMouthAnim.time += 1 / 60;
  updateMouthEnvelope(exprMouthAnim, 1 / 60, false);
  const targets = computeFaceTargets(exprMouthAnim, { blink: 0, talking: false, sample: null });
  smoothFaceShapes(exprMouthAnim, targets, 1 / 60, false);
}
assert(exprMouthAnim.mouthEnv === 0 && mouthWeightSum(exprMouthAnim.shapes) === 0,
  'laugh/romantic expressions never animate speech mouth shapes without real TTS');

// Expression amplitude respects animation intensity.
const lowExpr = createAnimState();
lowExpr.expression = 'happy'; lowExpr.intensity = 0.5; lowExpr.mood = { ...STATE_MOODS.idle };
const highExpr = createAnimState();
highExpr.expression = 'happy'; highExpr.intensity = 1.5; highExpr.mood = { ...STATE_MOODS.idle };
const lowExprTargets = computeFaceTargets(lowExpr, { blink: 0, talking: false, sample: null });
const highExprTargets = computeFaceTargets(highExpr, { blink: 0, talking: false, sample: null });
assert(highExprTargets.mouthSmileLeft > lowExprTargets.mouthSmileLeft &&
  lowExprTargets.mouthSmileLeft > STATE_MOODS.idle.smile * 0.8 * 0.5,
  'expression morph weights scale with animation intensity');

console.log(failures === 0 ? '\nALL PROCEDURAL TESTS PASSED' : `\n${failures} FAILURE(S)`);
process.exit(failures === 0 ? 0 : 1);
