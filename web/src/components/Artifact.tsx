import { AnimatePresence, motion } from 'motion/react';
import { ease } from './motion';
import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { call } from '../bridge';
import { Icon } from './Icons';

type Open = { text: string; lang?: string } | null;
let show: (a: Open) => void = () => {};

/** Opens a long answer or a code block in the artifact panel. */
export function openArtifact(text: string, lang?: string) { show({ text, lang }); }

/**
 * Artefatos: a long answer or a code block in a full panel where it can be edited, copied, shared or saved to the
 * workspace (artifacts/), where the agent's file tools can read it later.
 */
export function ArtifactHost() {
  const [art, setArt] = useState<Open>(null);
  const [text, setText] = useState('');
  const [msg, setMsg] = useState<string | null>(null);
  useEffect(() => { show = (a) => { setArt(a); setText(a?.text ?? ''); setMsg(null); }; return () => { show = () => {}; }; }, []);
  const ext = art?.lang && /^(js|ts|py|kt|json|html|css|sql|sh|md|csv)$/.test(art.lang) ? art.lang : 'md';
  return createPortal(
    <AnimatePresence>
      {art && (
        <motion.div className="link-scrim" onClick={() => setArt(null)} initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.16, ease }}>
          <motion.div className="link-sheet artifact" role="dialog" aria-label="Artefato" onClick={(e) => e.stopPropagation()}
            initial={{ y: 8, opacity: 0 }} animate={{ y: 0, opacity: 1 }} exit={{ y: 8, opacity: 0 }} transition={{ duration: 0.2, ease }}>
            <header className="guide-head">
              <h3>Artefato</h3>
              <button className="icon-btn sm" onClick={() => setArt(null)} aria-label="Fechar"><Icon.close width={16} height={16} /></button>
            </header>
            <textarea className="artifact-text mono" value={text} onChange={(e) => setText(e.target.value)} spellCheck={false} />
            <div className="link-actions">
              <button className="btn" onClick={() => { call('copy', { text }); setMsg('Copiado'); }}><Icon.copy width={16} height={16} />Copiar</button>
              <button className="btn" onClick={() => call('shareText', { text })}><Icon.link width={16} height={16} />Compartilhar</button>
              <button className="btn primary" onClick={() => {
                try { setMsg('Salvo em ' + call<string>('saveArtifact', { name: `artefato-${new Date().toISOString().slice(0, 16).replace(/[-:T]/g, '')}.${ext}`, text })); }
                catch (e) { setMsg(e instanceof Error ? e.message : 'Não salvou'); }
              }}><Icon.file width={16} height={16} />Salvar</button>
            </div>
            {msg && <small className="muted">{msg}</small>}
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>,
    document.body,
  );
}
