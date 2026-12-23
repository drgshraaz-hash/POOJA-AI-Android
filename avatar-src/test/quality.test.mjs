import {
  QUALITY_PRESETS, presetFor, effectivePixelRatio, evaluatePerfWindow, applyMemoryTrim,
  MIN_RATIO_SCALE, EMERGENCY_FPS_CAP,
} from '../src/quality.js';

let failures = 0;
function assert(cond, msg) { if (!cond) { failures++; console.error('FAIL:', msg); } else { console.log('ok  :', msg); } }
function approx(a, b, eps = 1e-6) { return Math.abs(a - b) <= eps; }

// 1. Presets
assert(QUALITY_PRESETS.low.maxDpr === 0.9 && QUALITY_PRESETS.low.antialias === false, 'low preset lowers resolution and disables AA');
assert(QUALITY_PRESETS.medium.maxDpr === 1.35 && QUALITY_PRESETS.medium.env === true, 'medium preset has env map');
assert(QUALITY_PRESETS.high.maxDpr === 2.0 && QUALITY_PRESETS.high.antialias === true, 'high preset allows 2x DPR');
assert(presetFor('unknown') === QUALITY_PRESETS.medium, 'unknown quality falls back to medium');

// 2. Pixel ratio
assert(approx(effectivePixelRatio('low', 3, 1), 0.9), 'low caps DPR at 0.9');
assert(approx(effectivePixelRatio('medium', 3, 1), 1.35), 'medium caps DPR at 1.35');
assert(approx(effectivePixelRatio('high', 3, 1), 2.0), 'high caps DPR at 2.0');
assert(approx(effectivePixelRatio('medium', 1.2, 0.65), 0.78), 'ratio scale multiplies DPR');
assert(approx(effectivePixelRatio('low', 2, 0.65), 0.6), 'DPR never goes below 0.6');
assert(approx(effectivePixelRatio('medium', 0.2, 1), 0.75), 'absurdly low device DPR is floored at 0.75');

// 3. Adaptive FPS windows
let r = evaluatePerfWindow({ fps: 60, ratioScale: 1, fpsCap: 60, quality: 'medium' });
assert(!r.changed && r.ratioScale === 1 && r.fpsCap === 60, 'healthy 60fps leaves budget unchanged');
r = evaluatePerfWindow({ fps: 21, ratioScale: 1, fpsCap: 60, quality: 'medium' });
assert(r.changed && approx(r.ratioScale, 0.85) && r.fpsCap === 60, '21fps reduces resolution but keeps 60fps cap');
r = evaluatePerfWindow({ fps: 15, ratioScale: 0.85, fpsCap: 60, quality: 'high' });
assert(r.changed && r.ratioScale < 0.85 && r.fpsCap === EMERGENCY_FPS_CAP, '15fps reduces resolution and caps at 30fps');
r = evaluatePerfWindow({ fps: 10, ratioScale: MIN_RATIO_SCALE, fpsCap: 30, quality: 'low' });
assert(!r.changed && r.ratioScale === MIN_RATIO_SCALE && r.fpsCap === 30, 'degradation stops at floor and 30fps');
for (let i = 0; i < 20; i++) {
  const q = evaluatePerfWindow({ fps: 12, ratioScale: r.ratioScale, fpsCap: r.fpsCap, quality: 'high' });
  r = { ratioScale: q.ratioScale, fpsCap: q.fpsCap };
}
assert(r.ratioScale >= MIN_RATIO_SCALE - 1e-9, 'repeated degradation never drops below floor');
assert(evaluatePerfWindow({ fps: NaN, ratioScale: 1, fpsCap: 60, quality: 'medium' }).changed === false, 'NaN fps is treated as healthy');

// 4. Memory trims
let m = applyMemoryTrim({ ratioScale: 1, fpsCap: 60 }, false);
assert(m.changed && approx(m.ratioScale, 0.8) && m.fpsCap === 30, 'trim_memory reduces DPR and caps 30fps');
m = applyMemoryTrim({ ratioScale: 1, fpsCap: 60 }, true);
assert(m.changed && approx(m.ratioScale, 0.72) && m.fpsCap === 30, 'low-memory trims harder');
m = applyMemoryTrim({ ratioScale: MIN_RATIO_SCALE, fpsCap: 30 }, true);
assert(!m.changed && m.ratioScale === MIN_RATIO_SCALE && m.fpsCap === 30, 'repeated memory trims respect floors');

console.log(failures === 0 ? '\nALL QUALITY TESTS PASSED' : `\n${failures} FAILURE(S)`);
process.exit(failures === 0 ? 0 : 1);
