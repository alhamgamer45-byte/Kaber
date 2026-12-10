import { createServer } from 'node:http';
import { chat } from '../ai/assistant.ts';
import type { Config } from '../config/config.ts';
import { research } from '../research/research.ts';
import { checkAuth, clientKey, rateLimiter, readJson } from '../security/security.ts';
import { ApiError, type Fetch } from '../services/http.ts';
import { statusChecker } from '../services/status.ts';
import { weather } from '../services/weather.ts';
import { analyze, briefing, study, summarizeNotifications } from '../services/features.ts';
import { describeProviders, lastFallback } from '../ai/providers.ts';

export function createApp(config: Config, f: Fetch = fetch, log: (line: string) => void = console.log) {
  const limit = rateLimiter(config.ratePerMinute);
  const status_ = statusChecker(config, f);
  return createServer(async (req, res) => {
    const started = Date.now();
    const url = new URL(req.url ?? '/', 'http://local');
    let status = 200;
    let payload: unknown;
    try {
      if (req.method === 'GET' && url.pathname === '/api/health') {
        payload = { ok: true };
      } else {
        limit(clientKey(req, config.trustProxy));
        checkAuth(req.headers.authorization, config.appToken);
        if (req.method === 'POST' && url.pathname === '/api/assistant/chat') payload = await chat(config, f, await readJson(req));
        else if (req.method === 'GET' && url.pathname === '/api/status') payload = await status_(url.searchParams.get('fresh') === '1');
        else if (req.method === 'POST' && url.pathname === '/api/research') payload = await research(config, f, await readJson(req));
        else if (req.method === 'GET' && url.pathname === '/api/weather') payload = await weather(f, url.searchParams.get('place')?.trim() ?? '');
        else if (req.method === 'POST' && url.pathname === '/api/analyze') payload = await analyze(config, f, await readJson(req, 9_500_000));
        else if (req.method === 'POST' && url.pathname === '/api/study') payload = await study(config, f, await readJson(req, 9_500_000));
        else if (req.method === 'POST' && url.pathname === '/api/briefing') payload = await briefing(config, f, await readJson(req));
        else if (req.method === 'POST' && url.pathname === '/api/notifications/summarize') payload = await summarizeNotifications(config, f, await readJson(req));
        else if (req.method === 'GET' && url.pathname === '/api/providers') payload = { providers: describeProviders(config), lastFallback: lastFallback.at ? lastFallback : null };
        else throw new ApiError(404, 'Not found.');
      }
    } catch (e) {
      status = e instanceof ApiError ? e.status : 500;
      payload = { error: e instanceof ApiError ? e.message : 'The server hit an unexpected error.' };
    }
    res.writeHead(status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
    res.end(JSON.stringify(payload));
    // Path, status and duration only: no bodies, queries or headers.
    log(`${req.method} ${url.pathname} ${status} ${Date.now() - started}ms`);
  });
}
