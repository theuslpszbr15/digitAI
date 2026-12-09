/**
 * Digit's mark: a lowercase "d" whose bowl is a touch ring, with the fingertip (accent) pressing its center.
 * Same geometry as the launcher icon (res/drawable/ic_launcher_foreground.xml), on a 48 grid.
 */
export function Logo({ size = 20, className }: { size?: number; className?: string }) {
  return (
    <svg className={className} width={size} height={size} viewBox="0 0 48 48" fill="none" aria-hidden>
      <circle cx="21" cy="28" r="11" stroke="currentColor" strokeWidth="5" />
      <path d="M32 8.5a2.5 2.5 0 0 1 5 0V39h-5z" fill="currentColor" />
      <circle className="logo-tip" cx="21" cy="28" r="4.5" fill="var(--accent)" />
    </svg>
  );
}
