import { BorderBeam } from 'border-beam';
import type { ReactNode } from 'react';

// The beam animates registered CSS custom properties; older WebViews (Android 11 ships ~83) lack them, so there it stays off.
const supported = typeof CSS !== 'undefined' && 'registerProperty' in CSS;
const reduced = typeof matchMedia !== 'undefined' && matchMedia('(prefers-reduced-motion: reduce)').matches;

/** A quiet traveling glow on the composer while the agent works (Libraries.dev Border Beam, grayscale to stay in the palette). */
export function BeamWhenBusy({ busy, light, children }: { busy: boolean; light: boolean; children: ReactNode }) {
  if (!supported || reduced) return <>{children}</>;
  return (
    <BorderBeam size="md" colorVariant="mono" theme={light ? 'light' : 'dark'} strength={0.6} active={busy} borderRadius={20}>
      {children}
    </BorderBeam>
  );
}
