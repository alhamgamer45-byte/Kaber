import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import type { AddressInfo } from 'node:net';
import { chat } from '../src/ai/assistant.ts';
import { loadConfig } from '../src/config/config.ts';
import { search } from '../src/research/search.ts';
import { createApp } from '../src/routes/app.ts';
import { formatReport } from '../src/research/research.ts';
import { rateLimiter } from '../src/security/security.ts';

const token = 'test-token-0123456789';
const config = loadConfig({ ANTHROPIC_API_KEY: 'k', ANTHROPIC_MODEL: 'm', APP_TOKEN: token, SEARCH_API_KEY: 's', RATE_LIMIT_PER_MINUTE: '1000' });
const reply = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status });
const claude = (text: string) => reply({ content: [{ type: 'text', text }], stop_reason: 'end_turn' });

let upstream: (url: string, init?: any) => Promise<Response>;
const logs: string[] = [];
const server = createApp(config, ((u: any, i: any) => upstream(String(u), i)) as typeof fetch, (l) => logs.push(l));
let base = '';
before(async () => { await new Promise<void>((r) => server.listen(0, r)); base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`; });
after(() => { server.close(); });

const post = (path: string, body: unknown, auth = token) =>
  fetch(base + path, { method: 'POST', headers: { authorization: `Bearer ${auth}` }, body: typeof body === 'string' ? body : JSON.stringify(body) });

test('health needs no token', async () => assert.equal((await fetch(`${base}/api/health`)).status, 200));

test('rejects a wrong token', async () => assert.equal((await post('/api/assistant/chat', {}, 'nope')).status, 401));

test('validates chat input', async () => {
  assert.equal((await post('/api/assistant/chat', 'not json')).status, 400);
  assert.equal((await post('/api/assistant/chat', { messages: [{ role: 'system', content: 'x' }] })).status, 400);
  assert.equal((await post('/api/assistant/chat', { messages: [{ role: 'user', content: [{ type: 'image' }] }] })).status, 400);
});

test('chat sends the tool registry and returns content, without logging the text', async () => {
  let sent: any;
  upstream = async (_u, i) => { sent = JSON.parse(i.body); return claude('Hello'); };
  const res = await post('/api/assistant/chat', { messages: [{ role: 'user', content: 'private words' }], memories: ['language: Hinglish'] });
  assert.equal(res.status, 200);
  assert.equal(((await res.json()) as any).content[0].text, 'Hello');
  assert.equal(sent.model, 'm');
  assert.ok(sent.tools.some((t: any) => t.name === 'open_app'));
  assert.ok(sent.system.includes('Hinglish'));
  assert.ok(!logs.join('\n').includes('private words'));
});

test('upstream failures become readable errors', async () => {
  const body = { messages: [{ role: 'user', content: 'hi' }] };
  upstream = async () => reply({ error: 'secret detail' }, 500);
  let res = await post('/api/assistant/chat', body);
  assert.equal(res.status, 502);
  assert.ok(!(await res.text()).includes('secret detail'));
  upstream = async () => { throw Object.assign(new Error(), { name: 'TimeoutError' }); };
  assert.equal((await post('/api/assistant/chat', body)).status, 504);
  upstream = async () => reply({ content: [] });
  assert.equal((await post('/api/assistant/chat', body)).status, 502);
});

test('research returns only real sources', async () => {
  upstream = async (u) => u.includes('tavily')
    ? reply({ results: [{ title: 'A', url: 'https://a.example', content: 'fact' }, { title: 'bad', url: 'file:///etc', content: 'x' }] })
    : claude('{"overview":"Seen [1] and invented [7] https://fake.example","findings":["f [1, 9]"]}');
  const res = (await (await post('/api/research', { topic: 'AI', mode: 'quick' })).json()) as any;
  assert.deepEqual(res.sources.map((s: any) => s.url), ['https://a.example']);
  assert.equal(res.overview, 'Seen [1] and invented');
  assert.deepEqual(res.findings, ['f [1]']);
});

test('search outage is reported', async () => {
  upstream = async () => reply({}, 500);
  assert.equal((await post('/api/research', { topic: 'AI', mode: 'quick' })).status, 502);
});

test('report formatting tolerates missing fields', () => {
  const r = formatReport('t', {}, []);
  assert.deepEqual([r.overview, r.findings, r.sources], ['', [], []]);
});

test('rate limit resets each minute', () => {
  let t = 0;
  const limit = rateLimiter(2, () => t);
  limit('a'); limit('a');
  assert.throws(() => limit('a'));
  t = 60_000;
  limit('a');
});

test('short app tokens are refused', () => assert.throws(() => loadConfig({ APP_TOKEN: 'short' })));

const gconfig = loadConfig({ GEMINI_API_KEY: 'g', APP_TOKEN: token });

test('a Gemini key alone selects Gemini and Google search', () => {
  assert.deepEqual([gconfig.provider, gconfig.model, gconfig.searchProvider], ['gemini', 'gemini-3.8-flash', 'google']);
});

test('Gemini tool calls round-trip with id and thought signature', async () => {
  const sent: any[] = [];
  const f = (async (url: any, init: any) => {
    assert.ok(!String(url).includes('key='));
    assert.equal(init.headers['x-goog-api-key'], 'g');
    sent.push(JSON.parse(init.body));
    return reply({ candidates: [{ finishReason: 'STOP', content: { parts: [
      { text: 'hidden', thought: true },
      { functionCall: { id: 'c1', name: 'toggle_flashlight', args: { state: 'on' } }, thoughtSignature: 'sig' },
    ] } }] });
  }) as typeof fetch;
  const first = await chat(gconfig, f, { messages: [{ role: 'user', content: 'torch on' }] });
  assert.deepEqual(first.content.map((b: any) => [b.type, b.name]), [['tool_use', 'toggle_flashlight']]);
  await chat(gconfig, f, { messages: [
    { role: 'user', content: 'torch on' },
    { role: 'assistant', content: first.content },
    { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'c1', content: 'Flashlight is on.', is_error: false }] },
  ] });
  const [, model, result] = sent[1].contents;
  assert.equal(model.parts[0].thoughtSignature, 'sig');
  assert.deepEqual(result.parts[0].functionResponse, { id: 'c1', name: 'toggle_flashlight', response: { result: 'Flashlight is on.' } });
  const decl = sent[0].tools[0].functionDeclarations.find((d: any) => d.name === 'get_battery_status');
  assert.equal(decl.parameters, undefined);
});

test('Google search keeps only grounded web sources', async () => {
  const f = (async () => reply({ candidates: [{ groundingMetadata: {
    groundingChunks: [{ web: { uri: 'https://a.example', title: 'A' } }, { web: { uri: 'https://b.example', title: 'B' } }],
    groundingSupports: [{ segment: { text: 'fact one' }, groundingChunkIndices: [0] }],
  } }] })) as typeof fetch;
  const hits = await search(gconfig, f, 'x', 5);
  assert.deepEqual(hits.map((h) => [h.url, h.content]), [['https://a.example', 'fact one']]);
});

test('status verifies the AI with a real call and needs the token', async () => {
  assert.equal((await fetch(`${base}/api/status`)).status, 401);
  const get = async () => (await (await fetch(`${base}/api/status?fresh=1`, { headers: { authorization: `Bearer ${token}` } })).json()) as any;
  upstream = async () => reply({}, 401);
  let s = await get();
  assert.equal(s.ai.ok, false);
  assert.match(s.ai.message, /API key/);
  upstream = async () => claude('ok');
  s = await get();
  assert.deepEqual([s.ai.ok, s.research.configured, s.provider], [true, true, 'anthropic']);
});

test('Claude is preferred when both keys exist', () => {
  const c = loadConfig({ APP_TOKEN: token, ANTHROPIC_API_KEY: 'a', ANTHROPIC_MODEL: 'm', GEMINI_API_KEY: 'g', BACKEND_PORT: '9000' });
  assert.deepEqual([c.provider, c.port], ['anthropic', 9000]);
});
