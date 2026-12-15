import { AnimatePresence, motion } from 'motion/react';
import { ease } from './motion';
import { useState } from 'react';
import { createPortal } from 'react-dom';
import { call } from '../bridge';
import { Icon } from './Icons';
import { Markdown } from './Markdown';

/** Certificate of the project key; the same value is in README › Assinatura. */
export const CERT_SHA256 = 'c7047171b163699a7edd59a1662646e6fb80592c3f06e0dcef5d7322b2bf7a81';

export type UpdateInfo = { version: string; notes: string; sizeMb: number; sha256?: string | null; fileName?: string; url?: string };

/**
 * What "Atualizar" opens: Digit never installs APKs itself, so this shows the two real ways in, cable first, and the
 * values to check the file before installing it.
 */
export function InstallGuide({ info, onClose }: { info: UpdateInfo | null; onClose: () => void }) {
  const file = info?.fileName ?? `digit-${info?.version}.apk`;
  return createPortal(
    <AnimatePresence>
      {info && (
        <motion.div className="link-scrim" onClick={onClose} initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.16, ease }}>
          <motion.div
            className="link-sheet guide"
            role="dialog"
            aria-label={`Instalar Digit ${info.version}`}
            onClick={(e) => e.stopPropagation()}
            initial={{ y: 8, opacity: 0 }}
            animate={{ y: 0, opacity: 1 }}
            exit={{ y: 8, opacity: 0 }}
            transition={{ duration: 0.2, ease }}
          >
            <header className="guide-head">
              <h3>Digit {info.version}</h3>
              <button className="icon-btn sm" onClick={onClose} aria-label="Fechar"><Icon.close width={16} height={16} /></button>
            </header>

            {info.notes && (
              <section className="guide-notes">
                <strong>O que mudou</strong>
                <Notes text={info.notes} />
              </section>
            )}

            <strong className="guide-sub">Como instalar</strong>

            <section className="guide-step">
              <span className="guide-n">1</span>
              <div>
                <strong>Pelo cabo (recomendado)</strong>
                <p className="muted">Com a depuração USB ligada, no PC. Passa pelo Play Protect sem bloqueio; em Xiaomi, toque em Instalar no aviso do celular.</p>
                <Copyable text={`adb install -r ${file}`} />
              </div>
            </section>

            <section className="guide-step">
              <span className="guide-n">2</span>
              <div>
                <strong>Pelo navegador</strong>
                <p className="muted">
                  O Play Protect pode bloquear ("o app foi bloqueado para proteger seu dispositivo") porque o Digit usa Acessibilidade e não está na Play Store.
                  Se aparecer "Mais detalhes", toque e depois em "Instalar mesmo assim", só se o arquivo veio deste link e o SHA-256 abaixo conferiu.
                  Em alguns aparelhos no Brasil só aparece "Entendi": aí use o cabo. Não desligue o Play Protect.
                </p>
                <button className="btn" onClick={() => call('installUpdate')}><Icon.down width={16} height={16} />Baixar {file}</button>
              </div>
            </section>

            <section className="guide-check">
              <strong>Conferir o arquivo</strong>
              <small className="muted">SHA-256 do APK</small>
              {info.sha256 ? <Copyable text={info.sha256} short /> : <small className="muted">O GitHub não informou o hash desta versão</small>}
              <small className="muted">Certificado (o mesmo em todas as versões)</small>
              <Copyable text={CERT_SHA256} short />
              <Copyable text={`apksigner verify --print-certs ${file}`} />
            </section>
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>,
    document.body,
  );
}

/** Release notes as written on GitHub: "## Título" sections and "- item" lists, with inline markdown inside. */
function Notes({ text }: { text: string }) {
  const blocks: { title?: string; items: string[]; para: string[] }[] = [{ items: [], para: [] }];
  for (const raw of text.split('\n')) {
    const line = raw.trim();
    if (!line) continue;
    const head = line.match(/^#{1,4}\s+(.*)$/);
    if (head) { blocks.push({ title: head[1], items: [], para: [] }); continue; }
    const item = line.match(/^[-*•]\s+(.*)$/);
    if (item) blocks[blocks.length - 1].items.push(item[1]);
    else blocks[blocks.length - 1].para.push(line);
  }
  return (
    <>
      {blocks.filter((b) => b.title || b.items.length || b.para.length).map((b, i) => (
        <div key={i} className="notes-block">
          {b.title && <span className="notes-title">{b.title}</span>}
          {b.para.map((p, j) => <Markdown key={j} text={p} />)}
          {b.items.length > 0 && <ul>{b.items.map((it, j) => <li key={j}><Markdown text={it} /></li>)}</ul>}
        </div>
      ))}
    </>
  );
}

function Copyable({ text, short }: { text: string; short?: boolean }) {
  const [done, setDone] = useState(false);
  const shown = short && text.length > 24 ? `${text.slice(0, 12)}…${text.slice(-12)}` : text;
  return (
    <button className="copyable mono" title={text} onClick={() => { call('copy', { text }); setDone(true); setTimeout(() => setDone(false), 1200); }}>
      <span>{shown}</span>
      {done ? <Icon.check width={14} height={14} /> : <Icon.copy width={14} height={14} />}
    </button>
  );
}
