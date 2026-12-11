import { useMemo, useEffect } from 'react';
import { call, notify, type Settings } from '../bridge';
import { loadShortcuts } from './Shortcuts';
import { Icon } from './Icons';

export type SlashCommand = { key: string; title: string; sub: string; group: string; icon: keyof typeof Icon; run: () => void };

const norm = (s: string) => s.normalize('NFD').replace(/\p{M}+/gu, '').toLowerCase();

type Hooks = {
  setText: (t: string) => void;
  setPlanFirst: (v: boolean) => void;
  setEffort: (v: '' | 'high' | 'low') => void;
  setRecord: (v: boolean) => void;
  send: (t: string) => void;
  openSettings: (tab?: string) => void;
};

/** Everything "/" can reach: modes for the next request, shortcuts, routines, skills and one-tap actions. */
export function buildCommands(settings: Settings, h: Hooks): SlashCommand[] {
  const attempt = (fn: () => void) => () => { try { fn(); } catch (e) { notify((e as Error).message); } };
  const clear = (fn: () => void) => () => { h.setText(''); fn(); };
  const modes: SlashCommand[] = [
    { key: 'planejar', title: 'planejar', sub: 'Mostrar o plano antes de agir', group: 'Modo do próximo pedido', icon: 'check', run: clear(() => h.setPlanFirst(true)) },
    { key: 'pensar', title: 'pensar', sub: 'Pensar mais antes de cada passo', group: 'Modo do próximo pedido', icon: 'brain', run: clear(() => h.setEffort('high')) },
    { key: 'rapido', title: 'rapido', sub: 'Responder rápido, pensando menos', group: 'Modo do próximo pedido', icon: 'clock', run: clear(() => h.setEffort('low')) },
    { key: 'gravar', title: 'gravar', sub: 'Gravar esta tarefa para o replay', group: 'Modo do próximo pedido', icon: 'camera', run: clear(() => h.setRecord(true)) },
  ];
  const actions: SlashCommand[] = [
    { key: 'traduzir', title: 'traduzir', sub: 'Traduzir o app que está aberto por baixo', group: 'Ações', icon: 'globe', run: clear(attempt(() => call('translateScreen'))) },
    { key: 'ler', title: 'ler', sub: 'Ler em voz alta o app aberto', group: 'Ações', icon: 'mic', run: clear(attempt(() => call('readScreenAloud'))) },
    { key: 'oque', title: 'oqueeisso', sub: 'Explicar a tela do app aberto', group: 'Ações', icon: 'eye', run: clear(attempt(() => call('explainScreen'))) },
    { key: 'rotina', title: 'rotina', sub: 'Criar uma rotina descrevendo em palavras', group: 'Ações', icon: 'clock', run: () => h.setText('Cria uma rotina: ') },
    { key: 'pc', title: 'pc', sub: 'Controlar o computador pelo celular', group: 'Ações', icon: 'terminal', run: clear(() => h.openSettings('pccontrol')) },
    { key: 'nova', title: 'nova', sub: 'Começar uma conversa nova', group: 'Ações', icon: 'newChat', run: clear(attempt(() => call('newConversation'))) },
    { key: 'compactar', title: 'compactar', sub: 'Resumir o começo desta conversa', group: 'Ações', icon: 'file', run: clear(attempt(() => call('compactNow'))) },
  ];
  const shortcuts: SlashCommand[] = loadShortcuts().slice(0, 30).map((s) => ({
    key: `sc-${s.id}`, title: s.name, sub: `Atalho · ${s.steps.length} passos${s.app ? ` · ${s.app}` : ''}`, group: 'Atalhos', icon: 'tap',
    run: clear(() => h.send(`Rode o atalho "${s.name}"`)),
  }));
  const routines: SlashCommand[] = (settings.routines ?? []).filter((r) => r.problems.length === 0).map((r) => ({
    key: `rt-${r.id}`, title: r.name, sub: `Rotina · ${r.when}${r.enabled ? '' : ' · pausada'}`, group: 'Rotinas', icon: 'clock',
    run: clear(attempt(() => call('runRoutineNow', { id: r.id }))),
  }));
  const skills: SlashCommand[] = (settings.skills ?? []).filter((k) => k.enabled).map((k) => ({
    key: `sk-${k.id}`, title: k.name, sub: `Skill · ${k.description}`, group: 'Skills', icon: 'book',
    run: () => h.setText(`Usando a skill "${k.name}": `),
  }));
  return [...modes, ...actions, ...shortcuts, ...routines, ...skills];
}

/** Ranks commands for what follows "/": title starts with it first, then title contains, then the description. */
export function filterCommands(all: SlashCommand[], query: string, limit = 8): SlashCommand[] {
  const q = norm(query.trim());
  if (!q) return all.slice(0, limit);
  const score = (c: SlashCommand) => {
    const t = norm(c.title);
    if (t.startsWith(q)) return 0;
    if (t.includes(q)) return 1;
    if (norm(c.sub).includes(q)) return 2;
    return 9;
  };
  return all.map((c) => [c, score(c)] as const).filter(([, s]) => s < 9).sort((a, b) => a[1] - b[1]).map(([c]) => c).slice(0, limit);
}

/** The list over the composer while the text starts with "/". Arrow keys move, Enter or a tap runs. */
export function SlashMenu({ query, commands, onPick, active, setActive }: { query: string; commands: SlashCommand[]; onPick: (c: SlashCommand) => void; active: number; setActive: (i: number) => void }) {
  const list = useMemo(() => filterCommands(commands, query), [commands, query]);
  useEffect(() => { if (active >= list.length) setActive(0); }, [list.length, active, setActive]);
  if (list.length === 0) return <div className="slash-menu"><p className="muted small slash-empty">Nada com “{query}”. Atalhos, rotinas e skills aparecem aqui</p></div>;
  return (
    <div className="slash-menu" role="listbox" aria-label="Comandos">
      {list.map((c, i) => {
        const I = Icon[c.icon] as (p: React.SVGProps<SVGSVGElement>) => JSX.Element;
        return (
          <button key={c.key} role="option" aria-selected={i === active} className={`slash-row ${i === active ? 'on' : ''}`}
            onPointerDown={(e) => e.preventDefault()} onMouseEnter={() => setActive(i)} onClick={() => onPick(c)}>
            <I width={16} height={16} />
            <span className="slash-main"><span>{c.group.startsWith('Modo') || c.group === 'Ações' ? '/' : ''}{c.title}</span><small>{c.sub}</small></span>
          </button>
        );
      })}
    </div>
  );
}
