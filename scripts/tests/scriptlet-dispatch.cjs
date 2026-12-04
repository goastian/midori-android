const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const directory = path.join(__dirname, '../../app/src/main/assets/adblock/content');
const context = vm.createContext({
  URL,
  browser: {runtime: {getURL: value => value}},
  fetch: async () => ({json: async () => ({})}),
});
vm.runInContext(fs.readFileSync(path.join(directory, 'scriptlet-runtime.js'), 'utf8'), context);
vm.runInContext(fs.readFileSync(path.join(directory, 'scriptlet-background.js'), 'utf8'), context);
const catalogue = {entries: {probe: {engine: 'ubo', world: 'MAIN', dependencies: [],
  code: 'function record(value) { globalThis.received.push(value); }'}}};
const rule = (value, included = ['news.example'], extra = {}) => ({id: 'probe', args: [value], included,
  excluded: [], tracker: false, exception: false, ublock: true, ...extra});
const rules = [rule('article'), rule('cancelled'), rule('cancelled', undefined, {exception: true}),
  rule('entity', ['news.*']), rule('regex', ['/\\bnews\\.example$/']), rule('tracker', undefined, {tracker: true}),
  rule('excluded', undefined, {excluded: ['private.news.example']}),
  rule('quote"slash\\ </script> \u2028 ñ'),
  rule('', ['blocked.news.example'], {id: null, args: [], exception: true}),
  ...Array.from({length: 2000}, (_, index) => rule('unrelated', [`foreign-${index}.invalid`]))];
const base = {level: 'TRACKERS_AND_ADS', siteLevels: {}, documentExceptions: [], rules};
function execute(host, changes = {}) {
  const policy = {...base, ...changes};
  const code = context.MidoriScriptlets.build(policy, catalogue, ['example', 'invalid', 'co.uk'], 'MAIN');
  const page = vm.createContext({URL, location: new URL(`https://${host}/article`), document: {referrer: ''}, received: []});
  vm.runInContext('window = globalThis; window.top = window; window.parent = window;', page);
  vm.runInContext(code, page);
  return Array.from(page.received);
}
const expected = ['regex', 'article', 'tracker', 'excluded', 'quote"slash\\ </script> \u2028 ñ', 'entity'];
assert.deepEqual(execute('news.example'), expected);
assert.deepEqual(execute('news.example.evil'), []);
assert.deepEqual(execute('foreign.invalid'), []);
assert.deepEqual(execute('news.example', {level: 'OFF'}), []);
assert.deepEqual(execute('news.example', {level: 'TRACKERS'}), ['tracker']);
assert.deepEqual(execute('news.example', {siteLevels: {'news.example': 'OFF'}}), []);
assert.deepEqual(execute('private.news.example'), expected.filter(value => value !== 'excluded'));
assert.deepEqual(execute('blocked.news.example'), []);
assert.deepEqual(execute('news.example', {documentExceptions: [{pattern: '||news.example^', included: [], excluded: [], tracker: false}]}), []);
assert.equal(context.MidoriScriptlets.build(base, catalogue, [], 'ISOLATED'), '');
process.stdout.write('PASS: generated scriptlets preserve host, entity, regex, exclusions, exceptions, protection levels, escaping and world selection\n');
