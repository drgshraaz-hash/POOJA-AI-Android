import fs from 'node:fs';

const calls = [];
const listeners = new Map();
const addListener = (type, fn) => {
  if (!listeners.has(type)) listeners.set(type, []);
  listeners.get(type).push(fn);
};
const removeListener = (type, fn) => {
  const list = listeners.get(type) || [];
  const idx = list.indexOf(fn);
  if (idx >= 0) list.splice(idx, 1);
};
globalThis.window = {
  location: { search: '?quality=low&intensity=1.2&sync=1&fx=0' },
  PoojaNative: {
    onAvatarError: (m) => calls.push(['error', m]),
    onAvatarReady: (m) => calls.push(['ready', m]),
    onPerf: (m) => calls.push(['perf', m]),
  },
  addEventListener: addListener,
  removeEventListener: removeListener,
};
globalThis.document = {
  readyState: 'complete',
  getElementById: () => null,
  addEventListener: () => {},
  removeEventListener: () => {},
};

const bundlePath = new URL('../../app/src/main/assets/avatar/avatar.js', import.meta.url);
const code = fs.readFileSync(bundlePath, 'utf8');
new Function('window', 'document', 'performance', code)(
  globalThis.window,
  globalThis.document,
  globalThis.performance
);

const api = globalThis.window.PoojaAvatar;
if (!api) throw new Error('PoojaAvatar API missing');
for (const name of ['setState', 'setExpression', 'setSpeech', 'setConfig', 'setPaused', 'reduceQuality', 'debugInfo', 'getRigInfo', 'dispose']) {
  if (typeof api[name] !== 'function') throw new Error(`${name} missing`);
}

api.setState('listening');
api.setExpression('playful');
if (JSON.parse(api.debugInfo()).expression !== 'playful') throw new Error('setExpression not applied');
api.setConfig({ intensity: 1.2, voiceSync: true });
api.reduceQuality('test');
api.setSpeech({ active: true, session: 1, seq: 1, text: 'नमस्ते, मैं पूजा हूँ।', rate: 1.0, rangeStart: 0 });
api.setSpeech({ active: false, session: 1, seq: 2 });
api.setPaused(true);

const info = JSON.parse(api.debugInfo());
if (calls.length !== 1 || calls[0][0] !== 'error') {
  throw new Error('expected exactly one graceful onAvatarError call, got ' + JSON.stringify(calls));
}
if (!String(calls[0][1]).includes('canvas element missing')) {
  throw new Error('expected boot to reach canvas lookup, got: ' + calls[0][1]);
}
if (info.quality !== 'low') throw new Error('quality query param not applied: ' + info.quality);
if (info.failed !== true || info.ready !== false) throw new Error('expected failed fallback state');
if (info.webgl !== false || info.webgl2 !== false || info.glbLoaded !== false ||
    info.morphTargetsDetected !== false || !String(info.lastError).includes('canvas element missing')) {
  throw new Error('diagnostics debugInfo fields invalid: ' + JSON.stringify(info));
}
if (info.state !== 'listening') throw new Error('setState not applied');
if (info.speechActive !== false || info.speechSession !== 1 || info.speechSeq !== 2) {
  throw new Error('speech state not applied: ' + JSON.stringify(info));
}
if (info.anim.mouthEnv !== 0 || info.anim.mouthWeight !== 0) throw new Error('mouth must not animate without audio');

// Stale inactive snapshot from an older utterance must not clobber a newer session.
api.setSpeech({ active: true, session: 3, seq: 3, text: 'नया जवाब', rate: 1.0, rangeStart: 0 });
api.setSpeech({ active: false, session: 2, seq: 4 });
const stale = JSON.parse(api.debugInfo());
if (stale.speechActive !== true || stale.speechSession !== 3) {
  throw new Error('stale session stop clobbered active speech: ' + JSON.stringify(stale));
}
api.setSpeech({ active: false, session: 3, seq: 5 });
if (JSON.parse(api.debugInfo()).speechActive !== false) throw new Error('same-session finish did not stop speech');

// Dispose while speech is active: idempotent, stops speech, stops accepting
// input, and removes all window listeners.
api.setSpeech({ active: true, session: 4, seq: 6, text: 'अंतिम जवाब', rate: 1.0, rangeStart: 0 });
if (JSON.parse(api.debugInfo()).speechActive !== true) throw new Error('active speech setup failed');
api.dispose();
api.dispose();
api.setState('error');
api.setExpression('laugh');
api.setSpeech({ active: true, session: 9, seq: 9, text: 'x', rate: 1, rangeStart: 0 });
api.setPaused(false);
const after = JSON.parse(api.debugInfo());
if (after.disposed !== true || after.ready !== false) throw new Error('dispose state invalid: ' + JSON.stringify(after));
if (after.state !== 'listening') throw new Error('setState mutated state after dispose: ' + after.state);
if (after.expression !== 'playful') throw new Error('setExpression mutated expression after dispose: ' + after.expression);
if (after.speechActive !== false) throw new Error('setSpeech mutated speech after dispose');
if ((listeners.get('pagehide') || []).length !== 0 || (listeners.get('error') || []).length !== 0) {
  throw new Error('window listeners were not removed on dispose');
}
if (calls.length !== 1) throw new Error('dispose must not emit extra native callbacks: ' + JSON.stringify(calls));

console.log('BUNDLE SMOKE TEST PASSED');
