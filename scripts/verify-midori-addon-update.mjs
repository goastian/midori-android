#!/usr/bin/env node

import fs from 'node:fs';

const [addon, currentFile, candidateFile] = process.argv.slice(2);
const profiles = {
  'midori-vpn': {
    repository: 'https://github.com/goastian/midorivpn-extension',
    assetBase: (version) => `midorivpn-extension-${version}`,
  },
};
const profile = profiles[addon];

if (!profile || !currentFile || !candidateFile) {
  throw new Error(
    'Usage: verify-midori-addon-update.mjs <midori-vpn> <current.json> <candidate.json>',
  );
}

const current = JSON.parse(fs.readFileSync(currentFile, 'utf8'));
const candidate = JSON.parse(fs.readFileSync(candidateFile, 'utf8'));

function parseVersion(value) {
  const text = String(value || '');
  if (!/^\d+(?:\.\d+){2,4}$/.test(text)) {
    throw new Error(`Unsupported ${addon} version: ${value}`);
  }
  return text.split('.').map(Number);
}

function compareVersions(left, right) {
  const leftParts = parseVersion(left);
  const rightParts = parseVersion(right);
  const length = Math.max(leftParts.length, rightParts.length);

  for (let index = 0; index < length; index += 1) {
    const difference = (leftParts[index] || 0) - (rightParts[index] || 0);
    if (difference !== 0) return Math.sign(difference);
  }
  return 0;
}

function requireSha256(value, label) {
  if (!/^[0-9a-f]{64}$/.test(String(value || ''))) {
    throw new Error(`Invalid ${addon} ${label}`);
  }
}

const expectedTag = `v${candidate.sourceVersion}`;
const assetBase = profile.assetBase(candidate.sourceVersion);
const assetName = candidate.release?.firefoxAsset?.name;
const expectedAssetUrl =
  `${profile.repository}/releases/download/${expectedTag}/${assetName}`;

if (
  candidate.sourceRepository !== profile.repository ||
  candidate.release?.tag !== expectedTag ||
  candidate.release?.url !== `${profile.repository}/releases/tag/${expectedTag}` ||
  ![`${assetBase}-firefox.zip`, `${assetBase}.zip`].includes(assetName) ||
  candidate.release?.firefoxAsset?.url !== expectedAssetUrl ||
  candidate.version !==
    `${candidate.sourceVersion}.${candidate.compatibilityRevision}` ||
  !Number.isInteger(candidate.compatibilityRevision) ||
  candidate.compatibilityRevision <= 0
) {
  throw new Error(`Invalid ${addon} release metadata`);
}

requireSha256(candidate.bundleSha256, 'bundle SHA-256');
requireSha256(candidate.release.firefoxAsset.sha256, 'Firefox asset SHA-256');

const sourceComparison = compareVersions(candidate.sourceVersion, current.sourceVersion);
if (sourceComparison < 0) {
  throw new Error(
    `Refusing to move ${addon} backward from ${current.sourceVersion} to ${candidate.sourceVersion}`,
  );
}

// Bundle order is (source version, revision), not the flattened version
// string: a 4-part source such as 1.9.9.1 sorts below 1.9.9.4 flattened.
const isNewerBundle = sourceComparison > 0 ||
  candidate.compatibilityRevision > (current.compatibilityRevision || 0);
if (candidate.bundleSha256 !== current.bundleSha256 && !isNewerBundle) {
  throw new Error(
    `Changed ${addon} bundle ${candidate.version} must be newer than ${current.version}`,
  );
}

console.log(`Update check passed: ${current.version} -> ${candidate.version}`);
