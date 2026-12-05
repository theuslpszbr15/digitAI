import { AnimatePresence, motion } from 'motion/react';
import { ThinkingOrb } from 'thinking-orbs';
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { call, onNative, setBackHandler, type AgentState, type Insets, type Item, type Settings } from './bridge';
import { Drawer } from './components/Drawer';
import { Icon } from './components/Icons';
import { Message, Trail, ease } from './components/Message';
import { SettingsSheet, type Tab } from './components/Settings';
import { UpdateBanner, useUpdate } from './components/Update';
import { applyTheme } from './theme';

const suggestions = [
  { t: 'Ideias rápidas', s: 'Me dê três ideias de almoço rápido.', icon: 'sparkle' as const },
  { t: 'Plano de estudos', s: 'Monte um plano de estudos de 30 minutos.', icon: 'clock' as const },
  { t: 'Escrever código', s: 'Escreva uma função em Python que soma os números pares.', icon: 'terminal' as const },
  { t: 'Comparar opções', s: 'Compare DeepSeek, Claude e GPT em uma tabela.', icon: 'globe' as const },
  { t: 'Bateria', s: 'Qual é a porcentagem de bateria do celular?', icon: 'phone' as const, phone: true },
  { t: 'Abrir um app', s: 'Abra a calculadora no celular.', icon: 'app' as const, phone: true },
];
const chatSuggestions = suggestions.filter((s) => !s.phone);
const phoneSuggestions = suggestions.filter((s) => s.phone);

type Block = { kind: 'one'; item: Exclude<Item, { kind: 'tool' }> } | { kind: 'trail'; id: number; tools: Extract<Item, { kind: 'tool' }>[] };
type Attachment = { base64: string; mimeType: string };

function greeting(now = new Date()) {
  const h = now.getHours();
  if (h < 5) return 'Boa madrugada';
  if (h < 12) return 'Bom dia';
  if (h < 18) return 'Boa tarde';
  return 'Boa noite';
}

export default function App() {
  const initial = useRef(call<{ state: AgentState; settings: Settings; insets?: Insets }>('snapshot')).current;
  const [state, setState] = useState<AgentState>(initial.state);
  const [settings, setSettings] = useState<Settings>(initial.settings);
  const [sheet, setSheet] = useState<{ tab?: Tab } | null>(null);
  const [drawer, setDrawer] = useState(false);
  const [modelMenu, setModelMenu] = useState(false);
  const [text, setText] = useState('');
  const [editing, setEditing] = useState(false);
  const [attachments, setAttachments] = useState<Attachment[]>([]);
  const [listening, setListening] = useState(false);
  const [toast, setToast] = useState<{ id: number; text: string } | null>(null);
  const [atBottom, setAtBottom] = useState(true);
  const listRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLTextAreaElement>(null);
  const followLatest = useRef(true);
  const update = useUpdate();

  useState(() => initial.insets && applyInsets(initial.insets));

  const showToast = (value: string) => setToast({ id: Date.now(), text: value });

  useEffect(() => {
    if (!toast) return;
    const id = setTimeout(() => setToast(null), 2200);
    return () => clearTimeout(id);
  }, [toast]);

  useEffect(
    () =>
      onNative((type, p) => {
        if (type === 'state') setState(p);
        else if (type === 'settings') setSettings(p);
        else if (type === 'insets') applyInsets(p);
        else if (type === 'dictation') {
          setListening(false);
          if (p.ok && p.text) {
            setText((t) => (t.trim() ? `${t.trimEnd()} ${p.text}` : p.text));
            requestAnimationFrame(() => fitInput(inputRef.current));
          } else if (p.message) showToast(p.message);
        } else if (type === 'images') {
          if (p.ok) setAttachments((a) => [...a, ...p.images].slice(0, 4));
          else if (p.message) showToast(p.message);
        }
      }),
    [],
  );

  useEffect(() => { applyTheme(settings.theme, settings.systemDark ?? true); }, [settings.theme, settings.systemDark]);

  useEffect(() => {
    setBackHandler(() => {
      if (modelMenu) { setModelMenu(false); return true; }
      if (sheet) { setSheet(null); return true; }
      if (drawer) { setDrawer(false); return true; }
      if (editing) { cancelEdit(); return true; }
      return false;
    });
  });

  useLayoutEffect(() => {
    followLatest.current = true;
    setAtBottom(true);
  }, [state.currentId]);

  useLayoutEffect(() => {
    const el = listRef.current;
    if (el && followLatest.current) el.scrollTop = el.scrollHeight;
  }, [state.items, state.approval, state.question, state.status]);

  // Answers that arrive during a run are revealed progressively; history loads appear at once.
  const seen = useRef<Set<number> | null>(null);
  const wasRunning = useRef(state.running);
  const streamIds = useRef(new Set<number>());
  useMemo(() => {
    if (!seen.current) {
      seen.current = new Set(state.items.map((i) => i.id));
      return;
    }
    const live = wasRunning.current || state.running;
    for (const item of state.items) {
      if (seen.current.has(item.id)) continue;
      seen.current.add(item.id);
      if (live && item.kind === 'assistant') streamIds.current.add(item.id);
    }
    wasRunning.current = state.running;
  }, [state.items, state.running]);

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
  const phoneToolsOff = settings.disabledToolGroups.includes('phone');
  const needsA11y = !settings.permissions.accessibilityConnected;
  const phoneReady = !needsA11y && !phoneToolsOff;
  const empty = state.items.length === 0;
  const waitingTool = state.items.some((i) => i.kind === 'tool' && !i.done);
  const lastItem = state.items[state.items.length - 1];
  const showRetry = !state.running && !!state.canRetry && lastItem?.kind === 'info' && lastItem.error;
  const lastAssistantId = [...state.items].reverse().find((i) => i.kind === 'assistant')?.id;
  const lastUserId = [...state.items].reverse().find((i) => i.kind === 'user')?.id;
  const canSend = (!!text.trim() || attachments.length > 0) && !needsProvider;

  const pickSuggestion = (value: string) => {
    setText(value);
    requestAnimationFrame(() => {
      const el = inputRef.current;
      if (!el) return;
      el.focus();
      fitInput(el);
      el.setSelectionRange(value.length, value.length);
    });
  };

  const guard = (fn: () => void, fallback: string) => {
    try {
      fn();
      return true;
    } catch (error) {
      showToast(error instanceof Error ? error.message : fallback);
      return false;
    }
  };

  const cancelEdit = () => { setEditing(false); setText(''); fitInput(inputRef.current); };

  const send = () => {
    const v = text.trim();
    if (!v && attachments.length === 0) return;
    if (state.question) {
      if (!v) return;
      if (!guard(() => call('answerQuestion', { id: state.question!.id, answer: v }), 'Não foi possível responder.')) return;
    } else {
      if (state.running) return;
      if (needsProvider) { setSheet({ tab: 'models' }); return; }
      const ok = editing
        ? guard(() => call('editLast', { text: v }), 'Não foi possível editar a mensagem.')
        : guard(() => call('send', { text: v, images: attachments }), 'Não foi possível enviar a mensagem.');
      if (!ok) return;
    }
    followLatest.current = true;
    setEditing(false);
    setAttachments([]);
    setText('');
    fitInput(inputRef.current);
  };

  const scrollToBottom = () => {
    const el = listRef.current;
    if (!el) return;
    followLatest.current = true;
    el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' });
  };

  const attach = () => {
    if (provider && !provider.vision) {
      showToast('Este modelo não enxerga imagens. Ative “Enxerga imagens” no modelo ou troque de modelo.');
      return;
    }
    guard(() => call('pickImages'), 'Não foi possível abrir a galeria.');
  };

  const dictate = () => {
    if (guard(() => call('dictate'), 'Não foi possível usar o microfone.')) setListening(true);
  };

  return (
    <div className="app">
      <header className="top">
        <button className="icon-btn" onClick={() => setDrawer(true)} aria-label="Conversas"><Icon.menu /></button>
        <button className="model" aria-haspopup="menu" aria-expanded={modelMenu} onClick={() => (needsProvider ? setSheet({ tab: 'models' }) : setModelMenu((o) => !o))}>
          <span className="wordmark">Digit</span>
          <span className="model-name">{provider ? provider.model : 'Escolher modelo'}</span>
          <Icon.down className={`chev-down ${modelMenu ? 'open' : ''}`} width={16} height={16} />
        </button>
        <button
          className="icon-btn"
          onClick={() => { followLatest.current = true; setEditing(false); call('newConversation'); }}
          disabled={empty || state.running}
          aria-label="Nova conversa"
        >
          <Icon.newChat />
        </button>
      </header>

      <UpdateBanner info={update} onDetails={() => setSheet({ tab: 'about' })} />

      <main
        className="log"
        ref={listRef}
        onScroll={(e) => {
          const el = e.currentTarget;
          const near = el.scrollHeight - el.scrollTop - el.clientHeight < 72;
          followLatest.current = near;
          if (near !== atBottom) setAtBottom(near);
        }}
      >
        {empty ? (
          <motion.section className="empty" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.32, ease }}>
            <div className="hero">
              <span className="hero-mark" aria-hidden="true"><span /></span>
              <h1>{greeting()}</h1>
              <p>{needsProvider ? 'Conecte um modelo de IA para começar.' : phoneReady ? 'Pergunte qualquer coisa ou peça uma ação no celular.' : 'Em que posso ajudar hoje?'}</p>
            </div>
            {(needsProvider || !phoneReady) && (
              <div className="setup">
                {needsProvider && <SetupRow icon="sparkle" title="Conectar um modelo" sub="DeepSeek, OpenAI, Claude, Groq, Gemini…" onClick={() => setSheet({ tab: 'models' })} />}
                {!phoneReady && (
                  <SetupRow
                    icon="tap"
                    title="Deixar o Digit usar o celular"
                    sub={phoneToolsOff ? 'Ative o grupo Controle do celular' : 'Opcional · ele toca, digita e abre apps por você'}
                    onClick={() => setSheet({ tab: phoneToolsOff ? 'tools' : 'perms' })}
                  />
                )}
              </div>
            )}
          </motion.section>
        ) : (
          <div className="col">
            {blocks.map((b) =>
              b.kind === 'trail' ? (
                <Trail key={`t${b.id}`} tools={b.tools} />
              ) : (
                <Message
                  key={b.item.id}
                  item={b.item}
                  stream={streamIds.current.has(b.item.id)}
                  canRegenerate={!state.running && b.item.id === lastAssistantId && lastItem?.id === lastAssistantId}
                  onEdit={
                    !state.running && b.item.kind === 'user' && b.item.id === lastUserId && b.item.images === 0 && !state.question
                      ? (value) => {
                          setEditing(true);
                          setText(value);
                          requestAnimationFrame(() => { inputRef.current?.focus(); fitInput(inputRef.current); });
                        }
                      : undefined
                  }
                  onToast={showToast}
                />
              ),
            )}

            {showRetry && (
              <div className="retry-row">
                <button className="btn sm" onClick={() => guard(() => { followLatest.current = true; call('retry'); }, 'Não foi possível tentar de novo.')}>
                  <Icon.refresh width={14} height={14} /> Tentar de novo
                </button>
                <button className="btn sm ghost" onClick={() => setSheet({ tab: 'models' })}>Ver modelos</button>
              </div>
            )}

            {state.running && !waitingTool && !state.approval && !state.question && (
              <motion.div className="thinking" initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ duration: 0.2, ease }}>
                <ThinkingOrb state="solving" size={20} />
                <span role="status" className="shimmer">{state.status.replace(/\s*\(passo \d+\)/, '') || 'Pensando…'}</span>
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
              {state.approval && (
                <motion.div key={state.approval.id} className="approval" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }}>
                  <div className="approval-head"><Icon.shield width={16} height={16} /><span>Permitir <span className="mono">{state.approval.tool}</span>?</span></div>
                  <pre>{state.approval.summary}</pre>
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
        <AnimatePresence>
          {!atBottom && !empty && (
            <motion.button
              className="to-bottom"
              aria-label="Ir para o fim"
              initial={{ opacity: 0, y: 6 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, y: 6 }}
              transition={{ duration: 0.15 }}
              onClick={scrollToBottom}
            >
              <Icon.arrowDown width={18} height={18} />
            </motion.button>
          )}
        </AnimatePresence>

        {empty && !needsProvider && (
          <div className="sugs" aria-label="Sugestões">
            {(phoneReady ? [...phoneSuggestions, ...chatSuggestions] : chatSuggestions).map((s) => {
              const Glyph = Icon[s.icon];
              return (
                <button key={s.t} className="sug" onClick={() => pickSuggestion(s.s)}>
                  <Glyph width={16} height={16} />
                  <span>{s.t}</span>
                </button>
              );
            })}
          </div>
        )}
        {state.todos.length > 0 && !empty && <Steps todos={state.todos} />}

        <div className={`composer ${editing ? 'editing' : ''}`}>
          {editing && (
            <div className="composer-note">
              <Icon.edit width={14} height={14} />
              <span>Editando a última mensagem</span>
              <button onClick={cancelEdit}>Cancelar</button>
            </div>
          )}
          {attachments.length > 0 && (
            <div className="thumbs">
              {attachments.map((a, i) => (
                <div key={i} className="thumb">
                  <img src={`data:${a.mimeType};base64,${a.base64}`} alt={`Imagem ${i + 1}`} />
                  <button aria-label="Remover imagem" onClick={() => setAttachments((list) => list.filter((_, j) => j !== i))}>
                    <Icon.close width={12} height={12} />
                  </button>
                </div>
              ))}
            </div>
          )}
          <textarea
            ref={inputRef}
            rows={1}
            value={text}
            aria-label={state.question ? 'Responder ao Digit' : 'Mensagem para o Digit'}
            placeholder={state.question ? 'Responder ao Digit…' : listening ? 'Ouvindo…' : 'Pergunte ao Digit'}
            onChange={(e) => { setText(e.target.value); fitInput(e.target); }}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) { e.preventDefault(); send(); }
            }}
          />
          <div className="composer-bar">
            <button className="tool-btn" onClick={attach} disabled={state.running || !!state.question || editing} aria-label="Anexar imagem">
              <Icon.plus width={20} height={20} />
            </button>
            <span className="composer-spacer" />
            <button className={`tool-btn ${listening ? 'live' : ''}`} onClick={dictate} disabled={listening} aria-label="Ditar mensagem">
              <Icon.mic width={20} height={20} />
            </button>
            {state.running && !(state.question && text.trim()) ? (
              <button className="send stop" onClick={() => call('stop')} aria-label="Parar"><Icon.stop width={14} height={14} /></button>
            ) : (
              <button className="send" disabled={!canSend && !(state.question && text.trim())} onClick={send} aria-label="Enviar">
                <Icon.up width={18} height={18} />
              </button>
            )}
          </div>
        </div>
        {empty && <p className="foot">O Digit pode errar. Confira informações importantes.</p>}
      </footer>

      <AnimatePresence>
        {toast && (
          <motion.div key={toast.id} className="toast" role="status" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.18 }}>
            {toast.text}
          </motion.div>
        )}
      </AnimatePresence>

      <Drawer
        open={drawer}
        conversations={state.conversations}
        currentId={state.currentId}
        running={state.running}
        settings={settings}
        sync={state.sync}
        onClose={() => setDrawer(false)}
        onAccount={() => { setDrawer(false); setSheet({ tab: 'account' }); }}
        onSettings={() => { setDrawer(false); setSheet({}); }}
      />

      <AnimatePresence>
        {modelMenu && (
          <ModelMenu
            key="model-menu"
            settings={settings}
            activeId={provider?.id}
            disabled={state.running}
            onPick={(id) => { call('setActiveProvider', { id }); setModelMenu(false); }}
            onManage={() => { setModelMenu(false); setSheet({ tab: 'models' }); }}
            onClose={() => setModelMenu(false)}
          />
        )}
      </AnimatePresence>

      <AnimatePresence>
        {sheet && <SettingsSheet key="sheet" settings={settings} initialTab={sheet.tab} onClose={() => setSheet(null)} />}
      </AnimatePresence>
    </div>
  );
}

function ModelMenu({ settings, activeId, disabled, onPick, onManage, onClose }: {
  settings: Settings; activeId?: string; disabled: boolean;
  onPick: (id: string) => void; onManage: () => void; onClose: () => void;
}) {
  return (
    <>
      <motion.div className="menu-scrim" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.15 }} onClick={onClose} />
      <motion.div
        className="model-menu"
        role="menu"
        aria-label="Trocar modelo"
        initial={{ opacity: 0, y: -6, scale: 0.98 }}
        animate={{ opacity: 1, y: 0, scale: 1 }}
        exit={{ opacity: 0, y: -6, scale: 0.98 }}
        transition={{ duration: 0.16, ease }}
      >
        <p className="menu-title">Modelo</p>
        {disabled && <p className="menu-note">Pare a tarefa atual para trocar de modelo.</p>}
        {settings.providers.map((p) => {
          const on = p.id === activeId;
          return (
            <button key={p.id} role="menuitemradio" aria-checked={on} className={`menu-item ${on ? 'on' : ''}`} disabled={disabled && !on} onClick={() => onPick(p.id)}>
              <span className="row-main">
                <span>{p.model}</span>
                <small>{p.name}{p.vision ? ' · vê imagens' : ''}{p.hasKey === false ? ' · sem chave' : ''}</small>
              </span>
              {on && <Icon.check width={18} height={18} />}
            </button>
          );
        })}
        <button role="menuitem" className="menu-item manage" onClick={onManage}>
          <Icon.settings width={18} height={18} />
          <span>Gerenciar modelos</span>
        </button>
      </motion.div>
    </>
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

function SetupRow({ icon, title, sub, onClick }: { icon: 'sparkle' | 'tap'; title: string; sub: string; onClick: () => void }) {
  const Glyph = Icon[icon];
  return (
    <button className="setup-row" onClick={onClick}>
      <span className="setup-icon"><Glyph width={18} height={18} /></span>
      <span className="row-main">
        <span>{title}</span>
        <small>{sub}</small>
      </span>
      <Icon.chevron width={16} height={16} />
    </button>
  );
}

function fitInput(el: HTMLTextAreaElement | null) {
  if (!el) return;
  el.style.height = 'auto';
  el.style.height = Math.min(el.scrollHeight, 168) + 'px';
}

function applyInsets(i: Insets) {
  const s = document.documentElement.style;
  s.setProperty('--safe-top', `${i.top}px`);
  s.setProperty('--safe-bottom', `${i.bottom}px`);
  s.setProperty('--safe-left', `${i.left}px`);
  s.setProperty('--safe-right', `${i.right}px`);
}
