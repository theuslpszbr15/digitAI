import { motion } from 'motion/react';
import { ease } from './motion';
import { CSSProperties, ReactNode, useEffect, useId, useRef, useState } from 'react';

/** Segmented control whose highlight glides to the chosen option (Transitions.dev "Tabs sliding", MicroKit "Glide Pill Tabs"). */
export function Tabs<T extends string>({ value, options, onChange, className = '', label }: {
  value: T; options: { key: T; label: string }[]; onChange: (v: T) => void; className?: string; label?: string;
}) {
  const id = useId();
  const box = useRef<HTMLDivElement>(null);
  // Long tab rows scroll sideways; keep the chosen one visible without scrolling the page (scrollIntoView would).
  useEffect(() => {
    const b = box.current;
    const on = b?.querySelector<HTMLElement>('.on');
    if (b && on && b.scrollWidth > b.clientWidth) {
      const x = on.getBoundingClientRect().left - b.getBoundingClientRect().left + b.scrollLeft;
      b.scrollTo({ left: x - (b.clientWidth - on.offsetWidth) / 2 });
    }
  }, [value]);
  return (
    <div ref={box} className={`seg glide ${className}`} role="tablist" aria-label={label}>
      {options.map((o) => (
        <button key={o.key} role="tab" className={value === o.key ? 'on' : ''} aria-selected={value === o.key} onClick={() => onChange(o.key)}>
          {value === o.key && <motion.span layoutId={id} className="pill" transition={{ duration: 0.2, ease }} />}
          <span className="seg-label">{o.label}</span>
        </button>
      ))}
    </div>
  );
}

/** Destructive action that needs a deliberate press-and-hold, so a stray tap never deletes (MicroKit "Hold to Delete"). */
export function HoldButton({ onConfirm, label, children, ms = 700 }: { onConfirm: () => void; label: string; children: ReactNode; ms?: number }) {
  const [holding, setHolding] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout>>();
  const stop = () => { clearTimeout(timer.current); setHolding(false); };
  useEffect(() => () => clearTimeout(timer.current), []);
  const start = () => {
    setHolding(true);
    timer.current = setTimeout(() => { setHolding(false); onConfirm(); }, ms);
  };
  return (
    <button
      className={`icon-btn hold ${holding ? 'holding' : ''}`}
      style={{ '--hold-ms': `${ms}ms` } as CSSProperties}
      aria-label={`${label} (segure)`}
      title="Segure para remover"
      onPointerDown={(e) => { e.stopPropagation(); start(); }}
      onPointerUp={stop}
      onPointerLeave={stop}
      onPointerCancel={stop}
      onClick={(e) => e.stopPropagation()}
      onContextMenu={(e) => e.preventDefault()}
    >
      <svg className="hold-ring" viewBox="0 0 36 36" aria-hidden><circle cx="18" cy="18" r="16" pathLength="1" /></svg>
      {children}
    </button>
  );
}

export function Group({ title, children }: { title?: string; children: ReactNode }) {
  return (
    <section className="group">
      {title && <h3>{title}</h3>}
      <div className="group-body">{children}</div>
    </section>
  );
}

export function Field({ label, hint, children, group }: { label: string; hint?: string; children: ReactNode; group?: boolean }) {
  const Tag = group ? 'div' : 'label';
  return (
    <Tag className="field">
      <span className="field-label">{label}</span>
      {children}
      {hint && <span className="field-hint">{hint}</span>}
    </Tag>
  );
}

export function Toggle({ label, hint, value, onChange }: { label: string; hint?: string; value: boolean; onChange: (v: boolean) => void }) {
  return (
    <button className="toggle" role="switch" aria-checked={value} onClick={() => onChange(!value)}>
      <span className="toggle-text">
        <span className="field-label">{label}</span>
        {hint && <span className="field-hint">{hint}</span>}
      </span>
      <span className={`switch ${value ? 'on' : ''}`}><span className="knob" /></span>
    </button>
  );
}

