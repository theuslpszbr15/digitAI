import { AnimatePresence, motion } from 'motion/react';
import { useState } from 'react';
import { call, type Item } from '../bridge';
import { Icon, toolMeta } from './Icons';
import { Markdown } from './Markdown';
import { GeneratedImage } from './GeneratedImage';
import { openArtifact } from './Artifact';
import { ease, SwapIcon, TouchPulse } from './motion';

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

function describeTool(name: string) {
  return toolMeta[name] ?? {
    label: name.replace(/^mcp_/, '').replace('__', ' · ').replace(/_/g, ' '),
    icon: 'plug' as const,
  };
}

/** Only the current run can be live: a stopped tool can have no output in the saved history. */
export function Trail({ tools, status, live, progress }: { tools: ToolItem[]; status?: string; live: boolean; progress?: string }) {
  const current = tools.find((t) => !t.done);
  const errors = tools.filter((t) => t.error).length;
  const [open, setOpen] = useState(true);
  const meta = current && describeTool(current.name);
  const Glyph = meta ? Icon[meta.icon] : Icon.checklist;
  const past = current || errors ? 'Ações da tarefa' : tools.length === 1 ? 'Ação concluída' : 'Ações concluídas';
  const title = live && meta ? meta.label : status || past;
  return (
    <motion.div className="trail" {...enter}>
      <button className="trail-head" onClick={() => setOpen((o) => !o)} aria-expanded={open}>
        <span className="step-icon">
          {live && (!current || !open) ? <TouchPulse size={20} /> : <Glyph />}
        </span>
        <span className="trail-title">
          <span>{title}</span>
          <small>{tools.length} {tools.length === 1 ? 'ação' : 'ações'}{progress && ` · ${progress}`}</small>
        </span>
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
            {tools.map((t) => <Step key={t.id} tool={t} live={live && t === current} />)}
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

const stepLabels: Record<string, string> = {
  open_app: 'Abrir app',
  read_screen: 'Identificar elementos',
  type_text: 'Digitar texto',
  screenshot: 'Capturar a tela',
  tap: 'Tocar na tela',
  tap_element: 'Tocar no elemento',
  find_and_tap: 'Localizar e tocar',
  scroll: 'Rolar a tela',
  web_search: 'Buscar na web',
  todo: 'Planejamento',
  ask_user: 'Pergunta',
};

function Step({ tool, live }: { tool: ToolItem; live: boolean }) {
  const [open, setOpen] = useState(false);
  const meta = describeTool(tool.name);
  const detail = summarize(tool.name, tool.args);
  return (
    <motion.li initial={{ opacity: 0, y: 4 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.2, ease }}>
      <button className={`step ${tool.error ? 'bad' : live ? 'live' : ''}`} onClick={() => setOpen((o) => !o)} aria-expanded={open} aria-current={live ? 'step' : undefined}>
        <span className="step-icon">
          {tool.error ? <Icon.alert width={16} height={16} /> : tool.done ? <Icon.check width={16} height={16} /> : live ? <TouchPulse size={20} /> : <span className="ring" />}
        </span>
        <span className="step-label">{stepLabels[tool.name] ?? meta.label}</span>
        {detail && <span className="step-detail">{detail}</span>}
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
      case 'todo': return a.text || ({ add: 'lista criada', done: 'passo feito', toggle: 'passo feito', clear: 'lista limpa', list: 'lista de passos' }[a.action as string] ?? '');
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