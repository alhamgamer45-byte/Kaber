export interface ProviderCfg { name: 'anthropic' | 'gemini'; key: string; model: string; models: string[]; }
export interface Config {
  /** Configured providers in priority order. providers[0] is the primary (and equals provider/aiKey/model). */
  providers: ProviderCfg[];
  provider: 'anthropic' | 'gemini'; aiKey: string; model: string; appToken: string;
  searchProvider: 'tavily' | 'brave' | 'google'; searchKey: string;
  port: number; host: string; ratePerMinute: number; trustProxy: boolean;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): Config {
  const need = (k: string) => {
    const v = env[k]?.trim();
    if (!v) throw new Error(`Missing environment variable ${k}`);
    return v;
  };
  const appToken = need('APP_TOKEN');
  if (appToken.length < 16) throw new Error('APP_TOKEN must be at least 16 characters');
  // Claude is primary; Gemini is used when it is the only key, or when asked for.
  const provider = env.AI_PROVIDER === 'gemini' || (!env.AI_PROVIDER && !env.ANTHROPIC_API_KEY?.trim() && env.GEMINI_API_KEY?.trim())
    ? 'gemini' : 'anthropic';
  const searchKey = env.SEARCH_API_KEY?.trim() ?? '';
  // Without a separate search key, Gemini can search with Google using its own key.
  const searchProvider = provider === 'gemini' && (env.SEARCH_PROVIDER === 'google' || !searchKey)
    ? 'google' : env.SEARCH_PROVIDER === 'brave' ? 'brave' : 'tavily';
  const list = (v: string | undefined, d: string) => [...new Set([d, ...(v?.split(',').map((x) => x.trim()).filter(Boolean) ?? [])])];
  const all: ProviderCfg[] = [];
  const claudeKey = env.ANTHROPIC_API_KEY?.trim();
  const geminiKey = env.GEMINI_API_KEY?.trim();
  const claudeModel = env.ANTHROPIC_MODEL?.trim() || '';
  const geminiModel = env.GEMINI_MODEL?.trim() || 'gemini-3.8-flash';
  if (claudeKey && claudeModel) all.push({ name: 'anthropic', key: claudeKey, model: claudeModel, models: list(env.ANTHROPIC_MODELS, claudeModel) });
  if (geminiKey) all.push({ name: 'gemini', key: geminiKey, model: geminiModel, models: list(env.GEMINI_MODELS, geminiModel) });
  // The primary goes first; the other configured provider is the fallback.
  all.sort((a, b) => Number(b.name === provider) - Number(a.name === provider));
  return {
    providers: all,
    provider,
    aiKey: need(provider === 'gemini' ? 'GEMINI_API_KEY' : 'ANTHROPIC_API_KEY'),
    model: provider === 'gemini' ? env.GEMINI_MODEL?.trim() || 'gemini-3.8-flash' : need('ANTHROPIC_MODEL'),
    appToken,
    searchProvider,
    searchKey,
    port: Number(env.BACKEND_PORT) || Number(env.PORT) || 8787,
    host: env.HOST || '0.0.0.0',
    ratePerMinute: Number(env.RATE_LIMIT_PER_MINUTE) || 30,
    trustProxy: env.TRUST_PROXY === 'true',
  };
}
