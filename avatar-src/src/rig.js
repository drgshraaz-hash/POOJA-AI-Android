// Pure rig discovery for the bundled POOJA avatar GLB.
//
// The actual GLB was inspected before writing this: it has 67 skin joints
// (Armature -> Hips -> Spine -> Spine1 -> Spine2 -> Neck -> Head hierarchy,
// shoulder/arm/hand chains, eye/jaw/orbicularis and a 4-bone ponytail chain)
// and 66 morph targets on the base mesh. This module only maps verified names
// to semantic roles and reports what is actually present, so the renderer can
// animate verified controls and report limitations instead of assuming a rig
// or faking facial deformation.

export const RIG_ROLE_BONES = Object.freeze({
  hips: 'Hips',
  spine: 'Spine',
  chestLower: 'Spine1',
  chestUpper: 'Spine2',
  neck: 'Neck',
  head: 'Head',
  leftShoulder: 'LeftShoulder',
  rightShoulder: 'RightShoulder',
  leftEye: 'LeftEye',
  rightEye: 'RightEye',
  jaw: 'Jaw',
  ponytailRoot: 'PonytailRoot',
  ponytail1: 'Ponytail1',
  ponytail2: 'Ponytail2',
  ponytail3: 'Ponytail3',
  leftOrbicularisTop: 'LeftOrbicularisTop',
  leftOrbicularisBottom: 'LeftOrbicularisBottom',
  rightOrbicularisTop: 'RightOrbicularisTop',
  rightOrbicularisBottom: 'RightOrbicularisBottom',
});

/** Roles the procedural animator really drives (rotation or shoulder lift). */
export const ANIMATED_ROLE_NAMES = Object.freeze([
  'spine', 'chestLower', 'chestUpper', 'neck', 'head',
  'leftShoulder', 'rightShoulder',
  'ponytailRoot', 'ponytail1', 'ponytail2', 'ponytail3',
]);

/** Core skeleton without which the procedural animator cannot run. */
export const REQUIRED_BONE_ROLES = Object.freeze([
  'hips', 'spine', 'chestLower', 'chestUpper', 'neck', 'head',
  'leftShoulder', 'rightShoulder',
]);

/** Facial morphs expected in this asset (reported as missing if absent, not faked). */
export const EXPECTED_FACIAL_MORPHS = Object.freeze([
  'jawOpen', 'eyeBlinkLeft', 'eyeBlinkRight',
]);

const BLINK_MORPHS = ['eyeBlinkLeft', 'eyeBlinkRight'];
const EYELID_BONE_ROLES = [
  'leftOrbicularisTop', 'leftOrbicularisBottom',
  'rightOrbicularisTop', 'rightOrbicularisBottom',
];

function uniqueStrings(list) {
  const out = [];
  const seen = new Set();
  for (const value of list || []) {
    if (typeof value !== 'string' || !value || seen.has(value)) continue;
    seen.add(value);
    out.push(value);
  }
  return out;
}

/**
 * Maps actual bone + morph names found in the loaded GLB to animator roles.
 * Does not invent names or claim controls the asset does not contain.
 */
export function inspectRig(rawBoneNames, rawMorphNames) {
  const boneNames = uniqueStrings(rawBoneNames);
  const morphNames = uniqueStrings(rawMorphNames);
  const boneSet = new Set(boneNames);
  const morphSet = new Set(morphNames);

  const roles = {};
  for (const role of Object.keys(RIG_ROLE_BONES)) {
    const expected = RIG_ROLE_BONES[role];
    if (boneSet.has(expected)) roles[role] = expected;
  }

  const missingBones = [];
  for (const role of Object.keys(RIG_ROLE_BONES)) {
    if (!roles[role]) missingBones.push(RIG_ROLE_BONES[role]);
  }
  const missingRequiredBones = REQUIRED_BONE_ROLES
    .filter((role) => !roles[role])
    .map((role) => RIG_ROLE_BONES[role]);
  const missingExpectedMorphs = EXPECTED_FACIAL_MORPHS.filter((name) => !morphSet.has(name));

  const blinkMorphs = BLINK_MORPHS.filter((name) => morphSet.has(name));
  const visemeMorphs = morphNames.filter((name) => name.startsWith('viseme_')).sort();
  const eyeLookMorphs = morphNames.filter((name) => name.startsWith('eyeLook')).sort();
  const browMorphs = morphNames.filter((name) => name.startsWith('brow')).sort();
  const mouthMorphs = morphNames.filter((name) => name.startsWith('mouth')).sort();
  const eyelidBones = EYELID_BONE_ROLES.filter((role) => roles[role]);
  const ponytailBones = ['ponytailRoot', 'ponytail1', 'ponytail2', 'ponytail3']
    .filter((role) => roles[role])
    .map((role) => roles[role]);
  const animatedBones = ANIMATED_ROLE_NAMES
    .filter((role) => roles[role])
    .map((role) => roles[role]);
  const blinkMorphsReady = blinkMorphs.length === 2;
  const eyelidBonesReady = eyelidBones.length === 4;
  // The procedural animator drives verified eyeBlink morph targets. Eyelid
  // bones are detected and reported, but are not double-driven alongside the
  // morphs (and are never faked if morphs are absent).
  const blinkSource = blinkMorphsReady ? 'morphs' : null;

  const features = {
    breathingBones: ['spine', 'chestLower', 'chestUpper', 'leftShoulder', 'rightShoulder']
      .every((role) => !!roles[role]),
    headBones: !!roles.neck && !!roles.head,
    blinkMorphs: blinkMorphsReady,
    eyelidBones: eyelidBonesReady,
    blink: blinkMorphsReady,
    gazeMorphs: eyeLookMorphs.length >= 6,
    eyeBones: !!roles.leftEye && !!roles.rightEye,
    jawBone: !!roles.jaw,
    ponytailChain: ponytailBones.length >= 3,
    lipSyncMorphs: morphSet.has('jawOpen') && visemeMorphs.length >= 10,
  };

  // Honest limitations for the fallback/degraded path (the bundled asset has
  // all of these; the list stays empty there).
  const limitations = [];
  if (!features.blink) {
    limitations.push(eyelidBonesReady
      ? 'eyeBlink morph targets missing (eyelid bones detected, not driven)'
      : 'no blink morph targets or eyelid bones');
  }
  if (!features.gazeMorphs) limitations.push('gaze (eyeLook) morph targets missing');
  if (!features.jawBone && !morphSet.has('jawOpen')) limitations.push('jaw control missing');
  if (!features.lipSyncMorphs) limitations.push('viseme morph targets missing');
  if (!features.breathingBones) limitations.push('torso/chest/shoulder bones missing');
  if (!features.headBones) limitations.push('neck/head bones missing');
  if (!features.ponytailChain) limitations.push('ponytail chain incomplete');

  return {
    // Facial controls are optional and reported in `limitations`; only the core
    // skeleton gates avatar readiness.
    ok: missingRequiredBones.length === 0,
    roles,
    animatedBones,
    totalBones: boneNames.length,
    totalMorphs: morphNames.length,
    missingBones,
    missingRequiredBones,
    missingExpectedMorphs,
    limitations,
    facial: {
      blinkMorphs,
      blinkSource,
      eyelidBones,
      jawMorphs: morphSet.has('jawOpen') ? ['jawOpen'] : [],
      visemeMorphs,
      eyeLookMorphs,
      browCount: browMorphs.length,
      mouthCount: mouthMorphs.length,
    },
    features,
  };
}
