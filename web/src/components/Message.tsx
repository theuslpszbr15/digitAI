import { AnimatePresence, motion } from 'motion/react';
import { ThinkingOrb } from 'thinking-orbs';
import { useEffect, useRef, useState } from 'react';
import { call, onNative, type Item } from '../bridge';
import { Icon, toolMeta } from './Icons';
import { Markdown } from './Markdown';

export const ease = [0.2, 0, 0, 1] as const;
const enter = { initial: { opacity: 0, y: 8 }, animate: { opacity: 1, y: 0 }, transition: { duration: 0.24, ease } };

type ToolItem = Extract<Item, { kind: 'tool' }>;

interface MessageProps {
  item: Exclude<Item, ToolItem>;
  /** Reveal the text progressively, like a streamed answer. */
  stream?: boolean;
  /** Show regenerate on the latest answer. */
  canRegenerate?: boolean;
  /** Allow editing the latest user message. */
  onEdit?: (text: string) => void;
  onToast?: (text: string) => void;
}

export function Message({ item, stream, canRegenerate, onEdit, onToast }: MessageProps) {
  if (item.kind === 'user') {
    return (
      <motion.div className="msg-user" {...enter}>
        {item.images > 0 && (
          <span className="attach-chip"><Icon.image width={14} height={14} />{item.images === 1 ? '1 imagem' : `${item.images} imagens`}</span>
        )}
        {item.text && <div className="bubble">{item.text}</div>}
        {onEdit && item.text && (
          <button className="msg-edit" onClick={() => onEdit(item.text)} aria-label="Editar mensagem">
            <Icon.edit width={16} height={16} />
          </button>
        )}
      </motion.div>
    );
  }
  if (item.kind !== 'info') {
    return <Answer text={item.text} stream={!!stream} canRegenerate={!!canRegenerate} onToast={onToast} />;
  }
  return (
    <motion.div className={`note ${item.error ? 'note-error' : ''}`} role={item.error ? 'alert' : undefined} {...enter}>
      {item.error && <Icon.alert width={16} height={16} />}
      <span>{item.text}</span>
    </motion.div>
  );
}

const reduceMotion = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;

/** Markdown reduced to what reads well aloud: no code blocks, symbols or raw URLs. */
function plain(md: string) {
  return md
    .replace(/```[\s\S]*?```/g, ' (trecho de código) ')
    .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
    .replace(/https?:\/\/\S+/g, 'link')
    .replace(/^\s*\|?[-:| ]+\|?\s*$/gm, '')
    .replace(/[*_`#>|]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function Answer({ text, stream, canRegenerate, onToast }: { text: string; stream: boolean; canRegenerate: boolean; onToast?: (t: string) => void }) {
  const [shown, setShown] = useState(stream && !reduceMotion ? 0 : text.length);
  const [speaking, setSpeaking] = useState(false);
  const done = shown >= text.length;

  const toastRef = useRef(onToast);
  toastRef.current = onToast;

  useEffect(() => {
    // onNative replays the last event on subscribe; only react to new ones.
    let live = false;
    const off = onNative((type, p) => {
      if (type !== 'speech' || !live) return;
      if (!p.speaking) setSpeaking(false);
      if (p.message) toastRef.current?.(p.message);
    });
    live = true;
    return off;
  }, []);

  useEffect(() => {
    if (done) return;
    // About 1.2 s regardless of length, but never slower than ~3 characters per frame.
    const step = Math.max(3, Math.ceil(text.length / 72));
    const id = requestAnimationFrame(() => setShown((s) => Math.min(text.length, s + step)));
    return () => cancelAnimationFrame(id);
  }, [shown, done, text.length]);

  return (
    <motion.div className="msg-ai" initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ duration: 0.2 }}>
      <Markdown text={done ? text : text.slice(0, shown)} />
      {!done && <span className="caret" aria-hidden="true" />}
      {done && (
        <div className="msg-actions">
          <CopyButton text={text} onToast={onToast} />
          <button
            className={`act ${speaking ? 'on' : ''}`}
            aria-label={speaking ? 'Parar leitura' : 'Ouvir resposta'}
            onClick={() => {
              if (speaking) { call('stopSpeaking'); setSpeaking(false); return; }
              setSpeaking(true);
              call('speak', { text: plain(text) });
            }}
          >
            {speaking ? <Icon.stop width={16} height={16} /> : <Icon.speaker width={18} height={18} />}
          </button>
          <button className="act" aria-label="Compartilhar" onClick={() => call('share', { text })}><Icon.share width={18} height={18} /></button>
          {canRegenerate && (
            <button className="act" aria-label="Gerar outra resposta" onClick={() => call('regenerate')}><Icon.refresh width={18} height={18} /></button>
          )}
        </div>
      )}
    </motion.div>
  );
}

function CopyButton({ text, onToast }: { text: string; onToast?: (t: string) => void }) {
  const [done, setDone] = useState(false);
  return (
    <button
      className="act"
      aria-label={done ? 'Copiado' : 'Copiar'}
      onClick={() => {
        call('copy', { text });
        setDone(true);
        onToast?.('Copiado');
        setTimeout(() => setDone(false), 1500);
      }}
    >
      {done ? <Icon.check width={18} height={18} /> : <Icon.copy width={18} height={18} />}
    </button>
  );
}

/** Consecutive tool calls render as one trail of touch points. */
export function Trail({ tools }: { tools: ToolItem[] }) {
  const live = tools.some((t) => !t.done);
  const errors = tools.filter((t) => t.error).length;
  const [open, setOpen] = useState(true);
  return (
    <motion.div className="trail" {...enter}>
      <button className="trail-head" onClick={() => setOpen((o) => !o)}>
        <span className={`ring ${live ? 'live' : 'done'}`} />
        <span>{live ? 'Agindo no celular' : `${tools.length} ${tools.length === 1 ? 'ação' : 'ações'}`}</span>
        {errors > 0 && <span className="trail-err">{errors} com erro</span>}
        <Icon.chevron className={`chev ${open ? 'open' : ''}`} width={16} height={16} />
      </button>
      <AnimatePresence initial={false}>
        {open && (
          <motion.ol
            className="trail-list"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: 0.16, ease }}
          >
            {tools.map((t) => <Step key={t.id} tool={t} />)}
          </motion.ol>
        )}
      </AnimatePresence>
    </motion.div>
  );
}

function Step({ tool }: { tool: ToolItem }) {
  const [open, setOpen] = useState(false);
  const meta = toolMeta[tool.name] ?? (tool.name.startsWith('mcp_')
    ? { label: tool.name.slice(4).replace('__', ' · ').replace(/_/g, ' '), icon: 'plug' as const }
    : { label: tool.name, icon: 'plug' as const });
  const Glyph = Icon[meta.icon];
  const detail = summarize(tool.name, tool.args);
  return (
    <motion.li layout="position" initial={{ opacity: 0, y: 4 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.2, ease }}>
      <button className={`step ${tool.error ? 'bad' : ''}`} onClick={() => setOpen((o) => !o)}>
        <span className="step-icon">
          {tool.done ? <Glyph width={16} height={16} /> : <ThinkingOrb state="working" size={20} />}
        </span>
        <span className="step-label">{meta.label}</span>
        <span className="step-detail">{detail}</span>
        {tool.error && <Icon.alert className="step-bad" width={14} height={14} />}
      </button>
      {open && (
        <div className="step-body">
          <pre>{pretty(tool.args)}</pre>
          {tool.output != null && <pre>{tool.output}{tool.image ? '\n+ captura de tela enviada ao modelo' : ''}</pre>}
        </div>
      )}
    </motion.li>
  );
}

function summarize(name: string, args: string): string {
  try {
    const a = JSON.parse(args);
    switch (name) {
      case 'open_app': return a.app;
      case 'open_url': return a.url;
      case 'type_text': return `“${a.text}”`;
      case 'tap_element': return `#${a.index}${a.long_press ? ' longo' : ''}`;
      case 'tap': return `${a.x}, ${a.y}`;
      case 'swipe': return `${a.x1},${a.y1} → ${a.x2},${a.y2}`;
      case 'scroll': return { up: 'para cima', down: 'para baixo', left: 'à esquerda', right: 'à direita' }[a.direction as string] ?? a.direction;
      case 'press_key': return a.key;
      case 'shell': return a.command;
      case 'http_request': return `${a.method ?? 'GET'} ${a.url}`;
      case 'write_file': case 'read_file': return a.path;
      case 'wait': return `${a.seconds}s`;
      case 'list_apps': return a.filter ?? '';
      case 'web_search': return a.query;
      case 'fetch_url': case 'browser_open': return a.url;
      case 'browser_click': return `#${a.index}`;
      case 'browser_type': return `#${a.index} “${a.text}”`;
      case 'browser_scroll': return a.direction === 'up' ? 'para cima' : 'para baixo';
      case 'find_and_tap': case 'wait_for_text': return `“${a.text}”`;
      case 'open_settings': return a.page;
      case 'set_alarm': return `${String(a.hour).padStart(2, '0')}:${String(a.minute).padStart(2, '0')}`;
      case 'set_timer': return `${Math.round(a.seconds / 60)} min`;
      case 'flashlight': return a.on ? 'ligar' : 'desligar';
      case 'volume': return a.percent != null ? `${a.stream ?? 'music'} ${a.percent}%` : (a.stream ?? 'music');
      case 'media_control': return a.action;
      case 'ask_user': return a.question;
      case 'notify': return a.title;
      case 'memory_save': return a.text;
      case 'todo': return a.text ?? ({ add: 'organizando a tarefa', done: 'marcando como feito', list: 'revisando' } as Record<string, string>)[a.action] ?? '';
      case 'edit_file': return a.path;
      case 'find_files': case 'grep': return a.pattern;
      case 'clipboard': return a.action === 'set' ? 'copiar' : 'ler';
      default: return '';
    }
  } catch {
    return '';
  }
}

function pretty(s: string) {
  try {
    return JSON.stringify(JSON.parse(s), null, 2);
  } catch {
    return s;
  }
}
