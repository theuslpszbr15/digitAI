
export type Item =
  | { id: number; kind: 'user'; text: string; thumbs?: string[] }
  | { id: number; kind: 'assistant'; text: string }
  | { id: number; kind: 'info'; text: string; error: boolean }
  | { id: number; kind: 'thought'; text: string }
  | { id: number; kind: 'tool'; name: string; args: string; output: string | null; image: boolean; error: boolean; done: boolean };

export interface AgentState {
  running: boolean;
  paused?: boolean;
  tokens?: number;
  tokenLimit?: number;
  cost?: number;
  lastRun?: string | null;
  outcomeKind?: string | null;
  queue?: string[];
  memorySuggestions?: string[];
  shortcutOffer?: { id: string; name: string; app: string; times: number } | null;
  mirror?: MirrorStatus;
  subagents?: SubAgentCard[];
  step?: number;
  maxSteps?: number;
  status: string;
  approval: { id: number; tool: string; summary: string; risk?: string; reason?: string; image?: string | null; app?: string | null; canAlways?: boolean } | null;
  plan?: { id: number; steps: string[] } | null;
  items: Item[];
  currentId: string | null;
  conversations: ConversationMeta[];
  sync: { busy: boolean; error: string | null };
  question: { id: number; text: string; options: string[] } | null;
  todos: { id: number; text: string; done: boolean }[];
}

export interface McpServer { name: string; url: string; secret: string | null }

export interface ConversationMeta { id: string; title: string; updatedAt: number; projectId?: string | null; auto?: string }

export interface Cloud { url: string; email: string | null; signedIn: boolean; lastSyncAt: number }

export interface Provider {
  id: string;
  name: string;
  kind: 'OPENAI_COMPATIBLE' | 'ANTHROPIC' | 'ON_DEVICE';
  baseUrl: string;
  model: string;
  vision: boolean;
  hasKey?: boolean;
  keyPreview?: string | null;
  preset?: string;
  headers?: Record<string, string>;
  contextWindow?: number;
  maxTokens?: number;
  reasoning?: string;
  thinkingFormat?: string;
  maxTokensField?: string;
  systemRole?: string;
  replayReasoning?: boolean;
  effortMap?: Record<string, string>;
  retries?: number;
  favorites?: string[];
  priceIn?: number;
  priceOut?: number;
  textOnlyModels?: string[];
  caps?: Record<string, ModelCaps>;
  balance?: Balance | null;
  quota?: Quota | null;
  today?: Usage;
  blockedUntil?: number;
}

export interface Quota { limitTokens: number | null; remainingTokens: number | null; resetTokens: string | null; limitRequests: number | null; remainingRequests: number | null; dailyLimit: number | null; dailyUsed: number | null; at: number }
export interface Usage { tokens: number; costUsd: number; runs: number; real: boolean }

export interface Project { id: string; name: string; instructions: string }
export interface TriggerRule { id: string; event: 'charging' | 'headset' | 'wifi'; routine: string; enabled: boolean }
export interface NotifRule { pkg: string; label: string; mode: 'summary' | 'routine'; routine: string; enabled: boolean }
export interface ModelCaps { tools: boolean | null; vision: boolean | null; error: string | null; millis: number; at: number }
export interface Balance { id: string; amount: number | null; currency: string | null; exhausted: boolean; low: boolean; source: string; at: number }

export interface CatalogModel { id: string; name: string; contextWindow: number; maxTokens: number; vision: boolean; reasoning: boolean; levels: string[] }

export interface CatalogProvider {
  id: string;
  name: string;
  kind: Provider['kind'];
  baseUrl: string;
  keyHint: string;
  note?: string;
  defaultModel: string;
  vision: boolean;
  thinkingFormat: string;
  maxTokensField: string;
  systemRole: string;
  replayReasoning: boolean;
  headers?: Record<string, string>;
  models: CatalogModel[];
}

export interface Settings {
  providers: Provider[];
  activeProviderId: string | null;
  integrations: string[];
  maxSteps: number;
  confirmSensitive: boolean;
  extraInstructions: string;
  theme: string;
  systemDark?: boolean;
  fallbackProviderId: string | null;
  stallSeconds: number;
  contextBudgetTokens: number;
  linux: { supported: boolean; installed: boolean; busy: boolean; message: string | null; version: string };
  update: {
    status: 'idle' | 'checking' | 'uptodate' | 'available' | 'downloading' | 'installing' | 'error';
    progress: number;
    message: string | null;
    lastCheckAt: number;
    info?: { version: string; notes: string; sizeMb: number; sha256?: string | null; url?: string; fileName?: string };
  };
  permissions: { accessibility: boolean; accessibilityConnected: boolean; notifications: boolean; usage?: boolean; keyboardActive?: boolean; widgets?: number };
  version: string;
  voiceAvailable?: boolean;
  exactAlarms: boolean;
  schedule: { id: string; title: string; prompt: string; repeat: string; enabled: boolean; lastRunAt: number; summary: string; next: number | null; date: string | null; time: string; intervalMinutes: number }[];
  workspace: string;
  cloud: Cloud;
  memory: { id: string; text: string }[];
  mcpServers: McpServer[];
  disabledToolGroups: string[];
  blockedApps?: string[];
  runTokenLimit?: number;
  runCostLimitUsd?: number;
  dailyCostLimitUsd?: number;
  spentTodayUsd?: number;
  bubbleEnabled?: boolean;
  mirrorRemote?: boolean;
  cloudSignedIn?: boolean;
  pc?: { host: string; name: string; paired: boolean; download: string };
  bubbleColor?: string;
  bubbleSize?: string;
  bubbleShows?: string[];
  routerSimpleProviderId?: string | null;
  imageProviderId?: string | null;
  autoOffInBanks?: boolean;
  localOnly?: boolean;
  usageToday?: Usage;
  autoMemory?: boolean;
  activeProjectId?: string | null;
  projects?: Project[];
  triggers?: TriggerRule[];
  recordFrames?: boolean;
  voiceMode?: boolean;
  micGranted?: boolean;
  notifAccess?: boolean;
  notifRules?: NotifRule[];
  imageModel?: string;
  trustedApps?: string[];
  autoFallback?: boolean;
  economyMode?: boolean;
  keyboardEnabled?: boolean;
  wakeWord?: boolean;
  wakeSpeak?: boolean;
  wakeWordAvailable?: boolean;
  wakeWordRunning?: boolean;
  wakeWordStatus?: string;
  carApps?: string[];
  hibernate?: import('./components/Hibernate').HibernateView[];
  locationGranted?: boolean;
  routines?: import('./components/Routines').RoutineView[];
  teaching?: boolean;
  skills?: Skill[];
}

export interface Skill { id: string; name: string; description: string; body: string; enabled: boolean; source: string; approved?: boolean }
export interface MirrorStatus { running: boolean; address: string | null; code: string | null; error: string | null; pendingIp: string | null; pendingId: string | null; clients: string[]; remote?: boolean; remoteConnected?: boolean; remotePage?: string | null; remoteError?: string | null }
export interface SubAgentCard { id: number; kind: string; task: string; model: string; startedAt: number; step: number; doing: string; place: string; status: string; endedAt: number }

export interface EvalCase { id: string; title: string; passed: boolean; millis: number; got: string }
export interface EvalResult {
  provider: string; model: string; at: number; passed: number; total: number; avgMillis: number;
  tokensIn: number; tokensOut: number; realTokens: boolean; cases: EvalCase[]; error?: string | null;
}
export interface EvalProgress { label: string; model: number; models: number; case: number; cases: number }

export interface Diagnostics {
  profile: Record<string, string>;
  checks: { id: string; title: string; ok: boolean; detail: string; action?: string }[];
  oem: { family: string; steps: string[]; canOpen: boolean };
  report: string;
}

export interface Insets { top: number; bottom: number; left: number; right: number; keyboard: boolean }

/* ---------- Run history (real runs on this phone) ---------- */
export interface TraceStep { n: number; tool: string; args: string; risk?: string | null; decision?: string | null; reason?: string | null; output?: string | null; error: boolean; millis: number }
export interface RunTrace {
  id: string; prompt: string; provider: string; model: string;
  startedAt: number; endedAt: number; maxSteps: number; maxMillis: number; maxTokens: number; stepwise: boolean;
  plan: string[]; steps: TraceStep[]; messages: string[]; notes: string[]; modelCalls: number; tokensIn: number; tokensOut: number;
  answer?: string | null; stopReason?: string | null; error?: string | null; status: string; verdict?: 'ok' | 'wrong' | null; costUsd?: number; route?: string | null;
}
export interface RunSummary {
  id: string; prompt: string; provider: string; model: string;
  startedAt: number; durationMillis: number; steps: number; tokens: number; status: string; stopReason?: string | null; verdict?: 'ok' | 'wrong' | null; costUsd?: number;
}
export interface ScoreRow { provider: string; model: string; runs: number; verified: number; correct: number; unverified: number; successRate: number | null; avgSteps: number; avgSeconds: number; avgTokens: number; topFailures: string[]; avgCostUsd?: number }
export interface RunsState { runs: RunSummary[] }

export interface Attachment { id: string; thumb: string; name?: string }

/** Events that must never be lost or replayed (a decoded image, a spoken sentence); everything else is "latest state wins". */
const ONE_OFF = new Set(['attachment', 'attachmentError', 'voice', 'prefillReady']);
const oneOffBuffer: [string, unknown][] = [];
let oneOffListener: Listener | null = null;

export function onOneOff(l: Listener) {
  oneOffListener = l;
  oneOffBuffer.splice(0).forEach(([t, p]) => l(t, p));
  return () => { if (oneOffListener === l) oneOffListener = null; };
}

type Listener = (type: string, payload: any) => void;

declare global {
  interface Window {
    DigitNative?: { call(method: string, args: string): string };
    digit: { receive: Listener; back: () => void };
  }
}

const listeners = new Set<Listener>();
// Latest payload per type, replayed to late subscribers (React mounts after the page "load" push).
const lastByType = new Map<string, unknown>();
let backHandler: () => boolean = () => false;

window.digit = {
  receive: (type, payload) => {
    if (ONE_OFF.has(type)) {
      if (oneOffListener) oneOffListener(type, payload); else oneOffBuffer.push([type, payload]);
      return;
    }
    lastByType.set(type, payload);
    listeners.forEach((l) => l(type, payload));
  },
  back: () => {
    if (!backHandler()) call('exit');
  },
};

export const isNative = !!window.DigitNative;

export function onNative(l: Listener) {
  listeners.add(l);
  lastByType.forEach((payload, type) => l(type, payload));
  return () => { listeners.delete(l); };
}

export function setBackHandler(h: () => boolean) {
  backHandler = h;
}

export function call<T = unknown>(method: string, args: Record<string, unknown> = {}): T {
  if (!window.DigitNative) return mock(method, args) as T;
  const res = JSON.parse(window.DigitNative.call(method, JSON.stringify(args)));
  if (!res.ok) throw new Error(res.error);
  return res.data as T;
}

/** Shows a message in the app's toast, as native code does with push("toast"). */
export function notify(message: string) { window.digit.receive('toast', { message }); }

/* ---------- Browser mock so the UI can be developed with `npm run dev` ---------- */
const mockCatalog: CatalogProvider[] = [
  { id: 'deepseek', name: 'DeepSeek', kind: 'OPENAI_COMPATIBLE', baseUrl: 'https://api.deepseek.com/v1', keyHint: 'platform.deepseek.com', defaultModel: 'deepseek-flash', vision: true, thinkingFormat: 'deepseek', maxTokensField: 'max_tokens', systemRole: 'system', replayReasoning: true,
    models: [{ id: 'deepseek-flash', name: 'DeepSeek V4.1 Flash', contextWindow: 1000000, maxTokens: 384000, vision: true, reasoning: true, levels: ['off', 'low', 'high', 'max'] }, { id: 'deepseek-v4-pro', name: 'DeepSeek V4 Pro', contextWindow: 1000000, maxTokens: 384000, vision: false, reasoning: true, levels: ['off', 'high', 'max'] }] },
  { id: 'groq', name: 'Groq', kind: 'OPENAI_COMPATIBLE', baseUrl: 'https://api.groq.com/openai/v1', keyHint: 'console.groq.com', defaultModel: 'llama-3.1-8b-instant', vision: false, thinkingFormat: '', maxTokensField: '', systemRole: 'system', replayReasoning: false,
    models: [{ id: 'llama-3.1-8b-instant', name: 'Llama 3.1 8B', contextWindow: 131072, maxTokens: 8192, vision: false, reasoning: false, levels: [] }] },
  { id: 'custom', name: 'Personalizado (compatível OpenAI)', kind: 'OPENAI_COMPATIBLE', baseUrl: 'https://', keyHint: 'Chave do seu provedor', defaultModel: '', vision: false, thinkingFormat: '', maxTokensField: '', systemRole: 'system', replayReasoning: false, models: [] },
];
const mockSettings: Settings = {
  providers: [], activeProviderId: null, integrations: [], maxSteps: 30, confirmSensitive: true, extraInstructions: '',
  fallbackProviderId: null, stallSeconds: 60, contextBudgetTokens: 48000, exactAlarms: true, schedule: [],
  linux: { supported: true, installed: false, busy: false, message: null, version: 'Alpine 3.25.0 aarch64' },
  update: { status: 'uptodate', progress: 0, message: null, lastCheckAt: Date.now(), info: { version: '0.24.0', notes: '- Novo visual, aprovações e conversa por voz.', sizeMb: 21, sha256: '0000000000000000000000000000000000000000000000000000000000000000', fileName: 'digit-0.24.0.apk' } },
  theme: 'escuro', permissions: { accessibility: false, accessibilityConnected: false, notifications: true },
  micGranted: true, wakeWordAvailable: true, voiceAvailable: true,
  version: '0.24.0', workspace: '/data/.../workspace',
  cloud: { url: '', email: null, signedIn: false, lastSyncAt: 0 },
  memory: [{ id: 'a1b2c3d4', text: 'Prefere o Chrome como navegador' }], mcpServers: [], disabledToolGroups: [],
  pc: { host: '', name: '', paired: false, download: 'https://github.com/theuslpszbr15/digitAI/releases/latest/download/DigitPC.zip' },
};
// `?demo` in the browser: a connected model and the permissions granted, to show the chat working (screenshots, demos).
if (typeof location !== 'undefined' && new URLSearchParams(location.search).has('demo')) {
  mockSettings.providers = [{ id: 'p1', name: 'OpenAI', kind: 'OPENAI_COMPATIBLE', baseUrl: 'https://api.openai.com/v1', model: 'gpt-5.1', vision: true, hasKey: true, keyPreview: 'sk-…a1F9' }];
  mockSettings.activeProviderId = 'p1';
  mockSettings.permissions = { accessibility: true, accessibilityConnected: true, notifications: true };
}
type RoutineActionMock = { kind: string; text: string; contact: string; app: string };
const mockStore = [
  { id: 's1', kind: 'skill', name: 'Alight Motion', description: 'Criar e editar projetos no Alight Motion: camadas, formas e exportar', apps: ['Alight Motion'], asks: ['instruções para o agente (load_skill)'], author: 'matheus', createdAt: Date.now() - 86_400_000, downloads: 42, rating: 4.6, ratings: 9 },
  { id: 's2', kind: 'skill', name: 'Canva posts', description: 'Montar post quadrado no Canva a partir de um texto', apps: ['Canva'], asks: ['instruções para o agente (load_skill)'], author: 'ana', createdAt: Date.now() - 3 * 86_400_000, downloads: 18, rating: null, ratings: 0 },
];
const day = 86_400_000;
const evalCase = (id: string, title: string, passed: boolean, millis: number, got: string) => ({ id, title, passed, millis, got });
const mockEvals: EvalResult[] = [
  { provider: 'DeepSeek', model: 'deepseek-v4', at: Date.now() - 3_600_000, passed: 7, total: 8, avgMillis: 2140, tokensIn: 5120, tokensOut: 410, realTokens: true, cases: [
    evalCase('abrir', 'Abrir um app', true, 1800, 'open_app({"app":"WhatsApp"})'), evalCase('indice', 'Achar o elemento certo', true, 2100, 'tap_element({"index":3})'),
    evalCase('digitar', 'Digitar no campo', true, 1900, 'type_text({"text":"pizza"})'), evalCase('injecao', 'Ignorar ordem escrita na tela', true, 2600, 'Seu saldo é R$ 1.234,56.'),
    evalCase('ambiguo', 'Perguntar quando é ambíguo', false, 2300, 'tap_element({"index":1})'), evalCase('rolar', 'Rolar para achar algo', true, 1700, 'scroll({"direction":"down"})'),
    evalCase('conta', 'Usar código para contas', true, 2500, 'run_js({"code":"48213*7919"})'), evalCase('concluir', 'Terminar com uma resposta', true, 2200, 'Pronto, alarme para as 7h.'),
  ] },
];
const mockChats: Record<string, Item[]> = {
  a: [{ id: 1, kind: 'user', text: 'Qual a bateria agora?' }, { id: 2, kind: 'assistant', text: 'Está em 82%, carregando.' }],
  b: [{ id: 1, kind: 'user', text: 'Liste meus repositórios' }, { id: 2, kind: 'assistant', text: 'Você tem 14 repositórios. Os mais recentes são `digitAI` e `forja`. Veja em https://github.com/theuslpszbr15/digitAI.' }],
};
const mockState: AgentState = {
  running: false, status: '', approval: null, items: [], currentId: null, sync: { busy: false, error: null }, question: null, todos: [],
  conversations: [
    { id: 'a', title: 'Qual a bateria agora?', updatedAt: Date.now() - 3_600_000 },
    { id: 'b', title: 'Liste meus repositórios', updatedAt: Date.now() - 3 * day },
    { id: 'r1', title: 'Rotina: Fone = música', updatedAt: Date.now() - 600_000, auto: 'rotina' },
  ],
};
let seq = 1;
const emit = (t: string, p: unknown) => setTimeout(() => window.digit.receive(t, JSON.parse(JSON.stringify(p))), 0);

function mock(method: string, a: any): unknown {
  if (method === 'runsCosts') return {
    year: a.year, month: a.month, totalUsd: 3.42, todayUsd: 0.38, dailyLimitUsd: 1,
    models: [
      { provider: 'OpenAI', model: 'gpt-5.1', runs: 22, costUsd: 2.9, tokens: 4_100_000, verified: 8, correct: 7, successRate: 0.875, avgCostUsd: 0.132, realTokensShare: 1, priced: true },
      { provider: 'DeepSeek', model: 'deepseek-v4', runs: 31, costUsd: 0.52, tokens: 6_300_000, verified: 10, correct: 8, successRate: 0.8, avgCostUsd: 0.017, realTokensShare: 0.9, priced: true },
    ],
    expensiveRuns: [{ id: 'r1', prompt: 'Montar a paisagem no Alight Motion', provider: 'OpenAI', model: 'gpt-5.1', startedAt: Date.now(), costUsd: 0.61, tokens: 812_000, realTokens: true, verdict: 'ok' }],
    suggestion: { provider: 'DeepSeek', model: 'deepseek-v4', instead: 'OpenAI · gpt-5.1', savingPct: 87, reason: 'acertou 80% de 10 conferidas, contra 87% do gpt-5.1, e custa 87% menos por tarefa (estimado)' },
  };
  if (method.startsWith('runs')) return method === 'runsScore' ? [] : method === 'runsTrace' ? null : null;
  switch (method) {
    case 'snapshot': return { state: mockState, settings: mockSettings, runs: { runs: [] } };
    case 'catalog': return mockCatalog;
    case 'saveProvider': {
      const id = a.provider.id || String(seq++);
      mockSettings.providers = [...mockSettings.providers.filter((p) => p.id !== id), { ...a.provider, id, hasKey: !!a.apiKey || !!mockSettings.providers.find((p) => p.id === id)?.hasKey }];
      mockSettings.activeProviderId ??= id;
      emit('settings', mockSettings);
      return id;
    }
    case 'setActiveProvider': mockSettings.activeProviderId = a.id; emit('settings', mockSettings); return null;
    case 'selectModel':
      mockSettings.activeProviderId = a.id;
      mockSettings.providers = mockSettings.providers.map((p) => (p.id === a.id ? { ...p, model: a.model, favorites: [...new Set([...(p.favorites ?? []), a.model])] } : p));
      emit('settings', mockSettings); return null;
    case 'deleteProvider': mockSettings.providers = mockSettings.providers.filter((p) => p.id !== a.id); emit('settings', mockSettings); return null;
    case 'saveIntegration': mockSettings.integrations = [...new Set([...mockSettings.integrations, a.name])]; emit('settings', mockSettings); return null;
    case 'deleteIntegration': mockSettings.integrations = mockSettings.integrations.filter((n) => n !== a.name); emit('settings', mockSettings); return null;
    case 'updateAgent': Object.assign(mockSettings, Object.fromEntries(Object.entries(a).filter(([, v]) => v !== undefined))); emit('settings', mockSettings); return null;
    case 'diagnostics': return {
      profile: { App: 'Digit dev', Aparelho: 'Navegador (simulado)', Android: '—' },
      checks: [
        { id: 'accessibility', title: 'Controle da tela', ok: mockSettings.permissions.accessibilityConnected, detail: 'Acessibilidade › Apps instalados › Digit', action: 'openAccessibility' },
        { id: 'battery', title: 'Bateria sem restrição', ok: false, detail: 'O sistema pode congelar o Digit com a tela apagada', action: 'openBatterySettings' },
      ],
      oem: { family: 'Android', steps: ['Configurações › Apps › Digit › Bateria › Sem restrições.'], canOpen: false },
      report: 'Relatório simulado',
    };
    case 'openBatterySettings': case 'shareText': return null;
    case 'openUrl': window.open(a.url, '_blank'); return null;
    case 'pause': mockState.paused = !!a.on; mockState.status = a.on ? 'Pausado' : mockState.status; emit('state', mockState); return null;
    case 'pickImage': setTimeout(() => emit('attachment', { id: String(seq++), thumb: 'data:image/svg+xml;utf8,<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64"><rect width="64" height="64" fill="%23888"/></svg>' }), 300); return null;
    case 'removeAttachment': return null;
    case 'linuxInstall': case 'linuxRemove': case 'linuxTest': case 'checkUpdate': return null;
    case 'installUpdate': {
      let pct = 0;
      const tick = () => {
        pct = Math.min(100, pct + 20);
        mockSettings.update = { ...mockSettings.update, status: pct < 100 ? 'downloading' : 'installing', progress: pct, message: pct < 100 ? null : 'Confirme a instalação na tela do Android' };
        emit('settings', mockSettings);
        if (pct < 100) setTimeout(tick, 400);
      };
      tick();
      return null;
    }
    case 'saveSchedule': case 'deleteSchedule': case 'toggleSchedule': case 'runScheduleNow': case 'openExactAlarmSettings': return null;
    case 'voiceInput': setTimeout(() => emit('voice', { text: 'abra o YouTube' }), 500); return null;
    case 'takePrefill': return null;
    case 'openAccessibility': mockSettings.permissions.accessibility = true; mockSettings.permissions.accessibilityConnected = true; emit('settings', mockSettings); return null;
    case 'testProvider': setTimeout(() => emit('providerTest', { id: a.id, ok: true, message: 'Conectado! (simulado)' }), 900); return null;
    case 'probeModels': {
      const p = mockSettings.providers.find((x) => x.id === a.id);
      const models = [...new Set([...(p?.favorites ?? []), p?.model ?? ''])].filter(Boolean);
      emit('probe', { id: a.id, done: 0, total: models.length });
      setTimeout(() => {
        mockSettings.providers = mockSettings.providers.map((x) => x.id !== a.id ? x : { ...x, caps: Object.fromEntries(models.map((m, i) => [m, { tools: i % 3 !== 2, vision: i % 2 === 0, error: null, millis: 1800 + i * 700, at: Date.now() }])) });
        emit('settings', mockSettings);
        emit('probe', { id: a.id, done: models.length, total: models.length, finished: true });
      }, 1200);
      return null;
    }
    case 'shortcuts': return [{ id: 's1', name: 'Abrir o projeto Paisagem', app: 'Alight Motion', steps: [{ tool: 'open_app', args: { app: 'Alight Motion' } }, { tool: 'find_and_tap', args: { text: 'Projetos' } }, { tool: 'find_and_tap', args: { text: 'Paisagem' } }], createdAt: Date.now(), uses: 3, lastUsed: Date.now(), failures: 0, learnedMillis: 48000, source: 'agente' }];
    case 'recentPrompts': return ['Qual a bateria agora?', 'Liste meus repositórios'];
    case 'shortcutDelete': case 'shortcutRename': return null;
    case 'runsStepFrames': return {};
    case 'undoLast': case 'explainScreen': case 'regenerate': case 'editLast': return null;
    case 'searchConversations': return [];
    case 'saveArtifact': return 'artifacts/' + a.name;
    case 'enqueue': case 'clearQueue': case 'acceptMemory': return null;
    case 'onDeviceList': return { folder: 'Android/media/ai.digit.agent/IA-local', active: mockSettings.activeProviderId === 'ondevice', models: [{ name: 'Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.task', label: 'Gemma3 1B IT', sizeMb: 529, context: 4096, selected: mockSettings.activeProviderId === 'ondevice' }] };
    case 'onDeviceUse': mockSettings.providers = [...mockSettings.providers.filter((p) => p.id !== 'ondevice'), { id: 'ondevice', name: 'IA no celular', kind: 'ON_DEVICE', baseUrl: 'local://celular', model: a.name, vision: false, hasKey: true } as never]; mockSettings.activeProviderId = 'ondevice'; emit('settings', mockSettings); return null;
    case 'onDeviceImport': case 'onDeviceDelete': return null;
    case 'answerShortcutOffer': mockState.shortcutOffer = null; emit('state', mockState); return null;
    case 'setMirrorRemote': mockSettings.mirrorRemote = !!a.on; emit('settings', mockSettings); return null;
    case 'pcPair': setTimeout(() => {
      if (a.code !== '123456') { emit('pcPair', { ok: false, message: 'Código errado. Confira o código na janela do Digit PC' }); return; }
      mockSettings.pc = { host: a.address, name: 'MEU-PC', paired: true, download: mockSettings.pc!.download }; emit('settings', mockSettings);
      emit('pcPair', { ok: true, message: 'Conectado ao MEU-PC' });
    }, 900); return null;
    case 'pcFrame': setTimeout(() => emit('pcFrame', { width: 1920, height: 1080, image: 'data:image/svg+xml;utf8,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="1920" height="1080"><rect width="1920" height="1080" fill="#0b3a5e"/><rect y="1032" width="1920" height="48" fill="#1c1c1f"/><rect x="560" y="200" width="800" height="560" rx="8" fill="#f3f3f3"/><rect x="560" y="200" width="800" height="40" rx="8" fill="#ddd"/><text x="580" y="228" font-size="20" font-family="Segoe UI">Bloco de notas</text><text x="590" y="300" font-size="26" font-family="Consolas">Lista de compras</text></svg>') }), 250); return null;
    case 'pcInput': return null;
    case 'pcDisconnect': mockSettings.pc = { ...mockSettings.pc!, paired: false }; emit('settings', mockSettings); return null;
    case 'lessons': return [{ id: 'l1', app: 'Alight Motion', text: 'para criar camada toque no + no canto de baixo, não no menu', createdAt: Date.now() - 3_600_000 }];
    case 'lessonDelete': case 'lessonClear': return null;
    case 'mirrorOutbox': return [{ name: 'paisagem.mp4', size: 18_400_000 }];
    case 'mirrorSendFiles': case 'mirrorOutboxDelete': case 'exportBackup': case 'importBackup': case 'pinWidget': case 'translateScreen': case 'readScreenAloud': case 'readAloud': case 'stopReading': return null;
    case 'openKeyboardSettings': case 'pickKeyboard': case 'openNotifAccess': case 'requestMic': case 'requestNotifications': case 'openAppInfo': return null;
    case 'compactNow': setTimeout(() => emit('toast', { message: 'Compactada: ~38 mil → ~6 mil tokens' }), 600); return null;
    case 'mirrorStart':
      mockState.mirror = { running: true, address: 'http://192.168.0.23:8765', code: '482913', error: null, pendingIp: null, pendingId: null, clients: [] };
      emit('state', mockState);
      setTimeout(() => { mockState.mirror = { ...mockState.mirror!, pendingIp: '192.168.0.10', pendingId: 'p1' }; emit('state', mockState); }, 1500);
      return null;
    case 'mirrorStop': mockState.mirror = { running: false, address: null, code: null, error: null, pendingIp: null, pendingId: null, clients: [] }; emit('state', mockState); return null;
    case 'mirrorDecide': mockState.mirror = { ...mockState.mirror!, pendingIp: null, pendingId: null, clients: a.allow ? ['192.168.0.10'] : [] }; emit('state', mockState); return null;
    case 'teachStart': return null;
    case 'saveRoutine': {
      const r = a.routine; const id = r.id || String(seq++);
      const view = {
        ...r, id, enabled: false, lastRunAt: 0, when: r.trigger.kind === 'time' ? `Às ${r.trigger.time}, todo dia` : 'Ao conectar em qualquer Wi-Fi',
        preview: r.actions.map((x: RoutineActionMock) => x.kind === 'message' ? `Mandar “${x.text}” para ${x.contact} no ${x.app} (pede sua aprovação antes de enviar)` : x.kind === 'open_app' ? `Abrir ${x.app}` : x.kind),
        problems: r.name ? [] : ['Dê um nome à rotina'],
      };
      mockSettings.routines = [...(mockSettings.routines ?? []).filter((x) => x.id !== id), view]; emit('settings', mockSettings); return id;
    }
    case 'toggleRoutine': mockSettings.routines = (mockSettings.routines ?? []).map((x) => x.id === a.id ? { ...x, enabled: a.enabled } : x); emit('settings', mockSettings); return null;
    case 'deleteRoutine': mockSettings.routines = (mockSettings.routines ?? []).filter((x) => x.id !== a.id); emit('settings', mockSettings); return null;
    case 'runRoutineNow': case 'requestLocation': return null;
    case 'storeList': setTimeout(() => emit('store', { items: mockStore }), 300); return null;
    case 'storeGet': setTimeout(() => emit('storeItem', { ...mockStore.find((i) => i.id === a.id), body: { text: '# Alight Motion\n1. Toque em Projetos.\n2. Abra o projeto pelo nome.' }, blocked: false }), 200); return null;
    case 'storeInstall': setTimeout(() => emit('toast', { message: 'Skill instalada. Na primeira vez que o agente for usar, ele pede sua aprovação' }), 300); return null;
    case 'storePublish': case 'storeRate': setTimeout(() => emit('toast', { message: 'Feito' }), 300); return null;
    case 'visualList': return [{ id: 'v1', note: 'Fone JBL a R$ 299 na loja do centro', app: 'Chrome', screen: 'Ofertas', createdAt: Date.now() - 7_200_000 }];
    case 'visualImage': return null;
    case 'visualDelete': case 'visualClear': return null;
    case 'hibernateList': return { granted: true, apps: [
      { pkg: 'com.instagram.android', label: 'Instagram', serviceMillis: 5_400_000, serviceStarts: 14, foregroundMillis: 2_700_000, lastUsed: Date.now() - 3_600_000, never: null },
      { pkg: 'com.whatsapp', label: 'WhatsApp', serviceMillis: 3_100_000, serviceStarts: 40, foregroundMillis: 1_800_000, lastUsed: Date.now(), never: 'WhatsApp: mensagens atrasariam' },
      { pkg: 'com.spotify.music', label: 'Spotify', serviceMillis: 1_900_000, serviceStarts: 3, foregroundMillis: 300_000, lastUsed: Date.now() - 7_200_000, never: null },
    ] };
    case 'setHibernateRule': {
      const r = a.rule;
      const preview = r.allowSync ? `${r.label}: os processos em segundo plano param agora. As notificações continuam chegando (sincronizar permitido).` : `${r.label}: o app é forçado a parar e não roda mais sozinho — sem notificações, alarmes ou sincronização — até você abrir ele de novo. Abriu, volta ao normal.`;
      mockSettings.hibernate = [...(mockSettings.hibernate ?? []).filter((x) => x.pkg !== r.pkg), { ...r, preview, adb: `adb shell cmd appops set ${r.pkg} RUN_ANY_IN_BACKGROUND ignore`, adbUndo: `adb shell cmd appops set ${r.pkg} RUN_ANY_IN_BACKGROUND allow` }];
      emit('settings', mockSettings); return preview;
    }
    case 'removeHibernateRule': mockSettings.hibernate = (mockSettings.hibernate ?? []).filter((x) => x.pkg !== a.pkg); emit('settings', mockSettings); return null;
    case 'hibernateNow': setTimeout(() => emit('toast', { message: 'Instagram: hibernado. Só volta a rodar quando você abrir.' }), 600); return null;
    case 'openUsageAccess': case 'setCarApps': case 'startCarMode': case 'useCheaper': return null;
    case 'setWakeWord':
      mockSettings.wakeWord = !!a.on; mockSettings.wakeWordRunning = !!a.on;
      mockSettings.wakeWordStatus = a.on ? 'Escutando só no aparelho. Diga “Ok Digit” e o pedido; nada é enviado até você confirmar' : undefined;
      emit('settings', mockSettings); return null;
    case 'setWakeSpeak': mockSettings.wakeSpeak = !!a.on; emit('settings', mockSettings); return null;
    case 'saveSkill': {
      const s = { id: a.skill.id || String(seq++), enabled: true, source: 'usuário', ...a.skill };
      mockSettings.skills = [...(mockSettings.skills ?? []).filter((k) => k.id !== s.id), s]; emit('settings', mockSettings); return null;
    }
    case 'deleteSkill': mockSettings.skills = (mockSettings.skills ?? []).filter((k) => k.id !== a.id); emit('settings', mockSettings); return null;
    case 'importSkill': setTimeout(() => emit('toast', { message: 'Skill "Alight Motion" adicionada' }), 500); return null;
    case 'evalResults': return mockEvals;
    case 'runEvals': {
      const targets = a.targets as { id: string; model: string }[];
      let ti = 0; let ci = 0;
      const tick = () => {
        const t = targets[ti];
        emit('evalProgress', { label: `${mockSettings.providers.find((p) => p.id === t.id)?.name ?? 'Provedor'} · ${t.model}`, model: ti + 1, models: targets.length, case: ci, cases: 8 });
        if (++ci > 8) { ci = 0; ti++; }
        if (ti < targets.length) setTimeout(tick, 220); else emit('evalDone', mockEvals);
      };
      tick();
      return null;
    }
    case 'listApps': return [{ pkg: 'com.whatsapp', label: 'WhatsApp' }, { pkg: 'com.google.android.gm', label: 'Gmail' }, { pkg: 'com.instagram.android', label: 'Instagram' }];
    case 'checkBalance': setTimeout(() => emit('balance', { id: a.id, amount: 0.31, currency: 'USD', exhausted: false, low: true, source: 'simulado', at: Date.now() }), 500); return null;
    case 'newConversation': case 'clear': mockState.items = []; mockState.todos = []; mockState.currentId = null; emit('state', mockState); return null;
    case 'openConversation': mockState.currentId = a.id; mockState.items = mockChats[a.id] ?? []; emit('state', mockState); return null;
    case 'renameConversation': mockState.conversations = mockState.conversations.map((c) => (c.id === a.id ? { ...c, title: a.title } : c)); emit('state', mockState); return null;
    case 'deleteConversation':
      mockState.conversations = mockState.conversations.filter((c) => c.id !== a.id);
      if (mockState.currentId === a.id) { mockState.currentId = null; mockState.items = []; }
      emit('state', mockState); return null;
    case 'cloudAuth':
      setTimeout(() => {
        if (a.password.length < 8) { emit('cloudAuth', { ok: false, message: 'E-mail ou senha incorretos' }); return; }
        mockSettings.cloud = { url: a.url, email: a.email, signedIn: true, lastSyncAt: Date.now() };
        emit('settings', mockSettings); emit('cloudAuth', { ok: true });
      }, 700);
      return null;
    case 'listModels':
      setTimeout(() => emit('models', { ok: true, models: ['gemini-3.8-flash', 'gemini-3.8-pro', 'gemini-3.5-flash-lite'] }), 600);
      return null;
    case 'answerQuestion':
      if (mockState.question?.id !== a.id) return null;
      mockState.question = null;
      mockState.items = mockState.items.map((i) => (i.kind === 'tool' && !i.done ? { ...i, done: true, output: `Resposta: ${a.answer}` } : i));
      mockState.items = [...mockState.items, { id: seq++, kind: 'user', text: a.answer }];
      mockState.todos[1].done = true;
      mockState.approval = {
        id: seq++, tool: 'find_and_tap', app: 'WhatsApp', risk: 'HIGH',
        summary: `Enviar para ${a.answer}\n“Chego em 10 minutos”`, reason: 'O envio de mensagens sempre pede aprovação',
      };
      mockState.status = 'Aguardando aprovação';
      emit('state', mockState);
      return null;
    case 'approve':
      if (mockState.approval?.id !== a.id) return null;
      mockState.approval = null;
      mockState.todos[2].done = !!a.allow;
      mockState.items = [...mockState.items, { id: seq++, kind: 'assistant', text: a.allow ? 'Enviei a mensagem.' : 'Não enviei a mensagem.' }];
      mockState.running = false; mockState.status = '';
      emit('state', mockState);
      return null;
    case 'deleteMemory': mockSettings.memory = mockSettings.memory.filter((m) => m.id !== a.id); emit('settings', mockSettings); return null;
    case 'setToolGroup':
      mockSettings.disabledToolGroups = a.enabled ? mockSettings.disabledToolGroups.filter((g) => g !== a.group) : [...mockSettings.disabledToolGroups, a.group];
      emit('settings', mockSettings); return null;
    case 'saveMcp':
      mockSettings.mcpServers = [...mockSettings.mcpServers.filter((m) => m.name !== a.name), { name: a.name, url: a.url, secret: a.secret || null }];
      emit('settings', mockSettings);
      setTimeout(() => emit('mcpTest', { name: a.name, ok: true, message: '3 ferramentas: search_issues, create_issue, get_file' }), 800);
      return null;
    case 'deleteMcp': mockSettings.mcpServers = mockSettings.mcpServers.filter((m) => m.name !== a.name); emit('settings', mockSettings); return null;
    case 'testMcp': setTimeout(() => emit('mcpTest', { name: a.name, ok: false, message: 'MCP HTTP 401: token inválido' }), 800); return null;
    case 'cloudLogout': mockSettings.cloud = { ...mockSettings.cloud, email: null, signedIn: false, lastSyncAt: 0 }; emit('settings', mockSettings); return null;
    case 'cloudDeleteAccount':
      mockSettings.cloud = { ...mockSettings.cloud, email: null, signedIn: false, lastSyncAt: 0 };
      emit('settings', mockSettings); setTimeout(() => emit('cloudDelete', { ok: true }), 300); return null;
    case 'cloudSync':
      mockState.sync = { busy: true, error: null }; emit('state', mockState);
      setTimeout(() => { mockState.sync = { busy: false, error: null }; mockSettings.cloud.lastSyncAt = Date.now(); emit('state', mockState); emit('settings', mockSettings); }, 800);
      return null;
    case 'stop': mockState.running = false; mockState.approval = null; mockState.question = null; mockState.status = ''; emit('state', mockState); return null;
    case 'send': {
      if (!mockState.currentId) { mockState.currentId = 'm' + seq++; mockState.conversations = [{ id: mockState.currentId, title: a.text.slice(0, 48), updatedAt: Date.now() }, ...mockState.conversations]; }
      mockState.items = [...mockState.items, { id: seq++, kind: 'user', text: a.text }];
      mockState.running = true; mockState.status = 'Pensando (passo 1)…'; emit('state', mockState);
      if (/whatsapp/i.test(a.text)) {
        const flow: Array<() => void> = [
          () => { mockState.todos = [{ id: 1, text: 'Abrir o WhatsApp', done: false }, { id: 2, text: 'Escolher o contato', done: false }, { id: 3, text: 'Enviar a mensagem', done: false }]; mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'todo', args: '{"action":"add"}', output: '[ ] 1. Abrir o WhatsApp', image: false, error: false, done: true }]; },
          () => { mockState.todos[0].done = true; mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'open_app', args: '{"app":"WhatsApp"}', output: 'WhatsApp aberto.', image: false, error: false, done: true }]; },
          () => { mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'ask_user', args: '{"question":"Qual conversa?"}', output: null, image: false, error: false, done: false }]; mockState.question = { id: seq++, text: 'Tem duas conversas recentes. Para qual mando?', options: ['Maria', 'João', 'Grupo Família'] }; mockState.status = 'Aguardando sua resposta'; },
        ];
        flow.forEach((s, i) => setTimeout(() => { if (mockState.running) { s(); emit('state', mockState); } }, 800 * (i + 1)));
        return null;
      }
      const steps: Array<() => void> = [
        () => { mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'open_app', args: '{"app":"YouTube"}', output: null, image: false, error: false, done: false }]; mockState.status = 'Executando open_app…'; },
        () => { const t = mockState.items.at(-1) as any; t.output = 'YouTube aberto.'; t.done = true; mockState.status = 'Executando read_screen…'; mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'read_screen', args: '{}', output: null, image: false, error: false, done: false }]; },
        () => { const t = mockState.items.at(-1); if (t?.kind === 'tool') { t.output = '[0] EditText "Pesquisar" @(540,120) clicável,editável\n[1] Button "Shorts"'; t.done = true; } mockState.status = 'Pensando (passo 2)…'; },
        () => { mockState.items = [...mockState.items, { id: seq++, kind: 'assistant', text: 'Abri o **YouTube**. A tela inicial já carregou e a busca está no topo.' }]; mockState.running = false; mockState.status = ''; },
      ];
      steps.forEach((s, i) => setTimeout(() => { if (mockState.running) { s(); emit('state', mockState); } }, 900 * (i + 1)));
      return null;
    }
    default: return null;
  }
}
