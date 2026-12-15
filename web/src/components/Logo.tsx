import { useId } from 'react';

const finger = 'M62.32,59.82 L82.12,40.02 L67.98,25.88 L48.18,45.68 A10,10 0 0 0 62.32,59.82 Z';

export function Logo({ size = 20, className }: { size?: number; className?: string }) {
  const gap = useId();
  return (
    <svg className={className} width={size} height={size} viewBox="26.5 25.5 56 56" fill="none" aria-hidden>
      <mask id={gap}>
        <rect x="26.5" y="25.5" width="56" height="56" fill="white" />
        <path d={finger} fill="black" stroke="black" strokeWidth="6" />
      </mask>
      <g mask={`url(#${gap})`}>
        <circle cx="45" cy="63" r="16.5" stroke="var(--accent)" strokeWidth="3" />
        <path d="M36,63 a9,9 0 1,0 18,0 a9,9 0 1,0 -18,0 Z" fill="var(--accent)" />
      </g>
      <path d={finger} fill="currentColor" />
    </svg>
  );
}
