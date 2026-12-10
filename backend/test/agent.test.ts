import assert from 'node:assert/strict';
import { test } from 'node:test';
import { toContents } from '../src/ai/gemini.ts';
import { complete, lastFallback } from '../src/ai/providers.ts';
import { TOOLS } from '../src/ai/tools.ts';
import { loadConfig } from '../src/config/config.ts';
import { analyze, briefing, study, summarizeNotifications, validateQuiz } from '../src/services/features.ts';

const env = { ANTHROPIC_API_KEY: 'ck', ANTHROPIC_MODEL: 'claude-x', ANTHROPIC_MODELS: 'claude-y', GEMINI_API_KEY: 'gk', GEMINI_MODEL: 'gem-x', APP_TOKEN: 'test-token-0123456789', SEARCH_API_KEY: 's' };
const config = loadConfig(env);
const json = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status });
const claude = (text: string) => json({ content: [{ type: 'text', text }], stop_reason: 'end_turn' });
const gemini = (text: string) => json({ candidates: [{ content: { parts: [{ text }] }, finishReason: 'STOP' }] });

interface Call { url: string; body: any }
function world(handlers: Partial<Record<'claude' | 'gemini' | 'search' | 'weather', (c: Call) => Response>>) {
  const calls: Call[] = [];
  const f = (async (u: any, init: any) => {
    const url = String(u);
    const call = { url, body: init?.body ? JSON.parse(init.body) : undefined };
    calls.push(call);
    const key = url.includes('anthropic') ? 'claude' : url.includes('generativelanguage') ? 'gemini' : url.includes('tavily') ? 'search' : 'weather';
    const h = handlers[key];
    if (!h) throw new Error(`unexpected call to ${url}`);
    return h(call);
  }) as typeof fetch;
  return { f, calls };
}
const req = { system: 's', messages: [{ role: 'user', content: 'hi' }] };

test('providers are ordered with Claude primary and Gemini as fallback', () => {
  assert.deepEqual(config.providers.map((p) => p.name), ['anthropic', 'gemini']);
  assert.deepEqual(config.providers[0].models, ['claude-x', 'claude-y']);
  assert.deepEqual(loadConfig({ ...env, AI_PROVIDER: 'gemini' }).providers.map((p) => p.name), ['gemini', 'anthropic']);
  assert.equal(loadConfig({ ...env, GEMINI_API_KEY: '' }).providers.length, 1);
});

test('fallback is used and reported, never silent', async () => {
  const w = world({ claude: () => json({}, 500), gemini: () => gemini('from gemini') });
  const r = await complete(config, w.f, req);
  assert.equal(r.provider, 'gemini');
  assert.equal(r.fallbackFrom, 'anthropic');
  assert.equal((lastFallback as any).from, 'anthropic');
  assert.equal(w.calls.length, 2);
});

test('no fallback when the first provider works; both failing is explained', async () => {
  const ok = world({ claude: () => claude('hi'), gemini: () => { throw new Error('must not be called'); } });
  const r = await complete(config, ok.f, req);
  assert.equal(r.fallbackFrom, undefined);
  assert.equal(r.provider, 'anthropic');
  const bad = world({ claude: () => json({}, 401), gemini: () => json({}, 429) });
  await assert.rejects(() => complete(config, bad.f, req), (e: any) => e.status === 502 && /anthropic/.test(e.message) && /gemini/.test(e.message));
});

test('model and provider choices are limited to what the server enables', async () => {
  const w = world({ claude: () => claude('ok'), gemini: () => gemini('ok') });
  const picked = await complete(config, w.f, req, { provider: 'anthropic', model: 'claude-y' });
  assert.equal(picked.model, 'claude-y');
  assert.equal(w.calls[0].body.model, 'claude-y');
  await assert.rejects(() => complete(config, w.f, req, { provider: 'anthropic', model: 'evil-model' }), (e: any) => e.status === 400);
  await assert.rejects(() => complete(config, w.f, req, { provider: 'openai' }), (e: any) => e.status === 400);
  const g = await complete(config, w.f, req, { provider: 'gemini' });
  assert.equal(g.provider, 'gemini');
});

const png = Buffer.from('fake image bytes').toString('base64');

test('analyze validates the shared file', async () => {
  const w = world({ claude: () => claude('x') });
  const bad = (file: any, status: number) => assert.rejects(() => analyze(config, w.f, { file }), (e: any) => e.status === status);
  await bad({ mime: 'application/zip', data: png }, 400);
  await bad({ mime: 'image/png', data: '***' }, 400);
  await bad({ mime: 'image/png', data: '' }, 413);
  await bad({ mime: 'image/png', data: 'A'.repeat(7_000_001) }, 413);
  await bad(undefined, 400);
  assert.equal(w.calls.length, 0);
});

test('analyze sends images and PDFs as proper blocks and returns the answer', async () => {
  const w = world({ claude: () => claude('It is a receipt.') });
  const r = await analyze(config, w.f, { file: { mime: 'image/png', data: png }, mode: 'extract', question: 'what is this?' });
  assert.equal(r.text, 'It is a receipt.');
  const block = w.calls[0].body.messages[0].content[0];
  assert.deepEqual([block.type, block.source.media_type], ['image', 'image/png']);
  await analyze(config, w.f, { file: { mime: 'application/pdf', data: png } });
  assert.equal(w.calls[1].body.messages[0].content[0].type, 'document');
});

test('gemini receives shared files as inline data', () => {
  const parts = toContents([{ role: 'user', content: [{ type: 'image', source: { type: 'base64', media_type: 'image/png', data: png } }, { type: 'text', text: 'hi' }] }])[0].parts;
  assert.deepEqual(parts[0], { inlineData: { mimeType: 'image/png', data: png } });
});

test('briefing keeps phone data exactly and reports what is unavailable', async () => {
  const w = world({
    weather: (c) => c.url.includes('geocoding') ? json({}) : json({}),
    search: () => json({ results: [{ title: 'Chip news', url: 'https://t.example/a', content: 'A new chip launched', published_date: '2026-12-09' }] }),
    claude: () => claude('- A new chip launched [1] [7]'),
  });
  const b = await briefing(config, w.f, { place: 'Nowhere', events: [{ title: 'Standup', start: '10:00' }], reminders: [{ text: 'Pay rent', at: '18:00' }], tasks: ['Finish report'] });
  assert.match(b.text, /Standup at 10:00/);
  assert.match(b.text, /Pay rent/);
  assert.match(b.text, /Finish report/);
  assert.ok(b.unavailable.some((u) => u.startsWith('weather')));
  assert.equal(b.weather, null);
  assert.equal(b.news!.sources[0].url, 'https://t.example/a');
  assert.ok(!b.news!.text.includes('[7]'));
});

test('briefing never invents a calendar and survives a search outage', async () => {
  const w = world({ search: () => json({}, 500) });
  const b = await briefing(config, w.f, {});
  assert.match(b.text, /no events were provided/);
  assert.equal(b.news, null);
  assert.ok(b.unavailable.some((u) => u.startsWith('news')));
  assert.ok(b.unavailable.some((u) => u.startsWith('weather')));
});

test('quiz validation drops broken questions instead of repairing them', () => {
  const q = validateQuiz({ questions: [
    { question: 'ok?', options: ['a', 'b', 'c', 'd'], answer: 2, explanation: 'e' },
    { question: 'bad index', options: ['a', 'b', 'c', 'd'], answer: 9 },
    { question: 'dupes', options: ['a', 'A', 'c', 'd'], answer: 0 },
    { question: '', options: ['a', 'b', 'c'], answer: 0 },
  ] });
  assert.equal(q.length, 1);
  assert.equal(q[0].answer, 2);
});

test('study quiz returns only valid questions and fails honestly on garbage', async () => {
  const good = JSON.stringify({ questions: [
    { question: 'Q1', options: ['1', '2', '3', '4'], answer: 1, explanation: 'x' },
    { question: 'Q2', options: ['1', '2', '3', '4'], answer: 7 },
  ] });
  const w = world({ claude: () => claude('```json\n' + good + '\n```') });
  const r: any = await study(config, w.f, { mode: 'quiz', topic: 'Photosynthesis', count: 2 });
  assert.equal(r.questions.length, 1);
  assert.equal(r.requested, 2);
  const junk = world({ claude: () => claude('I cannot do that') });
  await assert.rejects(() => study(config, junk.f, { mode: 'quiz', topic: 'x' }), (e: any) => e.status === 502);
  assert.equal(junk.calls.length, 2); // one retry
  await assert.rejects(() => study(config, junk.f, { mode: 'nope', topic: 'x' }), (e: any) => e.status === 400);
  await assert.rejects(() => study(config, junk.f, { mode: 'quiz' }), (e: any) => e.status === 400);
});

test('study explain, plan and revise parse their shapes; PDFs go as documents', async () => {
  const w = world({ claude: (c) => claude(JSON.stringify(
    c.body.system.includes('Task: explain') ? { spoken: 'Plants make food.', steps: [{ title: 'Light', body: 'Sunlight is absorbed.' }], summary: 's' }
      : c.body.system.includes('Task: plan') ? { days: [{ day: 1, focus: 'Basics', tasks: ['Read ch1'], minutes: 45 }, { day: 2, focus: 'x', tasks: [] }] }
      : { summary: 's', keyPoints: ['k'], flashcards: [{ front: 'f', back: 'b' }, { front: '', back: 'b' }] })) });
  const e: any = await study(config, w.f, { mode: 'explain', topic: 'photosynthesis' });
  assert.equal(e.steps[0].title, 'Light');
  assert.equal(e.spoken, 'Plants make food.');
  const p: any = await study(config, w.f, { mode: 'plan', topic: 'exam', days: 2 });
  assert.equal(p.days.length, 1);
  const r: any = await study(config, w.f, { mode: 'revise', file: { mime: 'application/pdf', data: png } });
  assert.equal(r.flashcards.length, 1);
  assert.equal(w.calls[2].body.messages[0].content[0].type, 'document');
});

test('notification summaries never receive codes or bank messages', async () => {
  const w = world({ claude: () => claude('{"summary":"Ali asked about lunch.","tasks":["Reply to Ali"]}') });
  const r = await summarizeNotifications(config, w.f, { items: [
    { app: 'Chat', title: 'Ali', text: 'lunch today?' },
    { app: 'SMS', title: 'Bank', text: 'Your OTP is 482913' },
    { app: 'SMS', title: 'Bank', text: 'Rs 500 debited from A/c 1234' },
  ] });
  assert.equal(r.used, 1);
  assert.equal(r.dropped, 2);
  assert.deepEqual(r.tasks, ['Reply to Ali']);
  const sent = JSON.stringify(w.calls[0].body);
  assert.ok(!sent.includes('482913') && !sent.includes('debited'));
  await assert.rejects(() => summarizeNotifications(config, w.f, { items: [{ app: 'SMS', title: 'x', text: 'OTP 123456' }] }), (e: any) => e.status === 400);
});

test('the AI is offered mission and routine tools', () => {
  const names = TOOLS.map((t) => t.name);
  assert.ok(['create_mission','get_mission_status','pause_mission','resume_mission','cancel_mission','retry_mission_step','save_memory','search_memory','update_memory','delete_memory','list_memories','create_routine','edit_routine','run_routine','pause_routine','delete_routine','list_routines'].every((n) => names.includes(n)));
});
