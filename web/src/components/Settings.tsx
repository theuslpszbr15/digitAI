import { AnimatePresence, motion } from 'motion/react';
import { ReactNode, useEffect, useState } from 'react';
import { call, onNative, type Diagnostics, type Preset, type Provider, type Settings } from '../bridge';
import { themeModes } from '../theme';
import { Icon } from './Icons';
import { ease } from './Message';

export type Tab = 'models' | 'tools' | 'integrations' | 'agent' | 'schedule' | 'account' | 'perms';

const tabs: { key: Tab; label: string }[] = [
  { key: 'models', label: 'Modelos' },
  { key: 'tools', label: 'Ferramentas' },
  { key: 'integrations', label: 'APIs' },
  { key: 'agent', label: 'Agente' },
  { key: 'schedule', label: 'Agenda' },
  { key: 'account', label: 'Conta' },
  { key: 'perms', label: 'Aparelho' },
];

export function SettingsSheet({ settings, onClose, initialTab = 'models' }: { settings: Settings; onClose: () => void; initialTab?: Tab }) {
  const [tab, setTab] = useState<Tab>(initialTab);
  return (
    <motion.div className="scrim" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }} onClick={onClose}>
      <motion.section
        className="sheet"
        role="dialog"
        aria-label="Configurações"
        initial={{ y: '100%' }}
        animate={{ y: 0 }}
        exit={{ y: '100%' }}
        transition={{ duration: 0.32, ease }}
        onClick={(e) => e.stopPropagation()}
      >
        <header className="sheet-head">
          <h2>Configurações</h2>
          <button className="icon-btn" onClick={onClose} aria-label="Fechar"><Icon.close width={18} height={18} /></button>
        </header>
        <nav className="seg tabs" aria-label="Seções">
          {tabs.map((t) => (
            <button key={t.key} className={tab === t.key ? 'on' : ''} aria-pressed={tab === t.key} onClick={() => setTab(t.key)}>
              {t.label}
            </button>
          ))}
        </nav>
        <div className="sheet-body">
          <AnimatePresence mode="wait" initial={false}>
            <motion.div key={tab} initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.12, ease }}>
              {tab === 'models' && <Models settings={settings} />}
              {tab === 'tools' && <Tools settings={settings} />}
              {tab === 'integrations' && <Integrations settings={settings} />}
              {tab === 'agent' && <Agent settings={settings} />}
              {tab === 'schedule' && <Schedule settings={settings} />}
              {tab === 'account' && <Account settings={settings} />}
              {tab === 'perms' && <Perms settings={settings} />}
            </motion.div>
          </AnimatePresence>
        </div>
      </motion.section>
    </motion.div>
  );
}

/* ---------- Modelos ---------- */

type Draft = Omit<Provider, 'hasKey'> & { apiKey: string; keyHint?: string; autoFetch?: boolean };
type TestResult = { ok: boolean; message: string } | 'pending';

/** Model field plus a list fetched live from the provider, so retired default models are easy to replace. */
function ModelPicker({ draft, onPick, autoFetch }: { draft: Draft; onPick: (model: string) => void; autoFetch: boolean }) {
  const [state, setState] = useState<{ models: string[]; message?: string } | 'loading' | null>(null);
  const [filter, setFilter] = useState('');

  useEffect(
    () =>
      onNative((type, p) => {
        if (type === 'models') setState({ models: p.models ?? [], message: p.ok ? p.message : p.message ?? 'Falhou' });
      }),
    [],
  );

  const fetchModels = () => {
    setState('loading');
    call('listModels', { id: draft.id, kind: draft.kind, baseUrl: draft.baseUrl, apiKey: draft.apiKey });
  };

  useEffect(() => { if (autoFetch) fetchModels(); }, []); // eslint-disable-line react-hooks/exhaustive-deps

  const visible = state && state !== 'loading'
    ? state.models.filter((m) => m.toLowerCase().includes(filter.trim().toLowerCase()))
    : [];

  return (
    <div className="field">
      <span className="field-label">Modelo</span>
      <div className="model-row">
        <input className="mono" value={draft.model} autoCapitalize="off" spellCheck={false} onChange={(e) => onPick(e.target.value)} />
        <button className="btn sm" disabled={!draft.baseUrl || state === 'loading'} onClick={fetchModels}>
          {state === 'loading' ? 'Buscando…' : 'Buscar modelos'}
        </button>
      </div>
      {state && state !== 'loading' && (
        <>
          {state.message && <span className={`field-hint ${state.models.length ? '' : 'test bad'}`}>{state.message}</span>}
          {state.models.length > 8 && (
            <input className="mono" value={filter} placeholder="Filtrar modelos" autoCapitalize="off" onChange={(e) => setFilter(e.target.value)} />
          )}
          {state.models.length > 0 && (
            <div className="model-list">
              {visible.map((m) => (
                <button key={m} className={`chip ${m === draft.model ? 'on' : ''}`} onClick={() => onPick(m)}>{m}</button>
              ))}
            </div>
          )}
        </>
      )}
      {!state && <span className="field-hint">Use Buscar modelos para ver os que a sua chave pode usar</span>}
    </div>
  );
}

function Models({ settings }: { settings: Settings }) {
  const [draft, setDraft] = useState<Draft | null>(null);
  const [tests, setTests] = useState<Record<string, TestResult>>({});

  useEffect(() => onNative((type, p) => type === 'providerTest' && setTests((t) => ({ ...t, [p.id]: p }))), []);

  const fromPreset = (p: Preset) =>
    setDraft({ id: '', name: p.name, kind: p.kind, baseUrl: p.baseUrl, model: p.model, vision: p.vision, apiKey: '', keyHint: p.keyHint });

  const save = () => {
    if (!draft) return;
    const { apiKey, keyHint: _hint, autoFetch: _auto, ...provider } = draft;
    const id = call<string>('saveProvider', { provider, apiKey: apiKey || (draft.id ? null : '') });
    setDraft(null);
    setTests((t) => ({ ...t, [id]: 'pending' }));
    call('testProvider', { id });
  };

  if (draft) {
    const set = (patch: Partial<Draft>) => setDraft({ ...draft, ...patch });
    return (
      <div className="form">
        <button className="back" onClick={() => setDraft(null)}><Icon.chevron width={16} height={16} /> Modelos</button>
        <Field label="Nome"><input value={draft.name} onChange={(e) => set({ name: e.target.value })} /></Field>
        <Field label="Protocolo" group>
          <div className="seg">
            {(['OPENAI_COMPATIBLE', 'ANTHROPIC'] as const).map((k) => (
              <button key={k} className={draft.kind === k ? 'on' : ''} onClick={() => set({ kind: k })}>
                {k === 'ANTHROPIC' ? 'Anthropic' : 'Compatível com OpenAI'}
              </button>
            ))}
          </div>
        </Field>
        <Field label="URL base"><input className="mono" value={draft.baseUrl} inputMode="url" autoCapitalize="off" spellCheck={false} onChange={(e) => set({ baseUrl: e.target.value })} /></Field>
        <Field label="Chave de API" hint={draft.id ? 'Vazio mantém a chave salva' : draft.keyHint}>
          <input className="mono" type="password" value={draft.apiKey} autoComplete="off" placeholder={draft.id ? '••••••••' : 'Cole a chave aqui'} onChange={(e) => set({ apiKey: e.target.value })} />
        </Field>
        <ModelPicker draft={draft} onPick={(model) => set({ model })} autoFetch={!!draft.autoFetch} />
        <Toggle label="Enxerga imagens" hint="Deixa o agente usar capturas de tela" value={draft.vision} onChange={(v) => set({ vision: v })} />
        <button className="btn primary" disabled={!draft.baseUrl || !draft.model} onClick={save}>Salvar e testar</button>
      </div>
    );
  }

  return (
    <div className="stack">
      {settings.providers.length > 0 && (
        <Group title="Seus modelos">
          {settings.providers.map((p) => {
            const active = p.id === settings.activeProviderId;
            const test = tests[p.id];
            return (
              <div key={p.id} className="row" onClick={() => call('setActiveProvider', { id: p.id })}>
                <span className={`ring ${active ? 'done' : ''}`} aria-label={active ? 'Em uso' : 'Usar este'} />
                <div className="row-main">
                  <span>{p.name}</span>
                  <small className="mono">{p.model}{p.hasKey ? '' : ' · sem chave'}</small>
                  {p.keyPreview && <small className="mono">chave {p.keyPreview}</small>}
                  {test && (
                    <small className={`test ${test === 'pending' ? '' : test.ok ? 'ok' : 'bad'}`}>
                      {test === 'pending' ? 'Testando conexão…' : test.message}
                    </small>
                  )}
                  {test && test !== 'pending' && !test.ok && (
                    <button className="btn sm fix" onClick={(e) => { e.stopPropagation(); setDraft({ ...p, apiKey: '', autoFetch: true }); }}>
                      Trocar modelo
                    </button>
                  )}
                </div>
                <button className="icon-btn" onClick={(e) => { e.stopPropagation(); setDraft({ ...p, apiKey: '' }); }} aria-label="Editar"><Icon.edit width={18} height={18} /></button>
                <button className="icon-btn" onClick={(e) => { e.stopPropagation(); call('deleteProvider', { id: p.id }); }} aria-label="Remover"><Icon.trash width={18} height={18} /></button>
              </div>
            );
          })}
        </Group>
      )}
      <Group title="Adicionar">
        {settings.presets.map((p) => (
          <button key={p.name} className="row" onClick={() => fromPreset(p)}>
            <div className="row-main">
              <span>{p.name}</span>
              {p.model && <small className="mono">{p.model}</small>}
            </div>
            <Icon.plus className="row-end" width={18} height={18} />
          </button>
        ))}
      </Group>
    </div>
  );
}

/* ---------- Ferramentas ---------- */

const toolGroups = [
  { key: 'phone', label: 'Controle do celular', hint: 'Ler tela, tocar, digitar, apps, lanterna, volume, alarmes, configurações' },
  { key: 'browser', label: 'Navegador do agente', hint: 'Abre sites em segundo plano, clica, preenche e lê, sem mexer na sua tela' },
  { key: 'web', label: 'Web e APIs', hint: 'Pesquisa, leitura de páginas e chamadas HTTP com seus tokens' },
  { key: 'files', label: 'Arquivos e terminal', hint: 'Ler, criar e editar arquivos no workspace; shell do Android' },
  { key: 'agent', label: 'Organização e memória', hint: 'Passos da tarefa, perguntas com opções, notificações e memória' },
  { key: 'mcp', label: 'Servidores MCP', hint: 'Ferramentas dos servidores cadastrados abaixo' },
];

function Tools({ settings }: { settings: Settings }) {
  const [name, setName] = useState('');
  const [url, setUrl] = useState('');
  const [secret, setSecret] = useState('');
  const [tests, setTests] = useState<Record<string, TestResult>>({});

  useEffect(() => onNative((type, p) => type === 'mcpTest' && setTests((t) => ({ ...t, [p.name]: p }))), []);

  const add = () => {
    setTests((t) => ({ ...t, [name.trim()]: 'pending' }));
    call('saveMcp', { name: name.trim(), url: url.trim(), secret: secret.trim() });
    setName(''); setUrl(''); setSecret('');
  };

  return (
    <div className="stack">
      <Group title="Grupos">
        <div className="pad">
          {toolGroups.map((g) => (
            <Toggle
              key={g.key}
              label={g.label}
              hint={g.hint}
              value={!settings.disabledToolGroups.includes(g.key)}
              onChange={(v) => call('setToolGroup', { group: g.key, enabled: v })}
            />
          ))}
        </div>
      </Group>
      <p className="muted small">Desligar o que você não usa deixa o agente mais rápido e gasta menos tokens.</p>

      {settings.linux.supported && (
        <Group title="Linux embutido">
          <div className="row">
            <span className={`ring ${settings.linux.installed ? 'done' : ''}`} />
            <div className="row-main">
              <span>{settings.linux.installed ? settings.linux.version : 'Alpine Linux sem root'}</span>
              <small>{settings.linux.message ?? (settings.linux.installed ? 'Pronto para a ferramenta linux' : 'Download de cerca de 4 MB; o agente instala sozinho no primeiro uso')}</small>
            </div>
          </div>
          <div className="pad">
            <div className="row-actions">
              {!settings.linux.installed
                ? <button className="btn primary" disabled={settings.linux.busy} onClick={() => call('linuxInstall')}>{settings.linux.busy ? 'Instalando…' : 'Instalar'}</button>
                : <>
                    <button className="btn" disabled={settings.linux.busy} onClick={() => call('linuxTest')}>Testar</button>
                    <button className="btn" disabled={settings.linux.busy} onClick={() => call('linuxRemove')}>Remover</button>
                  </>}
            </div>
          </div>
        </Group>
      )}

      <Group title="Servidores MCP">
        {settings.mcpServers.map((m) => {
          const test = tests[m.name];
          return (
            <div key={m.name} className="row">
              <span className={`ring ${test && test !== 'pending' && test.ok ? 'done' : ''}`} />
              <div className="row-main">
                <span>{m.name}</span>
                <small className="mono">{m.url}{m.secret ? ` · token ${m.secret}` : ''}</small>
                {test && <small className={`test ${test === 'pending' ? '' : test.ok ? 'ok' : 'bad'}`}>{test === 'pending' ? 'Conectando…' : test.message}</small>}
              </div>
              <button className="icon-btn" aria-label="Testar" onClick={() => { setTests((t) => ({ ...t, [m.name]: 'pending' })); call('testMcp', { name: m.name }); }}>
                <Icon.check width={18} height={18} />
              </button>
              <button className="icon-btn" aria-label="Remover" onClick={() => call('deleteMcp', { name: m.name })}><Icon.trash width={18} height={18} /></button>
            </div>
          );
        })}
        <div className="pad">
          <Field label="Nome"><input value={name} placeholder="github" autoCapitalize="off" onChange={(e) => setName(e.target.value)} /></Field>
          <Field label="URL (Streamable HTTP)" hint="Ex.: https://api.githubcopilot.com/mcp/ ou o seu servidor">
            <input className="mono" value={url} inputMode="url" autoCapitalize="off" spellCheck={false} placeholder="https://" onChange={(e) => setUrl(e.target.value)} />
          </Field>
          <Field label="Token (opcional)" hint="Nome de uma integração da aba APIs; vai como Authorization: Bearer">
            <input className="mono" value={secret} autoCapitalize="off" spellCheck={false} placeholder={settings.integrations[0] ?? 'github'} onChange={(e) => setSecret(e.target.value.replace(/\s/g, ''))} />
          </Field>
          <button className="btn primary" disabled={!name.trim() || !/^https?:\/\//.test(url.trim())} onClick={add}>Adicionar e testar</button>
        </div>
      </Group>
    </div>
  );
}

/* ---------- APIs ---------- */

const integrationIdeas = [
  { name: 'github', hint: 'Token de github.com/settings/tokens' },
  { name: 'groq', hint: 'Chave de console.groq.com' },
  { name: 'openweather', hint: 'Chave de openweathermap.org' },
  { name: 'notion', hint: 'Integration token do Notion' },
];

function Integrations({ settings }: { settings: Settings }) {
  const [name, setName] = useState('');
  const [token, setToken] = useState('');
  return (
    <div className="stack">
      <p className="muted">
        O token fica criptografado no aparelho. O agente só conhece o nome e o app coloca o token na chamada de <code>http_request</code>.
      </p>
      {settings.integrations.length > 0 && (
        <Group title="Cadastradas">
          {settings.integrations.map((n) => (
            <div key={n} className="row">
              <span className="ring done" />
              <div className="row-main"><span className="mono">{n}</span></div>
              <button className="icon-btn" onClick={() => call('deleteIntegration', { name: n })} aria-label="Remover"><Icon.trash width={18} height={18} /></button>
            </div>
          ))}
        </Group>
      )}
      <Group title="Nova">
        <div className="pad">
          <div className="chips">
            {integrationIdeas.filter((i) => !settings.integrations.includes(i.name)).map((i) => (
              <button key={i.name} className={`chip ${name === i.name ? 'on' : ''}`} onClick={() => setName(i.name)}>{i.name}</button>
            ))}
          </div>
          <Field label="Nome" hint={integrationIdeas.find((i) => i.name === name)?.hint}>
            <input className="mono" value={name} autoCapitalize="off" spellCheck={false} placeholder="github" onChange={(e) => setName(e.target.value.replace(/\s/g, '').toLowerCase())} />
          </Field>
          <Field label="Token"><input className="mono" type="password" value={token} autoComplete="off" onChange={(e) => setToken(e.target.value)} /></Field>
          <button className="btn primary" disabled={!name || !token} onClick={() => { call('saveIntegration', { name, token }); setName(''); setToken(''); }}>Salvar</button>
        </div>
      </Group>
    </div>
  );
}

/* ---------- Agenda ---------- */

const repeats = [
  { key: 'once', label: 'Uma vez' },
  { key: 'daily', label: 'Todo dia' },
  { key: 'weekdays', label: 'Seg a sex' },
  { key: 'interval', label: 'Intervalo' },
];

function Schedule({ settings }: { settings: Settings }) {
  const blank = { id: '', title: '', prompt: '', repeat: 'daily', time: '08:00', date: '', intervalMinutes: 60 };
  const [draft, setDraft] = useState(blank);
  const [error, setError] = useState<string | null>(null);
  const set = (patch: Partial<typeof blank>) => setDraft((d) => ({ ...d, ...patch }));

  const save = () => {
    try {
      call('saveSchedule', draft);
      setDraft(blank);
      setError(null);
    } catch (e) {
      setError((e as Error).message);
    }
  };
  const edit = (t: Settings['schedule'][number]) => {
    setDraft({ id: t.id, title: t.title, prompt: t.prompt, repeat: t.repeat, time: t.time, date: t.date ?? '', intervalMinutes: t.intervalMinutes || 60 });
    setError(null);
  };
  const when = (t: Settings['schedule'][number]) =>
    t.next ? new Date(t.next).toLocaleString('pt-BR', { weekday: 'short', day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' }) : 'não vai mais rodar';

  return (
    <div className="stack">
      <p className="muted">
        O Digit executa o pedido sozinho no horário, mesmo com o app fechado, e avisa por notificação quando terminar. Ninguém está olhando:
        ações que pedem aprovação são negadas. A tela precisa estar desbloqueada para tarefas que mexem em apps.
      </p>
      {!settings.exactAlarms && (
        <div className="note note-error">
          <Icon.alert width={16} height={16} />
          <span>Sem a permissão de alarmes exatos o Android pode atrasar tarefas em alguns minutos.</span>
          <button className="btn sm" onClick={() => call('openExactAlarmSettings')}>Permitir</button>
        </div>
      )}

      <Group title="Tarefas">
        {settings.schedule.length === 0 && <p className="muted small pad">Nenhuma tarefa. Crie uma abaixo, ou peça no chat: “todo dia às 7h, resuma meus compromissos”.</p>}
        {settings.schedule.map((t) => (
          <div key={t.id} className="row">
            <div className="row-main" onClick={() => edit(t)}>
              <span>{t.title}</span>
              <small>{t.summary}{t.enabled ? ` · próxima: ${when(t)}` : ' · desligada'}</small>
            </div>
            <button className="icon-btn" aria-label="Rodar agora" onClick={() => { try { call('runScheduleNow', { id: t.id }); } catch (e) { setError((e as Error).message); } }}><Icon.up width={18} height={18} style={{ transform: 'rotate(90deg)' }} /></button>
            <button className="icon-btn" aria-label={t.enabled ? 'Desligar' : 'Ligar'} onClick={() => call('toggleSchedule', { id: t.id, enabled: !t.enabled })}>
              <span className={`ring ${t.enabled ? 'done' : ''}`} />
            </button>
            <button className="icon-btn" aria-label="Apagar" onClick={() => call('deleteSchedule', { id: t.id })}><Icon.trash width={18} height={18} /></button>
          </div>
        ))}
      </Group>

      <Group title={draft.id ? 'Editar tarefa' : 'Nova tarefa'}>
        <div className="pad">
          <Field label="Nome"><input value={draft.title} placeholder="Resumo da manhã" onChange={(e) => set({ title: e.target.value })} /></Field>
          <Field label="O que o Digit deve fazer" group>
            <textarea rows={3} value={draft.prompt} placeholder="Veja a previsão do tempo de hoje e me avise se for chover" onChange={(e) => set({ prompt: e.target.value })} />
          </Field>
          <div className="seg">
            {repeats.map((r) => <button key={r.key} className={draft.repeat === r.key ? 'on' : ''} onClick={() => set({ repeat: r.key })}>{r.label}</button>)}
          </div>
          {draft.repeat === 'interval' ? (
            <Field label="A cada" hint={`${draft.intervalMinutes} minutos (mínimo 15)`}>
              <input type="range" min={15} max={720} step={15} value={draft.intervalMinutes} onChange={(e) => set({ intervalMinutes: Number(e.target.value) })} />
            </Field>
          ) : (
            <>
              {draft.repeat === 'once' && <Field label="Data" hint="Em branco: hoje ou amanhã, o que vier primeiro"><input type="date" value={draft.date} onChange={(e) => set({ date: e.target.value })} /></Field>}
              <Field label="Horário"><input type="time" value={draft.time} onChange={(e) => set({ time: e.target.value })} /></Field>
            </>
          )}
          {error && <p className="test bad small">{error}</p>}
          <div className="row-actions">
            {draft.id && <button className="btn" onClick={() => { setDraft(blank); setError(null); }}>Cancelar</button>}
            <button className="btn primary" disabled={!draft.prompt.trim()} onClick={save}>{draft.id ? 'Salvar' : 'Agendar'}</button>
          </div>
        </div>
      </Group>
    </div>
  );
}

/* ---------- Agente ---------- */

function Agent({ settings }: { settings: Settings }) {
  const [extra, setExtra] = useState(settings.extraInstructions);
  return (
    <div className="stack">
      <Group title="Aparência">
        <div className="pad">
          <div className="seg">
            {themeModes.map((m) => (
              <button key={m.key} className={settings.theme === m.key ? 'on' : ''} onClick={() => call('updateAgent', { theme: m.key })}>{m.label}</button>
            ))}
          </div>
        </div>
      </Group>
      <Group title="Comportamento">
        <div className="pad">
          <Toggle
            label="Pedir confirmação"
            hint="Antes de terminal, APIs que alteram dados, ligações e bloquear a tela"
            value={settings.confirmSensitive}
            onChange={(v) => call('updateAgent', { confirmSensitive: v })}
          />
          <Field label="Passos por pedido" hint={`Até ${settings.maxSteps} ações antes de parar`}>
            <input type="range" min={5} max={100} step={5} value={settings.maxSteps} onChange={(e) => call('updateAgent', { maxSteps: Number(e.target.value) })} />
          </Field>
        </div>
      </Group>
      <Group title="Modelos e limites">
        <div className="pad">
          <Field label="Modelo reserva" hint="Entra no lugar do principal se ele travar, estiver sobrecarregado ou sair do ar">
            <select value={settings.fallbackProviderId ?? ''} onChange={(e) => call('updateAgent', { fallbackProviderId: e.target.value })}>
              <option value="">Nenhum</option>
              {settings.providers.filter((p) => p.id !== settings.activeProviderId).map((p) => (
                <option key={p.id} value={p.id}>{p.name} · {p.model}</option>
              ))}
            </select>
          </Field>
          <Field label="Esperar o modelo" hint={`Desiste depois de ${settings.stallSeconds} s sem nenhum dado`}>
            <input type="range" min={15} max={180} step={15} value={settings.stallSeconds} onChange={(e) => call('updateAgent', { stallSeconds: Number(e.target.value) })} />
          </Field>
          <Field label="Memória da conversa" hint={`Resume o começo da conversa acima de ~${Math.round(settings.contextBudgetTokens / 1000)} mil tokens`}>
            <input type="range" min={8000} max={200000} step={4000} value={settings.contextBudgetTokens} onChange={(e) => call('updateAgent', { contextBudgetTokens: Number(e.target.value) })} />
          </Field>
        </div>
      </Group>
      <Group title="Instruções permanentes">
        <div className="pad">
          <textarea rows={4} value={extra} placeholder="Meu nome é Ana. Prefira o Chrome." onChange={(e) => setExtra(e.target.value)} onBlur={() => call('updateAgent', { extraInstructions: extra })} />
        </div>
      </Group>
      <Group title="Memória">
        {settings.memory.length === 0 && <p className="muted small pad">O agente guarda aqui o que aprender sobre você, como preferências e nomes de contatos.</p>}
        {settings.memory.map((m) => (
          <div key={m.id} className="row">
            <div className="row-main"><span>{m.text}</span></div>
            <button className="icon-btn" aria-label="Esquecer" onClick={() => call('deleteMemory', { id: m.id })}><Icon.trash width={18} height={18} /></button>
          </div>
        ))}
      </Group>
      <p className="muted small mono">{settings.workspace}</p>
    </div>
  );
}

/* ---------- Conta (Cloudflare) ---------- */

function Account({ settings }: { settings: Settings }) {
  const cloud = settings.cloud;
  const [url, setUrl] = useState(cloud.url);
  const [email, setEmail] = useState(cloud.email ?? '');
  const [password, setPassword] = useState('');
  const [invite, setInvite] = useState('');
  const [mode, setMode] = useState<'login' | 'create'>('login');
  const [result, setResult] = useState<{ ok: boolean; message?: string } | 'pending' | null>(null);

  useEffect(() => onNative((type, p) => type === 'cloudAuth' && setResult(p)), []);

  if (cloud.signedIn) {
    return (
      <div className="stack">
        <Group title="Conectado">
          <div className="row">
            <span className="ring done" />
            <div className="row-main">
              <span>{cloud.email}</span>
              <small className="mono">{cloud.url}</small>
            </div>
          </div>
        </Group>
        <p className="muted">
          Conversas e configurações sincronizam ao abrir o app e ao fim de cada pedido. Chaves de API e tokens nunca saem do celular.
        </p>
        <div className="actions">
          <button className="btn" onClick={() => call('cloudLogout')}>Sair</button>
          <button className="btn primary" onClick={() => call('cloudSync')}>Sincronizar agora</button>
        </div>
      </div>
    );
  }

  const submit = () => {
    setResult('pending');
    call('cloudAuth', { url: url.trim(), email: email.trim(), password, create: mode === 'create', inviteCode: invite.trim() });
  };

  return (
    <div className="form">
      <p className="muted">
        Use o servidor de sincronização do Digit na sua conta Cloudflare (pasta <code>cloud/</code> do projeto). Assim suas conversas aparecem em outros aparelhos.
      </p>
      <div className="seg">
        <button className={mode === 'login' ? 'on' : ''} onClick={() => setMode('login')}>Entrar</button>
        <button className={mode === 'create' ? 'on' : ''} onClick={() => setMode('create')}>Criar conta</button>
      </div>
      <Field label="Servidor" hint="Ex.: https://digit-sync.seu-usuario.workers.dev">
        <input className="mono" value={url} inputMode="url" autoCapitalize="off" spellCheck={false} placeholder="https://" onChange={(e) => setUrl(e.target.value)} />
      </Field>
      <Field label="E-mail"><input type="email" value={email} autoCapitalize="off" onChange={(e) => setEmail(e.target.value)} /></Field>
      <Field label="Senha" hint={mode === 'create' ? 'Mínimo de 8 caracteres' : undefined}>
        <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} />
      </Field>
      {mode === 'create' && (
        <Field label="Código de convite" hint="Só se o servidor exigir; quem publicou o Worker define">
          <input className="mono" value={invite} autoCapitalize="off" spellCheck={false} onChange={(e) => setInvite(e.target.value)} />
        </Field>
      )}
      {result && result !== 'pending' && !result.ok && <p className="test bad small">{result.message}</p>}
      <button className="btn primary" disabled={!url || !email || !password || result === 'pending'} onClick={submit}>
        {result === 'pending' ? 'Conectando…' : mode === 'create' ? 'Criar conta' : 'Entrar'}
      </button>
    </div>
  );
}

/* ---------- Permissões ---------- */

function Perms({ settings }: { settings: Settings }) {
  const [diag, setDiag] = useState<Diagnostics | null>(null);
  const [copied, setCopied] = useState(false);
  const refresh = () => { try { setDiag(call<Diagnostics>('diagnostics')); } catch { /* keep the previous snapshot */ } };
  // Permissions are granted on other screens, so look again whenever the user comes back.
  useEffect(() => {
    refresh();
    const onShow = () => document.visibilityState === 'visible' && refresh();
    document.addEventListener('visibilitychange', onShow);
    window.addEventListener('focus', refresh);
    return () => { document.removeEventListener('visibilitychange', onShow); window.removeEventListener('focus', refresh); };
  }, [settings.permissions.accessibility, settings.permissions.accessibilityConnected, settings.permissions.notifications]);

  const copyReport = () => {
    if (!diag) return;
    call('copy', { text: diag.report });
    setCopied(true);
    setTimeout(() => setCopied(false), 1800);
  };

  return (
    <div className="stack">
      {diag && (
        <Group title="Verificação">
          {diag.checks.map((c) => (
            <PermRow key={c.id} ok={c.ok} title={c.title} text={c.detail} action="Abrir" onAction={() => c.action && call(c.action)} />
          ))}
        </Group>
      )}
      {diag && (
        <Group title={`Para não ser encerrado · ${diag.oem.family}`}>
          <ol className="oem-steps small">
            {diag.oem.steps.map((s) => <li key={s}>{s}</li>)}
          </ol>
          <button className="btn sm" onClick={() => call('openBatterySettings')}>
            {diag.oem.canOpen ? 'Abrir tela do fabricante' : 'Abrir ajustes de bateria'}
          </button>
        </Group>
      )}
      <p className="muted small">
        Se o Android disser que a configuração é restrita, abra a info do app, toque em ⋮ e escolha Permitir configurações restritas.
      </p>
      <div className="row-actions">
        <button className="btn" onClick={() => call('openAppInfo')}>Info do app</button>
        <button className="btn" onClick={copyReport} disabled={!diag}>{copied ? 'Copiado' : 'Copiar relatório'}</button>
      </div>
      {diag && (
        <dl className="profile small mono">
          {Object.entries(diag.profile).map(([k, v]) => (<div key={k}><dt>{k}</dt><dd>{v}</dd></div>))}
        </dl>
      )}
    </div>
  );
}

function PermRow({ ok, title, text, action, onAction }: { ok: boolean; title: string; text: string; action: string; onAction: () => void }) {
  return (
    <div className="row">
      <span className={`ring ${ok ? 'done' : ''}`} />
      <div className="row-main">
        <span>{title}</span>
        <small>{ok ? 'Ativo' : text}</small>
      </div>
      {!ok && <button className="btn sm" onClick={onAction}>{action}</button>}
    </div>
  );
}

/* ---------- shared ---------- */

function Group({ title, children }: { title?: string; children: ReactNode }) {
  return (
    <section className="group">
      {title && <h3>{title}</h3>}
      <div className="group-body">{children}</div>
    </section>
  );
}

function Field({ label, hint, children, group }: { label: string; hint?: string; children: ReactNode; group?: boolean }) {
  const Tag = group ? 'div' : 'label';
  return (
    <Tag className="field">
      <span className="field-label">{label}</span>
      {children}
      {hint && <span className="field-hint">{hint}</span>}
    </Tag>
  );
}

function Toggle({ label, hint, value, onChange }: { label: string; hint?: string; value: boolean; onChange: (v: boolean) => void }) {
  return (
    <button className="toggle" role="switch" aria-checked={value} onClick={() => onChange(!value)}>
      <span className="toggle-text">
        <span className="field-label">{label}</span>
        {hint && <span className="field-hint">{hint}</span>}
      </span>
      <span className={`switch ${value ? 'on' : ''}`}><span className="knob" /></span>
    </button>
  );
}
