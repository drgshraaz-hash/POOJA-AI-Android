// DREAM AI — 3D avatar renderer (Three.js r160, bundled offline).
// Runs inside an Android WebView. Kotlin drives state / real TTS events through
// window.PoojaAvatar; this script reports readiness, errors and perf back via
// window.PoojaNative. No network access is used.
//
// Phase 2.1: the bundled GLB has no authored animation clips (gltf.animations
// is empty), so every motion here is procedural on the verified 67-joint rig
// and its 66 facial morph targets. Rig names are discovered/inspected at load
// time via rig.js, not blindly assumed.

import * as THREE from 'three';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
import { MeshoptDecoder } from 'three/examples/jsm/libs/meshopt_decoder.module.js';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import { buildSchedule, VisemeTrack, DRIVEN_SHAPES, applyRealAmplitude, amplitudeToEnvelope } from './lipsync.js';
import {
  AVATAR_STATES, AVATAR_EXPRESSIONS, createAnimState, setAnimState, setAnimExpression,
  updateMood, breathCurve, updateBlink,
  updateGaze, updateNod, computeBonePose, updateMouthEnvelope, computeFaceTargets,
  smoothFaceShapes, mouthWeightSum, clamp,
} from './procedural.js';
import { ANIMATED_ROLE_NAMES, inspectRig } from './rig.js';
import {
  presetFor, effectivePixelRatio, evaluatePerfWindow, applyMemoryTrim,
} from './quality.js';

const VERSION = '1.2.0';
const MODEL_URL = './pooja_avatar.glb';
const FOV = 28;
const MODEL_VISIBLE_HEIGHT = 0.64;
const MAX_SPEECH_CHARS = 1600;
const MIN_INTENSITY = 0.4;
const MAX_INTENSITY = 1.6;

const ROTATED_ROLES = [
  'spine', 'chestLower', 'chestUpper', 'neck', 'head',
  'ponytailRoot', 'ponytail1', 'ponytail2', 'ponytail3',
];
const SHOULDER_ROLES = ['leftShoulder', 'rightShoulder'];

const config = {
  quality: 'medium',
  intensity: 1.0,
  sync: true,
  backgroundFx: true,
};

const app = {
  ready: false,
  failed: false,
  disposed: false,
  paused: false,
  hidden: false,
  renderer: null,
  scene: null,
  camera: null,
  model: null,
  envRT: null,
  canvas: null,
  bounds: null,
  width: 1,
  height: 1,
  webglVersion: '',
  glbLoaded: false,
  lastError: '',
  rig: null,
  rigSummary: null,
  rigBones: {},
  restQuats: {},
  restPos: {},
  headPos: null,
  morphMeshes: [],
  shapeRegistry: new Map(),
  clipCount: 0,
  ratioScale: 1.0,
  fpsCap: 60,
  perf: { frames: 0, elapsed: 0, lastFps: 60, lastReported: null },
  rafId: 0,
  lastFrameMs: 0,
  cleanupFns: [],
  booted: false,
};

const anim = createAnimState();

const speech = {
  active: false,
  session: -1,
  seq: -1,
  rate: 1,
  text: '',
  schedule: null,
  track: null,
  // Real PCM amplitude path (Kotlin AudioTrack playback). When realAudio is
  // true the scheduled viseme shape is scaled by measured audio amplitude.
  realAudio: false,
  amplitude: 0,
  amplitudeSeq: -1,
  audioMode: 'none',
};

const _euler = new THREE.Euler(0, 0, 0, 'YXZ');
const _quat = new THREE.Quaternion();

// ---------------------------------------------------------------------------
// Native bridge (Kotlin @JavascriptInterface on window.PoojaNative)
// ---------------------------------------------------------------------------

const Native = {
  call(name, ...args) {
    try {
      const bridge = window.PoojaNative;
      if (bridge && typeof bridge[name] === 'function') bridge[name](...args);
    } catch (e) {
      // Bridge may be unavailable in browser previews; ignore.
    }
  },
};

function nowSec() {
  return performance.now() / 1000;
}

function errText(e) {
  if (!e) return 'unknown error';
  if (typeof e === 'string') return e;
  return e.message || String(e);
}

/** Registers a listener that is removed on fail/dispose (lifecycle cleanup). */
function listen(target, type, handler, options) {
  if (!target || typeof target.addEventListener !== 'function') return;
  try {
    target.addEventListener(type, handler, options);
  } catch (e) {
    return;
  }
  app.cleanupFns.push(() => {
    try {
      if (typeof target.removeEventListener === 'function') {
        target.removeEventListener(type, handler, options);
      }
    } catch (e) {}
  });
}

// ---------------------------------------------------------------------------
// Resource cleanup
// ---------------------------------------------------------------------------

function disposeSceneResources() {
  const geometries = new Set();
  const materials = new Set();
  const textures = new Set();
  const collect = (root) => {
    if (!root) return;
    root.traverse((obj) => {
      if (obj.geometry) geometries.add(obj.geometry);
      if (obj.material) {
        const mats = Array.isArray(obj.material) ? obj.material : [obj.material];
        for (const mat of mats) {
          if (!mat) continue;
          materials.add(mat);
          for (const key in mat) {
            const value = mat[key];
            if (value && value.isTexture) textures.add(value);
          }
        }
      }
    });
  };
  try { collect(app.scene); } catch (e) {}
  try { collect(app.model); } catch (e) {}

  for (const tex of textures) {
    try { tex.dispose(); } catch (e) {}
  }
  for (const mat of materials) {
    try { mat.dispose(); } catch (e) {}
  }
  for (const geo of geometries) {
    try { geo.dispose(); } catch (e) {}
  }
  if (app.envRT) {
    try { app.envRT.dispose(); } catch (e) {}
  }
}

function releaseGpu() {
  stopLoop();
  stopSpeech();
  speech.track = null;
  speech.schedule = null;
  if (app.bounds) {
    try { app.bounds.disconnect(); } catch (e) {}
    app.bounds = null;
  }
  const cleanups = app.cleanupFns;
  app.cleanupFns = [];
  for (const fn of cleanups) {
    try { fn(); } catch (e) {}
  }
  disposeSceneResources();
  const renderer = app.renderer;
  app.renderer = null;
  if (renderer) {
    try { if (renderer.renderLists) renderer.renderLists.dispose(); } catch (e) {}
    try { renderer.dispose(); } catch (e) {}
    try { if (typeof renderer.forceContextLoss === 'function') renderer.forceContextLoss(); } catch (e) {}
  }
  app.scene = null;
  app.camera = null;
  app.model = null;
  app.envRT = null;
  app.canvas = null;
  app.headPos = null;
  app.rigBones = {};
  app.restQuats = {};
  app.restPos = {};
  app.morphMeshes = [];
  app.shapeRegistry.clear();
  app.width = 1;
  app.height = 1;
}

function fail(reason) {
  if (app.failed || app.disposed) return;
  app.failed = true;
  app.ready = false;
  app.paused = true;
  app.lastError = String(reason || 'unknown error').slice(0, 300);
  releaseGpu();
  Native.call('onAvatarError', app.lastError);
}

/** Full teardown, called by Kotlin before WebView.destroy() / on page unload. */
function dispose() {
  if (app.disposed) return;
  app.disposed = true;
  app.ready = false;
  app.paused = true;
  releaseGpu();
}

listen(window, 'error', (event) => {
  if (!app.ready && !app.disposed) fail(`script: ${errText(event.error || event.message)}`);
});
listen(window, 'unhandledrejection', (event) => {
  if (!app.ready && !app.disposed) fail(`promise: ${errText(event.reason)}`);
});
// Teardown if the page is unloaded outside Kotlin's explicit dispose call.
listen(window, 'pagehide', () => dispose());
listen(window, 'beforeunload', () => dispose());

// ---------------------------------------------------------------------------
// Renderer / scene setup
// ---------------------------------------------------------------------------

function pixelRatio() {
  const deviceDpr = (typeof window !== 'undefined' && window.devicePixelRatio) || 1;
  return effectivePixelRatio(config.quality, deviceDpr, app.ratioScale);
}

function applyResolution() {
  if (!app.renderer) return;
  app.renderer.setPixelRatio(pixelRatio());
  app.renderer.setSize(app.width, app.height, false);
}

function resize() {
  if (!app.renderer || app.failed || app.disposed || !app.canvas) return;
  const canvas = app.canvas;
  const w = Math.max(1, Math.round(canvas.clientWidth || window.innerWidth || 1));
  const h = Math.max(1, Math.round(canvas.clientHeight || window.innerHeight || 1));
  if (w === app.width && h === app.height) return;
  app.width = w;
  app.height = h;
  try {
    applyResolution();
    if (app.headPos) frameCamera();
  } catch (e) {
    fail(`resize: ${errText(e)}`);
  }
}

function frameCamera() {
  const camera = app.camera;
  const head = app.headPos;
  if (!camera || !head) return;
  const aspect = clamp(app.width / Math.max(1, app.height), 0.35, 4);
  const target = new THREE.Vector3(head.x, head.y + 0.032, head.z + 0.10);
  const aspectFactor = aspect < 0.72 ? Math.min(1.28, Math.pow(0.72 / aspect, 0.55)) : 1;
  const visibleH = MODEL_VISIBLE_HEIGHT * aspectFactor;
  const dist = visibleH / (2 * Math.tan(THREE.MathUtils.degToRad(FOV) / 2)) + 0.06;
  camera.fov = FOV;
  camera.aspect = aspect;
  camera.position.set(target.x, target.y + 0.015, target.z + dist);
  camera.lookAt(target);
  camera.updateProjectionMatrix();
}

function addDirectionalLight(color, intensity, x, y, z) {
  const light = new THREE.DirectionalLight(color, intensity);
  light.position.set(x, y, z);
  light.target.position.set(0, 1.55, 0.05);
  app.scene.add(light);
  app.scene.add(light.target);
  return light;
}

function setupScene() {
  const preset = presetFor(config.quality);
  const renderer = new THREE.WebGLRenderer({
    canvas: app.canvas,
    alpha: true,
    antialias: preset.antialias,
    powerPreference: config.quality === 'high' ? 'high-performance' : 'default',
    preserveDrawingBuffer: false,
  });
  app.renderer = renderer;
  try {
    const gl = renderer.getContext();
    app.webglVersion = gl
      ? (renderer.capabilities && renderer.capabilities.isWebGL2 ? 'WebGL2' : 'WebGL1')
      : '';
  } catch (e) {
    app.webglVersion = '';
  }
  renderer.setClearColor(0x000000, 0);
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.02;
  renderer.setPixelRatio(pixelRatio());

  app.scene = new THREE.Scene();
  app.camera = new THREE.PerspectiveCamera(FOV, 1, 0.05, 20);
  app.camera.position.set(0, 1.6, 1.45);

  // Soft studio lighting: warm key + cool fill + electric blue rim lights.
  const hasEnv = preset.env;
  app.scene.add(new THREE.HemisphereLight(0xf2f7ff, 0x1b2c55, hasEnv ? 0.68 : 1.25));
  addDirectionalLight(0xfff1df, hasEnv ? 1.85 : 2.35, 1.15, 2.28, 2.25);
  addDirectionalLight(0xbcd9ff, hasEnv ? 0.55 : 0.95, -1.55, 1.78, 1.85);
  addDirectionalLight(0x4f8dff, 1.95, -1.45, 2.15, -1.15);
  addDirectionalLight(0xaee6ff, 1.35, 1.4, 2.05, -1.35);

  if (hasEnv) {
    let pmrem = null;
    let room = null;
    try {
      pmrem = new THREE.PMREMGenerator(renderer);
      room = new RoomEnvironment(renderer);
      const envRT = pmrem.fromScene(room, 0.04);
      app.scene.environment = envRT.texture;
      app.envRT = envRT;
    } catch (e) {
      // Environment reflections are optional — direct lights still work.
      console.warn('POOJA env setup failed', e);
    } finally {
      if (pmrem) { try { pmrem.dispose(); } catch (e) {} }
      if (room) {
        room.traverse((o) => {
          if (o.isMesh) {
            if (o.geometry) o.geometry.dispose();
            if (o.material) o.material.dispose();
          }
        });
      }
    }
  }
}

// ---------------------------------------------------------------------------
// Model loading & rig discovery
// ---------------------------------------------------------------------------

function tuneMaterial(mat, meshName) {
  if (!mat || !mat.isMeshStandardMaterial) return;
  const key = `${meshName || ''}|${mat.name || ''}`;
  mat.envMapIntensity = 0.6;
  if (key.includes('ponytail')) {
    mat.roughness = 0.46;
    mat.metalness = 0.0;
    mat.envMapIntensity = 0.72;
  } else if (key.includes('body')) {
    mat.roughness = 0.62;
    mat.metalness = 0.0;
    mat.envMapIntensity = 0.52;
  } else if (key.includes('casualsuit')) {
    mat.roughness = 0.68;
    mat.metalness = 0.0;
    mat.envMapIntensity = 0.48;
  } else if (key.includes('high-poly')) {
    mat.roughness = 0.06;
    mat.metalness = 0.0;
    mat.envMapIntensity = 1.15;
  } else if (key.includes('teeth')) {
    mat.roughness = 0.3;
    mat.metalness = 0.0;
    mat.envMapIntensity = 0.75;
  } else if (key.includes('tongue')) {
    mat.roughness = 0.42;
    mat.metalness = 0.0;
    mat.envMapIntensity = 0.5;
  } else if (key.includes('mindfront') || key.includes('eyebrow') || key.includes('eyelash')) {
    mat.roughness = 0.82;
    mat.metalness = 0.0;
    mat.envMapIntensity = 0.22;
  }
  mat.needsUpdate = true;
}

function registerMesh(mesh) {
  // Skinned meshes deform away from their rest bounds; avoid false culling.
  mesh.frustumCulled = false;
  if (mesh.material) {
    if (Array.isArray(mesh.material)) mesh.material.forEach((mat) => tuneMaterial(mat, mesh.name));
    else tuneMaterial(mesh.material, mesh.name);
  }
  const dict = mesh.morphTargetDictionary;
  const influences = mesh.morphTargetInfluences;
  if (dict && influences && influences.length) {
    app.morphMeshes.push(mesh);
    for (const name of Object.keys(dict)) {
      const idx = dict[name];
      if (typeof idx !== 'number') continue;
      let list = app.shapeRegistry.get(name);
      if (!list) {
        list = [];
        app.shapeRegistry.set(name, list);
      }
      list.push({ mesh, index: idx });
    }
    influences.fill(0);
  }
}

function setShape(name, value) {
  const list = app.shapeRegistry.get(name);
  if (!list) return;
  const v = value <= 0 ? 0 : value >= 1 ? 1 : value;
  for (let i = 0; i < list.length; i++) {
    list[i].mesh.morphTargetInfluences[list[i].index] = v;
  }
}

function parentNameOf(bone) {
  return bone && bone.parent ? bone.parent.name : null;
}

/**
 * Resolves actual GLB bones/morphs to animator roles, verifies the skeleton
 * hierarchy, and snapshots rest transforms. Nothing is animated unless the
 * corresponding control was found in the asset.
 */
function bindRig(model) {
  const animatedBoneRoles = [];
  const boneByName = new Map();
  model.traverse((obj) => {
    if (obj.isBone && obj.name && !boneByName.has(obj.name)) boneByName.set(obj.name, obj);
  });

  const rig = inspectRig(Array.from(boneByName.keys()), Array.from(app.shapeRegistry.keys()));
  // Only the core skeleton gates readiness. Missing facial controls are
  // reported honestly in rig.limitations and simply stay un-driven instead of
  // faking deformation or rejecting an otherwise usable avatar.
  if (!rig.ok) {
    return { ok: false, message: `avatar rig missing bones: ${rig.missingRequiredBones.join(', ')}` };
  }

  const rigBones = {};
  const restQuats = {};
  const restPos = {};
  for (const role of ANIMATED_ROLE_NAMES) {
    const expected = rig.roles[role];
    if (!expected) continue;
    const bone = boneByName.get(expected);
    if (!bone) continue;
    rigBones[role] = bone;
    restQuats[role] = bone.quaternion.clone();
    restPos[role] = bone.position.clone();
    animatedBoneRoles.push(role);
  }

  // Verify the torso/neck/head/shoulder hierarchy we are about to animate.
  const hierarchy = [
    ['spine', 'hips'],
    ['chestLower', 'spine'],
    ['chestUpper', 'chestLower'],
    ['neck', 'chestUpper'],
    ['head', 'neck'],
    ['leftShoulder', 'chestUpper'],
    ['rightShoulder', 'chestUpper'],
  ];
  for (const [childRole, parentRole] of hierarchy) {
    const child = rigBones[childRole];
    const expectedParent = rig.roles[parentRole];
    if (!child || parentNameOf(child) !== expectedParent) {
      return {
        ok: false,
        message: `avatar rig hierarchy mismatch: ${rig.roles[childRole] || childRole} parent is not ${expectedParent}`,
      };
    }
  }
  if (!rigBones.head) return { ok: false, message: 'avatar rig missing head bone' };

  // Ponytail chain is optional; only drive it if it really hangs off the head.
  let ponytailChain = 0;
  if (rigBones.ponytailRoot && parentNameOf(rigBones.ponytailRoot) === rig.roles.head) {
    ponytailChain = 1;
    let prev = rigBones.ponytailRoot;
    for (const role of ['ponytail1', 'ponytail2', 'ponytail3']) {
      const next = rigBones[role];
      if (!next || parentNameOf(next) !== prev.name) {
        delete rigBones[role];
        delete restQuats[role];
        delete restPos[role];
        continue;
      }
      ponytailChain += 1;
      prev = next;
    }
  } else {
    for (const role of ['ponytailRoot', 'ponytail1', 'ponytail2', 'ponytail3']) {
      delete rigBones[role];
      delete restQuats[role];
      delete restPos[role];
    }
  }
  // Keep only roles that survived verification.
  const verifiedRoles = ANIMATED_ROLE_NAMES.filter((role) => !!rigBones[role]);

  app.rig = rig;
  app.rigBones = rigBones;
  app.restQuats = restQuats;
  app.restPos = restPos;
  app.rigSummary = {
    totalBones: rig.totalBones,
    totalMorphs: rig.totalMorphs,
    animatedBones: verifiedRoles.map((role) => rig.roles[role]),
    hierarchy: 'verified',
    ponytailChain,
    missingBones: rig.missingBones,
    limitations: rig.limitations,
    facial: {
      blinkSource: rig.facial.blinkSource,
      blinkMorphs: rig.facial.blinkMorphs,
      eyelidBones: rig.facial.eyelidBones,
      eyeLookMorphs: rig.facial.eyeLookMorphs,
      visemeMorphs: rig.facial.visemeMorphs.length,
      jawMorphs: rig.facial.jawMorphs,
      browCount: rig.facial.browCount,
      mouthCount: rig.facial.mouthCount,
    },
    features: { ...rig.features, ponytailChain: ponytailChain === 4 },
  };
  return { ok: true, rig, animatedBoneRoles: verifiedRoles };
}

function countMeshes(root) {
  let count = 0;
  root.traverse((o) => { if (o.isMesh) count += 1; });
  return count;
}

function countRigStats(root) {
  let vertices = 0;
  let triangles = 0;
  root.traverse((o) => {
    if (!o.isMesh || !o.geometry) return;
    const pos = o.geometry.attributes.position;
    if (pos) vertices += pos.count;
    if (o.geometry.index) triangles += o.geometry.index.count / 3;
    else if (pos) triangles += pos.count / 3;
  });
  return { vertices, triangles: Math.round(triangles) };
}

function onModelLoaded(gltf) {
  if (app.failed || app.disposed) return;
  try {
    const model = gltf.scene;
    app.glbLoaded = true;
    app.model = model;
    app.scene.add(model);
    model.updateMatrixWorld(true);
    app.clipCount = gltf.animations ? gltf.animations.length : 0;

    model.traverse((obj) => {
      if (obj.isMesh) registerMesh(obj);
    });

    const bound = bindRig(model);
    if (!bound.ok) {
      fail(bound.message);
      return;
    }

    // Reset animated bones to rest before the first rendered pose.
    const rootModel = app.model;
    rootModel.updateMatrixWorld(true);
    const headBone = app.rigBones.head;
    app.headPos = new THREE.Vector3();
    headBone.getWorldPosition(app.headPos);

    const stats = countRigStats(model);
    const info = {
      ms: Math.round(performance.now()),
      version: VERSION,
      quality: config.quality,
      morphMeshes: app.morphMeshes.length,
      shapes: app.shapeRegistry.size,
      meshes: countMeshes(model),
      vertices: stats.vertices,
      triangles: stats.triangles,
      clips: app.clipCount,
      procedural: true,
      rig: app.rigSummary,
    };

    frameCamera();
    app.ready = true;
    app.perf.frames = 0;
    app.perf.elapsed = 0;
    Native.call('onAvatarReady', JSON.stringify(info));
    startLoop();
  } catch (e) {
    fail(`model setup: ${errText(e)}`);
  }
}

function loadModel() {
  const loader = new GLTFLoader();
  loader.setMeshoptDecoder(MeshoptDecoder);
  loader.load(
    MODEL_URL,
    (gltf) => {
      if (app.failed || app.disposed) return;
      onModelLoaded(gltf);
    },
    undefined,
    (err) => {
      if (app.failed || app.disposed) return;
      fail(`model load: ${errText(err && err.message ? err.message : err)}`);
    }
  );
}

// ---------------------------------------------------------------------------
// Speech / lip-sync (driven by real TTS events forwarded from Kotlin)
// ---------------------------------------------------------------------------

function stopSpeech() {
  speech.active = false;
  speech.realAudio = false;
  speech.amplitude = 0;
  speech.amplitudeSeq = -1;
  speech.audioMode = 'none';
  if (speech.track) speech.track.stop();
  speech.track = null;
  speech.schedule = null;
}

/**
 * info: { active, session, seq, text, rate, rangeStart, rangeEnd,
 *         amplitude, amplitudeSeq, audioMode }
 * - `session` increments on every real audio playback start.
 * - `seq` increments on every TTS range / mode / done / error / stop event.
 * - `amplitude` is measured PCM RMS (0..1) only when audioMode is
 *   "pcm-amplitude"; otherwise the avatar uses text-gated visemes.
 */
function setSpeech(info) {
  if (app.disposed || !info || typeof info !== 'object') return;
  const active = !!info.active;
  const session = typeof info.session === 'number' ? info.session : (active ? -1 : speech.session);
  if (session < speech.session) return; // stale snapshot from an older utterance
  if (!active) {
    stopSpeech();
    speech.session = session;
    speech.seq = typeof info.seq === 'number' ? info.seq : speech.seq;
    return;
  }
  const seq = typeof info.seq === 'number' ? info.seq : 0;
  const rate = clamp(Number(info.rate) || 1, 0.5, 2);
  const rangeStart = Math.max(0, Number(info.rangeStart) || 0);
  const audioMode = typeof info.audioMode === 'string' ? info.audioMode : 'tts-text-fallback';
  const realAudio = audioMode === 'pcm-amplitude';
  const amplitude = realAudio ? clamp(Number(info.amplitude) || 0, 0, 1) : 0;
  const amplitudeSeq = Number.isFinite(Number(info.amplitudeSeq))
    ? Number(info.amplitudeSeq)
    : null;
  const now = nowSec();

  if (session !== speech.session || !speech.active || !speech.track) {
    if (speech.track) speech.track.stop();
    speech.session = session;
    speech.seq = seq;
    speech.rate = rate;
    speech.text = String(info.text == null ? '' : info.text).slice(0, MAX_SPEECH_CHARS);
    speech.schedule = buildSchedule(speech.text, MAX_SPEECH_CHARS);
    speech.track = new VisemeTrack(speech.schedule);
    speech.active = true;
    speech.audioMode = audioMode;
    speech.realAudio = realAudio;
    speech.amplitude = amplitude;
    speech.amplitudeSeq = amplitudeSeq !== null ? amplitudeSeq : 0;
    speech.track.start(rate, now, rangeStart);
  } else {
    speech.audioMode = audioMode;
    speech.realAudio = realAudio;
    if (realAudio) {
      if (amplitudeSeq === null || amplitudeSeq !== speech.amplitudeSeq) {
        speech.amplitude = amplitude;
        speech.amplitudeSeq = amplitudeSeq !== null ? amplitudeSeq : speech.amplitudeSeq + 1;
      }
    } else {
      speech.amplitude = 0;
    }
    if (rangeStart > 0 && seq !== speech.seq) {
      speech.track.reanchor(now, rangeStart);
    }
    if (info.rate && rate !== speech.rate) {
      speech.track.setRate(rate, now);
      speech.rate = rate;
    }
    if (seq !== speech.seq) speech.seq = seq;
  }
}

// ---------------------------------------------------------------------------
// Per-frame procedural animation application
// ---------------------------------------------------------------------------

function applyBonePose(pose) {
  for (let i = 0; i < ROTATED_ROLES.length; i++) {
    const role = ROTATED_ROLES[i];
    const bone = app.rigBones[role];
    const rest = app.restQuats[role];
    if (!bone || !rest) continue;
    const p = pose[role] || { x: 0, y: 0, z: 0 };
    _euler.set(p.x || 0, p.y || 0, p.z || 0, 'YXZ');
    _quat.setFromEuler(_euler);
    bone.quaternion.copy(rest).multiply(_quat);
  }
  const lift = pose.shoulderY || 0;
  for (let i = 0; i < SHOULDER_ROLES.length; i++) {
    const role = SHOULDER_ROLES[i];
    const bone = app.rigBones[role];
    const rest = app.restPos[role];
    if (!bone || !rest) continue;
    bone.position.copy(rest);
    bone.position.y += lift;
  }
}

function applyFaceShapes(shapes) {
  for (let i = 0; i < DRIVEN_SHAPES.length; i++) {
    const name = DRIVEN_SHAPES[i];
    setShape(name, shapes[name] || 0);
  }
}

function updateAnimation(dt, now) {
  anim.time += dt;
  anim.intensity = config.intensity;

  updateMood(anim, dt);
  updateGaze(anim, dt);
  const blink = updateBlink(anim);

  // Mouth/viseme track is allowed to run ONLY while real TTS is playing,
  // voice-sync is enabled, and a viseme track exists. Assistant mode alone
  // (e.g. SPEAKING before onStart) never opens the mouth.
  const talking = speech.active && config.sync && !!speech.track;
  const nodAngle = updateNod(anim, speech.active);
  updateMouthEnvelope(anim, dt, talking);

  let sample = null;
  if (talking && anim.mouthEnv > 0.0005) {
    sample = applyRealAmplitude(speech.track.sample(now), speech.realAudio, speech.amplitude);
  }
  const speechPulse = talking && sample
    ? anim.mouthEnv * clamp(sample.envelope || 0, 0, 1)
    : 0;

  const breath = breathCurve(anim.time).value;
  const pose = computeBonePose(anim, {
    breath,
    nodAngle,
    speechEnv: speechPulse,
  });
  applyBonePose(pose);

  const targets = computeFaceTargets(anim, { blink, talking, sample });
  const shapes = smoothFaceShapes(anim, targets, dt, talking);
  applyFaceShapes(shapes);

  anim.lastBlink = blink;
  anim.lastBreath = clamp(breath * (anim.mood.breath || 1), -1.2, 1.2);
  anim.lastNod = nodAngle;
  anim.lastSpeechPulse = speechPulse;
}

// ---------------------------------------------------------------------------
// Render loop, adaptive quality, lifecycle
// ---------------------------------------------------------------------------

function emitPerf(fps, extra) {
  const report = JSON.stringify({
    fps: Math.round(fps),
    ratio: +pixelRatio().toFixed(2),
    scale: +app.ratioScale.toFixed(2),
    fpsCap: app.fpsCap,
    quality: config.quality,
    ...extra,
  });
  if (report !== app.perf.lastReported) {
    app.perf.lastReported = report;
    Native.call('onPerf', report);
  }
}

function perfTick(realDt) {
  const p = app.perf;
  p.frames += 1;
  p.elapsed += realDt;
  if ((p.frames < 8 && p.elapsed < 6) || p.elapsed < 2.5) return;

  const fps = p.frames / p.elapsed;
  p.lastFps = fps;
  const adj = evaluatePerfWindow({
    fps,
    ratioScale: app.ratioScale,
    fpsCap: app.fpsCap,
    quality: config.quality,
  });
  if (adj.changed) {
    app.ratioScale = adj.ratioScale;
    app.fpsCap = adj.fpsCap;
    try {
      applyResolution();
    } catch (e) {
      fail(`quality: ${errText(e)}`);
      return;
    }
    emitPerf(fps, { reason: 'adaptive' });
  }
  p.frames = 0;
  p.elapsed = 0;
}

function frame(ts) {
  app.rafId = 0;
  if (app.paused || app.hidden || app.failed || app.disposed || !app.ready) return;
  app.rafId = requestAnimationFrame(frame);

  const minInterval = 1000 / app.fpsCap;
  if (ts - app.lastFrameMs < minInterval - 1.5) return;
  let rawDt = (ts - app.lastFrameMs) / 1000;
  app.lastFrameMs = ts;
  if (!(rawDt > 0)) rawDt = 1 / 60;
  const realDt = Math.min(rawDt, 1.0);
  const dt = Math.min(rawDt, 0.06);

  try {
    updateAnimation(dt, ts / 1000);
    app.renderer.render(app.scene, app.camera);
    perfTick(realDt);
  } catch (e) {
    fail(`render: ${errText(e)}`);
  }
}

function startLoop() {
  if (app.rafId || app.paused || app.hidden || app.failed || app.disposed || !app.ready) return;
  app.lastFrameMs = performance.now();
  app.perf.frames = 0;
  app.perf.elapsed = 0;
  app.rafId = requestAnimationFrame(frame);
}

function stopLoop() {
  if (app.rafId) {
    try { cancelAnimationFrame(app.rafId); } catch (e) {}
  }
  app.rafId = 0;
}

function setPaused(paused) {
  if (app.disposed) return;
  app.paused = !!paused;
  if (app.paused) stopLoop();
  else startLoop();
}

// ---------------------------------------------------------------------------
// Public API used by Kotlin via evaluateJavascript
// ---------------------------------------------------------------------------

function setState(state) {
  if (app.disposed) return;
  const next = typeof state === 'string' ? state.trim().toLowerCase() : '';
  setAnimState(anim, next);
}

function setExpression(expression) {
  if (app.disposed) return;
  const next = typeof expression === 'string' ? expression : '';
  setAnimExpression(anim, next);
}

function setConfig(cfg) {
  if (app.disposed || !cfg || typeof cfg !== 'object') return;
  if (typeof cfg.intensity === 'number' && isFinite(cfg.intensity)) {
    config.intensity = clamp(cfg.intensity, MIN_INTENSITY, MAX_INTENSITY);
    anim.intensity = config.intensity;
  }
  if (typeof cfg.voiceSync === 'boolean') config.sync = cfg.voiceSync;
  if (typeof cfg.backgroundFx === 'boolean') config.backgroundFx = cfg.backgroundFx;
}

function debugInfo() {
  const active = speech.track && speech.active;
  return JSON.stringify({
    version: VERSION,
    ready: app.ready,
    failed: app.failed,
    disposed: app.disposed,
    paused: app.paused,
    webgl: !!app.renderer,
    webgl2: !!(app.renderer && app.renderer.capabilities && app.renderer.capabilities.isWebGL2),
    webglVersion: app.webglVersion || '',
    glbLoaded: !!app.glbLoaded,
    morphTargetsDetected: app.morphMeshes.length > 0 && app.shapeRegistry.size > 0,
    lastError: app.lastError || '',
    quality: config.quality,
    state: anim.state,
    expression: anim.expression,
    expressions: AVATAR_EXPRESSIONS,
    width: app.width,
    height: app.height,
    ratio: app.renderer ? +app.renderer.getPixelRatio().toFixed(3) : 0,
    ratioScale: +app.ratioScale.toFixed(2),
    fps: +app.perf.lastFps.toFixed(1),
    fpsCap: app.fpsCap,
    joints: app.rig ? app.rig.totalBones : 0,
    animatedBones: Object.keys(app.rigBones).length,
    morphMeshes: app.morphMeshes.length,
    shapes: app.shapeRegistry.size,
    clips: app.clipCount,
    rig: app.rigSummary,
    anim: {
      blink: +anim.lastBlink.toFixed(3),
      breath: +anim.lastBreath.toFixed(3),
      nod: +anim.lastNod.toFixed(4),
      speechPulse: +anim.lastSpeechPulse.toFixed(3),
      mouthEnv: +anim.mouthEnv.toFixed(3),
      mouthWeight: +mouthWeightSum(anim.shapes).toFixed(3),
    },
    speechActive: speech.active,
    speechSession: speech.session,
    speechSeq: speech.seq,
    speechRealAudio: speech.realAudio,
    speechAmplitude: +speech.amplitude.toFixed(4),
    speechAmplitudeSeq: speech.amplitudeSeq,
    speechAudioMode: speech.audioMode,
    speechEnvelope: +(speech.realAudio ? amplitudeToEnvelope(speech.amplitude) : 0).toFixed(3),
    talking: !!(speech.active && config.sync && speech.track),
    viseme: active ? speech.track.sample(nowSec()).viseme : null,
  });
}

/** Called on Android low-memory / trim signals: drop resolution and cap at 30fps. */
function reduceQuality(reason) {
  if (!app.renderer || app.failed || app.disposed) return;
  const lowMemory = reason === 'lowmem';
  const next = applyMemoryTrim({ ratioScale: app.ratioScale, fpsCap: app.fpsCap }, lowMemory);
  app.ratioScale = next.ratioScale;
  app.fpsCap = next.fpsCap;
  try {
    applyResolution();
  } catch (e) {}
  emitPerf(app.perf.lastFps, { reason: String(reason || 'memory').slice(0, 24) });
}

function getRigInfo() {
  return JSON.stringify(app.rig || null);
}

window.PoojaAvatar = {
  version: VERSION,
  setState,
  setExpression,
  setSpeech,
  setConfig,
  setPaused,
  reduceQuality,
  debugInfo,
  getRigInfo,
  dispose,
};

// ---------------------------------------------------------------------------
// Boot
// ---------------------------------------------------------------------------

function boot() {
  if (app.booted || app.disposed || app.failed) return;
  app.booted = true;
  app.glbLoaded = false;
  app.lastError = '';
  app.webglVersion = '';
  try {
    const params = new URLSearchParams(window.location.search);
    const q = params.get('quality');
    config.quality = (q === 'low' || q === 'high') ? q : 'medium';
    const intens = parseFloat(params.get('intensity') || '1');
    config.intensity = clamp(isFinite(intens) ? intens : 1, MIN_INTENSITY, MAX_INTENSITY);
    anim.intensity = config.intensity;
    config.sync = params.get('sync') !== '0';
    config.backgroundFx = params.get('fx') !== '0';
    app.fpsCap = presetFor(config.quality).fpsCap;

    const canvas = document.getElementById('avatar-canvas');
    if (!canvas) throw new Error('canvas element missing');
    app.canvas = canvas;
    listen(canvas, 'webglcontextlost', (event) => {
      try { event.preventDefault(); } catch (e) {}
      fail('WebGL context lost');
    }, false);

    setupScene();

    app.width = 0;
    app.height = 0;
    if (typeof ResizeObserver !== 'undefined') {
      app.bounds = new ResizeObserver(() => resize());
      app.bounds.observe(canvas);
    }
    listen(window, 'resize', resize);
    listen(document, 'visibilitychange', () => {
      app.hidden = !!document.hidden;
      if (app.hidden) stopLoop();
      else startLoop();
    });

    resize();
    loadModel();
  } catch (e) {
    fail(`init: ${errText(e)}`);
  }
}

if (document.readyState === 'loading') {
  listen(document, 'DOMContentLoaded', boot, { once: true });
} else {
  boot();
}
