export type Item =
  | { id: number; kind: 'user'; text: string; images: number }
  | { id: number; kind: 'assistant'; text: string }
  | { id: number; kind: 'info'; text: string; error: boolean }
  | { id: number; kind: 'tool'; name: string; args: string; output: string | null; image: boolean; error: boolean; done: boolean };

export interface AgentState {
  running: boolean;
  canRetry?: boolean;
  status: string;
  approval: { id: number; tool: string; summary: string } | null;
  items: Item[];
  currentId: string | null;
  conversations: ConversationMeta[];
  sync: { busy: boolean; error: string | null };
  question: { id: number; text: string; options: string[] } | null;
  todos: { id: number; text: string; done: boolean }[];
}

export interface McpServer { name: string; url: string; secret: string | null }

export interface ConversationMeta { id: string; title: string; updatedAt: number }

export interface Cloud { url: string; email: string | null; signedIn: boolean; lastSyncAt: number }

export interface Provider {
  id: string;
  name: string;
  kind: 'OPENAI_COMPATIBLE' | 'ANTHROPIC';
  baseUrl: string;
  model: string;
  vision: boolean;
  hasKey?: boolean;
  keyPreview?: string | null;
}

export interface Preset extends Omit<Provider, 'id' | 'hasKey'> {
  keyHint: string;
}

export interface Settings {
  providers: Provider[];
  activeProviderId: string | null;
  integrations: string[];
  maxSteps: number;
  confirmSensitive: boolean;
  extraInstructions: string;
  theme: string;
  island?: boolean;
  systemDark?: boolean;
  presets: Preset[];
  permissions: { accessibility: boolean; accessibilityConnected: boolean; notifications: boolean };
  version: string;
  workspace: string;
  cloud: Cloud;
  memory: { id: string; text: string }[];
  mcpServers: McpServer[];
  disabledToolGroups: string[];
}

export interface Insets { top: number; bottom: number; left: number; right: number; keyboard: boolean }

export interface UpdateInfo {
  current: string;
  status: 'idle' | 'checking' | 'upToDate' | 'available' | 'downloading' | 'ready' | 'error';
  version?: string;
  tag?: string;
  notes?: string;
  percent?: number;
  message?: string;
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

/* ---------- Browser mock so the UI can be developed with `npm run dev` ---------- */
const presets: Preset[] = [
  { name: 'DeepSeek', kind: 'OPENAI_COMPATIBLE', baseUrl: 'https://api.deepseek.com/v1', model: 'deepseek-chat', vision: false, keyHint: 'platform.deepseek.com' },
  { name: 'Groq', kind: 'OPENAI_COMPATIBLE', baseUrl: 'https://api.groq.com/openai/v1', model: 'llama-3.3-70b-versatile', vision: false, keyHint: 'console.groq.com' },
  { name: 'Anthropic (Claude)', kind: 'ANTHROPIC', baseUrl: 'https://api.anthropic.com', model: 'claude-sonnet-4-5', vision: true, keyHint: 'console.anthropic.com' },
];
const mockSettings: Settings = {
  providers: [], activeProviderId: null, integrations: [], maxSteps: 30, confirmSensitive: true, extraInstructions: '',
  theme: 'escuro', presets, permissions: { accessibility: false, accessibilityConnected: false, notifications: true },
  version: 'dev', workspace: '/data/.../workspace',
  cloud: { url: '', email: null, signedIn: false, lastSyncAt: 0 },
  memory: [{ id: 'a1b2c3d4', text: 'Prefere o Chrome como navegador' }], mcpServers: [], disabledToolGroups: [],
};
const day = 86_400_000;
const mockChats: Record<string, Item[]> = {
  a: [{ id: 1, kind: 'user', text: 'Qual a bateria agora?', images: 0 }, { id: 2, kind: 'assistant', text: 'Está em 82%, carregando.' }],
  b: [{ id: 1, kind: 'user', text: 'Liste meus repositórios do GitHub', images: 0 }, { id: 2, kind: 'assistant', text: 'Você tem **14 repositórios**. Os mais recentes:\n\n1. `digitAI` — agente Android\n2. `dynamic-island-windows`\n3. `Nitro` — painel do After Effects' }],
};
const mockState: AgentState = {
  running: false, status: '', approval: null, items: [], currentId: null, sync: { busy: false, error: null }, question: null, todos: [],
  conversations: [
    { id: 'a', title: 'Qual a bateria agora?', updatedAt: Date.now() - 3_600_000 },
    { id: 'b', title: 'Liste meus repositórios do GitHub', updatedAt: Date.now() - 3 * day },
  ],
};
let seq = 1;
let mockUpdate: UpdateInfo = { current: 'dev', status: 'idle' };
const emit = (t: string, p: unknown) => setTimeout(() => window.digit.receive(t, JSON.parse(JSON.stringify(p))), 0);

function mock(method: string, a: any): unknown {
  switch (method) {
    case 'snapshot': return { state: mockState, settings: mockSettings };
    case 'saveProvider': {
      const id = a.provider.id || String(seq++);
      mockSettings.providers = [...mockSettings.providers.filter((p) => p.id !== id), { ...a.provider, id, hasKey: !!a.apiKey }];
      mockSettings.activeProviderId ??= id;
      emit('settings', mockSettings);
      return id;
    }
    case 'setActiveProvider': mockSettings.activeProviderId = a.id; emit('settings', mockSettings); return null;
    case 'deleteProvider': mockSettings.providers = mockSettings.providers.filter((p) => p.id !== a.id); emit('settings', mockSettings); return null;
    case 'saveIntegration': mockSettings.integrations = [...new Set([...mockSettings.integrations, a.name])]; emit('settings', mockSettings); return null;
    case 'deleteIntegration': mockSettings.integrations = mockSettings.integrations.filter((n) => n !== a.name); emit('settings', mockSettings); return null;
    case 'updateAgent': Object.assign(mockSettings, Object.fromEntries(Object.entries(a).filter(([, v]) => v !== undefined))); emit('settings', mockSettings); return null;
    case 'openAccessibility': mockSettings.permissions.accessibility = true; mockSettings.permissions.accessibilityConnected = true; emit('settings', mockSettings); return null;
    case 'testProvider':
      setTimeout(() => emit('providerTest', {
        id: a.id, checkTools: a.checkTools, ok: true,
        message: a.checkTools ? 'O modelo chamou a ferramenta. Nenhuma ação foi executada (simulado).' : 'Conectado! (simulado)',
      }), 900);
      return null;
    case 'newConversation': case 'clear': mockState.items = []; mockState.todos = []; mockState.question = null; mockState.currentId = null; emit('state', mockState); return null;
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
      setTimeout(() => emit('models', { requestId: a.requestId, ok: true, models: ['gemini-3.8-flash', 'gemini-3.8-pro', 'gemini-3.5-flash-lite'] }), 600);
      return null;
    case 'answerQuestion':
      if (mockState.question) {
        mockState.items = [...mockState.items, { id: seq++, kind: 'user', text: a.answer, images: 0 }];
        mockState.question = null;
        mockState.items = mockState.items.map((i) => (i.kind === 'tool' && !i.done ? { ...i, done: true, output: `Resposta do usuário: ${a.answer}` } : i));
        mockState.items = [...mockState.items, { id: seq++, kind: 'assistant', text: `Mensagem enviada para **${a.answer}**.` }];
        mockState.todos = mockState.todos.map((t) => ({ ...t, done: true }));
        mockState.running = false; mockState.status = '';
        emit('state', mockState);
      }
      return null;
    case 'deleteMemory': mockSettings.memory = mockSettings.memory.filter((m) => m.id !== a.id); emit('settings', mockSettings); return null;
    case 'setToolGroup':
      mockSettings.disabledToolGroups = a.enabled ? mockSettings.disabledToolGroups.filter((g) => g !== a.group) : [...mockSettings.disabledToolGroups, a.group];
      emit('settings', mockSettings); return null;
    case 'saveMcp':
      mockSettings.mcpServers = [...mockSettings.mcpServers.filter((m) => m.name !== a.name), { name: a.name, url: a.url, secret: a.secret || null }];
      emit('settings', mockSettings);
      setTimeout(() => emit('mcpTest', { name: a.name, ok: true, message: '3 ferramenta(s): search_issues, create_issue, get_file' }), 800);
      return null;
    case 'deleteMcp': mockSettings.mcpServers = mockSettings.mcpServers.filter((m) => m.name !== a.name); emit('settings', mockSettings); return null;
    case 'testMcp': setTimeout(() => emit('mcpTest', { name: a.name, ok: false, message: 'MCP HTTP 401: token inválido' }), 800); return null;
    case 'cloudLogout': mockSettings.cloud = { ...mockSettings.cloud, email: null, signedIn: false, lastSyncAt: 0 }; emit('settings', mockSettings); return null;
    case 'cloudSync':
      mockState.sync = { busy: true, error: null }; emit('state', mockState);
      setTimeout(() => { mockState.sync = { busy: false, error: null }; mockSettings.cloud.lastSyncAt = Date.now(); emit('state', mockState); emit('settings', mockSettings); }, 800);
      return null;
    case 'stop': mockState.running = false; mockState.status = ''; mockState.question = null; emit('state', mockState); return null;
    case 'retry':
      mockState.canRetry = false;
      startMockRun('retry');
      return null;
    case 'regenerate': {
      const lastUser = mockState.items.map((i) => i.kind).lastIndexOf('user');
      if (lastUser < 0 || mockState.running) return null;
      const prompt = (mockState.items[lastUser] as Extract<Item, { kind: 'user' }>).text;
      mockState.items = mockState.items.slice(0, lastUser + 1);
      startMockRun(prompt, true);
      return null;
    }
    case 'editLast': {
      const lastUser = mockState.items.map((i) => i.kind).lastIndexOf('user');
      if (lastUser < 0 || mockState.running) return null;
      mockState.items = mockState.items.slice(0, lastUser);
      return mock('send', { text: a.text });
    }
    case 'share': return null;
    case 'checkUpdate':
      emit('update', { ...mockUpdate, status: 'checking' });
      setTimeout(() => { mockUpdate = { ...mockUpdate, status: 'available', version: '0.4.0', tag: 'v0.4.0', notes: 'Atualização simulada.' }; emit('update', mockUpdate); }, 600);
      return null;
    case 'downloadUpdate': {
      let pct = 0;
      const tick = () => {
        pct = Math.min(100, pct + 25);
        mockUpdate = { ...mockUpdate, status: pct < 100 ? 'downloading' : 'ready', percent: pct };
        emit('update', mockUpdate);
        if (pct < 100) setTimeout(tick, 250);
      };
      tick();
      return null;
    }
    case 'installUpdate': return null;
    case 'speak':
      emit('speech', { speaking: true });
      setTimeout(() => emit('speech', { speaking: false }), 1500);
      return null;
    case 'stopSpeaking': emit('speech', { speaking: false }); return null;
    case 'copy': return null;
    case 'dictate':
      setTimeout(() => emit('dictation', { ok: true, text: 'Que horas são em Tóquio agora?' }), 900);
      return null;
    case 'pickImages':
      // 1×1 green pixel, enough to exercise the attachment flow in the browser.
      setTimeout(() => emit('images', { ok: true, images: [{ base64: 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', mimeType: 'image/png' }] }), 400);
      return null;
    case 'send': {
      const text: string = a.text ?? '';
      const images = Array.isArray(a.images) ? a.images.length : 0;
      if (!mockState.currentId) {
        mockState.currentId = 'm' + seq++;
        mockState.conversations = [{ id: mockState.currentId, title: (text || 'Imagem').slice(0, 48), updatedAt: Date.now() }, ...mockState.conversations];
      }
      mockState.items = [...mockState.items, { id: seq++, kind: 'user', text, images }];
      startMockRun(images && !text ? 'imagem' : text);
      return null;
    }
    default: return null;
  }
}

function finish(text: string) {
  if (!mockState.running) return;
  mockState.items = [...mockState.items, { id: seq++, kind: 'assistant', text }];
  mockState.running = false; mockState.status = ''; emit('state', mockState);
}

function startMockRun(text: string, regenerate = false) {
  mockState.running = true; mockState.status = 'Pensando…'; emit('state', mockState);
  const later = (ms: number, fn: () => void) => setTimeout(() => { if (mockState.running) fn(); }, ms);
  if (text === 'retry') return later(700, () => finish('Agora foi! Resposta depois de tentar de novo (simulado).'));
  if (/^erro/i.test(text)) {
    return later(700, () => {
      mockState.items = [...mockState.items, { id: seq++, kind: 'info', text: 'HTTP 503: o provedor está sobrecarregado (simulado).', error: true }];
      mockState.running = false; mockState.canRetry = true; mockState.status = ''; emit('state', mockState);
    });
  }
  if (/whatsapp/i.test(text)) {
    const flow: Array<() => void> = [
      () => { mockState.todos = [{ id: 1, text: 'Abrir o WhatsApp', done: false }, { id: 2, text: 'Escolher o contato', done: false }, { id: 3, text: 'Enviar a mensagem', done: false }]; mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'todo', args: '{"action":"add"}', output: '[ ] 1. Abrir o WhatsApp', image: false, error: false, done: true }]; },
      () => { mockState.todos[0].done = true; mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'open_app', args: '{"app":"WhatsApp"}', output: 'WhatsApp aberto.', image: false, error: false, done: true }]; },
      () => { mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'ask_user', args: '{"question":"Qual conversa?"}', output: null, image: false, error: false, done: false }]; mockState.question = { id: seq++, text: 'Tem duas conversas recentes. Para qual mando?', options: ['Maria', 'João', 'Grupo Família'] }; mockState.status = 'Aguardando sua resposta'; },
    ];
    flow.forEach((s, i) => later(800 * (i + 1), () => { s(); emit('state', mockState); }));
    return;
  }
  if (/youtube|abr(a|ir)\b.*(app|calculadora)|bateria/i.test(text)) {
    const app = /calculadora/i.test(text) ? 'Calculadora' : /bateria/i.test(text) ? 'Configurações' : 'YouTube';
    const steps: Array<() => void> = [
      () => { mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'open_app', args: JSON.stringify({ app }), output: null, image: false, error: false, done: false }]; mockState.status = 'Abrindo app…'; },
      () => { const t = mockState.items.at(-1) as Extract<Item, { kind: 'tool' }>; t.output = `${app} aberto.`; t.done = true; mockState.status = 'Lendo a tela…'; },
      () => { mockState.items = [...mockState.items, { id: seq++, kind: 'tool', name: 'read_screen', args: '{}', output: '[0] EditText "Pesquisar" @(540,120) clicável,editável\n[1] Button "Shorts"', image: false, error: false, done: true }]; },
    ];
    steps.forEach((s, i) => later(700 * (i + 1), () => { s(); emit('state', mockState); }));
    later(700 * (steps.length + 1), () => finish(/bateria/i.test(text) ? 'A bateria está em **82%** e carregando. 🔋' : `Abri o **${app}**. A tela já carregou e está pronta para usar.`));
    return;
  }
  later(900, () => finish(mockAnswer(text, regenerate)));
}

function mockAnswer(text: string, regenerate: boolean): string {
  const t = text.toLowerCase();
  if (t === 'imagem') return 'Recebi a imagem. Vejo um **quadrado verde** bem pequeno — parece uma imagem de teste. Quer que eu descreva algo específico?';
  if (/c[oó]digo|python|javascript|fun[cç][aã]o/.test(t)) {
    return [
      'Claro! Aqui vai uma função em **Python** que soma os números pares de uma lista:',
      '',
      '```python',
      'def soma_pares(numeros):',
      '    return sum(n for n in numeros if n % 2 == 0)',
      '',
      'print(soma_pares([1, 2, 3, 4, 5, 6]))  # 12',
      '```',
      '',
      'Como funciona:',
      '1. Percorre cada número da lista',
      '2. Mantém só os pares (`n % 2 == 0`)',
      '3. Soma tudo com `sum`',
    ].join('\n');
  }
  if (/compar|tabela|melhor/.test(t)) {
    return [
      '### Comparação rápida',
      '',
      '| Opção | Preço | Velocidade |',
      '|---|---|---|',
      '| DeepSeek | Barato | Rápido |',
      '| Claude | Médio | Muito bom |',
      '| GPT | Médio | Rápido |',
      '',
      '> Dica: para tarefas no celular, prefira um modelo que **chama ferramentas** bem.',
    ].join('\n');
  }
  if (/almo[cç]o|ideia/.test(t)) {
    return regenerate
      ? 'Outra rodada de ideias:\n\n- **Wrap de frango** com salada\n- **Omelete** de legumes\n- **Cuscuz** com ovo e queijo'
      : 'Aqui vão três ideias rápidas de almoço:\n\n- **Arroz com ovo e legumes** — pronto em 15 min\n- **Macarrão alho e óleo** com brócolis\n- **Salada de grão-de-bico** com atum\n\nQuer a receita de alguma?';
  }
  if (/plano|estud/.test(t)) {
    return '## Plano de 30 minutos\n\n1. **5 min** — revise o que viu ontem\n2. **15 min** — conteúdo novo, sem celular\n3. **5 min** — faça 3 exercícios\n4. **5 min** — resuma em voz alta\n\nBom estudo! 📚';
  }
  if (/not[ií]cia|pesquis/.test(t)) {
    return 'Pesquisei na web e separei os destaques de hoje:\n\n- **Tecnologia:** novos modelos de IA chegaram ao celular\n- **Economia:** dólar fechou estável\n- **Esporte:** rodada decisiva no fim de semana\n\n_Fonte: resumo simulado para testes._';
  }
  if (/anivers[aá]rio|mensagem/.test(t)) {
    return 'Que tal assim:\n\n> Feliz aniversário! 🎉 Que seu novo ano venha cheio de saúde, risadas e conquistas. Conta comigo sempre!';
  }
  if (/t[oó]quio|horas/.test(t)) return 'Agora são **09:12** em Tóquio (12 horas à frente de Brasília).';
  return regenerate
    ? `Aqui vai outra forma de responder a “${text.slice(0, 60)}”: posso detalhar mais se você quiser.`
    : `Entendi: “${text.slice(0, 80)}”. Esta é uma resposta simulada do Digit para testar a interface.`;
}
