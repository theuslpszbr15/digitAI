export type ThemeMode = 'escuro' | 'claro' | 'sistema';

export const themeModes: { key: ThemeMode; label: string }[] = [
  { key: 'sistema', label: 'Sistema' },
  { key: 'escuro', label: 'Escuro' },
  { key: 'claro', label: 'Claro' },
];

/** Resolves the stored mode to the palette actually shown; unknown legacy values fall back to dark. */
export function applyTheme(mode: string, systemDark: boolean) {
  const light = mode === 'claro' || (mode === 'sistema' && !systemDark);
  const root = document.documentElement;
  root.dataset.tema = light ? 'claro' : 'escuro';
  // thinking-orbs picks its ink from data-theme.
  root.dataset.theme = light ? 'light' : 'dark';
  return light;
}
