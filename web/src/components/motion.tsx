import { AnimatePresence, motion } from 'motion/react';

export const ease = [0.22, 1, 0.36, 1] as const;

/** The signature touch ring while the agent acts: a dot that presses and a ring that spreads, like a finger on glass. */
export function TouchPulse({ size = 16 }: { size?: number }) {
  return (
    <span className="touch-pulse" style={{ width: size, height: size }} aria-hidden>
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
        initial={{ opacity: 0, scale: 0.88, rotate: -12 }}
        animate={{ opacity: 1, scale: 1, rotate: 0 }}
        exit={{ opacity: 0, scale: 0.88, rotate: 12 }}
        transition={{ duration: 0.18, ease }}
      >
        {children}
      </motion.span>
    </AnimatePresence>
  );
}
