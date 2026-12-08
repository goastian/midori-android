#!/usr/bin/env node

import fs from 'node:fs';
import path from 'node:path';

const directory = process.argv[2];
if (!directory || !fs.existsSync(directory) || !fs.statSync(directory).isDirectory()) {
  throw new Error('Expected the extracted MidoriVPN Firefox extension directory');
}
const extensionRoot = path.resolve(directory);

const ANDROID_COMPATIBILITY_REVISION = 1;
const MIDORI_VPN_EXTENSION_ID = 'midorivpn@astian.org';

const manifestPath = path.join(extensionRoot, 'manifest.json');
const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
const sourceVersion = String(manifest.version || '');
if (!/^\d+\.\d+\.\d+$/.test(sourceVersion) || ![2, 3].includes(manifest.manifest_version)) {
  throw new Error(`Unsupported MidoriVPN release ${sourceVersion} (manifest ${manifest.manifest_version})`);
}
const action = manifest.manifest_version === 2 ? manifest.browser_action : manifest.action;
if (action?.default_popup !== 'popup.html') {
  throw new Error('Expected MidoriVPN to expose popup.html through its action');
}
if (manifest.browser_specific_settings?.gecko?.id !== MIDORI_VPN_EXTENSION_ID) {
  throw new Error('Unexpected MidoriVPN WebExtension id');
}

manifest.version = `${sourceVersion}.${ANDROID_COMPATIBILITY_REVISION}`;
delete manifest.sidebar_action;
fs.writeFileSync(manifestPath, `${JSON.stringify(manifest, null, 2)}\n`);

const popupPath = path.join(extensionRoot, 'popup.html');
const popup = fs.readFileSync(popupPath, 'utf8');
const [title] = popup.match(/<title>[^<]*<\/title>/g) ?? [];
if (title === '<title>ten - VPN</title>') {
  fs.writeFileSync(popupPath, popup.replace(title, '<title>MidoriVPN</title>'));
} else if (title !== '<title>MidoriVPN</title>') {
  throw new Error('Unexpected MidoriVPN popup title');
}

console.log(`Patched MidoriVPN ${sourceVersion} for Android as ${manifest.version}`);
