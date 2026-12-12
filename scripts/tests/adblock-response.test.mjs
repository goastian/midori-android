import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import vm from 'node:vm';

const assets = new URL('../../app/src/main/assets/adblock/content/', import.meta.url);
const encoder = new TextEncoder();
const decoder = new TextDecoder();

function rewrite(text, { html, replace, maxBytes = 256 * 1024 }) {
  let output;
  const self = { postMessage(result) { output = result; } };
  const context = vm.createContext({
    self, TextEncoder, TextDecoder,
    importScripts(relativePath) {
      vm.runInContext(readFileSync(new URL(relativePath, assets), 'utf8'), context);
    },
  });
  vm.runInContext(readFileSync(new URL('response-worker.js', assets), 'utf8'), context);
  self.onmessage({ data: { body: encoder.encode(text).buffer, html, replace, maxBytes } });
  return output === null ? null : decoder.decode(output);
}

test('HTML filtering uses the source ranges of real scripts and preserves other bytes', () => {
  const before = '<!doctype html>\r\n<!--<script id=ad>keep</script>-->' +
    '<noscript><script id=ad>keep</script></noscript><p title="a>b">Bogotá</p>';
  const after = '<script>let untouched = "<script id=ad>";</script><main>Artículo</main>';
  assert.equal(rewrite(before + '<SCRIPT id=ad>remove()</SCRIPT>' + after, { html: ['script#ad'] }), before + after);
  assert.equal(rewrite('<script src="/ads/tracker.js"></script><script>keep()</script>', {
    html: ['script[src^="/ads/"]'],
  }), '<script>keep()</script>');
  assert.equal(rewrite('<script>sendAdProbe()</script><script>keep()</script>', {
    html: ['script:has-text(/adprobe/i)'],
  }), '<script>keep()</script>');
});

test('replacement handles captures and Unicode, and abandons excessive expansion', () => {
  assert.equal(rewrite('ads/a, ads/b Bogotá', { replace: ['/ads\\/([ab])/item-$1/g'] }), 'item-a, item-b Bogotá');
  assert.equal(rewrite('aaaa', { replace: ['/a/abcdefgh/g'], maxBytes: 16 }), null);
  assert.equal(rewrite('ab', { replace: ['/ab/'] }), null);
});

test('streams with ineligible headers disconnect after Gecko starts the stream', () => {
  let started = false;
  let disconnected = false;
  const stream = { disconnect() { assert.ok(started); disconnected = true; } };
  const context = vm.createContext({ browser: { webRequest: { filterResponseData: () => stream,
    onHeadersReceived: { addListener() {} } } }, URL, setTimeout: () => 0, clearTimeout() {} });
  vm.runInContext(readFileSync(new URL('response-filtering.js', assets), 'utf8'), context);
  const responses = vm.runInContext('MidoriResponses', context);
  const details = { requestId: '1', method: 'GET', type: 'script', url: 'https://example.org/', statusCode: 200 };
  responses.updateHosts(['example.org']);
  responses.track(details, { response: { replace: ['/ad//'] } }, () => true);
  responses.receiveHeaders({ ...details, responseHeaders: [{ name: 'Content-Type', value: 'image/png' }] });
  assert.equal(disconnected, false);
  started = true;
  stream.onstart();
  assert.equal(disconnected, true);
});

test('document streams attach after the headers and send transformed bytes to Gecko', () => {
  const writes = [];
  let closed = false;
  const stream = { write: body => writes.push(decoder.decode(body)), close() { closed = true; } };
  const finished = encoder.encode('<p>Artículo</p>').buffer;
  const context = vm.createContext({ browser: { runtime: { getURL: url => url },
    webRequest: { filterResponseData: () => stream } }, ArrayBuffer,
    Worker: class {
      postMessage(message) {
        if (message.prepareHtml) {
          this.onmessage({ data: 'ready' });
          this.onmessage({ data: 'html-ready' });
        } else this.onmessage({ data: finished });
      }
    },
    setTimeout: () => 0, clearTimeout() {} });
  vm.runInContext(readFileSync(new URL('response-filtering.js', assets), 'utf8'), context);
  const responses = vm.runInContext('MidoriResponses', context);
  const details = { requestId: '1', method: 'GET', type: 'main_frame', statusCode: 200, url: 'https://example.org/' };
  responses.track(details, { response: { html: ['script#ad'] } }, () => true);
  assert.equal(stream.onstart, undefined);
  responses.receiveHeaders({ ...details, responseHeaders: [{ name: 'Content-Type', value: 'text/html; charset=utf-8' }] });
  stream.onstart();
  stream.ondata({ data: encoder.encode('<script id=ad></script><p>Artículo</p>').buffer });
  stream.onstop();
  assert.deepEqual(writes, ['<p>Artículo</p>']);
  assert.equal(closed, true);
});
