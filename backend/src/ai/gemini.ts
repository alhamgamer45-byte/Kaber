import { randomUUID } from 'node:crypto';
import type { Config } from '../config/config.ts';
import { ApiError, fetchJson, type Fetch } from '../services/http.ts';
import type { Hit } from '../research/search.ts';
import type { ClaudeRequest } from './claude.ts';

// The app speaks one message format; this file translates it to and from Gemini.
const LOCAL_ID = 'local-';

async function generate(config: Config, f: Fetch, body: unknown): Promise<any> {
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(config.model)}:generateContent`;
  const res = await fetchJson(f, 'The AI service', url, {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-goog-api-key': config.aiKey },
    body: JSON.stringify(body),
  }, 90_000);
  const candidate = res?.candidates?.[0];
  if (!candidate) throw new ApiError(502, 'The AI sent an empty response.');
  return candidate;
}

export function toContents(messages: any[]) {
  const names = new Map<string, string>();
  return messages.map((m) => {
    if (typeof m.content === 'string') return { role: m.role === 'assistant' ? 'model' : 'user', parts: [{ text: m.content }] };
    const parts = m.content.flatMap((b: any) => {
      const signature = b.signature && b.type !== 'thinking' ? { thoughtSignature: b.signature } : {};
      if (b.type === 'text') return [{ text: b.text, ...signature }];
      if ((b.type === 'image' || b.type === 'document') && b.source?.type === 'base64') {
        return [{ inlineData: { mimeType: b.source.media_type, data: b.source.data } }];
      }
      if (b.type === 'tool_use') {
        names.set(b.id, b.name);
        const id = String(b.id).startsWith(LOCAL_ID) ? {} : { id: b.id };
        return [{ functionCall: { ...id, name: b.name, args: b.input ?? {} }, ...signature }];
      }
      if (b.type === 'tool_result') {
        const id = String(b.tool_use_id).startsWith(LOCAL_ID) ? {} : { id: b.tool_use_id };
        const response = b.is_error ? { error: b.content } : { result: b.content };
        return [{ functionResponse: { ...id, name: names.get(b.tool_use_id) ?? 'unknown', response } }];
      }
      return [];
    });
    return { role: m.role === 'assistant' ? 'model' : 'user', parts };
  });
}

const declaration = (t: any) => ({
  name: t.name,
  description: t.description,
  // Gemini rejects an object schema with no properties.
  ...(Object.keys(t.input_schema.properties).length ? { parameters: t.input_schema } : {}),
});

export async function callGemini(config: Config, f: Fetch, req: ClaudeRequest) {
  const candidate = await generate(config, f, {
    systemInstruction: { parts: [{ text: req.system }] },
    contents: toContents(req.messages as any[]),
    ...(req.tools ? { tools: [{ functionDeclarations: req.tools.map(declaration) }] } : {}),
    // Thinking tokens count towards this limit, so leave headroom.
    generationConfig: { maxOutputTokens: Math.max((req.maxTokens ?? 2048) * 4, 8192) },
  });
  const content = (candidate.content?.parts ?? []).flatMap((p: any) => {
    const signature = p.thoughtSignature ? { signature: p.thoughtSignature } : {};
    if (p.functionCall) {
      return [{ type: 'tool_use', id: p.functionCall.id ?? LOCAL_ID + randomUUID(), name: p.functionCall.name, input: p.functionCall.args ?? {}, ...signature }];
    }
    if (typeof p.text === 'string' && !p.thought) return [{ type: 'text', text: p.text, ...signature }];
    return [];
  });
  if (!content.length) throw new ApiError(502, 'The AI sent an empty response.');
  return { content, stop_reason: candidate.finishReason === 'MAX_TOKENS' ? 'max_tokens' : 'end_turn' };
}

/** Web search through Google grounding. Only pages Google actually returned become sources. */
export async function googleSearch(config: Config, f: Fetch, query: string): Promise<Hit[]> {
  let candidate: any;
  try {
    candidate = await generate(config, f, {
      contents: [{ role: 'user', parts: [{ text: `Search the web and report the facts, with dates, about: ${query}` }] }],
      tools: [{ google_search: {} }],
    });
  } catch (e) {
    if (!(e instanceof ApiError)) throw e;
    throw new ApiError(e.status, `Google Search failed. Your Gemini plan may not include it; add a Tavily SEARCH_API_KEY instead. (${e.message})`);
  }
  const meta = candidate.groundingMetadata ?? {};
  const supports: any[] = meta.groundingSupports ?? [];
  return (meta.groundingChunks ?? []).flatMap((chunk: any, i: number) => {
    const url = chunk?.web?.uri;
    const content = supports.filter((s) => s.groundingChunkIndices?.includes(i)).map((s) => s.segment?.text).join(' ').slice(0, 1500);
    if (typeof url !== 'string' || !url.startsWith('https://') || !content) return [];
    return [{ title: String(chunk.web.title ?? url), url, content, date: null }];
  });
}
