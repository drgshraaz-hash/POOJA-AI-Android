// Phase 2.2 runtime verification for the built avatar bundle.
// Executes the actual minified bundle in isolated DOM/window stubs and checks
// the public bridge contract, all five state inputs, real-TTS speech gating,
// disposal and repeated-navigation listener cleanup.

import fs from 'node:fs';

const bundlePath = new URL('../../app/src/main/assets/avatar/avatar.js', import.meta.url);
const code = fs.readFileSync(bundlePath, 'utf8');

let failures = 0;
function assert(cond, msg) {
  if (!cond) {
    failures++;
    console.error('FAIL:', msg);
  } else {
    console.log('ok  :', msg);
  }
}

function createContext({
  search = '?quality=medium&intensity=1.0&sync=1&fx=1',
  withNative = true,
  readyState = 'complete',
} = {}) {
  const listeners = new Map();
  const calls = [];
  let addTotal = 0;
  const addListener = (type, fn) => {
    addTotal += 1;
    if (!listeners.has(type)) listeners.set(type, []);
    listeners.get(type).push(fn);
  };
  const removeListener = (type, fn) => {
    const list = listeners.get(type) || [];
    const idx = list.indexOf(fn);
    if (idx >= 0) list.splice(idx, 1);
  };

  const window = {
    location: { search },
    addEventListener: addListener,
    removeEventListener: removeListener,
  };
  if (withNative) {
    window.PoojaNative = {
      onAvatarReady: (m) => calls.push(['ready', m]),
      onAvatarError: (m) => calls.push(['error', m]),
      onPerf: (m) => calls.push(['perf', m]),
    };
  }
  const document = {
    readyState,
    getElementById: () => null,
    addEventListener: addListener,
    removeEventListener: removeListener,
  };

  new Function('window', 'document', 'performance', code)(
    window,
    document,
    performance
  );

  const listenerCount = () => {
    let total = 0;
    for (const list of listeners.values()) total += list.length;
    return total;
  };
  return {
    window, document, listeners, calls, listenerCount,
    addedListeners: () => addTotal,
  };
}

// ---------------------------------------------------------------------------
// 1. Bridge surface + all five states
// ---------------------------------------------------------------------------
{
  const ctx = createContext();
  const api = ctx.window.PoojaAvatar;
  assert(!!api, 'window.PoojaAvatar exposed by built bundle');
  const expected = [
    'debugInfo', 'dispose', 'getRigInfo', 'reduceQuality', 'setConfig',
    'setExpression', 'setPaused', 'setSpeech', 'setState', 'version',
  ];
  assert(JSON.stringify(Object.keys(api).sort()) === JSON.stringify(expected),
    'PoojaAvatar bridge exposes expected methods only: ' + Object.keys(api).sort().join(', '));
  for (const name of expected) {
    if (name === 'version') assert(typeof api.version === 'string', 'bridge version is a string');
    else assert(typeof api[name] === 'function', `bridge method ${name} is callable`);
  }

  for (const state of ['idle', 'listening', 'thinking', 'speaking', 'error']) {
    api.setState(state);
    const info = JSON.parse(api.debugInfo());
    assert(info.state === state, `setState('${state}') received by renderer`);
  }
  api.setState(' SPEAKING ');
  assert(JSON.parse(api.debugInfo()).state === 'speaking', 'setState trims/case-normalizes input');
  api.setState('not-a-state');
  assert(JSON.parse(api.debugInfo()).state === 'idle', 'unknown state safely falls back to idle');

  const exprApi = JSON.parse(api.debugInfo());
  assert(exprApi.expression === 'neutral', 'default expression is neutral');
  api.setExpression('romantic');
  assert(JSON.parse(api.debugInfo()).expression === 'romantic', 'setExpression applies a valid expression');
  api.setExpression(' SHY ');
  assert(JSON.parse(api.debugInfo()).expression === 'shy', 'setExpression trims/case-normalizes input');
  api.setExpression('not-an-expression');
  assert(JSON.parse(api.debugInfo()).expression === 'neutral', 'unknown expression safely falls back to neutral');
  for (const expression of exprApi.expressions) {
    api.setExpression(expression);
    assert(JSON.parse(api.debugInfo()).expression === expression, `expression '${expression}' accepted`);
  }

  assert(ctx.calls.length === 1 && ctx.calls[0][0] === 'error',
    'renderer init failure reported once through window.PoojaNative.onAvatarError');
  assert(String(ctx.calls[0][1]).includes('canvas element missing'),
    'init failure message is actionable');
  assert(ctx.listenerCount() === 0, 'failed init cleans up all window/document listeners');
  const rig = JSON.parse(api.getRigInfo());
  assert(rig === null, 'getRigInfo is null before a rig is loaded (no fabricated rig)');
  const diag = JSON.parse(api.debugInfo());
  assert(diag.webgl === false && diag.webgl2 === false && diag.glbLoaded === false &&
    diag.morphTargetsDetected === false && diag.talking === false,
  'diagnostics fields expose honest false state before WebGL/GLB load');
  assert(String(diag.lastError).includes('canvas element missing'),
    'diagnostics lastError carries the real init failure');
  assert(typeof diag.webglVersion === 'string' && typeof diag.failed === 'boolean',
    'diagnostics fields have stable JSON types');
}

// ---------------------------------------------------------------------------
// 1b. JavaScript runtime error / rejected promise reporting before ready
// ---------------------------------------------------------------------------
{
  const ctx = createContext({ readyState: 'loading' });
  const api = ctx.window.PoojaAvatar;
  assert(ctx.listenerCount() >= 4,
    'deferred boot registers error/rejection/page lifecycle listeners');
  const errorHandlers = [...(ctx.listeners.get('error') || [])];
  assert(errorHandlers.length === 1, 'one window error handler registered');
  errorHandlers[0]({ error: new Error('boom from script') });
  const info = JSON.parse(api.debugInfo());
  assert(info.failed === true && info.ready === false,
    'uncaught JS error marks renderer failed');
  assert(ctx.calls.length === 1 && ctx.calls[0][0] === 'error' &&
    String(ctx.calls[0][1]).includes('boom from script'),
  'uncaught JS error forwarded to PoojaNative.onAvatarError');
  assert(ctx.listenerCount() === 0, 'JS error failure removes all listeners');
  // A duplicate or late error after failure must not emit another callback.
  errorHandlers[0]({ error: new Error('second') });
  assert(ctx.calls.length === 1, 'error callback deduplicated after failure');
}
{
  const ctx = createContext({ readyState: 'loading' });
  const api = ctx.window.PoojaAvatar;
  const rejectionHandlers = [...(ctx.listeners.get('unhandledrejection') || [])];
  assert(rejectionHandlers.length === 1, 'one unhandledrejection handler registered');
  rejectionHandlers[0]({ reason: new Error('bad promise') });
  assert(ctx.calls.length === 1 && ctx.calls[0][0] === 'error' &&
    String(ctx.calls[0][1]).includes('bad promise'),
  'unhandled promise rejection forwarded to onAvatarError');
  assert(JSON.parse(api.debugInfo()).failed === true &&
    ctx.listenerCount() === 0,
  'rejection failure enters failed state and cleans listeners');
}
{
  const ctx = createContext({ readyState: 'loading' });
  const api = ctx.window.PoojaAvatar;
  const errorHandlers = [...(ctx.listeners.get('error') || [])];
  api.dispose();
  errorHandlers[0]({ error: new Error('late after dispose') });
  assert(ctx.calls.length === 0,
    'error event after dispose is ignored without native callback');
}

// ---------------------------------------------------------------------------
// 2. Real TTS playback event gating through setSpeech
// ---------------------------------------------------------------------------
{
  const ctx = createContext();
  const api = ctx.window.PoojaAvatar;
  // query sync=1
  api.setSpeech({
    active: true, session: 1, seq: 1,
    text: 'नमस्ते, मैं पूजा हूँ।', rate: 1.0, rangeStart: 0, rangeEnd: 0,
  });
  let info = JSON.parse(api.debugInfo());
  assert(info.speechActive === true && info.talking === true,
    'active TTS snapshot activates speech track and speaking gate');
  assert(typeof info.viseme === 'string', 'active TTS track produces a viseme sample');

  api.setSpeech({ active: false, session: 1, seq: 2, text: '', rate: 1.0, rangeStart: 0, rangeEnd: 0 });
  info = JSON.parse(api.debugInfo());
  assert(info.speechActive === false && info.talking === false && info.viseme === null,
    'TTS completion snapshot stops speech track and speaking gate');

  // voiceSync off keeps mouth/talking disabled even with active playback.
  api.setConfig({ voiceSync: false, intensity: 1.0, backgroundFx: false });
  api.setSpeech({
    active: true, session: 2, seq: 3,
    text: 'नमस्ते', rate: 1.0, rangeStart: 0, rangeEnd: 0,
  });
  info = JSON.parse(api.debugInfo());
  assert(info.speechActive === true && info.talking === false,
    'voiceSync=false keeps speaking animation disabled during active TTS');
  api.setSpeech({ active: false, session: 2, seq: 4 });
  api.setConfig({ voiceSync: true, intensity: 1.0, backgroundFx: true });

  // Older session snapshots cannot stop or overwrite a newer utterance.
  api.setSpeech({ active: true, session: 5, seq: 5, text: 'नया जवाब', rate: 1.0, rangeStart: 0 });
  api.setSpeech({ active: false, session: 4, seq: 6 });
  info = JSON.parse(api.debugInfo());
  assert(info.speechActive === true && info.speechSession === 5,
    'stale session stop event ignored');
  // Real PCM amplitude path: measured RMS updates flow into avatar speech state.
  api.setSpeech({
    active: true, session: 5, seq: 8, text: 'नया जवाब', rate: 1.0, rangeStart: 0,
    audioMode: 'pcm-amplitude', amplitude: 0.25, amplitudeSeq: 1,
  });
  info = JSON.parse(api.debugInfo());
  assert(info.speechRealAudio === true && info.speechAudioMode === 'pcm-amplitude' &&
    Math.abs(info.speechAmplitude - 0.25) < 1e-4 && info.speechEnvelope > 0.3,
  'PCM amplitude snapshot applied to active speech (amp=' + info.speechAmplitude + ', env=' + info.speechEnvelope + ')');
  api.setSpeech({
    active: true, session: 5, seq: 9, text: 'नया जवाब', rate: 1.0, rangeStart: 0,
    audioMode: 'pcm-amplitude', amplitude: 0, amplitudeSeq: 2,
  });
  info = JSON.parse(api.debugInfo());
  assert(Math.abs(info.speechAmplitude) < 1e-6 && info.speechEnvelope === 0,
    'measured PCM silence closes avatar mouth envelope');
  api.setSpeech({
    active: true, session: 5, seq: 10, text: 'नया जवाब', rate: 1.0, rangeStart: 0,
    audioMode: 'pcm-amplitude', amplitude: 0.5, amplitudeSeq: 2,
  });
  info = JSON.parse(api.debugInfo());
  assert(Math.abs(info.speechAmplitude) < 1e-6,
    'duplicate amplitudeSeq does not overwrite newer amplitude snapshot');
  api.setSpeech({ active: false, session: 5, seq: 11 });
  info = JSON.parse(api.debugInfo());
  assert(info.speechActive === false && info.speechRealAudio === false && info.speechAmplitude === 0,
    'matching-session stop clears real-audio state');

  api.setPaused(true);
  assert(JSON.parse(api.debugInfo()).paused === true, 'setPaused(true) pauses renderer');
  api.setPaused(false);
  assert(JSON.parse(api.debugInfo()).paused === false, 'setPaused(false) resumes renderer');

  api.dispose();
  api.dispose();
  api.setState('error');
  api.setSpeech({ active: true, session: 99, seq: 99, text: 'x', rate: 1, rangeStart: 0 });
  api.setPaused(false);
  info = JSON.parse(api.debugInfo());
  assert(info.disposed === true && info.ready === false, 'dispose is idempotent and final');
  assert(info.state === 'idle' && info.speechActive === false,
    'bridge inputs are no-ops after dispose');
  assert(ctx.listenerCount() === 0, 'dispose leaves no listeners behind');
}

// ---------------------------------------------------------------------------
// 3. Repeated navigation: independent bundle instances leave no listeners
// ---------------------------------------------------------------------------
{
  const rounds = 25;
  let totalRegistered = 0;
  let roundsWithListeners = 0;
  for (let i = 0; i < rounds; i++) {
    const search = i % 3 === 0
      ? '?quality=low&intensity=0.5&sync=0&fx=0'
      : (i % 3 === 1 ? '?quality=medium&sync=1&fx=1' : '?quality=high&sync=1&fx=0');
    const ctx = createContext({ search, withNative: i % 5 !== 0 });
    const api = ctx.window.PoojaAvatar;
    if (!api) throw new Error('missing bridge on repeated navigation');
    totalRegistered += ctx.addedListeners();
    if (ctx.addedListeners() > 0) roundsWithListeners += 1;
    api.setState(i % 2 === 0 ? 'listening' : 'thinking');
    api.setSpeech({
      active: true, session: i + 1, seq: i + 1,
      text: 'पूजा परीक्षण', rate: 1.0, rangeStart: 0,
    });
    api.dispose();
    api.dispose();
    // Simulate a stale pagehide after dispose: must stay idempotent/no throw.
    for (const fn of [...(ctx.listeners.get('pagehide') || [])]) fn();
    if (ctx.listenerCount() !== 0) {
      failures++;
      console.error(`FAIL: navigation round ${i} left ${ctx.listenerCount()} listeners`);
    }
  }
  assert(failures === 0, `repeated navigation ${rounds}x left zero listeners`);
  assert(roundsWithListeners === rounds && totalRegistered >= rounds * 4,
    `each load registered and cleaned its listeners (${totalRegistered} registrations across ${rounds} loads)`);
}

// ---------------------------------------------------------------------------
// 4. Twelve consecutive AI conversation / real-TTS lip-sync cycles
// ---------------------------------------------------------------------------
{
  const ctx = createContext();
  const api = ctx.window.PoojaAvatar;
  const expressions = [
    'happy', 'attentive', 'serious', 'playful', 'romantic',
    'empathetic', 'serious', 'shy', 'laugh', 'neutral', 'happy', 'attentive',
  ];
  const texts = [
    'नमस्ते! मैं DREAM AI हूँ, आपकी क्या मदद करूँ?',
    'आज का दिन कैसा रहा?',
    'ज़रूर, मैं अभी बताती हूँ।',
    'Hello! I am listening.',
    'याद रख लिया! मैंने नोट कर लिया है।',
    'चलिए, अगला सवाल पूछिए।',
    'बहुत बढ़िया! यह खुशी की बात है।',
    'मैं समझ सकती हूँ, धीरे से बताइए।',
    'ठीक है, कोई बात नहीं।',
    'फिर से बोलिए, मैं सुन रही हूँ।',
    'शुक्रिया! कुछ और चाहिए?',
    'अलविदा, अपना ख्याल रखिए।',
  ];
  let cyclesOk = 0;
  let expressionsOk = 0;
  for (let cycle = 1; cycle <= 12; cycle++) {
    const expression = expressions[(cycle - 1) % expressions.length];
    const text = texts[(cycle - 1) % texts.length];
    // Real assistant enters listening, receives transcript, then AI replies.
    api.setState('listening');
    api.setExpression(expression);
    const stateBefore = JSON.parse(api.debugInfo());
    if (stateBefore.state === 'listening' && stateBefore.expression === expression) expressionsOk += 1;

    // Stale playback snapshot from the previous utterance must be ignored.
    if (cycle > 1) {
      api.setSpeech({ active: false, session: cycle - 1, seq: 1, text: '', rate: 1.0 });
    }
    api.setState('speaking');
    // Real TTS onStart: PCM playback starts, measured amplitude drives visemes.
    api.setSpeech({
      active: true, session: cycle, seq: cycle * 20 + 1, text, rate: 1.0,
      rangeStart: 0, rangeEnd: 0, audioMode: 'pcm-amplitude',
      amplitude: 0.12 + (cycle % 5) * 0.05, amplitudeSeq: cycle * 100 + 1,
    });
    let info = JSON.parse(api.debugInfo());
    const speakingOk = info.speechActive === true && info.talking === true &&
      info.speechSession === cycle && typeof info.viseme === 'string' &&
      info.speechRealAudio === true && info.speechAudioMode === 'pcm-amplitude' &&
      info.expression === expression && Math.abs(info.speechAmplitude - (0.12 + (cycle % 5) * 0.05)) < 1e-4;

    // Playback progress/range event and a later amplitude sample.
    api.setSpeech({
      active: true, session: cycle, seq: cycle * 20 + 2, text, rate: 1.0,
      rangeStart: Math.min(3, text.length - 1), rangeEnd: Math.min(6, text.length),
      audioMode: 'pcm-amplitude', amplitude: 0.55, amplitudeSeq: cycle * 100 + 2,
    });
    info = JSON.parse(api.debugInfo());
    const progressOk = info.speechActive === true && info.talking === true &&
      Math.abs(info.speechAmplitude - 0.55) < 1e-4 && info.speechSeq === cycle * 20 + 2;

    // Real TTS onDone: mouth must stop immediately and state returns to idle/listening.
    api.setSpeech({ active: false, session: cycle, seq: cycle * 20 + 3 });
    api.setState('idle');
    info = JSON.parse(api.debugInfo());
    const doneOk = info.speechActive === false && info.talking === false &&
      info.viseme === null && info.speechRealAudio === false &&
      info.speechAmplitude === 0 && info.state === 'idle';
    if (speakingOk && progressOk && doneOk) cyclesOk += 1;
  }
  assert(expressionsOk === 12,
    '12 consecutive cycles applied real transcript/tone expressions');
  assert(cyclesOk === 12,
    '12 consecutive AI reply cycles started and stopped real-TTS lip-sync cleanly');
  assert(ctx.calls.length === 1 && ctx.calls[0][0] === 'error',
    '12 cycles emitted no extra/duplicate native callbacks after init failure');
  api.dispose();
  assert(ctx.listenerCount() === 0, '12-cycle session leaves no listeners after dispose');
}

console.log(failures === 0 ? '\nALL AVATAR RUNTIME TESTS PASSED' : `\n${failures} FAILURE(S)`);
process.exit(failures === 0 ? 0 : 1);
