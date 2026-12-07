import { motion } from 'motion/react';
import { useMemo } from 'react';
import { call, type CatalogProvider, type Provider, type Settings } from '../bridge';
import { Icon } from './Icons';

let catalogCache: CatalogProvider[] | null = null;
const loadCatalog = (): CatalogProvider[] => {
  if (catalogCache) return catalogCache;
  try { catalogCache = call<CatalogProvider[]>('catalog') ?? []; } catch { catalogCache = []; }
  return catalogCache;
};

const short = (id: string) => id.split('/').pop() ?? id;

/** What the catalog knows about a model, so switching also updates vision and the context window. */
export function patchFor(p: Provider, model: string): { vision?: boolean; contextWindow?: number; reasoning?: string } {
  const cat = loadCatalog().find((c) => c.id === p.preset) ?? loadCatalog().find((c) => c.baseUrl.replace(/\/+$/, '') === p.baseUrl.replace(/\/+$/, ''));
  const m = cat?.models.find((x) => x.id === model);
  if (!m) return {};
  return { vision: m.vision, contextWindow: m.contextWindow, reasoning: p.reasoning && m.levels.includes(p.reasoning) ? p.reasoning : '' };
}

export function modelEntries(settings: Settings) {
  const usable = settings.providers.filter((p) => p.hasKey);
  return usable.flatMap((p) => [...new Set([p.model, ...(p.favorites ?? [])].filter(Boolean))].map((model) => ({ p, model })));
}

/** One-tap switch between the models the user ticked in Modelos; hidden until there is something to switch to. */
export function ModelSwitcher({ settings, disabled, onAdd }: { settings: Settings; disabled: boolean; onAdd: () => void }) {
  const entries = useMemo(() => modelEntries(settings), [settings]);
  const several = new Set(entries.map((e) => e.p.id)).size > 1;
  if (entries.length < 2 && settings.providers.length > 0 && entries.length > 0) {
    return (
      <div className="switcher">
        <button className="chip add" onClick={onAdd}><Icon.plus width={14} height={14} /> Mais modelos</button>
      </div>
    );
  }
  if (entries.length < 2) return null;

  return (
    <div className="switcher" role="listbox" aria-label="Modelos">
      {entries.map(({ p, model }) => {
        const on = p.id === settings.activeProviderId && p.model === model;
        return (
          <button
            key={`${p.id}:${model}`}
            className={`chip ${on ? 'on' : ''}`}
            role="option"
            aria-selected={on}
            disabled={disabled}
            title={`${p.name} · ${model}`}
            onClick={() => !on && call('selectModel', { id: p.id, model, ...patchFor(p, model) })}
          >
            {on && <motion.span layoutId="model-pill" className="pill" transition={{ type: 'spring', stiffness: 520, damping: 40 }} />}
            <span className="seg-label">{short(model)}</span>
            {several && <small className="seg-label">{p.name}</small>}
          </button>
        );
      })}
      <button className="chip add" onClick={onAdd} aria-label="Gerenciar modelos"><Icon.plus width={14} height={14} /></button>
    </div>
  );
}
