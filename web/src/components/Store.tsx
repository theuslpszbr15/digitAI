import { useEffect, useState } from 'react';
import { call, notify, onNative } from '../bridge';
import { stepText, type ShortcutStep } from './Shortcuts';
import { Group } from './ui';

type StoreItem = {
  id: string; kind: 'skill' | 'shortcut'; name: string; description: string; apps: string[]; asks: string[];
  author: string; createdAt: number; downloads: number; rating: number | null; ratings: number;
  body?: { text?: string; steps?: ShortcutStep[]; app?: string }; blocked?: boolean;
};

const stars = (n: number | null) => (n == null ? 'sem nota' : `${n.toFixed(1).replace('.', ',')} de 5`);

/** Configurações › Loja: Skills and "Me ensina fazendo" shortcuts shared by other people. */
export function StorePanel() {
  const [kind, setKind] = useState<'skill' | 'shortcut'>('skill');
  const [q, setQ] = useState('');
  const [items, setItems] = useState<StoreItem[] | null>(null);
  const [open, setOpen] = useState<StoreItem | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => onNative((type, p) => {
    if (type === 'store') { setItems((p as { items: StoreItem[] }).items); setError(null); }
    if (type === 'storeItem') setOpen(p as StoreItem);
    if (type === 'storeError') setError((p as { message: string }).message);
  }), []);
  const load = () => { try { setItems(null); call('storeList', { kind, q }); } catch (e) { setError((e as Error).message); setItems([]); } };
  useEffect(load, [kind]); // eslint-disable-line react-hooks/exhaustive-deps

  if (open) return <Detail item={open} onBack={() => setOpen(null)} />;
  return (
    <div className="stack">
      <p className="muted sec-lead">Skills e atalhos feitos por outras pessoas. Antes de instalar você vê o que faz, quais apps toca e o que pede. Nada instalado roda sem sua aprovação na primeira vez, e atalhos com CPF, cartão, senha ou PIN são recusados.</p>
      <div className="chips">
        <button className={`chip ${kind === 'skill' ? 'on' : ''}`} onClick={() => setKind('skill')}>Skills</button>
        <button className={`chip ${kind === 'shortcut' ? 'on' : ''}`} onClick={() => setKind('shortcut')}>Atalhos</button>
      </div>
      <form className="row-actions" onSubmit={(e) => { e.preventDefault(); load(); }}>
        <input value={q} placeholder="Buscar" onChange={(e) => setQ(e.target.value)} />
        <button className="btn">Buscar</button>
      </form>
      {error && <p className="small bad">{error}</p>}
      {items == null && !error && <p className="muted small">Carregando…</p>}
      {items?.length === 0 && <p className="muted small">Nada encontrado.</p>}
      {items?.map((it) => (
        <button key={it.id} className="pcard store-item" onClick={() => { try { call('storeGet', { id: it.id }); } catch (e) { notify((e as Error).message); } }}>
          <span className="pcard-head"><span className="pcard-name">{it.name}</span><span className="grow" /><span className="mono small muted">{stars(it.rating)}</span></span>
          <span className="pcard-meta">{it.description}</span>
          <span className="pcard-meta mono">{it.apps.length ? it.apps.join(', ') + ' · ' : ''}{it.downloads} downloads · por {it.author}</span>
        </button>
      ))}
    </div>
  );
}

function Detail({ item, onBack }: { item: StoreItem; onBack: () => void }) {
  const [rated, setRated] = useState(0);
  const attempt = (fn: () => void) => { try { fn(); } catch (e) { notify((e as Error).message); } };
  return (
    <div className="stack">
      <button className="btn sm" onClick={onBack}>Voltar</button>
      <Group title={item.kind === 'skill' ? 'Skill' : 'Atalho'}>
        <div className="pad stack">
          <span className="pcard-name">{item.name}</span>
          <p className="small">{item.description}</p>
          <dl className="store-facts small">
            <dt>Apps que toca</dt><dd>{item.apps.length ? item.apps.join(', ') : 'nenhum declarado'}</dd>
            <dt>O que pede</dt><dd>{item.asks.length ? item.asks.join(', ') : '—'}</dd>
            <dt>Nota</dt><dd>{stars(item.rating)} ({item.ratings} {item.ratings === 1 ? 'avaliação' : 'avaliações'}) · {item.downloads} downloads</dd>
            <dt>Autor</dt><dd>{item.author}</dd>
          </dl>
          {item.kind === 'skill' && item.body?.text && <pre className="store-body">{item.body.text.slice(0, 1500)}</pre>}
          {item.kind === 'shortcut' && item.body?.steps && <ol className="sc-steps small">{item.body.steps.map((s, i) => <li key={i}>{stepText(s)}</li>)}</ol>}
          {item.blocked
            ? <p className="small bad">Bloqueado: tem CPF, cartão, senha ou PIN, ou um passo não permitido. Não dá para instalar.</p>
            : <button className="btn primary" onClick={() => attempt(() => call('storeInstall', { id: item.id }))}>Instalar</button>}
          <small className="muted">Instalado, {item.kind === 'skill' ? 'a skill' : 'o atalho'} pede sua aprovação na primeira vez que for usado.</small>
        </div>
      </Group>
      <Group title="Sua nota">
        <div className="pad row-actions" role="radiogroup" aria-label="Nota de 1 a 5">
          {[1, 2, 3, 4, 5].map((n) => (
            <button key={n} role="radio" aria-checked={rated === n} className={`chip ${rated >= n ? 'on' : ''}`} onClick={() => attempt(() => { call('storeRate', { id: item.id, stars: n }); setRated(n); })}>{n}</button>
          ))}
        </div>
      </Group>
    </div>
  );
}
