import { AnimatePresence, motion } from 'motion/react';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { type NotifRule, call, notify, onNative, type Diagnostics, type Settings } from '../bridge';
import { themeModes } from '../theme';
import { Icon } from './Icons';
import { InstallGuide } from './InstallGuide';
import { BrowserPanel } from './BrowserPanel';
import { ShortcutsPanel } from './Shortcuts';
import { EvalsPanel, SkillsPanel } from './Skills';
import { CarModeField, MirrorPanel, VisualMemoryPanel } from './Extras';
import { RoutinesPanel } from './Routines';
import { StorePanel } from './Store';
import { CostsPanel } from './Costs';
import { HibernatePanel } from './Hibernate';
import { FeaturesPanel, LessonsGroup, BubbleStyleField } from './Features';
import { PcControlPanel } from './PcControl';
import { OnDevicePanel } from './OnDevice';
import { ProjectsPanel, Triggers } from './Projects';
import { ease } from './motion';
import { Models } from './Models';
import { RunsPanel } from './Runs';
import { Field, Group, HoldButton, Tabs, Toggle } from './ui';

export type Tab = 'features' | 'pccontrol' | 'ondevice' | 'models' | 'tools' | 'integrations' | 'agent' | 'schedule' | 'account' | 'perms' | 'browser' | 'shortcuts' | 'projects' | 'skills' | 'evals' | 'pc' | 'routines' | 'store' | 'costs' | 'hibernate';

type TestResult = { ok: boolean; message: string } | 'pending';

type Setting = { key: Tab; label: string; icon: keyof typeof Icon; sub: (s: Settings) => string };
const groups: { label?: string; rows: Setting[] }[] = [
  { rows: [
    { key: 'features', label: 'Recursos e permissões', icon: 'checklist', sub: (s) => {
      const p = s.permissions;
      const missing = [p.accessibilityConnected, p.notifications, s.notifAccess, s.micGranted, s.locationGranted, p.usage, s.exactAlarms].filter((x) => !x).length;
      return missing ? `${missing} ${missing === 1 ? 'permissão desligada' : 'permissões desligadas'}` : 'Tudo ligado · teclado, widgets e backup';
    } },
  ] },
  { label: 'Inteligência', rows: [
    { key: 'models', label: 'Modelos', icon: 'brain', sub: (s) => {
      const p = s.providers.find((x) => x.id === s.activeProviderId) ?? s.providers[0];
      return p ? `${p.name} · ${p.model}` : 'Nenhum provedor conectado';
    } },
    { key: 'ondevice', label: 'IA no celular', icon: 'chip', sub: (s) => s.activeProviderId === 'ondevice' ? 'Em uso, sem internet' : 'Sem internet ou chave de API' },
    { key: 'evals', label: 'Teste de modelos', icon: 'flask', sub: () => 'Compare acertos e custo' },
    { key: 'costs', label: 'Gastos', icon: 'receipt', sub: (s) => s.spentTodayUsd ? `Hoje ≈ US$ ${s.spentTodayUsd.toFixed(2).replace('.', ',')}` : 'Gasto mensal por modelo' },
  ] },
  { label: 'Agente', rows: [
    { key: 'agent', label: 'Agente', icon: 'shield', sub: () => 'Voz, memória e aprovações' },
    { key: 'projects', label: 'Projetos', icon: 'folder', sub: (s) => s.projects?.find((p) => p.id === s.activeProjectId)?.name ?? count(s.projects?.length, 'Nenhum projeto', 'projeto', 'projetos') },
    { key: 'skills', label: 'Skills', icon: 'book', sub: (s) => s.skills?.length ? count(s.skills.filter((k) => k.enabled).length, 'Nenhuma ativa', 'ativa', 'ativas') : 'Manuais de apps para o Digit' },
    { key: 'tools', label: 'Ferramentas', icon: 'wrench', sub: (s) => `${toolGroups.length - s.disabledToolGroups.length} de ${toolGroups.length} grupos ligados` },
  ] },
  { label: 'Automação', rows: [
    { key: 'routines', label: 'Rotinas', icon: 'repeat', sub: (s) => s.routines?.length ? `${s.routines.filter((r) => r.enabled).length} de ${s.routines.length} ${s.routines.length === 1 ? 'ativa' : 'ativas'}` : 'Combine gatilhos e ações' },
    { key: 'shortcuts', label: 'Atalhos', icon: 'bolt', sub: () => 'Repita caminhos salvos' },
    { key: 'schedule', label: 'Agenda', icon: 'calendar', sub: (s) => count(s.schedule.length, 'Tarefas com hora marcada', 'tarefa agendada', 'tarefas agendadas') },
    { key: 'store', label: 'Loja', icon: 'bag', sub: () => 'Skills e atalhos da comunidade' },
  ] },
  { label: 'Conexões', rows: [
    { key: 'pc', label: 'Tela no PC', icon: 'monitor', sub: () => 'Use o celular pelo PC' },
    { key: 'pccontrol', label: 'Controlar o PC', icon: 'cursor', sub: (s) => s.pc?.paired ? `Conectado ao ${s.pc.name}` : 'Use o computador pelo celular' },
    { key: 'browser', label: 'Navegador', icon: 'globe', sub: () => 'Páginas abertas pelo Digit' },
    { key: 'integrations', label: 'APIs', icon: 'plug', sub: (s) => count(s.integrations.length, 'GitHub, Notion e mais', 'token salvo', 'tokens salvos') },
    { key: 'account', label: 'Conta', icon: 'cloud', sub: (s) => s.cloud.email ?? 'Sincronize entre aparelhos' },
  ] },
  { label: 'Celular', rows: [
    { key: 'hibernate', label: 'Hibernar apps', icon: 'moon', sub: (s) => count(s.hibernate?.length, 'Pare apps em segundo plano', 'app escolhido', 'apps escolhidos') },
    { key: 'perms', label: 'Aparelho', icon: 'phone', sub: (s) => `Privacidade e versão ${s.version}` },
  ] },
];
const sections = groups.flatMap((g) => g.rows);

function count(n: number | undefined, empty: string, one: string, many: string) {
  return n ? `${n} ${n === 1 ? one : many}` : empty;
}

/** The Digit sync Worker; accounts can still point at a self-hosted one. */
const DEFAULT_CLOUD = 'https://digit-sync.dynamic-island-relay.workers.dev';

/** Lets the Android back button leave a section before closing the sheet. */
export const sheetNav: { back: (() => boolean) | null } = { back: null };

/** The sheet body keeps its scroll between sections, so each one sets it when it mounts: sections at the top, the list where it was. */
function ScrollOnMount({ body, top }: { body: React.RefObject<HTMLDivElement>; top: number }) {
  useLayoutEffect(() => { body.current?.scrollTo({ top }); }, []);
  return null;
}

export function SettingsSheet({ settings, onClose, initialTab }: { settings: Settings; onClose: () => void; initialTab?: Tab }) {
  const [tab, setTab] = useState<Tab | null>(initialTab ?? null);
  const bodyRef = useRef<HTMLDivElement>(null);
  const homeScroll = useRef(0);
  const openTab = (key: Tab) => { homeScroll.current = bodyRef.current?.scrollTop ?? 0; setTab(key); };
  useEffect(() => {
    sheetNav.back = () => { if (!tab) return false; setTab(null); return true; };
    return () => { sheetNav.back = null; };
  }, [tab]);
  const current = sections.find((s) => s.key === tab);
  const updateReady = settings.update.status === 'available';
  return (
    <motion.div className="scrim" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }} onClick={onClose}>
      <motion.section
        className="sheet"
        role="dialog"
        aria-label="Configurações"
        initial={{ x: '100%' }}
        animate={{ x: 0 }}
        exit={{ x: '100%' }}
        transition={{ duration: 0.3, ease }}
        onClick={(e) => e.stopPropagation()}
      >
        <header className="sheet-head">
          {current
            ? <button className="icon-btn back-btn" onClick={() => setTab(null)} aria-label="Voltar"><Icon.chevron width={18} height={18} /></button>
            : null}
          <h2>{current ? current.label : 'Configurações'}</h2>
          <button className="icon-btn" onClick={onClose} aria-label="Fechar"><Icon.close width={18} height={18} /></button>
        </header>
        <div className="sheet-body" ref={bodyRef}>
          <AnimatePresence mode="wait" initial={false}>
            <motion.div
              key={tab ?? 'home'}
              initial={{ opacity: 0, x: tab ? 16 : -16 }}
              animate={{ opacity: 1, x: 0 }}
              exit={{ opacity: 0, x: tab ? -16 : 16 }}
              transition={{ duration: 0.18, ease }}
            >
              <ScrollOnMount body={bodyRef} top={tab ? 0 : homeScroll.current} />
              {!tab && (
                <nav className="set-groups" aria-label="Seções">
                  {groups.map((group) => (
                    <section key={group.label ?? 'features'} className="set-group">
                      {group.label && <h3 className="set-label">{group.label}</h3>}
                      <div className="set-list">
                        {group.rows.map((s) => {
                          const I = Icon[s.icon];
                          return (
                            <button key={s.key} className="set-row" onClick={() => openTab(s.key)}>
                              <span className="set-icon"><I width={20} height={20} /></span>
                              <span className="set-main"><span>{s.label}</span><small>{s.sub(settings)}</small></span>
                              {s.key === 'perms' && updateReady && <span className="tag accent">Atualização</span>}
                              <Icon.chevron className="set-chev" width={16} height={16} />
                            </button>
                          );
                        })}
                      </div>
                    </section>
                  ))}
                </nav>
              )}
              {tab === 'features' && <FeaturesPanel settings={settings} go={openTab} />}
              {tab === 'models' && <Models settings={settings} />}
              {tab === 'ondevice' && <OnDevicePanel settings={settings} />}
              {tab === 'tools' && <Tools settings={settings} />}
              {tab === 'integrations' && <Integrations settings={settings} />}
              {tab === 'agent' && <Agent settings={settings} onClose={onClose} />}
              {tab === 'schedule' && <Schedule settings={settings} />}
              {tab === 'account' && <Account settings={settings} />}
              {tab === 'perms' && <Perms settings={settings} />}
        {tab === 'browser' && <BrowserPanel />}
        {tab === 'projects' && <ProjectsPanel settings={settings} />}
        {tab === 'shortcuts' && <ShortcutsPanel teaching={!!settings.teaching} onRun={(name) => { call('newConversation'); call('send', { text: `Rode o atalho "${name}"` }); onClose(); }} />}
        {tab === 'skills' && <SkillsPanel settings={settings} />}
        {tab === 'evals' && <EvalsPanel settings={settings} />}
        {tab === 'pc' && <MirrorPanel settings={settings} />}
        {tab === 'pccontrol' && <PcControlPanel settings={settings} />}
        {tab === 'routines' && <RoutinesPanel settings={settings} onClose={onClose} />}
        {tab === 'store' && <StorePanel />}
        {tab === 'costs' && <CostsPanel />}
        {tab === 'hibernate' && <HibernatePanel settings={settings} />}
            </motion.div>
          </AnimatePresence>
        </div>
      </motion.section>
    </motion.div>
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
              <HoldButton label="Remover" onConfirm={() => call('deleteIntegration', { name: n })}><Icon.trash width={18} height={18} /></HoldButton>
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
          <Tabs value={draft.repeat} options={repeats} onChange={(r) => set({ repeat: r })} />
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

function Agent({ settings, onClose }: { settings: Settings; onClose: () => void }) {
  const [extra, setExtra] = useState(settings.extraInstructions);
  const [blocked, setBlocked] = useState((settings.blockedApps ?? []).join('\n'));
  return (
    <div className="stack">
      <Group title="Aparência">
        <div className="pad">
          <Tabs value={settings.theme as (typeof themeModes)[number]['key']} options={themeModes} onChange={(m) => call('updateAgent', { theme: m })} />
        </div>
      </Group>
      <Group title="Comportamento">
        <div className="pad">
          <Toggle
            label="Pedir confirmação"
            hint="Ligado: também confirma JavaScript no navegador interno, agendar tarefas, fechar todos os apps e ferramentas MCP. Desligado, continuam sempre pedindo: terminal, APIs que alteram dados, ligações e SMS, bloquear a tela, e tocar em Enviar, Pagar, Comprar, Confirmar ou Apagar"
            value={settings.confirmSensitive}
            onChange={(v) => call('updateAgent', { confirmSensitive: v })}
          />
          <Toggle
            label="Bolha flutuante"
            hint="Quando o agente age em outro app, a bolha com o ícone do Digit mostra o que ele faz e deixa aprovar ali mesmo. Arraste para mudar de lugar; ela lembra onde você deixou"
            value={settings.bubbleEnabled ?? true}
            onChange={(v) => call('updateAgent', { bubbleEnabled: v })}
          />
          {(settings.bubbleEnabled ?? true) && <BubbleStyleField settings={settings} />}
          <Toggle
            label="Desligar em apps de banco"
            hint="Bancos bloqueiam a conta quando veem um app de fora da Play Store com Acessibilidade ligada. Com isto ligado, o Digit desliga a própria Acessibilidade quando um app de banco abre (fora de uma tarefa). Depois é só religar"
            value={settings.autoOffInBanks ?? true}
            onChange={(v) => call('updateAgent', { autoOffInBanks: v })}
          />
          <button className="btn" onClick={() => call('disableAccessibility')}>Desligar Acessibilidade agora</button>
          <Toggle
            label="Modo local"
            hint="Só usa modelos do celular ou da sua rede (Ollama, LM Studio). Pesquisa na web, navegador, geração de imagem, MCP na internet e sincronização na nuvem ficam desligados, e pedidos para um modelo na internet são recusados"
            value={settings.localOnly ?? false}
            onChange={(v) => call('updateAgent', { localOnly: v })}
          />
          <Toggle
            label="Gravar prints das tarefas"
            hint="Guarda um print pequeno (com senhas e CPF mascarados) depois de cada ação, só no celular. Em Execuções dá para salvar a tarefa como GIF"
            value={settings.recordFrames ?? false}
            onChange={(v) => call('updateAgent', { recordFrames: v })}
          />
          <Toggle
            label="Voz contínua"
            hint="Enquanto o agente trabalha, o Digit fica ouvindo: diga para, pausa ou continua, ou fale uma correção (ex.: manda para a Maria, não para o João)"
            value={settings.voiceMode ?? false}
            onChange={(v) => { if (v && !settings.micGranted) call('requestMic'); call('updateAgent', { voiceMode: v }); }}
          />
          {settings.voiceMode && !settings.micGranted && <button className="btn" onClick={() => call('requestMic')}>Permitir microfone</button>}
          <NotifAutomation settings={settings} />
          <Triggers settings={settings} />
          <Toggle
            label="Memória automática"
            hint="No fim de cada tarefa, o agente sugere até 2 coisas para lembrar (preferências, contatos, rotinas). Só salva se você tocar em Lembrar. Custa uma chamada curta ao modelo"
            value={settings.autoMemory ?? true}
            onChange={(v) => call('updateAgent', { autoMemory: v })}
          />
          <Toggle
            label="Modo econômico"
            hint="Gasta menos tokens: descrições de ferramenta curtas, só a tela mais recente no contexto, saídas menores, resumo da conversa mais cedo e capturas menores. Pode errar um pouco mais em telas complicadas"
            value={settings.economyMode ?? false}
            onChange={(v) => call('updateAgent', { economyMode: v })}
          />
          <Field label="Teclado do Digit" group hint="Em qualquer campo de texto: Completar, Reescrever, Resumir e Preencher com IA. Sempre mostra o texto antes de inserir; em campo de senha a IA fica desligada. Sem modelo, funciona como teclado comum">
            <div className="row-actions">
              <button className="btn" onClick={() => call('openKeyboardSettings')}>{settings.keyboardEnabled ? 'Ativado' : 'Ativar'}</button>
              <button className="btn" disabled={!settings.keyboardEnabled} onClick={() => call('pickKeyboard')}>Usar agora</button>
            </div>
          </Field>
          <Toggle
            label="Ok Digit"
            hint={settings.wakeWord && settings.wakeWordStatus
              ? `${settings.wakeWordRunning ? 'Ligado' : 'Parado'}: ${settings.wakeWordStatus}`
              : settings.wakeWordAvailable || !settings.micGranted
              ? 'Diga “Ok Digit” e o pedido. A escuta é local e usa mais bateria. Para confirmar, toque em Fazer ou diga “sim”'
              : 'Reconhecimento de voz offline indisponível. É preciso Android 12 ou mais e o pacote de voz offline. O Digit não usa a nuvem para isso'}
            value={!!settings.wakeWord}
            onChange={(v) => {
              if (v && !settings.micGranted) { call('requestMic'); return; }
              try { call('setWakeWord', { on: v }); } catch (e) { notify((e as Error).message); }
            }}
          />
          {settings.wakeWord && (
            <div className="suboption">
              <Toggle
                label="Conversa por voz"
                hint="Confirme e ouça a resposta por voz. Diga “tchau” para encerrar"
                value={settings.wakeSpeak !== false}
                onChange={(v) => call('setWakeSpeak', { on: v })}
              />
            </div>
          )}
          <CarModeField carApps={settings.carApps ?? []} />
          <Field label="Passos por pedido" hint={`Até ${settings.maxSteps} ações antes de parar. Cada pedido também para em 15 minutos`}>
            <input type="range" min={5} max={100} step={5} value={settings.maxSteps} onChange={(e) => call('updateAgent', { maxSteps: Number(e.target.value) })} />
          </Field>
          <Field
            label="Tokens por pedido"
            hint={(settings.runTokenLimit ?? 300000) === 0
              ? 'Sem limite: o pedido só para pelos passos ou pelo tempo'
              : `Para quando o pedido gastar ${fmtLimit(settings.runTokenLimit ?? 300000)} tokens (os que o provedor cobra; estimados se ele não informar). O anel da bolha enche conforme o gasto`}
          >
            <input
              type="range" min={0} max={10000000} step={100000} value={settings.runTokenLimit ?? 300000}
              onChange={(e) => call('updateAgent', { runTokenLimit: Number(e.target.value) })}
            />
            <input
              className="mono" type="number" inputMode="numeric" min={0} step={1000} key={settings.runTokenLimit}
              defaultValue={settings.runTokenLimit ?? 300000} aria-label="Limite exato de tokens"
              onBlur={(e) => call('updateAgent', { runTokenLimit: Math.max(0, Math.round(Number(e.target.value) || 0)) })}
            />
          </Field>
        </div>
      </Group>
      <Group title="Políticas de aprovação">
        <div className="pad">
          <ul className="policy-list small">
            <li><strong>Baixo risco</strong> roda sozinho: ler a tela, rolar, abrir um app, esperar.</li>
            <li><strong>Médio</strong> pergunta na primeira vez de cada pedido: digitar e tocar em botões comuns. Com “Sempre permitir” no cartão, para de perguntar naquele app.</li>
            <li><strong>Alto</strong> pergunta sempre e não pode ser desligado: enviar, pagar, comprar, apagar, ligar, SMS, terminal, APIs que alteram dados, digitar CPF, cartão ou senha.</li>
            <li>Tarefas agendadas podem digitar e tocar, mas tudo que pediria aprovação é negado.</li>
          </ul>
          {(settings.trustedApps ?? []).length > 0 && (
            <Field label="Apps com digitar e tocar liberados" group hint="Escolhidos em “Sempre permitir”. Nesses apps o agente digita e toca sem perguntar; enviar, pagar e apagar continuam pedindo sempre">
              <div className="chips">
                {(settings.trustedApps ?? []).map((pkg) => (
                  <button key={pkg} className="chip" onClick={() => call('updateAgent', { trustedApps: (settings.trustedApps ?? []).filter((x) => x !== pkg) })} aria-label={`Voltar a perguntar em ${pkg}`}>
                    {pkg} <Icon.close width={12} height={12} />
                  </button>
                ))}
              </div>
            </Field>
          )}
          <Field label="Apps proibidos para o agente" hint="Um pacote por linha (ex.: com.nu.production). Com um desses na frente, o agente não lê nem toca na tela, e não consegue abri-lo. Fica só neste aparelho">
            <textarea rows={3} className="mono" value={blocked} placeholder="com.nu.production" spellCheck={false} autoCapitalize="off"
              onChange={(e) => setBlocked(e.target.value)}
              onBlur={() => call('updateAgent', { blockedApps: blocked.split('\n').map((s) => s.trim()).filter(Boolean) })} />
          </Field>
        </div>
      </Group>
      <Group title="Execuções (traces)">
        <div className="pad">
          <p className="muted small">Cada pedido vira um registro local com passos, decisões, tempo e tokens estimados. Nada disso sai do aparelho.</p>
          <RunsPanel settings={settings} onClose={onClose} />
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
          <Toggle
            label="Trocar de modelo sozinho"
            hint="Se o modelo em uso e o reserva baterem no limite, ficarem sem saldo ou saírem do ar, a tarefa continua no próximo provedor com chave, sem você precisar mandar de novo"
            value={settings.autoFallback ?? true}
            onChange={(v) => call('updateAgent', { autoFallback: v })}
          />
          <Field label="Roteador: modelo para pedidos simples" hint="Pedidos curtos de um passo (abrir app, ligar lanterna, ver a hora) vão para este modelo, mais barato, rápido ou local; o resto vai para o modelo em uso. Se ele falhar, o modelo em uso assume">
            <select value={settings.routerSimpleProviderId ?? ''} onChange={(e) => call('updateAgent', { routerSimpleProviderId: e.target.value })}>
              <option value="">Desligado</option>
              {settings.providers.filter((p) => p.id !== settings.activeProviderId && p.hasKey).map((p) => (
                <option key={p.id} value={p.id}>{p.name} · {p.model}</option>
              ))}
            </select>
          </Field>
          <MoneyLimits settings={settings} />
          <Field label="Geração de imagem: provedor" hint="Precisa aceitar /images/generations (OpenAI, Together, Nebius e outros compatíveis). Peça &quot;gera uma imagem de…&quot; no chat">
            <select value={settings.imageProviderId ?? ''} onChange={(e) => call('updateAgent', { imageProviderId: e.target.value })}>
              <option value="">O provedor em uso</option>
              {settings.providers.filter((p) => p.hasKey).map((p) => (
                <option key={p.id} value={p.id}>{p.name}</option>
              ))}
            </select>
          </Field>
          <Field label="Geração de imagem: modelo" hint="Vazio usa gpt-image-1. Ex.: dall-e-3, black-forest-labs/FLUX.1-schnell">
            <input className="mono" defaultValue={settings.imageModel ?? ''} placeholder="gpt-image-1" autoCapitalize="off" spellCheck={false} onBlur={(e) => call('updateAgent', { imageModel: e.target.value })} />
          </Field>
          <Field label="Esperar o modelo" hint={`Desiste depois de ${settings.stallSeconds} s sem dados no meio da resposta, e ${settings.stallSeconds * 3} s até a primeira palavra (modelos de raciocínio e planos gratuitos demoram)`}>
            <input type="range" min={15} max={300} step={15} value={settings.stallSeconds} onChange={(e) => call('updateAgent', { stallSeconds: Number(e.target.value) })} />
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
      <Group title="Conversas">
        <div className="pad">
          <p className="muted small">Leva as conversas para outro aparelho num arquivo JSON. Chaves de API e tokens não vão junto; o que parecer chave no texto é apagado.</p>
          <div className="row-actions">
            <button className="btn" onClick={() => call('exportConversations')}>Exportar</button>
            <button className="btn" onClick={() => call('importConversations')}>Importar</button>
          </div>
          <p className="muted small">Conversa longa ficando cara? Compactar troca o começo da conversa aberta por um resumo; os próximos pedidos dela gastam bem menos.</p>
          <div className="row-actions">
            <button className="btn" onClick={() => call('compactNow')}>Compactar a conversa aberta</button>
          </div>
        </div>
      </Group>
      <Group title="Memória">
        {settings.memory.length === 0 && <p className="muted small pad">O agente guarda aqui o que aprender sobre você: preferências, endereços, e-mails e rotinas. Peça "lembre que…" no chat.</p>}
        {settings.memory.map((m) => (
          <div key={m.id} className="row">
            <div className="row-main"><span>{m.text}</span></div>
            <button className="icon-btn" aria-label="Esquecer" onClick={() => call('deleteMemory', { id: m.id })}><Icon.trash width={18} height={18} /></button>
          </div>
        ))}
        {settings.memory.length > 1 && (
          <div className="row">
            <div className="row-main"><span>Apagar tudo o que ele lembra</span><small>Segure o botão</small></div>
            <HoldButton label="Apagar toda a memória" onConfirm={() => call('clearMemory')}><Icon.trash width={18} height={18} /></HoldButton>
          </div>
        )}
      </Group>
      <LessonsGroup />
      <VisualMemoryPanel />
      <p className="muted small mono">{settings.workspace}</p>
    </div>
  );
}

/** Spending limits in dollars, from the price set on each provider (Modelos › Editar › Conexão e ajustes). */
function MoneyLimits({ settings }: { settings: Settings }) {
  const [run, setRun] = useState(String(settings.runCostLimitUsd ?? 0));
  const [day, setDay] = useState(String(settings.dailyCostLimitUsd ?? 0));
  const priced = settings.providers.some((p) => (p.priceIn ?? 0) > 0 || (p.priceOut ?? 0) > 0);
  return (
    <Field label="Gasto máximo (US$)" group hint={priced
      ? `Para o pedido quando o custo estimado chega ao limite. 0 = sem limite. Hoje: US$ ${(settings.spentTodayUsd ?? 0).toFixed(3)}`
      : 'Defina o preço por milhão de tokens em Modelos › Editar › Conexão e ajustes para o Digit calcular o custo'}>
      <div className="limits">
        <label><small>Por pedido</small><input inputMode="decimal" value={run} onChange={(e) => setRun(e.target.value)} onBlur={() => call('updateAgent', { runCostLimitUsd: run })} /></label>
        <label><small>Por dia</small><input inputMode="decimal" value={day} onChange={(e) => setDay(e.target.value)} onBlur={() => call('updateAgent', { dailyCostLimitUsd: day })} /></label>
      </div>
    </Field>
  );
}

/* ---------- Conta (Cloudflare) ---------- */

function Account({ settings }: { settings: Settings }) {
  const cloud = settings.cloud;
  const [url, setUrl] = useState(cloud.url || DEFAULT_CLOUD);
  const [email, setEmail] = useState(cloud.email ?? '');
  const [password, setPassword] = useState('');
  const [invite, setInvite] = useState('');
  const [mode, setMode] = useState<'login' | 'create'>('login');
  const [result, setResult] = useState<{ ok: boolean; message?: string } | 'pending' | null>(null);
  const [erase, setErase] = useState<'confirm' | 'pending' | { message?: string } | null>(null);
  useEffect(() => onNative((type, p) => { if (type === 'cloudDelete') setErase(p.ok ? null : { message: p.message ?? 'Não foi possível apagar' }); }), []);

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
          As conversas podem conter texto lido da tela do aparelho: elas ficam no banco da sua conta Cloudflare até você apagar.
        </p>
        <div className="actions">
          <button className="btn" onClick={() => call('cloudLogout')}>Sair</button>
          <button className="btn primary" onClick={() => call('cloudSync')}>Sincronizar agora</button>
        </div>
        <Group title="Apagar dados">
          <div className="pad">
            <p className="muted small">
              Apaga a conta e todas as conversas e configurações guardadas no servidor. Os dados deste celular não mudam. Não dá para desfazer.
            </p>
            {erase === 'confirm' ? (
              <div className="row-actions">
                <button className="btn" onClick={() => setErase(null)}>Cancelar</button>
                <button className="btn primary" onClick={() => { setErase('pending'); call('cloudDeleteAccount'); }}>Apagar de vez</button>
              </div>
            ) : (
              <button className="btn" disabled={erase === 'pending'} onClick={() => setErase('confirm')}>
                {erase === 'pending' ? 'Apagando…' : 'Apagar minha conta na nuvem'}
              </button>
            )}
            {erase && erase !== 'pending' && erase !== 'confirm' && <p className="test bad small">{erase.message}</p>}
          </div>
        </Group>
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
        A conta guarda suas conversas e configurações na nuvem do Digit, para aparecerem em outro celular. É opcional: sem conta, tudo continua funcionando só neste aparelho. Não é uma conta da Cloudflare; você só cria e-mail e senha aqui.
      </p>
      <Tabs value={mode} options={[{ key: 'login', label: 'Entrar' }, { key: 'create', label: 'Criar conta' }]} onChange={setMode} />
      <Field label="Servidor" hint="Já vem preenchido com o servidor do Digit. Só troque se você publicou o seu próprio">
        <input className="mono" value={url} inputMode="url" autoCapitalize="off" spellCheck={false} placeholder="https://" onChange={(e) => setUrl(e.target.value)} />
      </Field>
      <Field label="E-mail"><input type="email" value={email} autoCapitalize="off" onChange={(e) => setEmail(e.target.value)} /></Field>
      <Field label="Senha" hint={mode === 'create' ? 'Mínimo de 8 caracteres' : undefined}>
        <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} />
      </Field>
      {mode === 'create' && (
        <Field label="Código de convite" hint="O servidor do Digit é fechado: peça o código a quem cuida dele. Para entrar numa conta que já existe, não precisa">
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

/** Version, check for a newer release on GitHub, and download plus install it without a cable. */
function UpdateGroup({ settings }: { settings: Settings }) {
  const u = settings.update;
  const [guide, setGuide] = useState(false);
  const busy = u.status === 'checking' || u.status === 'downloading' || u.status === 'installing';
  const when = u.lastCheckAt ? new Date(u.lastCheckAt).toLocaleString('pt-BR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' }) : null;
  const line =
    u.status === 'checking' ? 'Verificando…'
    : u.status === 'downloading' ? `Baixando… ${u.progress}%`
    : u.status === 'installing' ? (u.message ?? 'Instalando…')
    : u.status === 'available' && u.info ? `Nova versão ${u.info.version} · ${u.info.sizeMb.toFixed(1)} MB`
    : u.status === 'error' ? (u.message ?? 'Falhou')
    : u.status === 'uptodate' ? `Você está na versão mais nova${when ? ` · verificado ${when}` : ''}`
    : 'Toque para verificar';
  return (
    <Group title="Atualização">
      <div className="row">
        <span className={`ring ${u.status === 'uptodate' ? 'done' : ''}`} />
        <div className="row-main">
          <span>Digit {settings.version}</span>
          <small className={u.status === 'error' ? 'test bad' : ''}>{line}</small>
          {u.status === 'available' && (u.message || u.info?.notes) && <small>{u.message ?? u.info?.notes}</small>}
          {u.status === 'downloading' && <progress className="bar" max={100} value={u.progress} />}
        </div>
        {u.status === 'available'
          ? <button className="btn sm primary" onClick={() => setGuide(true)}>Atualizar</button>
          : u.status === 'error' && u.info
            ? <button className="btn sm" onClick={() => setGuide(true)}>Como instalar</button>
            : <button className="btn sm" disabled={busy} onClick={() => call('checkUpdate')}>Verificar</button>}
      </div>
      <p className="muted small pad">O Digit não instala apps sozinho, para não ser confundido com app malicioso. Atualizar mostra como instalar pelo cabo (recomendado) ou pelo navegador, com o SHA-256 para conferir.</p>
      <InstallGuide info={guide ? u.info ?? null : null} onClose={() => setGuide(false)} />
    </Group>
  );
}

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
      <UpdateGroup settings={settings} />
      <Group title="Privacidade e permissões">
        <div className="pad privacy small">
          <p><strong>O que sai do celular.</strong> Para agir, o Digit lê a tela (texto dos elementos) e, quando precisa, tira capturas de tela. Isso, as suas mensagens e os resultados das ferramentas são enviados ao provedor de IA que você configurou ({settings.providers.find((p) => p.id === settings.activeProviderId)?.name ?? 'nenhum ainda'}). O que está aberto na tela pode incluir mensagens, dados pessoais e bancários: o provedor recebe o que o agente vê.</p>
          <p><strong>Sempre pede a sua aprovação</strong> para: terminal, APIs que alteram dados, ligações e SMS, bloquear a tela e tocar em botões como Enviar, Pagar, Comprar, Confirmar e Apagar. O cartão mostra o que será enviado antes de você permitir.</p>
          <p><strong>Fica no aparelho:</strong> chaves de API (Keystore do Android). <strong>Só vai para a nuvem se você entrar numa conta</strong> (opcional): conversas, que podem conter texto lido da tela, e configurações sem chaves.</p>
          <p><strong>Acessibilidade</strong> dá controle total do aparelho ao Digit. Ative só se confiar no provedor de IA escolhido e desative em Configurações › Acessibilidade quando não estiver usando.</p>
        </div>
      </Group>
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


/** Automação por notificação: apps whose notifications the agent summarizes or reacts to, each with its own routine. */
function NotifAutomation({ settings }: { settings: Settings }) {
  const rules = settings.notifRules ?? [];
  const [apps, setApps] = useState<{ pkg: string; label: string }[] | null>(null);
  const [pick, setPick] = useState('');
  const save = (next: NotifRule[]) => call('updateAgent', { notifRules: next });
  const patch = (pkg: string, p: Partial<NotifRule>) => save(rules.map((r) => (r.pkg === pkg ? { ...r, ...p } : r)));
  return (
    <Field label="Automação por notificação" group hint="Quando chega notificação de um app escolhido, o agente resume e te avisa, ou roda a rotina que você escreveu. Rotinas rodam como tarefa agendada: o que pediria aprovação é negado. Tudo fica em Execuções">
      {!settings.notifAccess && <button className="btn" onClick={() => call('openNotifAccess')}>Permitir acesso a notificações</button>}
      {rules.map((r) => (
        <div key={r.pkg} className="notif-rule">
          <div className="notif-head">
            <span>{r.label}</span>
            <span className="grow" />
            <Tabs value={r.mode} options={[{ key: 'summary', label: 'Resumir' }, { key: 'routine', label: 'Rotina' }]} onChange={(k) => patch(r.pkg, { mode: k as NotifRule['mode'] })} />
            <button className="icon-btn sm" aria-label="Remover" onClick={() => save(rules.filter((x) => x.pkg !== r.pkg))}><Icon.close width={16} height={16} /></button>
          </div>
          {r.mode === 'routine' && (
            <textarea rows={2} defaultValue={r.routine} placeholder="Ex.: se for pedido de orçamento, responda que retorno em 1 hora" onBlur={(e) => patch(r.pkg, { routine: e.target.value })} />
          )}
        </div>
      ))}
      {apps ? (
        <div className="notif-add">
          <select value={pick} onChange={(e) => setPick(e.target.value)}>
            <option value="">Escolha um app</option>
            {apps.filter((a) => !rules.some((r) => r.pkg === a.pkg)).map((a) => <option key={a.pkg} value={a.pkg}>{a.label}</option>)}
          </select>
          <button className="btn" disabled={!pick} onClick={() => {
            const a = apps.find((x) => x.pkg === pick);
            if (a) save([...rules, { pkg: a.pkg, label: a.label, mode: 'summary', routine: '', enabled: true }]);
            setPick('');
          }}>Adicionar</button>
        </div>
      ) : (
        <button className="btn" onClick={() => { try { setApps(call<{ pkg: string; label: string }[]>('listApps') ?? []); } catch { setApps([]); } }}>Adicionar app</button>
      )}
    </Field>
  );
}

const fmtLimit = (n: number) => (n >= 1_000_000 ? `${(n / 1_000_000).toLocaleString('pt-BR', { maximumFractionDigits: 2 })} milhões de` : `${Math.round(n / 1000)} mil`);

