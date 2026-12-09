import { useEffect, useRef, useState } from 'react';
import { call, onNative } from '../bridge';
import { Icon } from './Icons';

type Snap = { url: string | null; title: string | null; image: string | null; error: string | null; visits: { url: string; title: string; at: number }[] };

/**
 * The agent's browser, visible: the same off-screen page it reads and clicks, refreshed about once a second, with an
 * address bar and back/forward/reload/stop. Tapping the picture clicks that spot of the page.
 */
export function BrowserPanel() {
  const [snap, setSnap] = useState<Snap | null>(null);
  const [addr, setAddr] = useState('');
  const [busy, setBusy] = useState(false);
  const editing = useRef(false);

  useEffect(() => onNative((type, p) => {
    if (type !== 'browser') return;
    setSnap(p as Snap);
    setBusy(false);
    if (!editing.current && p.url) setAddr(p.url);
  }), []);
  useEffect(() => {
    call('browserSnapshot');
    const t = setInterval(() => call('browserSnapshot'), 1200);
    return () => clearInterval(t);
  }, []);

  const act = (method: string, args?: Record<string, unknown>) => { setBusy(true); call(method, args); };

  return (
    <div className="stack browser">
      <div className="browser-bar">
        <button className="icon-btn sm" aria-label="Voltar" onClick={() => act('browserBack')}><Icon.chevron width={16} height={16} style={{ transform: 'rotate(180deg)' }} /></button>
        <button className="icon-btn sm" aria-label="Avançar" onClick={() => act('browserForward')}><Icon.chevron width={16} height={16} /></button>
        <form className="browser-addr" onSubmit={(e) => { e.preventDefault(); editing.current = false; act('browserNav', { url: addr }); }}>
          <input
            className="mono" value={addr} inputMode="url" autoCapitalize="off" spellCheck={false} placeholder="Endereço"
            onFocus={() => { editing.current = true; }} onBlur={() => { editing.current = false; }} onChange={(e) => setAddr(e.target.value)}
          />
        </form>
        {busy
          ? <button className="icon-btn sm" aria-label="Parar" onClick={() => act('browserStop')}><Icon.close width={16} height={16} /></button>
          : <button className="icon-btn sm" aria-label="Recarregar" onClick={() => act('browserReload')}><Icon.newChat width={16} height={16} /></button>}
      </div>
      {snap?.title && <small className="muted browser-title">{snap.title}</small>}
      {snap?.error && <p className="test bad small">{snap.error}</p>}
      {snap?.image ? (
        <img
          className="browser-view" src={snap.image} alt={snap.title ?? 'Página'}
          onClick={(e) => {
            const r = (e.target as HTMLImageElement).getBoundingClientRect();
            act('browserTap', { x: (e.clientX - r.left) / r.width, y: (e.clientY - r.top) / r.height });
          }}
        />
      ) : (
        <p className="muted small">Nenhuma página aberta. Quando o agente usar o navegador, a página aparece aqui; você também pode digitar um endereço.</p>
      )}
      {(snap?.visits.length ?? 0) > 0 && (
        <details className="browser-visits">
          <summary className="small">Páginas visitadas ({snap!.visits.length})</summary>
          <ol>{snap!.visits.map((v) => <li key={v.at + v.url} className="small"><span className="mono">{v.url}</span>{v.title ? ` · ${v.title}` : ''}</li>)}</ol>
        </details>
      )}
      <p className="muted small">Downloads, envio de arquivos, câmera, microfone e localização ficam bloqueados neste navegador.</p>
    </div>
  );
}
