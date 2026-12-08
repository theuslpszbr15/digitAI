import { AnimatePresence, motion, useSpring, useTransform } from 'motion/react';
import { useEffect, useId } from 'react';

const ease = [0.2, 0, 0, 1] as const;

/**
 * Text that morphs into the next text letter by letter: letters both strings share glide to their new place,
 * the rest fade (motion-primitives "Text Morph"). Used for the agent status, which changes every few seconds.
 */
export function TextMorph({ children, className = '' }: { children: string; className?: string }) {
  const id = useId();
  const seen = new Map<string, number>();
  const chars = [...children].map((ch) => {
    const n = (seen.get(ch) ?? 0) + 1;
    seen.set(ch, n);
    return { ch, key: `${ch === ' ' ? '_' : ch}${n}` };
  });
  return (
    <span className={`morph ${className}`} aria-label={children}>
      <AnimatePresence mode="popLayout" initial={false}>
        {chars.map(({ ch, key }) => (
          <motion.span
            key={key}
            layoutId={`${id}-${key}`}
            className="morph-ch"
            aria-hidden
            initial={{ opacity: 0, filter: 'blur(2px)' }}
            animate={{ opacity: 1, filter: 'blur(0px)' }}
            exit={{ opacity: 0, filter: 'blur(2px)' }}
            transition={{ type: 'spring', stiffness: 380, damping: 32, mass: 0.6, opacity: { duration: 0.16 } }}
          >
            {ch === ' ' ? '\u00a0' : ch}
          </motion.span>
        ))}
      </AnimatePresence>
    </span>
  );
}

/** A number that counts to its new value instead of jumping (motion-primitives "Animated Number"). */
export function AnimatedNumber({ value, format = (n) => String(Math.round(n)), className = '' }: {
  value: number; format?: (n: number) => string; className?: string;
}) {
  const spring = useSpring(value, { stiffness: 220, damping: 30 });
  const text = useTransform(spring, (n) => format(n));
  useEffect(() => { spring.set(value); }, [spring, value]);
  return <motion.span className={`tabular ${className}`}>{text}</motion.span>;
}

/** The signature touch ring while the agent acts: a dot that presses and a ring that spreads, like a finger on glass. */
export function TouchPulse({ size = 16 }: { size?: number }) {
  return (
    <span className="touch-pulse" style={{ width: size, height: size }} aria-label="Em andamento">
      <span className="touch-dot" />
    </span>
  );
}

/** Icon swap with a quick turn and scale, for buttons whose meaning changes (send ↔ stop, copy ↔ copied). */
export function SwapIcon({ k, children }: { k: string; children: React.ReactNode }) {
  return (
    <AnimatePresence mode="popLayout" initial={false}>
      <motion.span
        key={k}
        className="swap-icon"
        initial={{ opacity: 0, scale: 0.6, rotate: -45 }}
        animate={{ opacity: 1, scale: 1, rotate: 0 }}
        exit={{ opacity: 0, scale: 0.6, rotate: 45 }}
        transition={{ duration: 0.18, ease }}
      >
        {children}
      </motion.span>
    </AnimatePresence>
  );
}
