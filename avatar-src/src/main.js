// POOJA AI — 3D avatar renderer (Three.js r160, bundled offline).
// Runs inside an Android WebView. Kotlin drives state / real TTS events through
// window.PoojaAvatar; this script reports readiness, errors and perf back via
// window.PoojaNative. No network access is used.

import * as THREE from 'three';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
import { MeshoptDecoder } from 'three/examples/jsm/libs/meshopt_decoder.module.js';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import { buildSchedule, VisemeTrack, DRIVEN_SHAPES } from './lipsync.js';

const MODEL_URL = './pooja_avatar.glb';
const FOV = 28;
const MODEL_VISIBLE_HEIGHT = 0.64;
const MAX_SPEECH_CHARS = 1600;

const QUALITY_PRESETS = {
  low: { maxDpr: 0.9, antialias: false, fpsCap: 30, env: false },
  medium: { maxDpr: 1.35, antialias: true, fpsCap: 60, env: true },
  high: { maxDpr: 2.0, antialias: true, fpsCap: 60, env: true },
};

const STATE_MOODS = {
  idle: {
    yaw: 0.040, pitch: 0.018, roll: 0.014, biasYaw: 0.0, biasPitch: 0.0, biasRoll: 0.0,
    browUp: 0.04, browSad: 0.04, browDown: 0.0, smile: 0.16, frown: 0.0,
    eyeWide: 0.0, press: 0.0, gazeUp: 0.0, gazeSide: 0.0, gazeWander: 0.75,
  },
  listening: {
    yaw: 0.028, pitch: 0.022, roll: 0.034, biasYaw: 0.0, biasPitch: 0.0, biasRoll: 0.030,
    browUp: 0.22, browSad: 0.0, browDown: 0.0, smile: 0.18, frown: 0.0,
    eyeWide: 0.16, press: 0.0, gazeUp: 0.0, gazeSide: 0.0, gazeWander: 0.35,
  },
  thinking: {
    yaw: 0.020, pitch: 0.014, roll: 0.030, biasYaw: -0.040, biasPitch: -0.022, biasRoll: 0.035,
    browUp: 0.10, browSad: 0.10, browDown: 0.26, smile: 0.04, frown: 0.0,
    eyeWide: 0.0, press: 0.25, gazeUp: 0.55, gazeSide: 0.35, gazeWander: 0.10,
  },
  speaking: {
    yaw: 0.034, pitch: 0.020, roll: 0.016, biasYaw: 0.0, biasPitch: 0.0, biasRoll: 0.0,
    browUp: 0.16, browSad: 0.0, browDown: 0.0, smile: 0.20, frown: 0.0,
    eyeWide: 0.05, press: 0.0, gazeUp: 0.0, gazeSide: 0.0, gazeWander: 0.45,
  },
  error: {
    yaw: 0.012, pitch: 0.012, roll: 0.018, biasYaw: 0.0, biasPitch: 0.030, biasRoll: 0.050,
    browUp: 0.08, browSad: 0.62, browDown: 0.06, smile: 0.0, frown: 0.34,
    eyeWide: 0.0, press: 0.08, gazeUp: -0.22, gazeSide: 0.08, gazeWander: 0.15,
  },
};

const VALID_STATES = new Set(Object.keys(STATE_MOODS));

const config = {
  quality: 'medium',
  intensity: 1.0,
  sync: true,
};

const app = {
  ready: false,
  failed: false,
  paused: false,
  hidden: false,
  renderer: null,
  scene: null,
  camera: null,
  model: null,
  envRT: null,
  width: 1,
  height: 1,
  canvas: null,
  bounds: null,
  boneNames: ['Head', 'Neck', 'Spine2', 'PonytailRoot'],
  bones: {},
  restQuats: {},
  headPos: null,
  morphMeshes: [],
  shapeRegistry: new Map(),
  ratioScale: 1.0,
  fpsCap: 60,
  perf: { frames: 0, elapsed: 0, lastFps: 60, badWindows: 0, lastReported: null },
  rafId: 0,
  lastFrameMs: 0,
};

const anim = {
  state: 'idle',
  time: 0,
  intensity: 1.0,
  mood: { ...STATE_MOODS.idle },
  shapes: Object.create(null),
  mouthEnv: 0,
  blink: { start: -1, dur: 0.16, next: 1.9, second: false },
  gaze: { x: 0, y: 0, tx: 0, ty: 0, next: 0.8 },
  nod: { start: -10, dur: 0.5, amp: 0.02, next: 1.4 },
};

const speech = {
  active: false,
  session: -1,
  seq: -1,
  rate: 1,
  text: '',
  schedule: null,
  track: null,
};

const _euler = new THREE.Euler(0, 0, 0, 'YXZ');
const _quat = new THREE.Quaternion();
const _vec = new THREE.Vector3();

// ---------------------------------------------------------------------------
// Native bridge (Kotlin @JavascriptInterface on window.PoojaNative)
// ---------------------------------------------------------------------------

const Native = {
  call(name, ...args) {
    try {
      const bridge = window.PoojaNative;
      if (bridge && typeof bridge[name] === 'function') {
        bridge[name](...args);
      }
    } catch (e) {
      // Bridge may be unavailable in browser previews; ignore.
    }
  },
};

function nowSec() {
  return performance.now() / 1000;
}

function clamp(v, lo, hi) {
  return Math.max(lo, Math.min(hi, v));
}

function errText(e) {
  if (!e) return 'unknown error';
  if (typeof e === 'string') return e;
  return e.message || String(e);
}

function fail(reason) {
  if (app.failed) return;
  app.failed = true;
  app.ready = false;
  stopLoop();
  try {
    if (app.renderer) app.renderer.dispose();
  } catch (e) {}
  Native.call('onAvatarError', String(reason || 'unknown error').slice(0, 300));
}

window.addEventListener('error', (event) => {
  if (!app.ready) fail(`script: ${errText(event.error || event.message)}`);
});
window.addEventListener('unhandledrejection', (event) => {
  if (!app.ready) fail(`promise: ${errText(event.reason)}`);
});

// ---------------------------------------------------------------------------
// Renderer / scene setup
// ---------------------------------------------------------------------------

function pixelRatio() {
  const preset = QUALITY_PRESETS[config.quality] || QUALITY_PRESETS.medium;
  const base = Math.min(window.devicePixelRatio || 1, preset.maxDpr);
  return Math.max(0.6, base * app.ratioScale);
}

function resize() {
  if (!app.renderer || app.failed) return;
  const canvas = app.canvas;
  const w = Math.max(1, Math.round(canvas.clientWidth || window.innerWidth || 1));
  const h = Math.max(1, Math.round(canvas.clientHeight || window.innerHeight || 1));
  if (w === app.width && h === app.height) return;
  app.width = w;
  app.height = h;
  try {
    app.renderer.setPixelRatio(pixelRatio());
    app.renderer.setSize(w, h, false);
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
  const preset = QUALITY_PRESETS[config.quality];
  const renderer = new THREE.WebGLRenderer({
    canvas: app.canvas,
    alpha: true,
    antialias: preset.antialias,
    powerPreference: config.quality === 'high' ? 'high-performance' : 'default',
  });
  app.renderer = renderer;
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
    try {
      const pmrem = new THREE.PMREMGenerator(renderer);
      const room = new RoomEnvironment(renderer);
      const envRT = pmrem.fromScene(room, 0.04);
      app.scene.environment = envRT.texture;
      app.envRT = envRT;
      pmrem.dispose();
      room.traverse((o) => {
        if (o.isMesh) {
          if (o.geometry) o.geometry.dispose();
          if (o.material) o.material.dispose();
        }
      });
    } catch (e) {
      // Environment reflections are optional — direct lights still work.
      console.warn('POOJA env setup failed', e);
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
  // Skinned meshes are animated by bones/morphs far from their rest pose bounds.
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

function onModelLoaded(gltf) {
  try {
    const model = gltf.scene;
    app.model = model;
    app.scene.add(model);
    model.updateMatrixWorld(true);

    model.traverse((obj) => {
      if (obj.isMesh) registerMesh(obj);
      if (obj.isBone && app.boneNames.includes(obj.name)) {
        app.bones[obj.name] = obj;
        app.restQuats[obj.name] = obj.quaternion.clone();
      }
    });

    const head = app.bones.Head;
    if (head) {
      app.headPos = new THREE.Vector3();
      head.getWorldPosition(app.headPos);
    } else {
      app.headPos = new THREE.Vector3(0, 1.56, 0.03);
    }

    // Sanity check: we need at least the jaw + blink morphs to animate.
    if (!app.shapeRegistry.has('jawOpen') || !app.shapeRegistry.has('eyeBlinkLeft')) {
      fail('avatar rig missing morph targets');
      return;
    }

    frameCamera();
    app.ready = true;
    const info = {
      ms: Math.round(performance.now()),
      morphMeshes: app.morphMeshes.length,
      shapes: app.shapeRegistry.size,
      meshes: countMeshes(model),
      quality: config.quality,
    };
    Native.call('onAvatarReady', JSON.stringify(info));
    startLoop();
  } catch (e) {
    fail(`model setup: ${errText(e)}`);
  }
}

function countMeshes(root) {
  let count = 0;
  root.traverse((o) => {
    if (o.isMesh) count += 1;
  });
  return count;
}

function loadModel() {
  const loader = new GLTFLoader();
  loader.setMeshoptDecoder(MeshoptDecoder);
  loader.load(
    MODEL_URL,
    onModelLoaded,
    undefined,
    (err) => fail(`model load: ${errText(err && err.message ? err.message : err)}`)
  );
}

// ---------------------------------------------------------------------------
// Speech / lip-sync (driven by real TTS events forwarded from Kotlin)
// ---------------------------------------------------------------------------

function stopSpeech() {
  speech.active = false;
  if (speech.track) speech.track.stop();
}

/**
 * info: { active, session, seq, text, rate, rangeStart, rangeEnd }
 * - `session` increments on every TTS onStart.
 * - `seq` increments on every onRangeStart / onDone / onError.
 */
function setSpeech(info) {
  if (!info || typeof info !== 'object') return;
  const active = !!info.active;
  if (!active) {
    stopSpeech();
    speech.seq = typeof info.seq === 'number' ? info.seq : speech.seq;
    return;
  }
  const session = typeof info.session === 'number' ? info.session : -1;
  const seq = typeof info.seq === 'number' ? info.seq : 0;
  const rate = clamp(Number(info.rate) || 1, 0.5, 2);
  const rangeStart = Math.max(0, Number(info.rangeStart) || 0);
  const now = nowSec();

  if (session !== speech.session || !speech.active || !speech.track) {
    speech.session = session;
    speech.seq = seq;
    speech.rate = rate;
    speech.text = String(info.text == null ? '' : info.text).slice(0, MAX_SPEECH_CHARS);
    speech.schedule = buildSchedule(speech.text, MAX_SPEECH_CHARS);
    speech.track = new VisemeTrack(speech.schedule);
    speech.active = true;
    speech.track.start(rate, now, rangeStart);
  } else {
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
// Per-frame animation
// ---------------------------------------------------------------------------

function scheduleNextNod() {
  const state = anim.state;
  const nd = anim.nod;
  if (state === 'listening') {
    nd.start = anim.time;
    nd.dur = 0.55;
    nd.amp = 0.045 + Math.random() * 0.03;
    nd.next = anim.time + 2.3 + Math.random() * 2.3;
    return true;
  }
  if (state === 'speaking' && speech.active && config.sync) {
    nd.start = anim.time;
    nd.dur = 0.42;
    nd.amp = 0.018 + Math.random() * 0.018;
    nd.next = anim.time + 1.2 + Math.random() * 1.7;
    return true;
  }
  if (state === 'idle') {
    if (Math.random() < 0.35) {
      nd.start = anim.time;
      nd.dur = 0.5;
      nd.amp = 0.012;
    }
    nd.next = anim.time + 5.5 + Math.random() * 4.5;
    return false;
  }
  nd.next = anim.time + 0.8;
  return false;
}

function updateMood(dt) {
  const target = STATE_MOODS[anim.state] || STATE_MOODS.idle;
  const k = 1 - Math.exp(-dt * 3.6);
  const m = anim.mood;
  for (const key in target) {
    m[key] += (target[key] - m[key]) * k;
  }
}

function updateBlink() {
  const b = anim.blink;
  if (anim.time >= b.next && b.start < 0) {
    b.start = anim.time;
    b.dur = 0.16;
    b.second = Math.random() < 0.22;
    b.next = anim.time + 2.2 + Math.random() * 3.4;
  }
  if (b.start < 0) return 0;
  const e = anim.time - b.start;
  if (e < 0) return 0;
  if (e <= b.dur) {
    const p = e / b.dur;
    const shape = p < 0.38 ? p / 0.38 : 1 - (p - 0.38) / 0.62;
    return Math.sin(clamp(shape, 0, 1) * Math.PI * 0.5);
  }
  if (b.second) {
    b.second = false;
    b.start = anim.time + 0.07;
  } else {
    b.start = -1;
  }
  return 0;
}

function updateGaze(dt) {
  const g = anim.gaze;
  const moodTarget = STATE_MOODS[anim.state] || STATE_MOODS.idle;
  if (anim.time >= g.next) {
    const wander = moodTarget.gazeWander;
    g.tx = (Math.random() * 2 - 1) * wander + moodTarget.gazeSide;
    g.ty = (Math.random() * 2 - 1) * wander * 0.55 + moodTarget.gazeUp;
    g.next = anim.time + 1.1 + Math.random() * 2.2;
  }
  const k = 1 - Math.exp(-dt * 7.0);
  g.x += (g.tx - g.x) * k;
  g.y += (g.ty - g.y) * k;
  g.x = clamp(g.x, -1, 1);
  g.y = clamp(g.y, -1, 1);
}

function updateBones(dt, nodAngle) {
  const K = anim.intensity;
  const t = anim.time;
  const m = anim.mood;
  const g = anim.gaze;
  const yaw = m.biasYaw + (Math.sin(t * 0.42) * 0.7 + Math.sin(t * 0.19 + 1.7) * 0.3) * m.yaw * 2.0 * K + g.x * 0.032 * K;
  const pitch = m.biasPitch + (Math.sin(t * 0.53 + 0.6) * 0.65 + Math.sin(t * 0.23 + 0.2) * 0.35) * m.pitch * 2.0 * K + nodAngle * K;
  const roll = m.biasRoll + Math.sin(t * 0.31 + 2.1) * m.roll * 2.0 * K;

  const bones = app.bones;
  const rest = app.restQuats;

  if (bones.Head) {
    _euler.set(pitch * 0.6, yaw * 0.62, roll * 0.6, 'YXZ');
    _quat.setFromEuler(_euler);
    bones.Head.quaternion.copy(rest.Head).multiply(_quat);
  }
  if (bones.Neck) {
    _euler.set(pitch * 0.28, yaw * 0.3, roll * 0.3, 'YXZ');
    _quat.setFromEuler(_euler);
    bones.Neck.quaternion.copy(rest.Neck).multiply(_quat);
  }
  if (bones.Spine2) {
    const breath = Math.sin(t * 1.25) * 0.012 * K;
    _euler.set(pitch * 0.12 + breath, yaw * 0.1, roll * 0.1, 'YXZ');
    _quat.setFromEuler(_euler);
    bones.Spine2.quaternion.copy(rest.Spine2).multiply(_quat);
  }
  if (bones.PonytailRoot) {
    _euler.set(0, Math.sin(t * 0.42 - 0.9) * 0.035 * K + yaw * 0.25, Math.sin(t * 0.46 - 0.4) * 0.03 * K + roll * 0.5, 'YXZ');
    _quat.setFromEuler(_euler);
    bones.PonytailRoot.quaternion.copy(rest.PonytailRoot).multiply(_quat);
  }
}

function updateFace(dt, now, blink, nodAngle) {
  const t = anim.time;
  const m = anim.mood;
  const g = anim.gaze;
  const targets = Object.create(null);
  const add = (name, value) => {
    if (value > 0) targets[name] = (targets[name] || 0) + value;
  };

  // ---- Mouth envelope: strictly gated by real TTS playback state ----
  const talking = speech.active && config.sync && !!speech.track;
  const envTarget = talking ? 1 : 0;
  const envRate = talking ? 22 : 13;
  anim.mouthEnv += (envTarget - anim.mouthEnv) * (1 - Math.exp(-dt * envRate));
  if (!talking && anim.mouthEnv < 0.0015) anim.mouthEnv = 0;

  let sample = null;
  if (talking && anim.mouthEnv > 0) {
    sample = speech.track.sample(now);
  }
  const talkBob = talking && sample && sample.envelope > 0 ? (0.5 + 0.5 * Math.sin(t * 9.0)) : 0;

  // ---- Blink & gaze ----
  add('eyeBlinkLeft', blink);
  add('eyeBlinkRight', blink);
  const gAmt = 0.58;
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

  // ---- Brows, cheeks, resting lips ----
  add('browInnerUp', m.browSad * 0.75 + m.browUp * 0.38 + talkBob * 0.06);
  add('browOuterUpLeft', m.browUp * 0.62);
  add('browOuterUpRight', m.browUp * 0.62);
  add('browDownLeft', m.browDown * 0.62);
  add('browDownRight', m.browDown * 0.62);
  add('eyeWideLeft', m.eyeWide);
  add('eyeWideRight', m.eyeWide);
  add('eyeSquintLeft', m.browDown * 0.22 + m.smile * 0.1);
  add('eyeSquintRight', m.browDown * 0.22 + m.smile * 0.1);
  add('cheekSquintLeft', m.smile * 0.38);
  add('cheekSquintRight', m.smile * 0.38);
  add('mouthSmileLeft', m.smile * 0.8);
  add('mouthSmileRight', m.smile * 0.8);
  add('mouthFrownLeft', m.frown * 0.8);
  add('mouthFrownRight', m.frown * 0.8);
  add('mouthPressLeft', m.press * 0.6);
  add('mouthPressRight', m.press * 0.6);
  if (talking && sample && sample.envelope > 0) {
    add('mouthSmileLeft', talkBob * 0.05);
    add('mouthSmileRight', talkBob * 0.05);
  }

  // ---- Viseme weights from real TTS-driven track ----
  if (sample && sample.weights && anim.mouthEnv > 0.0005 && sample.envelope > 0) {
    const e = anim.mouthEnv * sample.envelope;
    for (const name in sample.weights) {
      add(name, sample.weights[name] * e);
    }
  }

  // ---- Smooth & write to every mesh exposing the morph target ----
  const alphaFast = 1 - Math.exp(-dt * 26);
  const alphaSlow = 1 - Math.exp(-dt * 14);
  const shapes = anim.shapes;
  for (let i = 0; i < DRIVEN_SHAPES.length; i++) {
    const name = DRIVEN_SHAPES[i];
    const target = clamp(targets[name] || 0, 0, 1);
    const cur = shapes[name] || 0;
    const isMouth = name === 'jawOpen' || name.indexOf('viseme_') === 0 || name === 'mouthClose' ||
      name === 'mouthFunnel' || name === 'mouthPucker' || name === 'mouthRollLower' ||
      name.indexOf('mouthLowerDown') === 0 || name === 'tongueOut';
    const rate = talking && isMouth ? alphaFast : alphaSlow;
    let val = cur + (target - cur) * rate;
    if (val < 0.002 && target === 0) val = 0;
    shapes[name] = val;
    setShape(name, val);
  }
}

function updateAnimation(dt, now) {
  anim.time += dt;

  updateMood(dt);
  updateGaze(dt);
  const blink = updateBlink();

  const nd = anim.nod;
  let nodAngle = 0;
  if (anim.time >= nd.next) {
    scheduleNextNod();
  }
  const ne = anim.time - nd.start;
  if (ne >= 0 && ne <= nd.dur) {
    const p = ne / nd.dur;
    nodAngle = Math.pow(Math.sin(p * Math.PI), 2) * nd.amp;
  }

  updateBones(dt, nodAngle);
  updateFace(dt, now, blink, nodAngle);
}

// ---------------------------------------------------------------------------
// Render loop, adaptive quality, lifecycle
// ---------------------------------------------------------------------------

function perfTick(realDt) {
  const p = app.perf;
  p.frames += 1;
  p.elapsed += realDt;
  if (p.frames >= 8 && p.elapsed >= 2.5) {
    const fps = p.frames / p.elapsed;
    p.lastFps = fps;
    let changed = false;
    if (fps < 23 && app.ratioScale > 0.66) {
      app.ratioScale = Math.max(0.65, app.ratioScale * 0.85);
      app.renderer.setPixelRatio(pixelRatio());
      app.renderer.setSize(app.width, app.height, false);
      changed = true;
    }
    if (fps < 17 && app.fpsCap > 30) {
      app.fpsCap = 30;
      changed = true;
    }
    if (fps < 18) p.badWindows += 1;
    else p.badWindows = 0;
    if (changed) {
      const report = JSON.stringify({
        fps: Math.round(fps),
        ratio: +pixelRatio().toFixed(2),
        scale: +app.ratioScale.toFixed(2),
        fpsCap: app.fpsCap,
        quality: config.quality,
      });
      if (report !== p.lastReported) {
        p.lastReported = report;
        Native.call('onPerf', report);
      }
    }
    p.frames = 0;
    p.elapsed = 0;
  }
}

function frame(ts) {
  app.rafId = 0;
  if (app.paused || app.hidden || app.failed || !app.ready) return;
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
  if (app.rafId || app.paused || app.hidden || app.failed || !app.ready) return;
  app.lastFrameMs = performance.now();
  app.perf.frames = 0;
  app.perf.elapsed = 0;
  app.rafId = requestAnimationFrame(frame);
}

function stopLoop() {
  if (app.rafId) cancelAnimationFrame(app.rafId);
  app.rafId = 0;
}

function setPaused(paused) {
  app.paused = !!paused;
  if (app.paused) stopLoop();
  else startLoop();
}

// ---------------------------------------------------------------------------
// Public API used by Kotlin via evaluateJavascript
// ---------------------------------------------------------------------------

function setState(state) {
  const next = VALID_STATES.has(state) ? state : 'idle';
  if (anim.state === next) return;
  anim.state = next;
  anim.gaze.next = Math.min(anim.gaze.next, anim.time + 0.2);
  if (next === 'listening' || next === 'speaking') {
    anim.nod.next = Math.min(anim.nod.next, anim.time + 0.25);
  }
}

function setConfig(cfg) {
  if (!cfg || typeof cfg !== 'object') return;
  if (typeof cfg.intensity === 'number' && isFinite(cfg.intensity)) {
    config.intensity = clamp(cfg.intensity, 0.35, 1.6);
    anim.intensity = config.intensity;
  }
  if (typeof cfg.voiceSync === 'boolean') {
    config.sync = cfg.voiceSync;
  }
}

function debugInfo() {
  return JSON.stringify({
    version: '1.0.0',
    ready: app.ready,
    failed: app.failed,
    quality: config.quality,
    state: anim.state,
    width: app.width,
    height: app.height,
    ratio: app.renderer ? +app.renderer.getPixelRatio().toFixed(3) : 0,
    fps: +app.perf.lastFps.toFixed(1),
    fpsCap: app.fpsCap,
    morphMeshes: app.morphMeshes.length,
    shapes: app.shapeRegistry.size,
    mouthEnv: +anim.mouthEnv.toFixed(3),
    speechActive: speech.active,
    speechSession: speech.session,
    speechSeq: speech.seq,
    viseme: speech.track && speech.active ? speech.track.sample(nowSec()).viseme : null,
  });
}

/** Called on Android low-memory / trim signals: drop resolution and cap at 30fps. */
function reduceQuality(reason) {
  if (!app.renderer || app.failed) return;
  app.ratioScale = Math.max(0.65, app.ratioScale * 0.8);
  app.fpsCap = 30;
  try {
    app.renderer.setPixelRatio(pixelRatio());
    app.renderer.setSize(app.width, app.height, false);
  } catch (e) {}
  const report = JSON.stringify({
    fps: Math.round(app.perf.lastFps),
    ratio: +pixelRatio().toFixed(2),
    scale: +app.ratioScale.toFixed(2),
    fpsCap: app.fpsCap,
    quality: config.quality,
    reason: String(reason || 'memory').slice(0, 24),
  });
  app.perf.lastReported = report;
  Native.call('onPerf', report);
}

window.PoojaAvatar = {
  setState,
  setSpeech,
  setConfig,
  setPaused,
  reduceQuality,
  debugInfo,
  version: '1.0.0',
};

// ---------------------------------------------------------------------------
// Boot
// ---------------------------------------------------------------------------

function boot() {
  try {
    const params = new URLSearchParams(window.location.search);
    const q = params.get('quality');
    config.quality = q === 'low' || q === 'high' ? q : 'medium';
    const intens = parseFloat(params.get('intensity') || '1');
    config.intensity = clamp(isFinite(intens) ? intens : 1, 0.35, 1.6);
    anim.intensity = config.intensity;
    config.sync = params.get('sync') !== '0';
    app.fpsCap = QUALITY_PRESETS[config.quality].fpsCap;

    const canvas = document.getElementById('avatar-canvas');
    if (!canvas) throw new Error('canvas element missing');
    app.canvas = canvas;
    canvas.addEventListener('webglcontextlost', (event) => {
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
    window.addEventListener('resize', resize);
    document.addEventListener('visibilitychange', () => {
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
  document.addEventListener('DOMContentLoaded', boot, { once: true });
} else {
  boot();
}
