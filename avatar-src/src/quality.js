// Renderer budget + adaptive quality helpers (pure, unit-testable).
// The Android host also forwards low-memory trims through reduceQuality().

export const MIN_RATIO_SCALE = 0.65;
export const LOW_FPS = 23;
export const CRITICAL_FPS = 17;
export const EMERGENCY_FPS_CAP = 30;

export const QUALITY_PRESETS = Object.freeze({
  low: Object.freeze({ maxDpr: 0.9, antialias: false, fpsCap: 30, env: false }),
  medium: Object.freeze({ maxDpr: 1.35, antialias: true, fpsCap: 60, env: true }),
  high: Object.freeze({ maxDpr: 2.0, antialias: true, fpsCap: 60, env: true }),
});

export function presetFor(quality) {
  return QUALITY_PRESETS[quality] || QUALITY_PRESETS.medium;
}

/** Effective device pixel ratio after the quality preset and adaptive scale. */
export function effectivePixelRatio(quality, devicePixelRatio, ratioScale = 1) {
  const preset = presetFor(quality);
  const dpr = Math.max(0.75, Math.min(Number(devicePixelRatio) || 1, preset.maxDpr));
  const scale = Math.max(MIN_RATIO_SCALE, Math.min(1, Number(ratioScale) || 1));
  return Math.max(0.6, dpr * scale);
}

/**
 * One FPS measurement window. Degrades resolution first, then caps at 30 fps
 * when frames are critically slow. Never upgrades, so it cannot oscillate.
 */
export function evaluatePerfWindow({ fps, ratioScale, fpsCap, quality }) {
  const safeFps = Number.isFinite(fps) ? fps : 60;
  const preset = presetFor(quality);
  let nextScale = Math.max(MIN_RATIO_SCALE, Math.min(1, Number(ratioScale) || 1));
  let nextCap = Math.max(EMERGENCY_FPS_CAP, Number(fpsCap) || preset.fpsCap);
  let changed = false;

  if (safeFps < LOW_FPS && nextScale > MIN_RATIO_SCALE + 1e-6) {
    nextScale = Math.max(MIN_RATIO_SCALE, nextScale * 0.85);
    changed = true;
  }
  if (safeFps < CRITICAL_FPS && nextCap > EMERGENCY_FPS_CAP) {
    nextCap = EMERGENCY_FPS_CAP;
    changed = true;
  }
  return { ratioScale: nextScale, fpsCap: nextCap, changed };
}

/** Memory-trim response: drop resolution further and cap at 30 fps. */
export function applyMemoryTrim({ ratioScale, fpsCap }, lowMemory = false) {
  const factor = lowMemory ? 0.72 : 0.8;
  const nextScale = Math.max(MIN_RATIO_SCALE, (Number(ratioScale) || 1) * factor);
  const nextCap = Math.min(Math.max(EMERGENCY_FPS_CAP, Number(fpsCap) || 60), EMERGENCY_FPS_CAP);
  return {
    ratioScale: nextScale,
    fpsCap: nextCap,
    changed: nextScale < (Number(ratioScale) || 1) - 1e-6 || nextCap < (Number(fpsCap) || 60),
  };
}
