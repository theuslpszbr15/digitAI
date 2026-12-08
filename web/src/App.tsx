import { AnimatePresence, motion } from 'motion/react';
import { ThinkingOrb } from 'thinking-orbs';
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { call, onNative, onOneOff, setBackHandler, type AgentState, type Attachment, type Insets, type Item, type SandboxState, type Settings } from './bridge';
import { Drawer } from './components/Drawer';
import { Icon } from './components/Icons';
import { Message, Trail, ease } from './components/Message';
import { BeamWhenBusy } from './components/BeamWhenBusy';
import { ModelChip } from './components/ModelSwitcher';
import { SettingsSheet, sheetNav, type Tab } from './components/Settings';
import { Sandbox } from './components/Sandbox';
import { applyTheme } from './theme';

const suggestions = [
  { t: 'Abra o YouTube', s: 'e pesquise lo-fi para estudar' },
  { t: 'Quanto de bateria', s: 'e que horas são agora' },
  { t: 'Responda no WhatsApp', s: '“chego em 10 min” para a última conversa' },
  { t: 'Liste meus repositórios', s: 'do GitHub pela API' },
  { t: 'Ative o não perturbe', s: 'nas configurações rápidas' },
];

type Block = { kind: 'one'; item: Exclude<Item, { kind: 'tool' }> } | { kind: 'trail'; id: number; tools: Extract<Item, { kind: 'tool' }>[] };

export default function App() {
  const initial = useRef(call<{ state: AgentState; settings: Settings; sandbox: SandboxState; insets?: Insets }>('snapshot')).current;
  const [state, setState] = useState<AgentState>(initial.state);
  const [settings, setSettings] = useState<Settings>(initial.settings);
  const [sandbox, setSandbox] = useState<SandboxState>(initial.sandbox);
  const [sheet, setSheet] = useState<{ tab?: Tab } | null>(null);
  const [drawer, setDrawer] = useState(false);
  const [text, setText] = useState('');
  const [attachments, setAttachments] = useState<Attachment[]>([]);
  const [notice, setNotice] = useState<string | null>(null);
  const [planFirst, setPlanFirst] = useState(false);
  const listRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLTextAreaElement>(null);

  useState(() => initial.insets && applyInsets(initial.insets));

  useEffect(
    () =>
      onNative((type, p) => {
        if (type === 'state') setState(p);
        else if (type === 'settings') setSettings(p);
        else if (type === 'sandbox') setSandbox(p);
        else if (type === 'insets') applyInsets(p);
      }),
    [],
  );

  const growInput = () => {
    const el = inputRef.current;
    if (el) { el.style.height = 'auto'; el.style.height = Math.min(el.scrollHeight, 160) + 'px'; }
  };

  // Images, voice and share/tile hand-offs arrive as one-off events: they fill the composer and never send by themselves.
  useEffect(() => {
    const takePrefill = () => {
      const pre = call<{ text?: string; focus?: boolean } | null>('takePrefill');
      if (!pre) return;
      if (pre.text) setText((t) => (t ? `${t}\n${pre.text}` : pre.text!));
      if (pre.focus) setTimeout(() => { inputRef.current?.focus(); growInput(); }, 120);
    };
    const off = onOneOff((type, p) => {
      if (type === 'attachment') setAttachments((a) => (a.some((x) => x.id === p.id) ? a : [...a, p]));
      else if (type === 'attachmentError') setNotice(p.message);
      else if (type === 'voice') {
        if (p.error) setNotice(p.error);
        else if (p.text) { setText((t) => (t ? `${t} ${p.text}` : p.text)); setTimeout(growInput, 0); inputRef.current?.focus(); }
      } else if (type === 'prefillReady') takePrefill();
    });
    takePrefill();
    return off;
  }, []);

  useEffect(() => {
    if (!notice) return;
    const t = setTimeout(() => setNotice(null), 4000);
    return () => clearTimeout(t);
  }, [notice]);

  useEffect(() => { applyTheme(settings.theme, settings.systemDark ?? true); }, [settings.theme, settings.systemDark]);

  useEffect(() => {
    setBackHandler(() => {
      if (sheet) { if (!sheetNav.back?.()) setSheet(null); return true; }
      if (drawer) { setDrawer(false); return true; }
      return false;
    });
  }, [sheet, drawer]);

  useLayoutEffect(() => {
    const el = listRef.current;
    if (el) el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' });
  }, [state.items, state.approval]);

  const blocks = useMemo(() => {
    const out: Block[] = [];
    for (const item of state.items) {
      const last = out[out.length - 1];
      if (item.kind === 'tool') {
        if (last?.kind === 'trail') last.tools.push(item);
        else out.push({ kind: 'trail', id: item.id, tools: [item] });
      } else out.push({ kind: 'one', item });
    }
    return out;
  }, [state.items]);

  const provider = settings.providers.find((p) => p.id === settings.activeProviderId) ?? settings.providers[0];
  const needsProvider = !provider;
  const needsA11y = !settings.permissions.accessibilityConnected;
  const empty = state.items.length === 0;
  const waitingTool = state.items.some((i) => i.kind === 'tool' && !i.done);

  const send = (value = text) => {
    const v = value.trim();
    if (!v && attachments.length === 0) return;
    if (state.question) {
      if (!v) return;
      call('answerQuestion', { id: state.question.id, answer: v });
    } else {
      if (state.running) return;
      if (needsProvider) { setSheet({ tab: 'models' }); return; }
      if (attachments.length > 0 && !provider?.vision) {
        setNotice('Este modelo não aceita imagens. Em Modelos › Editar, ligue "Visão" se ele for compatível.');
        return;
      }
      call('send', { text: v, attachments: attachments.map((a) => a.id), plan: planFirst });
      setAttachments([]);
    }
    setText('');
    if (inputRef.current) inputRef.current.style.height = 'auto';
  };

  const removeAttachment = (id: string) => {
    call('removeAttachment', { id });
    setAttachments((a) => a.filter((x) => x.id !== id));
  };
  const canSend = text.trim().length > 0 || (attachments.length > 0 && !state.question);

  if (sandbox.enabled) {
    return (
      <div className="app">
        <Sandbox sb={sandbox} settings={settings} onExit={() => call('sandboxEnable', { on: false })} onSettings={() => setSheet({ tab: 'models' })} />
        <AnimatePresence>
          {sheet && <SettingsSheet key="sheet" settings={settings} initialTab={sheet.tab} onClose={() => setSheet(null)} />}
        </AnimatePresence>
      </div>
    );
  }

  return (
    <div className="app">
      <header className="top">
        <button className="icon-btn" onClick={() => setDrawer(true)} aria-label="Conversas"><Icon.menu /></button>
        <div className="brand"><span className="mark" aria-hidden /><span className="wordmark">Digit</span></div>
        <div className="top-actions">
          <button className="sb-enter" onClick={() => call('sandboxEnable', { on: true })} disabled={state.running} aria-label="Entrar na sandbox (apps falsos)"><span className="sb-dot-mark" />Sandbox</button>
          <button className="icon-btn" onClick={() => call('newConversation')} disabled={empty || state.running} aria-label="Nova conversa"><Icon.newChat /></button>
          <button className="icon-btn" onClick={() => setSheet({})} aria-label="Configurações"><Icon.settings /></button>
        </div>
      </header>
      {!sheet && <UpdateBar settings={settings} />}

      <main className="log" ref={listRef}>
        {empty ? (
          <motion.section className="empty" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.32, ease }}>
            <div className="hero">
              <span className="hero-mark" aria-hidden><span /></span>
              <h1>O que eu faço no seu celular?</h1>
              <p className="muted">Eu leio a tela, toco e digito por você. Antes de enviar, pagar ou apagar, eu peço.</p>
            </div>
            {(needsProvider || needsA11y) ? (
              <div className="setup">
                <SetupRow done={!needsProvider} title="Conectar um modelo" sub="Cole a chave de um provedor" onClick={() => setSheet({ tab: 'models' })} />
                <SetupRow done={!needsA11y} title="Permitir controle da tela" sub="Acessibilidade › Digit — agente" onClick={() => setSheet({ tab: 'perms' })} />
              </div>
            ) : (
              <div className="sugs">
                {suggestions.map((s, i) => (
                  <motion.button key={s.t} className="sug" onClick={() => send(`${s.t} ${s.s}`)} initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.24, ease, delay: 0.06 + i * 0.03 }}>
                    <span>{s.t}</span>
                    <small>{s.s}</small>
                  </motion.button>
                ))}
              </div>
            )}
          </motion.section>
        ) : (
          <div className="col">
            {blocks.map((b) => (b.kind === 'trail' ? <Trail key={`t${b.id}`} tools={b.tools} /> : <Message key={b.item.id} item={b.item} />))}

            {state.running && !waitingTool && !state.approval && !state.question && !state.plan && (
              <motion.div className="thinking" initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ duration: 0.2, ease }}>
                <ThinkingOrb state="solving" size={20} />
                <AnimatePresence mode="wait" initial={false}>
                  <motion.span
                    key={state.status.startsWith('Pensando') ? 'Pensando' : state.status || 'Pensando'}
                    className="thinking-text shimmer"
                    initial={{ opacity: 0, y: 4, filter: 'blur(4px)' }}
                    animate={{ opacity: 1, y: 0, filter: 'blur(0px)' }}
                    exit={{ opacity: 0, y: -4, filter: 'blur(4px)' }}
                    transition={{ duration: 0.2, ease }}
                  >
                    {state.status.startsWith('Pensando') ? 'Pensando' : state.status || 'Pensando'}
                  </motion.span>
                </AnimatePresence>
              </motion.div>
            )}

            <AnimatePresence>
              {state.question && (
                <motion.div key={`q${state.question.id}`} className="question" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }}>
                  <p>{state.question.text}</p>
                  {state.question.options.length > 0 && (
                    <div className="options">
                      {state.question.options.map((o) => (
                        <button key={o} className="option" onClick={() => call('answerQuestion', { id: state.question!.id, answer: o })}>{o}</button>
                      ))}
                    </div>
                  )}
                  <small className="muted small">Ou escreva a resposta abaixo</small>
                </motion.div>
              )}
            </AnimatePresence>

            <AnimatePresence>
              {state.plan && (
                <motion.div key={`p${state.plan.id}`} className="approval" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }}>
                  <div className="approval-head"><Icon.shield width={16} height={16} /><span>Plano (nada foi executado ainda)</span></div>
                  <ol className="sb-plan">{state.plan.steps.map((s, i) => <li key={i}>{s}</li>)}</ol>
                  <div className="actions">
                    <button className="btn" onClick={() => call('decidePlan', { id: state.plan!.id, mode: 'cancel' })}>Cancelar</button>
                    <button className="btn" onClick={() => call('decidePlan', { id: state.plan!.id, mode: 'step' })}>Passo a passo</button>
                    <button className="btn primary" onClick={() => call('decidePlan', { id: state.plan!.id, mode: 'all' })}>Aprovar tudo</button>
                  </div>
                </motion.div>
              )}
            </AnimatePresence>

            <AnimatePresence>
              {state.approval && (
                <motion.div key={state.approval.id} className="approval" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }}>
                  <div className="approval-head">
                    <Icon.shield width={16} height={16} />
                    <span>Permitir <span className="mono">{state.approval.tool}</span></span>
                    {state.approval.risk && <span className={`sb-risk ${state.approval.risk}`}>Risco {({ LOW: 'Baixo', MEDIUM: 'Médio', HIGH: 'Alto' } as Record<string, string>)[state.approval.risk] ?? state.approval.risk}</span>}
                  </div>
                  <div className="sb-split">
                    <div>
                      <pre>{state.approval.summary}</pre>
                      {state.approval.reason && <small className="muted">{state.approval.reason}</small>}
                    </div>
                    {state.approval.image && <img className="approval-shot" src={state.approval.image} alt="Tela no momento do pedido (dados sensíveis tampados)" />}
                  </div>
                  <div className="actions">
                    <button className="btn" onClick={() => call('approve', { id: state.approval!.id, allow: false })}>Negar</button>
                    <button className="btn primary" onClick={() => call('approve', { id: state.approval!.id, allow: true })}>Permitir</button>
                  </div>
                </motion.div>
              )}
            </AnimatePresence>
          </div>
        )}
      </main>

      <footer className="dock">
        {state.todos.length > 0 && !empty && <Steps todos={state.todos} />}
        {notice && (
          <motion.p className="note note-error" role="status" initial={{ opacity: 0, y: 8, scale: 0.98, filter: 'blur(4px)' }} animate={{ opacity: 1, y: 0, scale: 1, filter: 'blur(0px)' }} transition={{ duration: 0.22, ease }}>
            <Icon.alert width={16} height={16} /><span>{notice}</span>
          </motion.p>
        )}
        <BeamWhenBusy busy={state.running} light={settings.theme === 'claro' || (settings.theme === 'sistema' && settings.systemDark === false)}>
        <div className="composer">
          {attachments.length > 0 && (
            <div className="attach-strip">
              {attachments.map((a) => (
                <div key={a.id} className="thumb">
                  <img src={a.thumb} alt="Imagem anexada" />
                  <button onClick={() => removeAttachment(a.id)} aria-label="Remover imagem"><Icon.close width={12} height={12} /></button>
                </div>
              ))}
              {!provider?.vision && <span className="thumb-note">Modelo sem visão</span>}
            </div>
          )}
          <textarea
            ref={inputRef}
            rows={1}
            value={text}
            placeholder={state.question ? 'Responder ao Digit' : 'Peça ao Digit'}
            onChange={(e) => { setText(e.target.value); growInput(); }}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); }
            }}
          />
          <div className="composer-bar">
            {!state.question && (
              <button className="ghost" onClick={() => call('pickImage')} disabled={attachments.length >= 4} aria-label="Anexar imagem"><Icon.plus width={20} height={20} /></button>
            )}
            {needsProvider
              ? <button className="mchip" onClick={() => setSheet({ tab: 'models' })}><span className="status bad" /><span className="mchip-name plain">Conectar modelo</span></button>
              : <ModelChip settings={settings} disabled={state.running} onManage={() => setSheet({ tab: 'models' })} />}
            {!needsProvider && !state.question && (
              <button className={`plan-chip ${planFirst ? 'on' : ''}`} aria-pressed={planFirst} onClick={() => setPlanFirst((v) => !v)} disabled={state.running} title="Mostra o plano antes de tocar em qualquer coisa">
                Planejar
              </button>
            )}
            <span className="grow" />
            {settings.voiceAvailable && !text.trim() && !state.running && (
              <button className="ghost" onClick={() => call('voiceInput')} aria-label="Falar"><Icon.mic width={20} height={20} /></button>
            )}
            {state.running && !(state.question && text.trim()) ? (
              <button className="send" onClick={() => call('stop')} aria-label="Parar"><Icon.stop width={16} height={16} /></button>
            ) : (
              <button className="send" disabled={!canSend} onClick={() => send()} aria-label="Enviar"><Icon.up width={18} height={18} /></button>
            )}
          </div>
        </div>
        </BeamWhenBusy>
        <p className="foot">O Digit pode errar. Ações sensíveis pedem a sua aprovação.</p>
      </footer>

      <Drawer
        open={drawer}
        conversations={state.conversations}
        currentId={state.currentId}
        running={state.running}
        settings={settings}
        sync={state.sync}
        onClose={() => setDrawer(false)}
        onAccount={() => { setDrawer(false); setSheet({ tab: 'account' }); }}
      />

      <AnimatePresence>
        {sheet && <SettingsSheet key="sheet" settings={settings} initialTab={sheet.tab} onClose={() => setSheet(null)} />}
      </AnimatePresence>
    </div>
  );
}

function Steps({ todos }: { todos: AgentState['todos'] }) {
  const [open, setOpen] = useState(false);
  const done = todos.filter((t) => t.done).length;
  const current = todos.find((t) => !t.done);
  return (
    <div className="steps">
      <button className="steps-head" onClick={() => setOpen((o) => !o)}>
        <span className="steps-count mono">{done}/{todos.length}</span>
        <span className="steps-now">{current ? current.text : 'Todos os passos concluídos'}</span>
        <Icon.chevron className={`chev ${open ? 'open' : ''}`} width={16} height={16} />
      </button>
      {open && (
        <ol className="steps-list">
          {todos.map((t) => (
            <li key={t.id} className={t.done ? 'done' : ''}>
              <span className={`ring ${t.done ? 'done' : ''}`} />
              <span>{t.text}</span>
            </li>
          ))}
        </ol>
      )}
    </div>
  );
}

/** Update without a cable: the new version is offered right on the main screen, downloads with progress and hands off to Android's installer. */
function UpdateBar({ settings }: { settings: Settings }) {
  const u = settings.update;
  const [hidden, setHidden] = useState<string | null>(null);
  const version = u.info?.version ?? '';
  const show = (u.status === 'available' && hidden !== version) || u.status === 'downloading' || u.status === 'installing' || (u.status === 'error' && !!u.info && hidden !== version);
  return (
    <AnimatePresence>
      {show && (
        <motion.div className={`updbar ${u.status}`} role="status" initial={{ opacity: 0, y: -6 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: -6 }} transition={{ duration: 0.22, ease }}>
          <span className="updbar-icon"><Icon.down width={16} height={16} /></span>
          <span className="updbar-text">
            {u.status === 'downloading' ? <>Baixando Digit {version}<small className="mono">{u.progress}%</small></>
              : u.status === 'installing' ? <>{u.message ?? 'Confirme a instalação na tela do Android'}</>
              : u.status === 'error' ? <>Não deu para atualizar<small>{u.message}</small></>
              : <>Digit {version} disponível<small>{u.info?.notes ?? `${u.info?.sizeMb.toFixed(1)} MB`}</small></>}
          </span>
          {(u.status === 'available' || u.status === 'error') && (
            <>
              <button className="btn sm primary" onClick={() => call('installUpdate')}>{u.status === 'error' ? 'Tentar de novo' : 'Atualizar'}</button>
              <button className="icon-btn sm" onClick={() => setHidden(version)} aria-label="Depois"><Icon.close width={16} height={16} /></button>
            </>
          )}
          {u.status === 'downloading' && <span className="updbar-progress" style={{ transform: `scaleX(${u.progress / 100})` }} />}
        </motion.div>
      )}
    </AnimatePresence>
  );
}

function SetupRow({ done, title, sub, onClick }: { done: boolean; title: string; sub: string; onClick: () => void }) {
  return (
    <button className="setup-row" onClick={onClick} disabled={done}>
      <span className={`ring ${done ? 'done' : ''}`} />
      <span className="row-main">
        <span>{title}</span>
        <small>{done ? 'Pronto' : sub}</small>
      </span>
      {!done && <Icon.chevron width={16} height={16} />}
    </button>
  );
}

function applyInsets(i: Insets) {
  const s = document.documentElement.style;
  s.setProperty('--safe-top', `${i.top}px`);
  s.setProperty('--safe-bottom', `${i.bottom}px`);
  s.setProperty('--safe-left', `${i.left}px`);
  s.setProperty('--safe-right', `${i.right}px`);
}
