import type { Config } from '../config/config.ts';
import { ApiError, fetchJson, type Fetch } from '../services/http.ts';
import { callGemini } from './gemini.ts';

export interface ClaudeRequest { system: string; messages: unknown[]; tools?: unknown[]; maxTokens?: number; }

export async function callClaude(config: Config, f: Fetch, req: ClaudeRequest): Promise<any> {
  if (config.provider === 'gemini') return callGemini(config, f, req);
  const body = await fetchJson(f, 'The AI service', 'https://api.anthropic.com/v1/messages', {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-api-key': config.aiKey, 'anthropic-version': '2023-06-01' },
    body: JSON.stringify({
      model: config.model, max_tokens: req.maxTokens ?? 2048, system: req.system,
      messages: req.messages, ...(req.tools ? { tools: req.tools } : {}),
    }),
  }, 90_000);
  if (!Array.isArray(body?.content) || body.content.length === 0) throw new ApiError(502, 'The AI sent an empty response.');
  return body;
}

export const textOf = (body: any): string =>
  body.content.filter((b: any) => b.type === 'text').map((b: any) => b.text).join('\n').trim();
