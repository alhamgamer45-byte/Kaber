import type { Config } from '../config/config.ts';
import { googleSearch } from '../ai/gemini.ts';
import { ApiError, fetchJson, type Fetch } from '../services/http.ts';

export interface Hit { title: string; url: string; content: string; date: string | null; }

export async function search(config: Config, f: Fetch, query: string, count: number): Promise<Hit[]> {
  if (config.searchProvider === 'google') return (await googleSearch(config, f, query)).slice(0, count);
  if (!config.searchKey) throw new ApiError(503, 'Web search is not configured on the server (SEARCH_API_KEY).');
  let rows: any[];
  if (config.searchProvider === 'brave') {
    const url = `https://api.search.brave.com/res/v1/web/search?q=${encodeURIComponent(query)}&count=${count}`;
    const body = await fetchJson(f, 'The search service', url, { headers: { accept: 'application/json', 'x-subscription-token': config.searchKey } });
    rows = (body?.web?.results ?? []).map((r: any) => ({ title: r.title, url: r.url, content: r.description, date: r.page_age ?? r.age }));
  } else {
    const body = await fetchJson(f, 'The search service', 'https://api.tavily.com/search', {
      method: 'POST',
      headers: { 'content-type': 'application/json', authorization: `Bearer ${config.searchKey}` },
      body: JSON.stringify({ query, max_results: count, search_depth: 'basic' }),
    });
    rows = (body?.results ?? []).map((r: any) => ({ title: r.title, url: r.url, content: r.content, date: r.published_date }));
  }
  return rows
    .filter((r) => typeof r.url === 'string' && /^https?:\/\//.test(r.url))
    .map((r) => ({ title: String(r.title ?? r.url).slice(0, 200), url: r.url, content: String(r.content ?? '').slice(0, 1500), date: r.date ? String(r.date) : null }));
}
