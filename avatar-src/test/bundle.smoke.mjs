import fs from 'node:fs';
const calls = [];
const listeners = {};
globalThis.window = {
  PoojaNative: { onAvatarError: (m) => calls.push(['error', m]), onAvatarReady: (m) => calls.push(['ready', m]) },
  addEventListener: (n, f) => { listeners[n] = f; },
};
globalThis.document = {
  readyState: 'complete',
  getElementById: () => null,
  addEventListener: () => {},
};
const bundlePath = new URL('../../app/src/main/assets/avatar/avatar.js', import.meta.url);
const code = fs.readFileSync(bundlePath, 'utf8');
new Function('window', 'document', 'performance', code)(globalThis.window, globalThis.document, globalThis.performance);
const api = globalThis.window.PoojaAvatar;
if (!api) throw new Error('PoojaAvatar API missing');
api.setState('listening');
api.setConfig({ intensity: 1.2, voiceSync: true });
api.setSpeech({ active: true, session: 1, seq: 1, text: 'नमस्ते, मैं पूजा हूँ।', rate: 1.0, rangeStart: 0 });
api.setSpeech({ active: false, session: 1, seq: 2 });
api.setPaused(true);
const info = JSON.parse(api.debugInfo());
console.log('bridge calls:', JSON.stringify(calls));
console.log('debugInfo:', JSON.stringify(info));
if (calls.length !== 1 || calls[0][0] !== 'error') throw new Error('expected graceful onAvatarError when canvas missing');
if (info.ready !== false || info.failed !== true) throw new Error('expected failed state');
if (info.state !== 'listening' || info.speechActive !== false) throw new Error('speech/state API not updated');
console.log('BUNDLE SMOKE TEST PASSED');
