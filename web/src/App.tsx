import { AnimatePresence, motion } from 'motion/react';
import { ThinkingOrb } from 'thinking-orbs';
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { call, onNative, onOneOff, setBackHandler, type AgentState, type Attachment, type Insets, type Item, type Settings } from './bridge';
import { Drawer } from './components/Drawer';
import { Icon, toolMeta } from './components/Icons';
import { Logo } from './components/Logo';
import { InstallGuide } from './components/InstallGuide';
import { loadShortcuts } from './components/Shortcuts';
import { ArtifactHost } from './components/Artifact';
import { TeamStrip } from './components/Extras';
import { Message, Trail, ease } from './components/Message';
import { BeamWhenBusy } from './components/BeamWhenBusy';
import { AnimatedNumber, SwapIcon, TextMorph } from './components/motion';
import { ModelChip } from './components/ModelSwitcher';
import { SettingsSheet, sheetNav, type Tab } from './components/Settings';
import { SlashMenu, buildCommands, filterCommands, type SlashCommand } from './components/Slash';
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
  const initial = useRef(call<{ state: AgentState; settings: Settings; insets?: Insets }>('snapshot')).current;
  const [state, setState] = useState<AgentState>(initial.state);
  const [settings, setSettings] = useState<Settings>(initial.settings);
  const [sheet, setSheet] = useState<{ tab?: Tab } | null>(null);
  const [drawer, setDrawer] = useState(false);
  const [text, setText] = useState('');
  /** The composer is correcting the last request (Editar) instead of sending a new one. */
  const [editing, setEditing] = useState(false);
  /** Pensar mais / Rápido for the next request only: '' = the provider's own setting. */
  const [effort, setEffort] = useState<'' | 'high' | 'low'>('');
  const [modeOpen, setModeOpen] = useState(false);
  const [recordRun, setRecordRun] = useState(false);
  const modeBtn = useRef<HTMLButtonElement>(null);
  useEffect(() => { if (state.running || sheet) setModeOpen(false); }, [state.running, sheet]);
  const [attachments, setAttachments] = useState<Attachment[]>([]);
  const [notice, setNotice] = useState<string | null>(null);
  const [planFirst, setPlanFirst] = useState(false);
  const [planDraft, setPlanDraft] = useState<string[] | null>(null);
  const planId = state.plan?.id;
  useEffect(() => { setPlanDraft(null); }, [planId]);
  const listRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLTextAreaElement>(null);

  useState(() => initial.insets && applyInsets(initial.insets));

  useEffect(
    () =>
      onNative((type, p) => {
        if (type === 'state') setState(p);
        else if (type === 'settings') setSettings(p);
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
      if (type === 'toast') setNotice(p.message);
      else if (type === 'attachment') setAttachments((a) => (a.some((x) => x.id === p.id) ? a : [...a, p]));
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
  const lastUserId = [...state.items].reverse().find((i) => i.kind === 'user')?.id;
  const lastAiId = [...state.items].reverse().find((i) => i.kind === 'assistant')?.id;
  // Home buttons: learned shortcuts first, then the user's own recent requests, then the starters.
  const quick = useMemo(() => {
    if (!empty) return [];
    const shortcuts = loadShortcuts().slice(0, 3).map((s) => ({ kind: 'sc', t: s.name, s: `Atalho · ${s.steps.length} passos`, send: `Rode o atalho "${s.name}"` }));
    let recent: string[] = [];
    try { recent = call<string[]>('recentPrompts') ?? []; } catch { /* first run */ }
    const mine = recent.filter((r) => !shortcuts.some((s) => s.t === r)).slice(0, 5 - shortcuts.length)
      .map((r) => ({ kind: 'recent', t: r, s: 'Pedir de novo', send: r }));
    const starters = suggestions.map((s) => ({ kind: '', t: s.t, s: s.s, send: `${s.t} ${s.s}` }));
    return [...shortcuts, ...mine, ...starters].slice(0, 5);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [empty, state.currentId]);
  const waitingTool = state.items.some((i) => i.kind === 'tool' && !i.done);

  const send = (value = text) => {
    const v = value.trim();
    if (!v && attachments.length === 0) return;
    if (state.question) {
      if (!v) return;
      call('answerQuestion', { id: state.question.id, answer: v });
    } else {
      if (state.running) {
        // A message while it works corrects the run in progress.
        if (v) call('send', { text: v });
        setText('');
        return;
      }
      if (needsProvider) { setSheet({ tab: 'models' }); return; }
      if (attachments.length > 0 && !provider?.vision) {
        setNotice('Este modelo não aceita imagens. Em Modelos › Editar, ligue "Visão" se ele for compatível.');
        return;
      }
      if (editing) { call('editLast', { text: v }); setEditing(false); }
      else call('send', { text: v, attachments: attachments.map((a) => a.id), plan: planFirst, effort, record: recordRun }); setRecordRun(false);
      setAttachments([]);
    }
    setText('');
    if (inputRef.current) inputRef.current.style.height = 'auto';
  };

  // "/" commands: only on a fresh request (not while answering a question or correcting a run).
  const slashOpen = text.startsWith('/') && !text.includes('\n') && !state.question && !state.running && !editing;
  const [slashActive, setSlashActive] = useState(0);
  const slashCommands = useMemo(() => slashOpen ? buildCommands(settings, {
    setText: (t) => { setText(t); setTimeout(() => { inputRef.current?.focus(); growInput(); }, 0); },
    setPlanFirst, setEffort, setRecord: setRecordRun,
    send: (t) => send(t),
    openSettings: (tab) => setSheet({ tab: tab as Tab }),
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }) : [], [slashOpen, settings]);
  const pickSlash = (c: SlashCommand) => { setSlashActive(0); c.run(); };

  const removeAttachment = (id: string) => {
    call('removeAttachment', { id });
    setAttachments((a) => a.filter((x) => x.id !== id));
  };
  const canSend = text.trim().length > 0 || (attachments.length > 0 && !state.question);

  return (
    <div className="app">
      <header className="top">
        <button className="icon-btn" onClick={() => setDrawer(true)} aria-label="Conversas"><Icon.menu /></button>
        <div className="brand">
          <Logo size={22} className="mark" /><span className="wordmark">Digit</span>
          {settings.localOnly && <span className="local-badge" title="Modo local: só modelos da sua rede, sem web e sem nuvem">LOCAL</span>}
        </div>
        <div className="top-actions">
          <button className="icon-btn" onClick={() => call('newConversation')} disabled={empty || state.running} aria-label="Nova conversa"><Icon.newChat /></button>
          <button className="icon-btn" onClick={() => setSheet({})} aria-label="Configurações"><Icon.settings /></button>
        </div>
      </header>
      {!sheet && <UpdateBar settings={settings} />}

      <main className="log" ref={listRef}>
        {empty ? (
          <motion.section className="empty" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.32, ease }}>
            <div className="hero">
              <span className="hero-mark" aria-hidden><Logo size={36} /></span>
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
                {quick.map((s, i) => (
                  <motion.button key={s.t + i} className={`sug ${s.kind}`} onClick={() => send(s.send)} initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.24, ease, delay: 0.06 + i * 0.03 }}>
                    <span>{s.t}</span>
                    <small>{s.s}</small>
                  </motion.button>
                ))}
                <button className="link-btn small features-link" onClick={() => setSheet({ tab: 'features' })}>Ver tudo o que o Digit faz e o que falta ligar</button>
              </div>
            )}
          </motion.section>
        ) : (
          <motion.div className="col" key={state.currentId ?? 'new'} initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ duration: 0.2, ease }}>
            {blocks.map((b) => (b.kind === 'trail' ? <Trail key={`t${b.id}`} tools={b.tools} /> : <Message key={b.item.id} item={b.item} last={!state.running && (b.item.id === lastUserId || b.item.id === lastAiId)} onEdit={(t) => { setText(t); setEditing(true); inputRef.current?.focus(); }} />))}

            {state.running && !waitingTool && !state.approval && !state.question && !state.plan && (
              <motion.div className="thinking" initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ duration: 0.2, ease }}>
                <ThinkingOrb state="solving" size={20} />
                <TextMorph className="thinking-text">{statusText(state.status)}</TextMorph>
                {(state.step ?? 0) > 0 && <span className="step-count mono">passo {state.step}/{state.maxSteps}</span>}
              </motion.div>
            )}
            {state.running && [...state.items].reverse().find((i) => i.kind === 'tool')?.name?.startsWith('browser_') && (
              <button className="plan-chip" onClick={() => setSheet({ tab: 'browser' })}>Ver o navegador</button>
            )}
            {(state.subagents?.length ?? 0) > 0 && <TeamStrip cards={state.subagents!} />}

            <AnimatePresence>
              {!state.running && state.lastRun && (
                <motion.div key={`v${state.lastRun}`} className="verdict" initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }}>
                  <span>Ele fez o que você pediu?</span>
                  <button className="chip" onClick={() => call('verdict', { id: state.lastRun, verdict: 'ok' })}>Fez certo</button>
                  <button className="chip" onClick={() => call('verdict', { id: state.lastRun, verdict: 'wrong' })}>Fez errado</button>
                  <button className="chip" onClick={() => { try { call('undoLast', { id: state.lastRun }); } catch (e) { setNotice(e instanceof Error ? e.message : 'Não deu para desfazer'); } }}>Desfazer</button>
                  <button className="icon-btn sm" aria-label="Agora não" onClick={() => call('dismissVerdict')}><Icon.close width={14} height={14} /></button>
                </motion.div>
              )}
              {!state.running && state.outcomeKind === 'stopped' && (
                <motion.div key="continue" className="verdict" initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }}>
                  <span>Parou num limite.</span>
                  <button className="chip" onClick={() => send('Continue de onde parou.')}>Continuar</button>
                </motion.div>
              )}
            </AnimatePresence>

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
                  {planDraft ? (
                    <div className="plan-edit">
                      {planDraft.map((s, i) => (
                        <div key={i} className="plan-edit-row">
                          <span className="mono muted small">{i + 1}</span>
                          <input value={s} aria-label={`Passo ${i + 1}`} onChange={(e) => setPlanDraft(planDraft.map((x, j) => (j === i ? e.target.value : x)))} />
                          <button className="icon-btn" aria-label={`Tirar o passo ${i + 1}`} onClick={() => setPlanDraft(planDraft.filter((_, j) => j !== i))}><Icon.close width={14} height={14} /></button>
                        </div>
                      ))}
                      <button className="btn sm" onClick={() => setPlanDraft([...planDraft, ''])}><Icon.plus width={14} height={14} /> Passo</button>
                    </div>
                  ) : (
                    <ol className="sb-plan">{state.plan.steps.map((s, i) => <li key={i}>{s}</li>)}</ol>
                  )}
                  <div className="actions">
                    <button className="btn" onClick={() => { setPlanDraft(null); call('decidePlan', { id: state.plan!.id, mode: 'cancel' }); }}>Cancelar</button>
                    {!planDraft && <button className="btn" onClick={() => setPlanDraft([...state.plan!.steps])}>Editar</button>}
                    <button className="btn" onClick={() => { call('decidePlan', { id: state.plan!.id, mode: 'step', steps: planDraft ?? undefined }); setPlanDraft(null); }}>Passo a passo</button>
                    <button className="btn primary" onClick={() => { call('decidePlan', { id: state.plan!.id, mode: 'all', steps: planDraft ?? undefined }); setPlanDraft(null); }}>Aprovar tudo</button>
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
                  {state.approval.canAlways && (
                    <button className="link-btn always" onClick={() => call('approve', { id: state.approval!.id, allow: true, always: true })}>
                      Sempre permitir digitar e tocar em {state.approval.app}
                    </button>
                  )}
                </motion.div>
              )}
            </AnimatePresence>
          </motion.div>
        )}
      </main>

      <footer className="dock">
        {state.todos.length > 0 && !empty && <Steps todos={state.todos} />}
        {notice && (
          <motion.p className="note note-error" role="status" initial={{ opacity: 0, y: 8, scale: 0.98, filter: 'blur(4px)' }} animate={{ opacity: 1, y: 0, scale: 1, filter: 'blur(0px)' }} transition={{ duration: 0.22, ease }}>
            <Icon.alert width={16} height={16} /><span>{notice}</span>
          </motion.p>
        )}
        {(state.memorySuggestions?.length ?? 0) > 0 && !state.running && (
          <div className="mem-suggest">
            {state.memorySuggestions!.map((m) => (
              <div key={m} className="mem-row">
                <span>Lembrar: {m}</span>
                <button className="chip" onClick={() => call('acceptMemory', { text: m })}>Lembrar</button>
              </div>
            ))}
            <button className="link-btn small" onClick={() => call('acceptMemory', {})}>Não lembrar</button>
          </div>
        )}
        {state.shortcutOffer && !state.running && <ShortcutOfferCard offer={state.shortcutOffer} />}
        {(state.queue?.length ?? 0) > 0 && (
          <div className="queue-bar mono">
            Na fila: {state.queue!.length} · {state.queue![0].slice(0, 40)}{state.queue!.length > 1 ? '…' : ''}
            <button className="link-btn small" onClick={() => call('clearQueue')}>Limpar</button>
          </div>
        )}
        <div className="slash-anchor">{slashOpen && <SlashMenu query={text.slice(1)} commands={slashCommands} active={slashActive} setActive={setSlashActive} onPick={pickSlash} />}</div>
        <BeamWhenBusy busy={state.running} light={settings.theme === 'claro' || (settings.theme === 'sistema' && settings.systemDark === false)}>
        <div className="composer">
          {attachments.length > 0 && (
            <div className="attach-strip">
              {attachments.map((a) => (
                <div key={a.id} className="thumb">
                  <img src={a.thumb} alt={a.name ?? "Anexo"} />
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
            placeholder={editing ? 'Editar o último pedido' : state.question ? 'Responder ao Digit' : state.running ? (settings.voiceMode ? 'Corrigir (ou fale: para, pausa, continua…)' : 'Corrigir o que ele está fazendo') : 'Peça ao Digit, ou / para comandos'}
            onChange={(e) => { setText(e.target.value); growInput(); }}
            onKeyDown={(e) => {
              if (slashOpen) {
                const list = filterCommands(slashCommands, text.slice(1));
                if (e.key === 'ArrowDown') { e.preventDefault(); setSlashActive((i) => (i + 1) % Math.max(1, list.length)); return; }
                if (e.key === 'ArrowUp') { e.preventDefault(); setSlashActive((i) => (i - 1 + list.length) % Math.max(1, list.length)); return; }
                if (e.key === 'Escape') { e.preventDefault(); setText(''); return; }
                if ((e.key === 'Enter' || e.key === 'Tab') && list[slashActive]) { e.preventDefault(); pickSlash(list[slashActive]); return; }
              }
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
            {!needsProvider && !state.question && !state.running && (
              <div className="mode-box">
                <button ref={modeBtn} className={`plan-chip mode-chip ${planFirst || effort ? 'on' : ''}`} aria-expanded={modeOpen}
                  aria-label={`Modo deste pedido${planFirst || effort ? `: ${[planFirst && 'planejar antes', effort === 'high' && 'pensar mais', effort === 'low' && 'rápido'].filter(Boolean).join(', ')}` : ''}`}
                  onClick={() => setModeOpen((v) => !v)}>
                  <Icon.brain width={18} height={18} />
                  {(planFirst || effort || recordRun) && <span className="mode-dot" />}
                </button>
                {createPortal(<AnimatePresence>
                  {modeOpen && <div className="mode-scrim" onClick={() => setModeOpen(false)} />}
                  {modeOpen && (
                    <motion.div className="mode-menu" role="menu" style={{ bottom: window.innerHeight - (modeBtn.current?.getBoundingClientRect().top ?? 0) + 8 }}
                      initial={{ opacity: 0, y: 4 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: 4 }} transition={{ duration: 0.15, ease }}>
                      <button role="menuitemcheckbox" aria-checked={planFirst} className={`mm-item ${planFirst ? 'on' : ''}`} onClick={() => setPlanFirst((v) => !v)}>
                        <span className="grow"><span>Planejar antes</span><small>Mostra os passos para você aprovar</small></span>
                        {planFirst && <Icon.check width={16} height={16} />}
                      </button>
                      <div className="mode-sep" />
                      <button role="menuitemcheckbox" aria-checked={recordRun} className={`mm-item ${recordRun ? 'on' : ''}`} onClick={() => setRecordRun((v) => !v)}>
                        <span className="grow"><span>Gravar esta tarefa</span><small>Prints de cada passo para o replay; bancos nunca</small></span>
                        {recordRun && <Icon.check width={16} height={16} />}
                      </button>
                      <div className="mode-sep" />
                      {([['', 'Pensar: automático', 'O que o modelo já usa'], ['high', 'Pensar mais', 'Mais lento, erra menos'], ['low', 'Rápido', 'Pensa pouco, responde logo']] as const).map(([v, label, sub]) => (
                        <button key={v} role="menuitemradio" aria-checked={effort === v} className={`mm-item ${effort === v ? 'on' : ''}`} onClick={() => { setEffort(v); setModeOpen(false); }}>
                          <span className="grow"><span>{label}</span><small>{sub}</small></span>
                          {effort === v && <Icon.check width={16} height={16} />}
                        </button>
                      ))}
                    </motion.div>
                  )}
                </AnimatePresence>, document.body)}
              </div>
            )}
            <span className="grow" />
            {state.running && !state.question && (
              <>
                {(state.tokens ?? 0) > 0 && (
                  <span className="tok-meter mono" title="Tokens estimados deste pedido">
                    <AnimatedNumber value={state.tokens ?? 0} format={fmtK} />{state.tokenLimit ? <>/{fmtK(state.tokenLimit)}</> : null}
                    {(state.cost ?? 0) > 0 && <> · US$ <AnimatedNumber value={state.cost ?? 0} format={(n) => n.toFixed(n < 0.1 ? 3 : 2)} /></>}
                  </span>
                )}
                <button className={`plan-chip ${state.paused ? 'on' : ''}`} onClick={() => call('pause', { on: !state.paused })} aria-pressed={!!state.paused}>
                  {state.paused ? 'Retomar' : 'Pausar'}
                </button>
              </>
            )}
            {settings.voiceAvailable && !text.trim() && !state.running && (
              <button className="ghost" onClick={() => call('voiceInput')} aria-label="Falar"><Icon.mic width={20} height={20} /></button>
            )}
            {state.running && !state.question && text.trim() && (
              <button className="plan-chip" onClick={() => { call('enqueue', { text }); setText(''); }} title="Roda depois que esta tarefa terminar">Na fila</button>
            )}
            {state.running && !state.question && text.trim() ? (
              <button className="send" onClick={() => send()} aria-label="Enviar correção"><SwapIcon k="send"><Icon.up width={18} height={18} /></SwapIcon></button>
            ) : state.running && !(state.question && text.trim()) ? (
              <button className="send" onClick={() => call('stop')} aria-label="Parar"><SwapIcon k="stop"><Icon.stop width={16} height={16} /></SwapIcon></button>
            ) : (
              <button className="send" disabled={!canSend} onClick={() => send()} aria-label="Enviar"><SwapIcon k="send"><Icon.up width={18} height={18} /></SwapIcon></button>
            )}
          </div>
        </div>
        </BeamWhenBusy>
        <p className="foot">O Digit pode errar. Ações sensíveis pedem a sua aprovação.</p>
      </footer>

      <ArtifactHost />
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
        <span className="steps-count mono"><AnimatedNumber value={done} />/{todos.length}</span>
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
  const [guide, setGuide] = useState(false);
  const version = u.info?.version ?? '';
  const show = (u.status === 'available' && hidden !== version) || u.status === 'downloading' || u.status === 'installing' || (u.status === 'error' && !!u.info && hidden !== version);
  return (
    <AnimatePresence>
      {show && (
        <motion.div className={`updbar ${u.status}`} role="status" initial={{ opacity: 0, y: -6 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: -6 }} transition={{ duration: 0.22, ease }}>
          <span className="updbar-icon"><Icon.down width={16} height={16} /></span>
          <span className="updbar-text" role="button" onClick={() => u.info && setGuide(true)}>
            {u.status === 'downloading' ? <>Baixando Digit {version}<small className="mono"><AnimatedNumber value={u.progress} />%</small></>
              : u.status === 'installing' ? <>{u.message ?? 'Confirme a instalação na tela do Android'}</>
              : u.status === 'error' ? <>Não deu para atualizar<small>{u.message}</small></>
              : <>Digit {version} disponível<small>{firstNote(u.info?.notes) ?? `${u.info?.sizeMb.toFixed(1)} MB`} · ver novidades</small></>}
          </span>
          {(u.status === 'available' || u.status === 'error') && (
            <>
              <button className="btn sm primary" onClick={() => setGuide(true)}>Atualizar</button>
              <button className="icon-btn sm" onClick={() => setHidden(version)} aria-label="Depois"><Icon.close width={16} height={16} /></button>
            </>
          )}
          {u.status === 'downloading' && <span className="updbar-progress" style={{ transform: `scaleX(${u.progress / 100})` }} />}
        </motion.div>
      )}
      <InstallGuide key="guide" info={guide ? u.info ?? null : null} onClose={() => setGuide(false)} />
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

/** "Você fez isso 3 vezes": name the route and it becomes a shortcut of yours (widget, instant replay). */
function ShortcutOfferCard({ offer }: { offer: { id: string; name: string; app: string; times: number } }) {
  const [name, setName] = useState(offer.name);
  useEffect(() => setName(offer.name), [offer.id, offer.name]);
  return (
    <div className="mem-suggest">
      <div className="mem-row">
        <span>Você fez este caminho {offer.times} vezes{offer.app ? ` no ${offer.app}` : ''}. Salvar como atalho?</span>
      </div>
      <input className="offer-name" value={name} aria-label="Nome do atalho" onChange={(e) => setName(e.target.value)} />
      <div className="mem-row">
        <button className="chip" onClick={() => call('answerShortcutOffer', { save: true, name })}>Salvar atalho</button>
        <button className="link-btn small" onClick={() => call('answerShortcutOffer', { save: false })}>Agora não</button>
      </div>
    </div>
  );
}

/** Short, human status for the morphing label: "Pensando (passo 3)…" stays "Pensando", tool names become what they do. */
function statusText(s: string) {
  if (!s || s.startsWith('Pensando')) return 'Pensando';
  const tool = /^Executando (\w+)/.exec(s)?.[1];
  if (tool) return toolMeta[tool]?.label ?? 'Agindo';
  return s.replace(/…$/, '');
}

/** First line of the release notes, without the list bullet, for the one-line bar. */
const firstNote = (notes?: string) => notes?.split('\n').map((l) => l.replace(/^[-*#\s]+/, '').trim()).find(Boolean);

const fmtK = (n: number) => (n >= 1000 ? `${(n / 1000).toFixed(n >= 100_000 ? 0 : 1)}k` : String(Math.round(n)));

function applyInsets(i: Insets) {
  const s = document.documentElement.style;
  s.setProperty('--safe-top', `${i.top}px`);
  s.setProperty('--safe-bottom', `${i.bottom}px`);
  s.setProperty('--safe-left', `${i.left}px`);
  s.setProperty('--safe-right', `${i.right}px`);
}
