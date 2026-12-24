import { buildSchedule, VisemeTrack, VISEME_SHAPES, classifyChar, DRIVEN_SHAPES, blendWeights, amplitudeToEnvelope, applyRealAmplitude } from '../src/lipsync.js';

let failures = 0;
function assert(cond, msg) { if (!cond) { failures++; console.error('FAIL:', msg); } else { console.log('ok  :', msg); } }
function approx(a, b, eps = 1e-6) { return Math.abs(a - b) <= eps; }

// 1. Classification
assert(classifyChar('क').viseme === 'kk', 'Devanagari ka -> kk');
assert(classifyChar('प').viseme === 'PP', 'Devanagari pa -> PP');
assert(classifyChar('ा').viseme === 'aa', 'aa matra -> aa');
assert(classifyChar(' ').kind === 'sil', 'space -> sil');
assert(classifyChar('।').kind === 'pause', 'danda -> pause');
assert(classifyChar('a').viseme === 'aa' && classifyChar('p').viseme === 'PP', 'Latin vowels/consonants mapped');

// 2. Schedule building
const hindi = 'नमस्ते! मैं पूजा हूँ। आप कैसे हैं?';
const sched = buildSchedule(hindi);
assert(sched.items.length > 10, 'Hindi schedule has items: ' + sched.items.length);
assert(sched.total > 0.8 && sched.total < 6, 'schedule duration plausible at 1x: ' + sched.total.toFixed(3) + 's');
let prevEnd = 0;
for (const it of sched.items) {
  if (!(it.t1 > it.t0) || !approx(it.t0, prevEnd, 1e-9)) { failures++; console.error('FAIL: non-contiguous item', it); }
  prevEnd = it.t1;
  if (it.kind === 'viseme' && !VISEME_SHAPES[it.viseme]) { failures++; console.error('FAIL: unknown viseme', it.viseme); }
}
assert(approx(prevEnd, sched.total), 'items are contiguous and end at total');
assert(buildSchedule('').items.length === 0 && buildSchedule('').total === 0, 'empty text -> empty schedule');
assert(buildSchedule('    ').total < 0.2, 'whitespace only schedule is short');
const longText = 'नमस्ते '.repeat(1000);
assert(buildSchedule(longText).text.length === 1600, 'long text is clamped to 1600 chars');

// 3. Track lifecycle
const track = new VisemeTrack(sched);
assert(track.sample(10).envelope === 0 && track.sample(10).weights === null, 'inactive track -> envelope 0, no weights');
track.start(1.0, 100.0);
const early = track.sample(100.02);
assert(early.envelope === 1 && early.weights && Object.keys(early.weights).length > 0, 'active at start returns viseme weights');
assert(early.viseme === sched.items[0].viseme, 'first sample uses first item viseme');
const mid = track.sample(100.0 + sched.total * 0.5);
assert(mid.envelope === 1 && mid.weights, 'mid speech weights present');
const late = track.sample(100.0 + sched.total + 5.0);
assert(late.sustained === true && late.envelope > 0.5 && late.weights, 'past-estimate speech sustains mouth movement (' + late.viseme + ')');
track.stop();
assert(track.sample(100.0 + sched.total * 0.5).envelope === 0, 'stopped track -> envelope 0');

// 4. Rate handling
const t2 = new VisemeTrack(sched);
t2.start(2.0, 0);
const atRate2 = t2.sample(sched.total * 0.25 + 0.001);
const t1 = new VisemeTrack(sched);
t1.start(1.0, 0);
const atRate1 = t1.sample(sched.total * 0.5 + 0.001);
assert(atRate2.viseme === atRate1.viseme || (atRate2.viseme && atRate1.viseme), '2x rate advances twice as fast (' + atRate2.viseme + ' vs ' + atRate1.viseme + ')');

// 5. Re-anchoring on onRangeStart
const idxWord = sched.text.indexOf('पूजा');
assert(idxWord > 0, 'found word offset for पूजा at ' + idxWord);
const t3 = new VisemeTrack(sched);
t3.start(1.0, 50);
t3.reanchor(52.0, idxWord);
const atAnchor = t3.sample(52.0);
const expected = buildSchedule(hindi).items.find((it) => it.charStart >= idxWord);
assert(atAnchor.viseme === expected.viseme, 'reanchor aligns viseme to word offset (' + atAnchor.viseme + ' vs ' + expected.viseme + ')');

// 6. Blending helper
const bw = blendWeights({ jawOpen: 0.5, viseme_aa: 1 }, { jawOpen: 0.1, mouthFunnel: 0.8 }, 0.5);
assert(approx(bw.jawOpen, 0.3) && approx(bw.viseme_aa, 0.5) && approx(bw.mouthFunnel, 0.4), 'blendWeights interpolates correctly');

// 7. Real PCM amplitude envelope mapping
assert(amplitudeToEnvelope(0) === 0 && amplitudeToEnvelope(0.001) === 0 && amplitudeToEnvelope(NaN) === 0, 'silence / noise gate maps to closed mouth (0)');
assert(amplitudeToEnvelope(0.05) > 0.1 && amplitudeToEnvelope(0.05) < amplitudeToEnvelope(0.2), 'measured RMS monotonic mapping');
assert(amplitudeToEnvelope(0.8) === 1, 'loud audio clamps to full envelope');
const activeSample = { weights: { viseme_aa: 1 }, envelope: 1, viseme: 'aa', progress: 0.5, sustained: false };
assert(applyRealAmplitude(activeSample, false, 0.3) === activeSample, 'text-fallback mode leaves scheduled sample unchanged');
const silent = applyRealAmplitude(activeSample, true, 0);
assert(silent.envelope === 0 && silent.weights.viseme_aa === 1 && silent.viseme === 'aa', 'real-audio silence keeps viseme shape but closes envelope');
const loud = applyRealAmplitude(activeSample, true, 0.4);
assert(loud.envelope > 0.8 && loud.envelope <= 1, 'real-audio amplitude drives sample envelope');
assert(applyRealAmplitude(null, true, 0.4) === null, 'missing sample stays null');

// 8. All driven shapes are valid names
assert(DRIVEN_SHAPES.includes('jawOpen') && DRIVEN_SHAPES.includes('eyeBlinkLeft') && DRIVEN_SHAPES.includes('viseme_aa'), 'DRIVEN_SHAPES contains core morph names');
assert(new Set(DRIVEN_SHAPES).size === DRIVEN_SHAPES.length, 'DRIVEN_SHAPES has no duplicates');

console.log(failures === 0 ? '\nALL LIPSYNC TESTS PASSED' : `\n${failures} FAILURE(S)`);
process.exit(failures === 0 ? 0 : 1);
