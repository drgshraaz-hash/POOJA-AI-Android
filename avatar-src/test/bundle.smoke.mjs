import fs from 'node:fs';

const calls = [];
globalThis.window = {
  location: { search: '?quality=low&intensity=1.2&sync=1&fx=0' },
  PoojaNative: {
    onAvatarError: (m) => calls.push(['error', m]),
    onAvatarReady: (m) => calls.push(['ready', m]),
    onPerf: (m) => calls.push(['perf', m]),
  },
  addEventListener: () => {},
};
globalThis.document = {
  readyState: 'complete',
  getElementById: () => null,
  addEventListener: () => {},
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
if (typeof api.setState !== 'function') throw new Error('setState missing');
if (typeof api.setSpeech !== 'function') throw new Error('setSpeech missing');
if (typeof api.setConfig !== 'function') throw new Error('setConfig missing');
if (typeof api.setPaused !== 'function') throw new Error('setPaused missing');
if (typeof api.reduceQuality !== 'function') throw new Error('reduceQuality missing');

api.setState('listening');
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
if (info.state !== 'listening') throw new Error('setState not applied');
if (info.speechActive !== false || info.speechSession !== 1 || info.speechSeq !== 2) {
  throw new Error('speech state not applied: ' + JSON.stringify(info));
}
if (info.mouthEnv !== 0) throw new Error('mouth must not animate without audio');

console.log('BUNDLE SMOKE TEST PASSED');
