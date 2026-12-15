import { AnimatePresence, motion } from 'motion/react';
import { ease } from './motion';
import { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { call, type CatalogProvider, type Provider, type Settings } from '../bridge';
import { Icon } from './Icons';

let catalogCache: CatalogProvider[] | null = null;
const loadCatalog = (): CatalogProvider[] => {
  if (catalogCache) return catalogCache;
  try { catalogCache = call<CatalogProvider[]>('catalog') ?? []; } catch { catalogCache = []; }
  return catalogCache;
};

/** "org/model" → "model"; a local model file "Gemma3-1B-IT_…_q4_ekv4096.task" → "Gemma3 1B IT". */
export const shortModel = (id: string) => {
  const last = id.split('/').pop() ?? id;
  if (!/\.(task|litertlm)$/i.test(last)) return last;
  return last.replace(/\.[^.]+$/, '').replace(/[_-](q\d.*|int\d.*|ekv\d+.*|multi-prefill.*|seq.*|f16.*|cpu|gpu)$/i, '').replace(/[_-]+/g, ' ').trim();
};

/** What is known about a model, so switching also updates vision and the context window. */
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

/** Model picker with the model in use; opens the models ticked in Modelos, grouped by provider.
 *  In the header ([brand]) it reads "Digit model ⌄" like ChatGPT's title and opens downwards. */
export function ModelChip({ settings, disabled, onManage, brand }: { settings: Settings; disabled: boolean; onManage: () => void; brand?: boolean }) {
  const [open, setOpen] = useState(false);
  const [at, setAt] = useState<{ left: number; bottom?: number; top?: number } | null>(null);
  const box = useRef<HTMLDivElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const entries = useMemo(() => modelEntries(settings), [settings]);
  const active = settings.providers.find((p) => p.id === settings.activeProviderId) ?? settings.providers[0];

  useEffect(() => {
    if (!open) return;
    const close = (e: PointerEvent) => { const n = e.target as Node; if (!box.current?.contains(n) && !menu.current?.contains(n)) setOpen(false); };
    document.addEventListener('pointerdown', close);
    return () => document.removeEventListener('pointerdown', close);
  }, [open]);

  const groups = entries.reduce<{ p: Provider; models: string[] }[]>((acc, e) => {
    const g = acc.find((x) => x.p.id === e.p.id);
    if (g) g.models.push(e.model); else acc.push({ p: e.p, models: [e.model] });
    return acc;
  }, []);

  return (
    <div className="mchip-box" ref={box}>
      <button className={`mchip ${brand ? 'brand-chip' : ''}`} disabled={disabled} onClick={() => {
        // Anchor the menu to the chip even when the keyboard resizes the viewport.
        const r = box.current!.getBoundingClientRect();
        setAt(brand ? { left: r.left, top: r.bottom + 6 } : { left: r.left, bottom: window.innerHeight - r.top + 8 });
        setOpen((o) => !o);
      }} aria-haspopup="listbox" aria-expanded={open} aria-label={`Modelo: ${active ? shortModel(active.model) || active.name : 'nenhum'}`}>
        {brand ? <span className="top-brand">Digit</span> : <span className={`status ${active?.hasKey ? 'ok' : 'bad'}`} />}
        <span className="mchip-name">{active ? shortModel(active.model) || active.name : 'Modelo'}</span>
        <Icon.down width={14} height={14} />
      </button>
      {createPortal(<AnimatePresence>
        {open && at && (
          <motion.div
            ref={menu}
            style={{ left: at.left, bottom: at.bottom, top: at.top }}
            className={`mmenu ${brand ? 'below' : ''}`}
            role="listbox"
            aria-label="Modelos"
            initial={{ opacity: 0, y: brand ? -6 : 6, scale: 0.98 }}
            animate={{ opacity: 1, y: 0, scale: 1 }}
            exit={{ opacity: 0, y: brand ? -4 : 4, scale: 0.98 }}
            transition={{ duration: 0.16, ease }}
          >
            {groups.map(({ p, models }) => (
              <div key={p.id} className="mm-group">
                <span className="mm-label">{p.name}</span>
                {models.map((model) => {
                  const on = p.id === settings.activeProviderId && p.model === model;
                  return (
                    <button
                      key={model}
                      className={`mm-item ${on ? 'on' : ''}`}
                      role="option"
                      aria-selected={on}
                      onClick={() => { if (!on) call('selectModel', { id: p.id, model, ...patchFor(p, model) }); setOpen(false); }}
                    >
                      <span className="mono">{shortModel(model)}</span>
                      {on && <Icon.check width={16} height={16} />}
                    </button>
                  );
                })}
              </div>
            ))}
            {groups.length === 0 && <p className="mm-empty">Nenhum provedor com chave</p>}
            <button className="mm-item manage" onClick={() => { setOpen(false); onManage(); }}>
              <Icon.settings width={16} height={16} /><span>Gerenciar modelos</span>
            </button>
          </motion.div>
        )}
      </AnimatePresence>, document.body)}
    </div>
  );
}
