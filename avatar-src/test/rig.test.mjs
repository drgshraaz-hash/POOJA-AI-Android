import {
  inspectRig, RIG_ROLE_BONES, ANIMATED_ROLE_NAMES, REQUIRED_BONE_ROLES, EXPECTED_FACIAL_MORPHS,
} from '../src/rig.js';

let failures = 0;
function assert(cond, msg) {
  if (!cond) { failures++; console.error('FAIL:', msg); } else { console.log('ok  :', msg); }
}

const allBoneNames = Object.values(RIG_ROLE_BONES);
const allMorphNames = [
  ...EXPECTED_FACIAL_MORPHS,
  'eyeLookDownLeft', 'eyeLookDownRight', 'eyeLookInLeft', 'eyeLookInRight',
  'eyeLookOutLeft', 'eyeLookOutRight', 'eyeLookUpLeft', 'eyeLookUpRight',
  'browInnerUp', 'browOuterUpLeft', 'browDownLeft', 'mouthSmileLeft', 'mouthPressLeft',
  'viseme_aa', 'viseme_E', 'viseme_I', 'viseme_O', 'viseme_U', 'viseme_PP', 'viseme_FF',
  'viseme_TH', 'viseme_DD', 'viseme_kk', 'viseme_nn', 'viseme_RR', 'viseme_SS', 'viseme_CH',
];

// 1. Full verified feature set.
const full = inspectRig(allBoneNames, allMorphNames);
assert(full.ok === true, 'complete rig is usable');
assert(full.missingRequiredBones.length === 0 && full.missingBones.length === 0, 'complete rig has no missing bones');
assert(full.missingExpectedMorphs.length === 0, 'complete rig has expected facial morphs');
assert(full.limitations.length === 0, 'complete rig reports no limitations');
assert(full.totalBones === allBoneNames.length && full.totalMorphs === allMorphNames.length, 'counts reflect actual names');
assert(full.animatedBones.length === ANIMATED_ROLE_NAMES.length, 'all animated bone roles resolved');
assert(full.facial.blinkSource === 'morphs' && full.facial.blinkMorphs.length === 2, 'blink prefers verified morph targets');
assert(full.facial.eyelidBones.length === 4, 'eyelid bones are also reported');
assert(full.facial.eyeLookMorphs.length === 8, 'all 8 eyeLook morphs detected');
assert(full.facial.visemeMorphs.length === 14, 'all 14 viseme morphs detected');
assert(full.facial.browCount === 3 && full.facial.mouthCount === 2, 'brow/mouth morph counts detected');
assert(full.features.breathingBones && full.features.headBones && full.features.ponytailChain, 'core motion features enabled');
assert(full.features.lipSyncMorphs && full.features.blink && full.features.gazeMorphs, 'facial features enabled');

// 2. Input deduplication and unknown names.
const dup = inspectRig([...allBoneNames, ...allBoneNames], [...allMorphNames, ...allMorphNames]);
assert(dup.ok && dup.totalBones === allBoneNames.length && dup.totalMorphs === allMorphNames.length, 'duplicates ignored in counts');
const extra = inspectRig([...allBoneNames, 'NotABone'], [...allMorphNames, 'mysteryShape']);
assert(extra.roles.jaw === 'Jaw' && extra.facial.blinkSource === 'morphs' && extra.limitations.length === 0, 'unknown names do not affect recognized controls');
assert(extra.missingBones.length === 0, 'extra unknown names are not reported as missing known roles');

// 3. Missing blink controls are reported, never invented.
const noBlinkMorphs = allMorphNames.filter((n) => n !== 'eyeBlinkLeft' && n !== 'eyeBlinkRight');
const noBlinkBones = allBoneNames.filter((n) => !n.includes('Orbicularis'));
const noBlink = inspectRig(noBlinkBones, noBlinkMorphs);
assert(noBlink.ok === true, 'missing facial blink does not reject usable core rig');
assert(noBlink.features.blink === false && noBlink.facial.blinkSource === null, 'no blink source is faked');
assert(noBlink.limitations.includes('no blink morph targets or eyelid bones'), 'missing blink limitation reported');

// 4. Eyelid bones without morphs are reported, but not claimed as driven.
const bonesOnly = inspectRig(allBoneNames, noBlinkMorphs);
assert(bonesOnly.facial.blinkSource === null && bonesOnly.features.blink === false, 'eyelid bones without morphs are not claimed as driven blink');
assert(bonesOnly.features.eyelidBones && !bonesOnly.features.blinkMorphs, 'eyelid bone availability reported separately');
assert(bonesOnly.limitations.includes('eyeBlink morph targets missing (eyelid bones detected, not driven)'), 'undriven eyelid bones limitation reported');

// 5. Blink morphs only (no eyelid bones) still drive blink.
const morphsOnly = inspectRig(noBlinkBones, allMorphNames);
assert(morphsOnly.facial.blinkSource === 'morphs' && morphsOnly.features.blinkMorphs && morphsOnly.features.blink && !morphsOnly.features.eyelidBones, 'morph blink works without eyelid bones');
assert(!morphsOnly.limitations.some((l) => l.includes('blink')), 'morph blink satisfies blink capability');

// 6. Core bones only -> other limitations reported explicitly.
const coreOnly = inspectRig(REQUIRED_BONE_ROLES.map((r) => RIG_ROLE_BONES[r]), []);
assert(coreOnly.ok === true, 'core rig is enough to run');
for (const needle of ['blink', 'gaze', 'jaw', 'viseme', 'ponytail']) {
  assert(coreOnly.limitations.some((l) => l.includes(needle)), `core-only rig reports missing ${needle} control`);
}
assert(coreOnly.features.breathingBones && coreOnly.features.headBones, 'core-only rig keeps torso and head controls');
assert(coreOnly.facial.blinkSource === null && coreOnly.facial.eyeLookMorphs.length === 0, 'no fabricated facial controls');

// 7. Missing core bone fails readiness.
const noHead = inspectRig(allBoneNames.filter((n) => n !== 'Head'), allMorphNames);
assert(noHead.ok === false && noHead.missingRequiredBones.includes('Head'), 'missing Head fails core validation');
assert(noHead.missingBones.includes('Head'), 'missing optional+required list includes Head');

// 8. Jaw bone without jawOpen morph, and viseme threshold.
const visemeNames = allMorphNames.filter((n) => n.startsWith('viseme_'));
const visemePartial = inspectRig(allBoneNames, [...visemeNames.slice(0, 5), 'jawOpen']);
assert(visemePartial.features.lipSyncMorphs === false, 'partial viseme set does not claim lip-sync');
assert(visemePartial.limitations.includes('viseme morph targets missing'), 'missing viseme limitation reported');
const visemeComplete = inspectRig(allBoneNames, [...visemeNames, 'jawOpen']);
assert(visemeComplete.features.lipSyncMorphs === true, '10+ visemes + jawOpen enables lip-sync');
const jawBoneOnly = inspectRig(allBoneNames, visemeNames);
assert(jawBoneOnly.features.jawBone && !jawBoneOnly.features.lipSyncMorphs && jawBoneOnly.facial.jawMorphs.length === 0, 'jaw bone without jaw morph is reported honestly');

// 9. Input arrays are not mutated.
const inputBones = [...allBoneNames];
const inputMorphs = [...allMorphNames];
inspectRig(inputBones, inputMorphs);
assert(inputBones.length === allBoneNames.length && inputMorphs.length === allMorphNames.length, 'inputs untouched');

console.log(failures === 0 ? '\nALL RIG TESTS PASSED' : `\n${failures} FAILURE(S)`);
process.exit(failures === 0 ? 0 : 1);
