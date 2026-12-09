import { AnimatePresence, motion } from 'motion/react';
import { useState } from 'react';
import { call, type Item } from '../bridge';
import { Icon, toolMeta } from './Icons';
import { Markdown } from './Markdown';
import { GeneratedImage } from './GeneratedImage';
import { openArtifact } from './Artifact';
import { SwapIcon, TextMorph, TouchPulse } from './motion';

export const ease = [0.2, 0, 0, 1] as const;
const enter = { initial: { opacity: 0, y: 8 }, animate: { opacity: 1, y: 0 }, transition: { duration: 0.24, ease } };

type ToolItem = Extract<Item, { kind: 'tool' }>;

export function Message({ item, last, onEdit }: { item: Exclude<Item, ToolItem>; last?: boolean; onEdit?: (text: string) => void }) {
  if (item.kind === 'user') {
    return (
      <motion.div className="msg-user" {...enter}>
        {item.thumbs && item.thumbs.length > 0 && (
          <div className="bubble-thumbs">{item.thumbs.map((t, i) => <img key={i} src={t} alt="" />)}</div>
        )}
        <div className="bubble">{item.text}</div>
        <div className="again-row">
          {last && onEdit && <button className="link-btn small again" onClick={() => onEdit(item.text)}>Editar</button>}
          <button className="link-btn small again" onClick={() => call('send', { text: item.text })}>Pedir de novo</button>
        </div>
      </motion.div>
    );
  }
  if (item.kind === 'thought') return <Thought text={item.text} />;
  if (item.kind !== 'info') {
    return (
      <motion.div className="msg-ai" {...enter}>
        <Markdown text={item.text} />
        <div className="msg-actions">
          <CopyButton text={item.text} />
          <button className="copy" aria-label="Compartilhar" onClick={() => call('shareText', { text: item.text })}><Icon.link width={16} height={16} /></button>
          {last && <button className="link-btn small" onClick={() => call('regenerate')}>Gerar de novo</button>}
          {item.text.length > 900 && <button className="link-btn small" onClick={() => openArtifact(item.text)}>Abrir</button>}
        </div>
      </motion.div>
    );
  }
  return (
    <motion.div className={`note ${item.error ? 'note-error' : ''}`} {...enter}>
      {item.error && <Icon.alert width={16} height={16} />}
      <span>{item.text}</span>
    </motion.div>
  );
}

function CopyButton({ text }: { text: string }) {
  const [done, setDone] = useState(false);
  return (
    <button
      className="copy"
      aria-label={done ? 'Copiado' : 'Copiar'}
      onClick={() => {
        call('copy', { text });
        setDone(true);
        setTimeout(() => setDone(false), 1500);
      }}
    >
      <SwapIcon k={done ? 'ok' : 'copy'}>{done ? <Icon.check width={16} height={16} /> : <Icon.copy width={16} height={16} />}</SwapIcon>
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
        {live ? <TouchPulse /> : <span className="ring done" />}
        <TextMorph>{live ? 'Agindo no celular' : `${tools.length} ${tools.length === 1 ? 'ação' : 'ações'}`}</TextMorph>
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
      {tools.filter((t) => t.name === 'generate_image').map((t) => <GeneratedImage key={t.id} output={t.output} done={t.done} error={t.error} />)}
      {tools.filter((t) => t.name === 'run_shortcut' && t.done && !t.error).map((t) => {
        const m = t.output?.match(/em (\d+) s(?: \(da primeira vez levou (\d+) s\))?/);
        return m ? <span key={`sc${t.id}`} className="sc-pill">Atalho usado · {m[1]} s{m[2] ? ` · economizou ${Number(m[2]) - Number(m[1])} s` : ''}</span> : null;
      })}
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
          {tool.done ? <Glyph width={16} height={16} /> : <TouchPulse size={14} />}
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
      case 'close_app': return a.app;
      case 'swipe_on': return `${a.text ?? '#' + a.index} ${{ up: '↑', down: '↓', left: '←', right: '→' }[a.direction as string] ?? ''}`;
      case 'shell': return a.command;
      case 'http_request': return `${a.method ?? 'GET'} ${a.url}`;
      case 'write_file': case 'read_file': return a.path;
      case 'wait': return `${a.seconds}s`;
      case 'list_apps': return a.filter ?? '';
      case 'web_search': return a.query;
      case 'generate_image': return `“${String(a.prompt).slice(0, 60)}”`;
      case 'save_to_gallery': return a.source;
      case 'run_shortcut': case 'save_shortcut': return a.name;
      case 'delegate': case 'deep_research': return String(a.task).slice(0, 80);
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
      case 'todo': return a.text ?? a.action;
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


/** What the model reasoned before acting, folded by default. */
function Thought({ text }: { text: string }) {
  const [open, setOpen] = useState(false);
  return (
    <motion.div className="thought" {...enter}>
      <button className="thought-head" onClick={() => setOpen((o) => !o)}>
        <Icon.brain width={14} height={14} /> Raciocínio
        <Icon.chevron className={`chev ${open ? 'open' : ''}`} width={14} height={14} />
      </button>
      {open && <p className="thought-body">{text}</p>}
    </motion.div>
  );
}