// Real-asset verification for Phase 2.1: loads the bundled GLB with the same
// Three.js loader/decoder as the browser bundle and verifies skeleton access,
// morph availability/actual deformation, procedural bone poses, state
// expressions and real-TTS-gated mouth animation on the real meshes.
import * as THREE from 'three';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
import { MeshoptDecoder } from 'three/examples/jsm/libs/meshopt_decoder.module.js';
import fs from 'node:fs';
import crypto from 'node:crypto';
import { inspectRig, RIG_ROLE_BONES } from '../src/rig.js';
import { DRIVEN_SHAPES, buildSchedule, VisemeTrack } from '../src/lipsync.js';
import {
  AVATAR_STATES, STATE_MOODS, createAnimState, computeBonePose, breathCurve,
  computeFaceTargets, updateMouthEnvelope, smoothFaceShapes, mouthWeightSum,
} from '../src/procedural.js';

// Deterministic texture-decode stub: this test verifies geometry, skeleton,
// skinning and morph deformation, not image decoding. Overriding on every
// platform keeps Bun Linux CI and Bun Android local runs identical.
globalThis.createImageBitmap = async () => ({ width: 64, height: 64, close() {} });
if (typeof globalThis.self === 'undefined') globalThis.self = globalThis;

let failures = 0;
function assert(cond, msg) {
  if (!cond) { failures++; console.error('FAIL:', msg); } else { console.log('ok  :', msg); }
}
function approx(a, b, eps) { return Math.abs(a - b) <= eps; }

const glbUrl = new URL('../../app/src/main/assets/avatar/pooja_avatar.glb', import.meta.url);
const bytes = fs.readFileSync(glbUrl);
const sha = crypto.createHash('sha256').update(bytes).digest('hex');
assert(bytes.length === 5683016, `bundled GLB size unchanged (${bytes.length} bytes)`);
assert(sha === 'f36be83c196bcc35b8f05639e26d746d28b04de958980a2f11dd0e6d96598c5d', `bundled GLB SHA-256 unchanged (${sha})`);

const arrayBuffer = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength);
const loader = new GLTFLoader();
loader.setMeshoptDecoder(MeshoptDecoder);
const gltf = await new Promise((resolve, reject) => loader.parse(arrayBuffer, '', resolve, reject));
const model = gltf.scene;
model.updateMatrixWorld(true);

assert(Array.isArray(gltf.animations) && gltf.animations.length === 0, 'GLB has 0 authored clips (procedural animation is required)');

const boneByName = new Map();
const meshes = [];
const shapeRegistry = new Map();
model.traverse((obj) => {
  if (obj.isBone && obj.name && !boneByName.has(obj.name)) boneByName.set(obj.name, obj);
  if (obj.isMesh) {
    meshes.push(obj);
    const dict = obj.morphTargetDictionary;
    const influences = obj.morphTargetInfluences;
    if (dict && influences && influences.length) {
      influences.fill(0);
      for (const name of Object.keys(dict)) {
        const index = dict[name];
        if (typeof index !== 'number') continue;
        let list = shapeRegistry.get(name);
        if (!list) { list = []; shapeRegistry.set(name, list); }
        list.push({ mesh: obj, index });
      }
    }
  }
});

function setShape(name, value) {
  const list = shapeRegistry.get(name);
  if (!list) return;
  const v = value <= 0 ? 0 : value >= 1 ? 1 : value;
  for (const entry of list) entry.mesh.morphTargetInfluences[entry.index] = v;
}
function getShape(name) {
  const list = shapeRegistry.get(name);
  if (!list || !list.length) return 0;
  return list[0].mesh.morphTargetInfluences[list[0].index] || 0;
}
function applyTargets(targets) {
  for (const name of DRIVEN_SHAPES) setShape(name, targets[name] || 0);
}

// ---------------------------------------------------------------------------
// 1. Skeleton / morphology inventory
// ---------------------------------------------------------------------------
assert(boneByName.size === 67, 'skeleton has 67 joints');
assert(meshes.length === 8, 'scene has 8 meshes');
assert(shapeRegistry.size === 66, '66 unique facial morph targets exposed');
assert(meshes.filter((m) => m.isSkinnedMesh).length === 8, 'all 8 meshes are skinned');
for (const mesh of meshes) {
  assert(mesh.skeleton && mesh.skeleton.bones.length === 67 && mesh.skeleton.boneInverses.length === 67,
    `${mesh.name}: skin skeleton exposes 67 bones + inverses`);
  assert(mesh.skeleton.bones.some((b) => b.name === 'Head'), `${mesh.name}: skeleton contains Head joint`);
}

const rig = inspectRig(Array.from(boneByName.keys()), Array.from(shapeRegistry.keys()));
assert(rig.ok && rig.missingRequiredBones.length === 0 && rig.limitations.length === 0, 'real rig passes validation with no missing controls');
assert(rig.totalBones === 67 && rig.totalMorphs === 66, 'rig inspection counts match loaded asset');
assert(rig.facial.blinkSource === 'morphs' && rig.facial.blinkMorphs.length === 2, 'blink uses verified eyeBlink morphs');
assert(rig.facial.eyelidBones.length === 4 && rig.facial.eyeLookMorphs.length === 8, 'eyelid bones + 8 eyeLook morphs detected');
assert(rig.facial.visemeMorphs.length === 14 && rig.facial.browCount === 5 && rig.facial.mouthCount === 23, 'viseme/brow/mouth morph inventory confirmed');
for (const role of Object.keys(RIG_ROLE_BONES)) {
  if (role === 'hips') continue;
  assert(!!rig.roles[role], `rig role ${role} -> ${RIG_ROLE_BONES[role]}`);
}

const expectedParents = {
  hips: 'Armature', spine: 'Hips', chestLower: 'Spine', chestUpper: 'Spine1', neck: 'Spine2', head: 'Neck',
  leftShoulder: 'Spine2', rightShoulder: 'Spine2', leftEye: 'Head', rightEye: 'Head', jaw: 'Head',
  ponytailRoot: 'Head', ponytail1: 'PonytailRoot', ponytail2: 'Ponytail1', ponytail3: 'Ponytail2',
  leftOrbicularisTop: 'Head', leftOrbicularisBottom: 'Head',
  rightOrbicularisTop: 'Head', rightOrbicularisBottom: 'Head',
};
for (const [role, parentName] of Object.entries(expectedParents)) {
  const bone = boneByName.get(RIG_ROLE_BONES[role]);
  assert(!!bone && bone.parent && bone.parent.name === parentName, `${RIG_ROLE_BONES[role]} hangs under ${parentName}`);
}

for (const shape of DRIVEN_SHAPES) {
  if (!shapeRegistry.has(shape)) { failures++; console.error('FAIL: DRIVEN_SHAPE missing from GLB:', shape); }
}
assert(DRIVEN_SHAPES.every((s) => shapeRegistry.has(s)), `all ${DRIVEN_SHAPES.length} driven facial/viseme shapes exist in GLB`);

// ---------------------------------------------------------------------------
// 2. Actual morph deformation on real meshes
// ---------------------------------------------------------------------------
const human = meshes.find((m) => m.name === 'Human');
assert(!!human && human.isSkinnedMesh && human.morphTargetInfluences.length === 66, 'base Human mesh found with 66 influences');

function maxMorphDelta(mesh, shape) {
  const idx = mesh.morphTargetDictionary?.[shape];
  const inf = mesh.morphTargetInfluences;
  if (idx === undefined || !inf) return { max: 0, moved: 0 };
  inf.fill(0);
  const count = mesh.geometry.attributes.position.count;
  const base = new Float32Array(count * 3);
  const v = new THREE.Vector3();
  for (let i = 0; i < count; i++) {
    mesh.getVertexPosition(i, v);
    base[i * 3] = v.x; base[i * 3 + 1] = v.y; base[i * 3 + 2] = v.z;
  }
  inf[idx] = 1;
  let max = 0;
  let moved = 0;
  for (let i = 0; i < count; i++) {
    mesh.getVertexPosition(i, v);
    const d = Math.hypot(v.x - base[i * 3], v.y - base[i * 3 + 1], v.z - base[i * 3 + 2]);
    if (d > 1e-7) moved += 1;
    if (d > max) max = d;
  }
  inf.fill(0);
  return { max, moved };
}

const jawDelta = maxMorphDelta(human, 'jawOpen');
const blinkLDelta = maxMorphDelta(human, 'eyeBlinkLeft');
const blinkRDelta = maxMorphDelta(human, 'eyeBlinkRight');
const lookDelta = maxMorphDelta(human, 'eyeLookUpLeft');
const visemeDelta = maxMorphDelta(human, 'viseme_aa');
assert(jawDelta.max > 0.03 && jawDelta.moved > 1000, `jawOpen deforms real mesh (max ${jawDelta.max.toFixed(4)} m, ${jawDelta.moved} verts)`);
assert(blinkLDelta.max > 0.01 && blinkLDelta.moved > 100, `eyeBlinkLeft deforms real eyelid mesh (max ${blinkLDelta.max.toFixed(4)} m, ${blinkLDelta.moved} verts)`);
assert(blinkRDelta.max > 0.01 && blinkRDelta.moved > 100, `eyeBlinkRight deforms real eyelid mesh (max ${blinkRDelta.max.toFixed(4)} m, ${blinkRDelta.moved} verts)`);
assert(lookDelta.max > 0.003 && lookDelta.moved > 100, `eyeLookUpLeft deforms eyes (max ${lookDelta.max.toFixed(4)} m, ${lookDelta.moved} verts)`);
assert(visemeDelta.max > 0.02 && visemeDelta.moved > 1000, `viseme_aa deforms mouth (max ${visemeDelta.max.toFixed(4)} m, ${visemeDelta.moved} verts)`);
assert(shapeRegistry.get('eyeBlinkLeft').some((e) => e.mesh.name.includes('eyelashes')), 'eyelash mesh also carries blink morphs');

// Apply blink via the same targets the renderer uses and confirm real influences.
const blinkAnim = createAnimState();
applyTargets(computeFaceTargets(blinkAnim, { blink: 1, talking: false, sample: null }));
assert(approx(getShape('eyeBlinkLeft'), 1, 1e-6) && approx(getShape('eyeBlinkRight'), 1, 1e-6), 'blink target drives both eyeBlink influences to 1.0');
applyTargets(computeFaceTargets(blinkAnim, { blink: 0, talking: false, sample: null }));
assert(getShape('eyeBlinkLeft') === 0 && getShape('eyeBlinkRight') === 0, 'blink target releases both eyelids');

// ---------------------------------------------------------------------------
// 3. Procedural bone animation on the real skeleton
// ---------------------------------------------------------------------------
const ANIMATED_ROLES = [
  'spine', 'chestLower', 'chestUpper', 'neck', 'head',
  'leftShoulder', 'rightShoulder', 'ponytailRoot', 'ponytail1', 'ponytail2', 'ponytail3',
];
const SHOULDER_ROLES = ['leftShoulder', 'rightShoulder'];
const rigBones = {};
const restQuats = {};
const restPos = {};
for (const role of ANIMATED_ROLES) {
  const bone = boneByName.get(RIG_ROLE_BONES[role]);
  rigBones[role] = bone;
  restQuats[role] = bone.quaternion.clone();
  restPos[role] = bone.position.clone();
}
const _euler = new THREE.Euler(0, 0, 0, 'YXZ');
const _quat = new THREE.Quaternion();
function applyPose(pose) {
  for (const role of ANIMATED_ROLES) {
    if (SHOULDER_ROLES.includes(role)) continue;
    const p = pose[role] || { x: 0, y: 0, z: 0 };
    _euler.set(p.x || 0, p.y || 0, p.z || 0, 'YXZ');
    _quat.setFromEuler(_euler);
    rigBones[role].quaternion.copy(restQuats[role]).multiply(_quat);
  }
  for (const role of SHOULDER_ROLES) {
    const bone = rigBones[role];
    bone.position.copy(restPos[role]);
    bone.position.y += pose.shoulderY || 0;
  }
  model.updateMatrixWorld(true);
}
function resetPose() {
  for (const role of ANIMATED_ROLES) {
    rigBones[role].quaternion.copy(restQuats[role]);
    rigBones[role].position.copy(restPos[role]);
  }
  model.updateMatrixWorld(true);
}
function worldPos(bone) {
  const v = new THREE.Vector3();
  bone.getWorldPosition(v);
  return v;
}
function worldQuat(bone) {
  const q = new THREE.Quaternion();
  bone.getWorldQuaternion(q);
  return q;
}
function headWeightedVertex(mesh) {
  const headIdx = mesh.skeleton.bones.findIndex((b) => b.name === 'Head');
  const si = mesh.geometry.attributes.skinIndex;
  const sw = mesh.geometry.attributes.skinWeight;
  for (let i = 0; i < si.count; i++) {
    for (let c = 0; c < 4; c++) {
      if (si.getComponent(i, c) === headIdx && sw.getComponent(i, c) > 0.6) return i;
    }
  }
  return -1;
}

resetPose();
const restHeadPos = worldPos(rigBones.head);
const restHeadQuat = worldQuat(rigBones.head);
const restPonyQuat = rigBones.ponytail2.quaternion.clone();
const headVert = headWeightedVertex(human);
assert(headVert >= 0, 'found a head-weighted vertex for skinning verification');
const restVert = new THREE.Vector3();
human.getVertexPosition(headVert, restVert);

const idleAnim = createAnimState();
idleAnim.state = 'idle';
idleAnim.mood = { ...STATE_MOODS.idle };
idleAnim.time = 0.8;

const poseInhale = computeBonePose(idleAnim, { breath: 1, nodAngle: 0, speechEnv: 0 });
applyPose(poseInhale);
const headIn = worldPos(rigBones.head);
const shoulderIn = worldPos(rigBones.leftShoulder);
const headQIn = worldQuat(rigBones.head);
const headVertIn = new THREE.Vector3();
human.getVertexPosition(headVert, headVertIn);

const poseExhale = computeBonePose(idleAnim, { breath: -1, nodAngle: 0, speechEnv: 0 });
applyPose(poseExhale);
const headEx = worldPos(rigBones.head);
const shoulderEx = worldPos(rigBones.leftShoulder);

assert(shoulderIn.y - shoulderEx.y > 0.004, `shoulders lift on inhale (${(shoulderIn.y - shoulderEx.y).toFixed(4)} m)`);
assert(headIn.y > headEx.y, 'head rises with inhale');
assert(headQIn.angleTo(restHeadQuat) > 0.005, `head pose rotates on real Head bone (${headQIn.angleTo(restHeadQuat).toFixed(4)} rad)`);
assert(restVert.distanceTo(headVertIn) > 1e-4, `skinned head vertex moves with bone pose (${restVert.distanceTo(headVertIn).toFixed(4)} m)`);

// State-specific nod / head bias produces different real poses.
const nodAnim = createAnimState();
nodAnim.state = 'listening';
nodAnim.mood = { ...STATE_MOODS.listening };
nodAnim.time = 1.25;
nodAnim.gaze = { x: 0, y: 0, tx: 0, ty: 0, next: 99 };
applyPose(computeBonePose(nodAnim, { breath: 0, nodAngle: 0, speechEnv: 0 }));
const listenHeadQ = worldQuat(rigBones.head);
const listenPos = worldPos(rigBones.head);
nodAnim.state = 'thinking';
nodAnim.mood = { ...STATE_MOODS.thinking };
applyPose(computeBonePose(nodAnim, { breath: 0, nodAngle: 0, speechEnv: 0 }));
const thinkHeadQ = worldQuat(rigBones.head);
const thinkPos = worldPos(rigBones.head);
assert(listenHeadQ.angleTo(thinkHeadQ) > 0.005, 'listening vs thinking produce distinct real head poses');
assert(listenPos.distanceTo(thinkPos) > 1e-4, 'head position differs across states');

// Ponytail follow-through responds at different times.
resetPose();
const tailAnim = createAnimState();
tailAnim.state = 'idle';
tailAnim.mood = { ...STATE_MOODS.idle };
tailAnim.time = 0.4;
applyPose(computeBonePose(tailAnim, { breath: breathCurve(tailAnim.time).value, nodAngle: 0, speechEnv: 0 }));
const tail1 = rigBones.ponytail2.quaternion.clone();
tailAnim.time = 1.3;
applyPose(computeBonePose(tailAnim, { breath: breathCurve(tailAnim.time).value, nodAngle: 0, speechEnv: 0 }));
assert(tail1.angleTo(rigBones.ponytail2.quaternion) > 1e-4, 'ponytail2 follows head motion over time');
assert(tail1.angleTo(restPonyQuat) > 1e-4, 'ponytail rests in procedural sway');
resetPose();

// ---------------------------------------------------------------------------
// 4. State expressions applied to the actual GLB shapes
// ---------------------------------------------------------------------------
const settled = {};
for (const state of AVATAR_STATES) {
  const a = createAnimState();
  a.state = state;
  a.time = 1.25;
  a.mood = { ...STATE_MOODS[state] };
  a.gaze = { x: STATE_MOODS[state].gazeSide * 0.6, y: STATE_MOODS[state].gazeUp * 0.6, tx: 0, ty: 0, next: 99 };
  const targets = computeFaceTargets(a, { blink: 0, talking: false, sample: null });
  applyTargets(targets);
  settled[state] = { targets, applied: Object.fromEntries(Object.keys(targets).map((k) => [k, getShape(k)])) };
  assert(Object.keys(targets).length > 0 && Object.keys(targets).every((k) => shapeRegistry.has(k)),
    `${state}: all ${Object.keys(targets).length} expression shapes exist in GLB`);
  assert(Object.keys(targets).some((k) => Math.abs(settled[state].applied[k] - Math.min(1, targets[k])) < 1e-6 && targets[k] > 0),
    `${state}: expression weights reach real mesh influences`);
}
assert(settled.listening.applied.eyeWideLeft > 0.1, 'listening opens real eyeWide morphs');
assert(settled.thinking.applied.browDownLeft > 0.1 && settled.thinking.applied.mouthPressLeft > 0.1, 'thinking drives real brow-down + lip-press morphs');
assert(settled.speaking.applied.mouthSmileLeft > 0.1, 'speaking drives real smile morphs');
assert(settled.error.applied.browInnerUp > 0.2 && settled.error.applied.mouthFrownLeft > 0.2, 'error drives real concerned brow + frown morphs');

// Gaze target drives real eyeLook morphs.
const gazeAnim = createAnimState();
gazeAnim.state = 'thinking';
gazeAnim.time = 5.0;
gazeAnim.mood = { ...STATE_MOODS.thinking };
gazeAnim.gaze = { x: 0.8, y: 0.5, tx: 0.8, ty: 0.5, next: 99 };
applyTargets(computeFaceTargets(gazeAnim, { blink: 0, talking: false, sample: null }));
assert(getShape('eyeLookOutLeft') > 0.1 && getShape('eyeLookInRight') > 0.1, 'positive gaze drives real lateral eyeLook morphs');
assert(getShape('eyeLookUpLeft') > 0.1 && getShape('eyeLookUpRight') > 0.1, 'positive gaze drives real upward eyeLook morphs');

// ---------------------------------------------------------------------------
// 5. Real-TTS-gated mouth animation on the real mesh
// ---------------------------------------------------------------------------
applyTargets({});
const speaking = createAnimState();
speaking.state = 'speaking';
speaking.time = 3.0;
speaking.mood = { ...STATE_MOODS.speaking };
speaking.gaze = { x: 0, y: 0, tx: 0, ty: 0, next: 99 };

// Speaking state WITHOUT TTS audio must not move the real mouth.
for (let i = 0; i < 50; i++) {
  speaking.time += 1 / 60;
  updateMouthEnvelope(speaking, 1 / 60, false);
  const t = computeFaceTargets(speaking, { blink: 0, talking: false, sample: null });
  smoothFaceShapes(speaking, t, 1 / 60, false);
  applyTargets(speaking.shapes);
}
const closedJaw = getShape('jawOpen');
assert(closedJaw === 0 && mouthWeightSum(speaking.shapes) === 0, 'SPEAKING state without real TTS keeps real jaw/mouth closed');

// Real TTS playback events start the viseme track and animate real morphs.
const text = 'नमस्ते पूजा, आप कैसे हैं? मैं आपकी सहायता के लिए यहाँ हूँ।';
const schedule = buildSchedule(text);
const track = new VisemeTrack(schedule);
const t0 = 100.0;
track.start(1.0, t0);
let maxJaw = 0;
let maxViseme = 0;
let maxAppliedMouth = 0;
let sawTwoVisemes = new Set();
for (let i = 0; i < 150; i++) {
  const dt = 1 / 60;
  speaking.time += dt;
  updateMouthEnvelope(speaking, dt, true);
  const sample = track.sample(t0 + (i + 1) * dt);
  const targets = computeFaceTargets(speaking, { blink: 0, talking: true, sample });
  smoothFaceShapes(speaking, targets, dt, true);
  applyTargets(speaking.shapes);
  if (sample.viseme && sample.viseme !== 'sil') sawTwoVisemes.add(sample.viseme);
  maxJaw = Math.max(maxJaw, getShape('jawOpen'));
  maxViseme = Math.max(maxViseme, getShape('viseme_aa') + getShape('viseme_PP') + getShape('viseme_E'));
  let mouthSum = 0;
  for (const name of DRIVEN_SHAPES) {
    if (name === 'jawOpen' || name.startsWith('viseme_') || name.startsWith('mouth') || name === 'tongueOut') mouthSum += getShape(name);
  }
  maxAppliedMouth = Math.max(maxAppliedMouth, mouthSum);
}
assert(sawTwoVisemes.size >= 4, `real TTS schedule produces multiple visemes (${Array.from(sawTwoVisemes).join(', ')})`);
assert(maxJaw > 0.2, `real jawOpen influence animates while TTS plays (peak ${maxJaw.toFixed(3)})`);
assert(maxViseme > 0.4, `real viseme morph influences animate while TTS plays (peak ${maxViseme.toFixed(3)})`);
assert(maxAppliedMouth > 0.4, `sum of applied mouth influences while TTS plays (${maxAppliedMouth.toFixed(3)})`);

// onDone/onStop stops the track; the real jaw closes smoothly.
track.stop();
for (let i = 0; i < 100; i++) {
  const dt = 1 / 60;
  speaking.time += dt;
  updateMouthEnvelope(speaking, dt, false);
  const targets = computeFaceTargets(speaking, { blink: 0, talking: false, sample: null });
  smoothFaceShapes(speaking, targets, dt, false);
  applyTargets(speaking.shapes);
}
assert(getShape('jawOpen') < 0.005 && getShape('viseme_aa') < 0.005, 'real jaw/viseme influences return to closed after TTS stops');
assert(speaking.mouthEnv === 0, 'mouth envelope has decayed to zero');

// ---------------------------------------------------------------------------
// 6. Resource cleanup on loaded asset (no GPU context needed)
// ---------------------------------------------------------------------------
let geometries = new Set();
let materials = new Set();
for (const mesh of meshes) {
  if (mesh.geometry) geometries.add(mesh.geometry);
  if (mesh.material) (Array.isArray(mesh.material) ? mesh.material : [mesh.material]).forEach((m) => materials.add(m));
}
for (const geo of geometries) geo.dispose();
for (const mat of materials) mat.dispose();
assert(geometries.size === 8 && materials.size > 0, 'all 8 mesh geometries/materials disposable (cleanup path exercised)');

console.log(failures === 0 ? '\nALL REAL-ASSET TESTS PASSED' : `\n${failures} FAILURE(S)`);
process.exit(failures === 0 ? 0 : 1);
