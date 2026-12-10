import { complete, describeProviders, lastFallback } from '../ai/providers.ts';
import type { Config } from '../config/config.ts';
import { ApiError, type Fetch } from './http.ts';

/** Proves the AI works by asking it something tiny. Cached so status checks stay cheap. */
export function statusChecker(config: Config, f: Fetch, now: () => number = Date.now) {
  let cached: { until: number; ai: { ok: boolean; message: string } } | undefined;
  return async (fresh: boolean) => {
    if (fresh || !cached || now() >= cached.until) {
      try {
        await complete(config, f, { system: 'Reply with: ok', messages: [{ role: 'user', content: 'ping' }], maxTokens: 64 });
        cached = { until: now() + 600_000, ai: { ok: true, message: 'The AI answered.' } };
      } catch (e) {
        cached = { until: now() + 15_000, ai: { ok: false, message: e instanceof ApiError ? e.message : 'The AI check failed.' } };
      }
    }
    return {
      ai: cached.ai,
      provider: config.provider,
      providers: describeProviders(config),
      lastFallback: lastFallback.at ? lastFallback : null,
      model: config.model,
      // Configured is not the same as tested: a search is only run when you research something.
      research: { configured: config.searchProvider === 'google' || Boolean(config.searchKey), provider: config.searchProvider },
    };
  };
}
