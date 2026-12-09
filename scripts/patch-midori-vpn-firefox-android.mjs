#!/usr/bin/env node

import fs from 'node:fs';
import path from 'node:path';

const directory = process.argv[2];
if (!directory || !fs.existsSync(directory) || !fs.statSync(directory).isDirectory()) {
  throw new Error('Expected the extracted MidoriVPN Firefox extension directory');
}
const extensionRoot = path.resolve(directory);

const ANDROID_COMPATIBILITY_REVISION = 4;
const MIDORI_VPN_EXTENSION_ID = 'midorivpn@astian.org';

const manifestPath = path.join(extensionRoot, 'manifest.json');
const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
const sourceVersion = String(manifest.version || '');
if (!/^\d+\.\d+\.\d+(\.\d+)?$/.test(sourceVersion) || ![2, 3].includes(manifest.manifest_version)) {
  throw new Error(`Unsupported MidoriVPN release ${sourceVersion} (manifest ${manifest.manifest_version})`);
}
const action = manifest.manifest_version === 2 ? manifest.browser_action : manifest.action;
if (action?.default_popup !== 'popup.html') {
  throw new Error('Expected MidoriVPN to expose popup.html through its action');
}
if (manifest.browser_specific_settings?.gecko?.id !== MIDORI_VPN_EXTENSION_ID) {
  throw new Error('Unexpected MidoriVPN WebExtension id');
}

if (manifest.manifest_version === 2) {
  // Gecko's MV2 chrome namespace uses callbacks. MidoriVPN awaits its storage calls.
  manifest.manifest_version = 3;
  manifest.action = action;
  delete manifest.browser_action;
  delete manifest.background.persistent;
  const isHostPermission = (permission) => permission === '<all_urls>' || permission.includes('://');
  manifest.host_permissions = manifest.permissions.filter(isHostPermission);
  manifest.permissions = manifest.permissions.filter((permission) => !isHostPermission(permission));
  manifest.content_security_policy = { extension_pages: manifest.content_security_policy };
}

manifest.version = `${sourceVersion}.${ANDROID_COMPATIBILITY_REVISION}`;
delete manifest.sidebar_action;
fs.writeFileSync(manifestPath, `${JSON.stringify(manifest, null, 2)}\n`);

const popupPath = path.join(extensionRoot, 'popup.html');
let popup = fs.readFileSync(popupPath, 'utf8');
const [title] = popup.match(/<title>[^<]*<\/title>/g) ?? [];
if (title === '<title>ten - VPN</title>') {
  popup = popup.replace(title, '<title>MidoriVPN</title>');
} else if (title !== '<title>MidoriVPN</title>') {
  throw new Error('Unexpected MidoriVPN popup title');
}

// The popup is opened as a full tab on Android. Cap its height at the
// desktop popup height instead of stretching it to the full viewport
// (100dvh pushed the primary actions to the bottom edge, under the
// browser toolbar, on short screens) and slightly reduce the hero.
const COMPACT_POPUP_STYLE_ID = 'midori-android-compact-popup';
if (!popup.includes(`id="${COMPACT_POPUP_STYLE_ID}"`)) {
  const compactStyle =
    `<style id="${COMPACT_POPUP_STYLE_ID}">` +
    '@media screen and (min-width:360px) and (pointer:coarse){' +
    'html,body,#App{min-height:min(var(--popup-height),100dvh)!important}' +
    '.containerApp{height:auto!important;min-height:min(var(--popup-height),100dvh)!important}' +
    '.home-container{height:auto!important;min-height:min(var(--popup-height),100dvh)!important;gap:.5rem!important;padding:1rem .9rem .9rem!important}' +
    '.home-container .hero{gap:.55rem!important}' +
    '.home-container .shield-logo{width:72px!important;height:72px!important}' +
    '.main-container{min-height:min(var(--popup-height),100dvh)!important}' +
    '.control-wrapper{width:min(112px,100%)!important}' +
    '}</style>';
  if (!popup.includes('</head>')) {
    throw new Error('Unexpected MidoriVPN popup without a head element');
  }
  popup = popup.replace('</head>', `${compactStyle}</head>`);
}
fs.writeFileSync(popupPath, popup);

// A rejected browser-startup preparation (e.g. a session-storage failure)
// must not leave startupReady unset forever: every proxy request would
// then wait on the rejected promise and be blocked. Give the startup
// promise a rejection handler that marks startup complete and reports a
// non-new session, matching the upstream source fix. Newer upstream
// releases already ship that handler, so only patch when it is missing:
// within the startup `.then(...)` call the unpatched form assigns the
// ready flag once, patched forms twice.
const backgroundPath = path.join(extensionRoot, 'background.js');
const background = fs.readFileSync(backgroundPath, 'utf8');
const startupPattern =
  /(await [\w$]+\.prepareStartup\([\w$]+\))([\s\S]{0,120}?)(\}\(\)\.then\()(\w+)=>\(?([\w$]+)=!0,\4\)\)/;
const startupThenIndex = background.indexOf('}().then(');
const startupThenEnd = startupThenIndex >= 0
  ? background.indexOf('));', startupThenIndex)
  : -1;
const startupSegment = startupThenIndex >= 0 && startupThenEnd >= 0
  ? background.slice(startupThenIndex, startupThenEnd)
  : '';
if (startupSegment.split('=!0').length - 1 < 2) {
  if (!startupPattern.test(background)) {
    throw new Error('Unexpected MidoriVPN startup pattern in background.js');
  }
  fs.writeFileSync(
    backgroundPath,
    background.replace(
      startupPattern,
      '$1$2}().then($4=>{$5=!0;return $4},()=>{$5=!0;return !1})',
    ),
  );
}

console.log(`Patched MidoriVPN ${sourceVersion} for Android as ${manifest.version}`);
