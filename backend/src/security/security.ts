import { createHash, timingSafeEqual } from 'node:crypto';
import type { IncomingMessage } from 'node:http';
import { ApiError } from '../services/http.ts';

const digest = (s: string) => createHash('sha256').update(s).digest();

export function checkAuth(header: string | undefined, token: string) {
  const given = header?.startsWith('Bearer ') ? header.slice(7) : '';
  if (!timingSafeEqual(digest(given), digest(token))) throw new ApiError(401, 'The app token is missing or wrong.');
}

export function rateLimiter(perMinute: number, now: () => number = Date.now) {
  const seen = new Map<string, { start: number; count: number }>();
  return (key: string) => {
    const t = now();
    if (seen.size > 10_000) seen.clear();
    const w = seen.get(key);
    if (!w || t - w.start >= 60_000) { seen.set(key, { start: t, count: 1 }); return; }
    if (++w.count > perMinute) throw new ApiError(429, 'Too many requests. Wait a minute.');
  };
}

export function clientKey(req: IncomingMessage, trustProxy: boolean): string {
  const forwarded = req.headers['x-forwarded-for'];
  if (trustProxy && typeof forwarded === 'string') return forwarded.split(',').at(-1)!.trim();
  return req.socket.remoteAddress ?? 'unknown';
}

export async function readJson(req: IncomingMessage, limit = 400_000): Promise<unknown> {
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > limit) throw new ApiError(413, 'Request is too large.');
    chunks.push(chunk);
  }
  try { return JSON.parse(Buffer.concat(chunks).toString('utf8')); }
  catch { throw new ApiError(400, 'Body must be valid JSON.'); }
}
