// Builds app/src/main/assets/providers.json, the catalog behind "add provider" in Digit.
//
// Source: the model catalog shipped with the DeepSeek Harness (pi-ai). Endpoints, context windows, output caps, vision and
// thinking levels come from there; display names, key hints and the OpenAI/Anthropic endpoint choices are curated below.
//
//   node tools/gen-provider-catalog.mjs "<path to pi-ai>/dist/providers/data"
import fs from 'node:fs';
import path from 'node:path';

const dataDir = process.argv[2];
if (!dataDir || !fs.existsSync(dataDir)) {
  console.error('Uso: node tools/gen-provider-catalog.mjs <pasta dist/providers/data do pi-ai>');
  process.exit(1);
}

const OA = 'OPENAI_COMPATIBLE';
const AN = 'ANTHROPIC';

// pi: id in the pi-ai catalog (omit for providers it does not describe). max: how many models to keep.
const curated = [
  { id: 'deepseek', pi: 'deepseek', name: 'DeepSeek', kind: OA, baseUrl: 'https://api.deepseek.com/v1', keyHint: 'platform.deepseek.com → API keys' },
  { id: 'openai', pi: 'openai', prefer: 'mini', name: 'OpenAI', kind: OA, baseUrl: 'https://api.openai.com/v1', keyHint: 'platform.openai.com → API keys', note: 'Modelos que só existem na API Responses não funcionam aqui.' },
  { id: 'anthropic', pi: 'anthropic', name: 'Anthropic (Claude)', kind: AN, baseUrl: 'https://api.anthropic.com', keyHint: 'console.anthropic.com → API keys' },
  { id: 'google', pi: 'google', name: 'Google Gemini', kind: OA, baseUrl: 'https://generativelanguage.googleapis.com/v1beta/openai', keyHint: 'aistudio.google.com → API key (AIza… ou AQ.…)' },
  { id: 'groq', pi: 'groq', name: 'Groq', kind: OA, baseUrl: 'https://api.groq.com/openai/v1', keyHint: 'console.groq.com → API keys' },
  { id: 'xai', pi: 'xai', name: 'xAI (Grok)', kind: OA, baseUrl: 'https://api.x.ai/v1', keyHint: 'console.x.ai → API keys' },
  { id: 'mistral', pi: 'mistral', name: 'Mistral', kind: OA, baseUrl: 'https://api.mistral.ai/v1', keyHint: 'console.mistral.ai → API keys' },
  { id: 'openrouter', pi: 'openrouter', name: 'OpenRouter', kind: OA, baseUrl: 'https://openrouter.ai/api/v1', keyHint: 'openrouter.ai → Keys', max: 40, headers: { 'X-Title': 'Digit' } },
  { id: 'together', pi: 'together', name: 'Together AI', kind: OA, baseUrl: 'https://api.together.ai/v1', keyHint: 'api.together.ai → Settings → API keys' },
  { id: 'fireworks', pi: 'fireworks', name: 'Fireworks AI', kind: OA, baseUrl: 'https://api.fireworks.ai/inference/v1', keyHint: 'fireworks.ai → API Keys' },
  { id: 'cerebras', pi: 'cerebras', name: 'Cerebras', kind: OA, baseUrl: 'https://api.cerebras.ai/v1', keyHint: 'cloud.cerebras.ai → API Keys' },
  { id: 'nvidia', pi: 'nvidia', name: 'NVIDIA NIM', kind: OA, baseUrl: 'https://integrate.api.nvidia.com/v1', keyHint: 'build.nvidia.com → Get API Key' },
  { id: 'huggingface', pi: 'huggingface', name: 'Hugging Face', kind: OA, baseUrl: 'https://router.huggingface.co/v1', keyHint: 'huggingface.co/settings/tokens (Inference Providers)' },
  { id: 'moonshotai', pi: 'moonshotai', name: 'Moonshot (Kimi)', kind: OA, baseUrl: 'https://api.moonshot.ai/v1', keyHint: 'platform.moonshot.ai → API Keys' },
  { id: 'moonshotai-cn', pi: 'moonshotai-cn', name: 'Moonshot (Kimi, China)', kind: OA, baseUrl: 'https://api.moonshot.cn/v1', keyHint: 'platform.moonshot.cn → API Keys' },
  { id: 'kimi-coding', pi: 'kimi-coding', name: 'Kimi Coding', kind: AN, baseUrl: 'https://api.kimi.com/coding', keyHint: 'Chave do plano Kimi Coding' },
  { id: 'zai', pi: 'zai', name: 'Z.AI (GLM, plano Coding)', kind: OA, baseUrl: 'https://api.z.ai/api/coding/paas/v4', keyHint: 'z.ai → API Keys' },
  { id: 'zai-coding-cn', pi: 'zai-coding-cn', name: 'Zhipu BigModel (GLM, China)', kind: OA, baseUrl: 'https://open.bigmodel.cn/api/coding/paas/v4', keyHint: 'open.bigmodel.cn → API Keys' },
  { id: 'minimax', pi: 'minimax', name: 'MiniMax', kind: AN, baseUrl: 'https://api.minimax.io/anthropic', keyHint: 'platform.minimax.io → API Keys' },
  { id: 'minimax-cn', pi: 'minimax-cn', name: 'MiniMax (China)', kind: AN, baseUrl: 'https://api.minimaxi.com/anthropic', keyHint: 'platform.minimaxi.com → API Keys' },
  { id: 'qwen-token-plan', pi: 'qwen-token-plan', name: 'Qwen (Alibaba Token Plan)', kind: OA, baseUrl: 'https://token-plan.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1', keyHint: 'Chave do Token Plan (Alibaba Cloud Model Studio)' },
  { id: 'qwen-token-plan-cn', pi: 'qwen-token-plan-cn', name: 'Qwen (Token Plan, China)', kind: OA, baseUrl: 'https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1', keyHint: 'Chave do Token Plan (China)' },
  { id: 'xiaomi', pi: 'xiaomi', name: 'Xiaomi MiMo', kind: OA, baseUrl: 'https://api.xiaomimimo.com/v1', keyHint: 'platform.xiaomimimo.com → API Keys' },
  { id: 'ant-ling', pi: 'ant-ling', name: 'Ant Ling', kind: OA, baseUrl: 'https://api.ant-ling.com/v1', keyHint: 'Chave da Ant Group (Ling)' },
  { id: 'baseten', pi: 'baseten', name: 'Baseten', kind: OA, baseUrl: 'https://inference.baseten.co/v1', keyHint: 'baseten.co → API keys' },
  { id: 'opencode', pi: 'opencode', name: 'OpenCode Zen', kind: OA, baseUrl: 'https://opencode.ai/zen/v1', keyHint: 'opencode.ai/zen → API key' },
  { id: 'vercel-ai-gateway', pi: 'vercel-ai-gateway', name: 'Vercel AI Gateway', kind: AN, baseUrl: 'https://ai-gateway.vercel.sh', keyHint: 'vercel.com → AI Gateway → API Keys', max: 30 },
  { id: 'cloudflare-workers-ai', pi: 'cloudflare-workers-ai', name: 'Cloudflare Workers AI', kind: OA, baseUrl: 'https://api.cloudflare.com/client/v4/accounts/SEU_ACCOUNT_ID/ai/v1', keyHint: 'Troque SEU_ACCOUNT_ID na URL. Token em dash.cloudflare.com › Perfil › API Tokens (Workers AI)' },
  // Not in pi-ai.
  { id: 'github-models', name: 'GitHub Models', kind: OA, baseUrl: 'https://models.github.ai/inference', keyHint: 'Token GitHub com escopo models:read', defaultModel: 'openai/gpt-4.1-mini', vision: true },
  { id: 'dashscope', name: 'Qwen (DashScope, API aberta)', kind: OA, baseUrl: 'https://dashscope-intl.aliyuncs.com/compatible-mode/v1', keyHint: 'modelstudio.console.alibabacloud.com → API Key', thinkingFormat: 'qwen',
    models: [{ id: 'qwen-plus', name: 'Qwen Plus', contextWindow: 1000000, maxTokens: 32768, vision: false, reasoning: true, levels: ['off', 'high'] }, { id: 'qwen3-max', name: 'Qwen3 Max', contextWindow: 262144, maxTokens: 32768, vision: false, reasoning: false, levels: [] }, { id: 'qwen-vl-max', name: 'Qwen VL Max', contextWindow: 131072, maxTokens: 8192, vision: true, reasoning: false, levels: [] }] },
  { id: 'ollama', name: 'Ollama / LM Studio (rede local)', kind: OA, baseUrl: 'http://192.168.0.10:11434/v1', keyHint: 'Normalmente sem chave. Use o IP do computador na rede', defaultModel: 'qwen2.5:7b', vision: false },
  { id: 'custom', name: 'Personalizado (compatível OpenAI)', kind: OA, baseUrl: 'https://', keyHint: 'Chave do seu provedor', defaultModel: '', vision: false },
  { id: 'custom-anthropic', name: 'Personalizado (compatível Anthropic)', kind: AN, baseUrl: 'https://', keyHint: 'Chave do seu provedor', defaultModel: '', vision: false },
];

function loadModels(piId, max, prefer) {
  const file = path.join(dataDir, `${piId}.json`);
  if (!fs.existsSync(file)) return [];
  const raw = JSON.parse(fs.readFileSync(file, 'utf8'));
  const seen = new Set();
  const out = [];
  // Models that are not general chat agents (research, live audio, image, computer-use...) make poor defaults and clutter the list.
  const skip = /deep-research|embed|tts|image|audio|live|computer-use|robotics|moderation|guard|whisper|transcribe|realtime|search-preview/i;
  for (const byApi of Object.values(raw)) {
    for (const m of Object.values(byApi)) {
      if (m.type !== 'chat' || seen.has(m.id) || skip.test(m.id)) continue;
      seen.add(m.id);
      out.push(m);
    }
  }
  // A fast, cheap model first: an agent takes many small steps, so speed and cost matter more than depth.
  const preferred = prefer ? new RegExp(prefer, 'i') : /(flash|mini|haiku|instant|small|lite)/i;
  const i = out.findIndex((m) => preferred.test(m.id));
  if (i > 0) out.unshift(...out.splice(i, 1));
  return out.slice(0, max);
}

function levelsOf(m) {
  if (!m.reasoning) return [];
  const map = m.thinkingLevelMap ?? {};
  const levels = [];
  if (map.off !== null) levels.push('off');
  for (const l of ['minimal', 'low', 'medium', 'high', 'xhigh', 'max']) if (map[l] !== null) levels.push(l);
  // Without an explicit map every named level is accepted, except the ones only a few models have.
  return map && Object.keys(map).length ? levels : ['off', 'minimal', 'low', 'medium', 'high'];
}

const providers = curated.map((c) => {
  const piModels = c.pi ? loadModels(c.pi, c.max ?? 16, c.prefer) : [];
  const models = c.models ?? piModels.map((m) => ({
    id: m.id, name: m.name ?? m.id, contextWindow: m.contextWindow ?? 0, maxTokens: m.maxTokens ?? 0,
    vision: (m.input ?? []).includes('image'), reasoning: !!m.reasoning, levels: levelsOf(m),
  }));
  const compat = piModels[0]?.compat ?? {};
  const first = models[0];
  return {
    id: c.id, name: c.name, kind: c.kind, baseUrl: c.baseUrl, keyHint: c.keyHint,
    ...(c.note ? { note: c.note } : {}),
    defaultModel: c.defaultModel ?? first?.id ?? '',
    vision: c.vision ?? first?.vision ?? false,
    thinkingFormat: c.thinkingFormat ?? compat.thinkingFormat ?? '',
    maxTokensField: compat.maxTokensField ?? '',
    systemRole: compat.supportsDeveloperRole === false ? 'system' : (compat.supportsDeveloperRole ? 'developer' : 'system'),
    replayReasoning: !!compat.requiresReasoningContentOnAssistantMessages,
    ...(c.headers ? { headers: c.headers } : {}),
    models,
  };
});

const out = path.resolve('app/src/main/assets/providers.json');
fs.mkdirSync(path.dirname(out), { recursive: true });
fs.writeFileSync(out, JSON.stringify({ version: 1, providers }, null, 1));
console.log(`${providers.length} provedores, ${providers.reduce((n, p) => n + p.models.length, 0)} modelos -> ${out}`);

