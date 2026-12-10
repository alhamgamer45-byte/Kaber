export class ApiError extends Error {
  status: number;
  constructor(status: number, message: string) { super(message); this.status = status; }
}

export type Fetch = typeof fetch;

/** Upstream call with a timeout. Upstream error bodies are never forwarded or logged. */
export async function fetchJson(f: Fetch, name: string, url: string, init: RequestInit = {}, timeoutMs = 45_000): Promise<any> {
  let res: Response;
  try {
    res = await f(url, { ...init, signal: AbortSignal.timeout(timeoutMs) });
  } catch (e) {
    const timedOut = e instanceof Error && e.name === 'TimeoutError';
    throw new ApiError(timedOut ? 504 : 502, timedOut ? `${name} timed out.` : `${name} is unreachable.`);
  }
  if (!res.ok) {
    const why = res.status === 429 ? 'is rate limited or out of quota. Try again later'
      : res.status === 401 || res.status === 403 ? `rejected the server's API key (${res.status})`
      : res.status === 404 ? 'does not know that model. Check the model ID (404)'
      : `returned an error (${res.status})`;
    throw new ApiError(res.status === 429 ? 429 : 502, `${name} ${why}.`);
  }
  try { return await res.json(); } catch { throw new ApiError(502, `${name} sent an unreadable response.`); }
}
