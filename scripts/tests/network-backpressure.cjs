const assert = require('node:assert/strict');
const { webcrypto } = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const source = fs.readFileSync(process.argv[2] || path.join(__dirname, '../../app/src/main/assets/adblock/content/network-blocking.js'), 'utf8');

function createHarness({ latencyMs = 5 } = {}) {
  const timers = new Set();
  const event = () => ({ addListener(fn) { this.listener = fn; } });
  const warnings = [];
  let pending = 0, peak = 0, paused = false, messages = 0;
  const later = (fn, delay) => {
    const timer = setTimeout(() => { timers.delete(timer); fn(); }, delay);
    timers.add(timer);
    return timer;
  };
  const port = {
    onMessage: event(), onDisconnect: event(),
    postMessage(message) {
      if (message.type === 'ready') queueMicrotask(() => port.onMessage.listener({
        type: 'network_policy', level: 'TRACKERS_AND_ADS', siteLevels: {}, revision: 1, policyId: 1,
      }));
      const batch = message.type === 'network_requests' ? message.requests :
        message.type === 'network_request' ? [message] : [];
      if (!batch.length) return;
      messages++;
      assert.ok(batch.length <= 32, 'Native messages have bounded size');
      pending += batch.length;
      peak = Math.max(peak, pending);
      if (paused) return;
      later(() => {
        pending -= batch.length;
        port.onMessage.listener({ type: 'network_responses', responses: batch.map(request => ({requestId: request.requestId,
          cancel: request.url.endsWith('/blocked'), blocked: request.url.endsWith('/blocked')})) });
      }, latencyMs);
    },
  };
  const browser = {
    runtime: { connectNative: () => port, onMessage: event() },
    tabs: { onRemoved: event(), onUpdated: event(), get: async () => ({url: 'https://fixture.invalid/article'}),
      sendMessage: async () => {}, insertCSS: async () => {}, removeCSS: async () => {} },
    webRequest: { onBeforeRequest: event(), onHeadersReceived: event(), onCompleted: event(), onErrorOccurred: event() },
  };
  vm.runInNewContext(source, { browser, crypto: webcrypto, URL, performance, Map, Promise,
    setTimeout: later, clearTimeout(timer) { timers.delete(timer); clearTimeout(timer); },
    console: { warn: message => warnings.push(message) }, MidoriScriptlets: { update: async () => {} } });
  return {
    warnings,
    peak: () => peak,
    messages: () => messages,
    pause: value => { paused = value; },
    disconnect: () => port.onDisconnect.listener(),
    request: (index, blocked = false) => browser.webRequest.onBeforeRequest.listener({
      tabId: 1, frameId: 0, requestId: `r${index}`, incognito: false, type: 'script', method: 'GET',
      url: `https://fixture.invalid/module-${index}.js${blocked ? '/blocked' : ''}`,
      documentUrl: 'https://fixture.invalid/article',
    }),
    close() { for (const timer of timers) clearTimeout(timer); timers.clear(); },
  };
}

(async () => {
  const normal = createHarness();
  try {
    await new Promise(setImmediate);
    const results = await Promise.all(Array.from({length: 400}, (_, index) => normal.request(index, index % 13 === 0)));
    results.forEach((result, index) => assert.equal(result.cancel === true, index % 13 === 0,
      JSON.stringify({index, result, peak: normal.peak(), warnings: normal.warnings})));
    assert.ok(normal.peak() <= 32);
    assert.ok(normal.messages() <= 13, 'A burst crosses the native bridge in batches');
    assert.equal(normal.warnings.length, 0, 'A healthy burst does not overflow the native bridge');
  } finally { normal.close(); }

  const queued = createHarness({latencyMs: 200});
  try {
    await new Promise(setImmediate);
    await queued.request(-1);
    const results = await Promise.all(Array.from({length: 320}, (_, index) => queued.request(index)));
    assert.ok(results.every(result => result.cancel !== true), 'Time spent awaiting admission does not consume the response deadline');
  } finally { queued.close(); }

  const slowUi = createHarness({latencyMs: 2200});
  try {
    await new Promise(setImmediate);
    assert.notEqual((await slowUi.request(-1)).cancel, true);
    assert.notEqual((await slowUi.request(1)).cancel, true, 'A valid native reply survives a busy UI thread');
  } finally { slowUi.close(); }

  const overloaded = createHarness();
  try {
    await new Promise(setImmediate);
    const results = await Promise.all(Array.from({length: 800}, (_, index) => overloaded.request(index)));
    assert.equal(results.filter(result => result.cancel === true).length, 256, 'Excess work stays bounded and blocked');
    assert.ok(overloaded.peak() <= 32);
  } finally { overloaded.close(); }

  const disconnected = createHarness();
  try {
    await new Promise(setImmediate);
    disconnected.pause(true);
    const requests = Array.from({length: 200}, (_, index) => disconnected.request(index));
    await new Promise(resolve => setTimeout(resolve, 20));
    disconnected.disconnect();
    const results = await Promise.all(requests);
    assert.ok(results.every(result => result.cancel === true), 'Disconnect preserves blocking');
  } finally { disconnected.close(); }

  const expired = createHarness();
  try {
    await new Promise(setImmediate);
    await expired.request(-1);
    expired.pause(true);
    const results = await Promise.all(Array.from({length: 80}, (_, index) => expired.request(index)));
    assert.ok(results.every(result => result.cancel === true), 'Deadlines preserve blocking');
    expired.pause(false);
    assert.notEqual((await expired.request(1000)).cancel, true, 'Expired requests release all slots');
  } finally { expired.close(); }
  process.stdout.write('PASS: 400-request burst, bounded concurrency, filter decisions, disconnect, deadlines and recovery\n');
})().catch(error => { console.error(error); process.exitCode = 1; });
