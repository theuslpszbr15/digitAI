export type ThemeMode = string;

export const themeModes: { key: ThemeMode; label: string }[] = [
  { key: 'sistema', label: 'Sistema' },
  { key: 'escuro', label: 'Escuro' },
  { key: 'claro', label: 'Claro' },
];

/** The Dynamic Island's colour themes (same names and colours as on the PC). */
export const islandThemes: { key: ThemeMode; label: string; color: string; light?: boolean }[] = [
  { key: 'obsidiana', label: 'Obsidiana', color: '#000000' },
  { key: 'grafite', label: 'Grafite', color: '#1C1C1E' },
  { key: 'ardosia', label: 'Ardósia', color: '#1E2533' },
  { key: 'oceano', label: 'Oceano', color: '#0A1F36' },
  { key: 'floresta', label: 'Floresta', color: '#0F261C' },
  { key: 'cafe', label: 'Café', color: '#2B1D15' },
  { key: 'ameixa', label: 'Ameixa', color: '#2A1633' },
  { key: 'cereja', label: 'Cereja', color: '#330F18' },
  { key: 'porcelana', label: 'Porcelana', color: '#F2F2F7', light: true },
];

/** Resolves the stored mode to the palette actually shown; unknown values fall back to dark. */
export function applyTheme(mode: string, systemDark: boolean) {
  const island = islandThemes.find((t) => t.key === mode);
  const light = mode === 'claro' || !!island?.light || (mode === 'sistema' && !systemDark);
  const root = document.documentElement;
  root.dataset.tema = island ? island.key : light ? 'claro' : 'escuro';
  root.dataset.light = String(light);
  // thinking-orbs picks its ink from data-theme.
  root.dataset.theme = light ? 'light' : 'dark';
  return light;
}
