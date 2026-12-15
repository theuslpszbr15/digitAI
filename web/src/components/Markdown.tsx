import { AnimatePresence, motion } from 'motion/react';
import { ease } from './motion';
import { Fragment, ReactNode, useState } from 'react';
import { createPortal } from 'react-dom';
import { call } from '../bridge';
import { Icon } from './Icons';
import { openArtifact } from './Artifact';

/** Minimal, safe markdown: **bold**, `code`, ```blocks```, [text](url), bare links and line breaks. */
export function Markdown({ text }: { text: string }) {
  const [link, setLink] = useState<string | null>(null);
  const parts = text.split(/```(?:\w+)?\n?([\s\S]*?)```/g);
  return (
    <>
      {parts.map((part, i) =>
        i % 2 === 1 ? <div key={i} className="md-code-block"><pre className="md-pre">{part.trimEnd()}</pre><button className="link-btn small" onClick={() => openArtifact(part.trimEnd(), lang(text, i))}>Abrir</button></div> : <Fragment key={i}>{inline(part, setLink)}</Fragment>,
      )}
      <LinkSheet url={link} onClose={() => setLink(null)} />
    </>
  );
}

function inline(text: string, onLink: (url: string) => void): ReactNode[] {
  const out: ReactNode[] = [];
  const re = /(\*\*[^*]+\*\*|`[^`]+`|\[[^\]]+\]\((?:https?:\/\/|mailto:)[^\s)]+\)|https?:\/\/[^\s)<>]+|\n)/g;
  let last = 0;
  let m: RegExpExecArray | null;
  let k = 0;
  const linkEl = (label: string, url: string) => (
    <a key={k++} href={url} className="md-link" onClick={(e) => { e.preventDefault(); onLink(url); }}>{label}</a>
  );
  while ((m = re.exec(text))) {
    if (m.index > last) out.push(text.slice(last, m.index));
    const t = m[0];
    last = m.index + t.length;
    if (t === '\n') out.push(<br key={k++} />);
    else if (t.startsWith('**')) out.push(<strong key={k++}>{t.slice(2, -2)}</strong>);
    else if (t.startsWith('`')) out.push(<code key={k++} className="md-code">{t.slice(1, -1)}</code>);
    else if (t.startsWith('[')) out.push(linkEl(t.slice(1, t.indexOf('](')), t.slice(t.indexOf('](') + 2, -1)));
    else {
      // A sentence's final period or comma is not part of the address.
      const trail = /[.,;:!?'"]+$/.exec(t)?.[0] ?? '';
      const url = t.slice(0, t.length - trail.length);
      out.push(linkEl(url, url));
      if (trail) out.push(trail);
    }
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}

/** What to do with a link the agent sent: open it in the phone's browser, copy it or share it. */
function LinkSheet({ url, onClose }: { url: string | null; onClose: () => void }) {
  const [copied, setCopied] = useState(false);
  const act = (fn: () => void) => { try { fn(); } catch { /* the native side shows its own error */ } onClose(); };
  return createPortal(
    <AnimatePresence>
      {url && (
        <motion.div className="link-scrim" onClick={onClose} initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.16, ease }}>
          <motion.div
            className="link-sheet"
            role="dialog"
            aria-label="Link"
            onClick={(e) => e.stopPropagation()}
            initial={{ y: 8, opacity: 0 }}
            animate={{ y: 0, opacity: 1 }}
            exit={{ y: 8, opacity: 0 }}
            transition={{ duration: 0.2, ease }}
          >
            <span className="link-url mono">{url}</span>
            <div className="link-actions">
              <button className="btn primary" onClick={() => act(() => call('openUrl', { url }))}><Icon.globe width={18} height={18} />Abrir</button>
              <button className="btn" onClick={() => { call('copy', { text: url }); setCopied(true); setTimeout(() => { setCopied(false); onClose(); }, 700); }}>
                <Icon.copy width={18} height={18} />{copied ? 'Copiado' : 'Copiar'}
              </button>
              <button className="btn" onClick={() => act(() => call('shareText', { text: url }))}><Icon.link width={18} height={18} />Compartilhar</button>
            </div>
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>,
    document.body,
  );
}


/** Language tag of the n-th fenced block (```js), for the artifact file extension. */
function lang(text: string, i: number): string | undefined {
  return [...text.matchAll(/```(\w+)?/g)].filter((_, k) => k % 2 === 0)[(i - 1) / 2]?.[1];
}
