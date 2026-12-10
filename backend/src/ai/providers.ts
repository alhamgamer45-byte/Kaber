import type { Config } from '../config/config.ts';
import { ApiError, type Fetch } from '../services/http.ts';
import { callClaude, type ClaudeRequest } from './claude.ts';

export interface Completion {
  body: any;
  provider: string;
  model: string;
  /** Set when the first choice failed and another provider answered. */
  fallbackFrom?: string;
}

export interface Choice { provider?: string; model?: string; }

/** Most recent fallback, so the app can show it honestly in its status screen. */
export const lastFallback: { at: number; from: string; to: string; reason: string } | { at: 0 } = { at: 0 };
const record = (from: string, to: string, reason: string) => Object.assign(lastFallback, { at: Date.now(), from, to, reason });

/**
 * Tries the chosen provider, then the others. Never silent: the result says who answered and who failed.
 * A model is accepted only if it is in that provider's allowlist (<NAME>_MODELS).
 */
export async function complete(config: Config, f: Fetch, req: ClaudeRequest, choice: Choice = {}): Promise<Completion> {
  const list = config.providers.length ? config.providers : [{ name: config.provider, key: config.aiKey, model: config.model, models: [config.model] }];
  if (choice.provider && !list.some((p) => p.name === choice.provider)) throw new ApiError(400, `Provider '${choice.provider}' is not configured on the server.`);
  if (choice.model && choice.provider) {
    const p = list.find((x) => x.name === choice.provider)!;
    if (!p.models.includes(choice.model)) throw new ApiError(400, `Model '${choice.model}' is not enabled for ${p.name}.`);
  }
  const ordered = choice.provider ? [...list.filter((p) => p.name === choice.provider), ...list.filter((p) => p.name !== choice.provider)] : list;
  const failures: string[] = [];
  let last: ApiError | undefined;
  for (const [i, p] of ordered.entries()) {
    const model = i === 0 && choice.provider === p.name && choice.model ? choice.model : p.model;
    try {
      const body = await callClaude({ ...config, provider: p.name, aiKey: p.key, model }, f, req);
      if (i > 0) record(ordered[0].name, p.name, failures[0] ?? 'unavailable');
      return { body, provider: p.name, model, ...(i > 0 ? { fallbackFrom: ordered[0].name } : {}) };
    } catch (e) {
      if (!(e instanceof ApiError)) throw e;
      failures.push(`${p.name}: ${e.message}`);
      last = e;
    }
  }
  if (ordered.length === 1 && last) throw last;
  throw new ApiError(502, `No AI provider could answer. ${failures.join(' ')}`);
}

/** What the app may show: names and models, never keys. */
export function describeProviders(config: Config) {
  return config.providers.map((p, i) => ({ name: p.name, model: p.model, models: p.models, primary: i === 0 }));
}
