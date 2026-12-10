import { useEffect, useState } from 'react';
import { call, notify, onNative } from '../bridge';
import { Icon } from './Icons';
import { HoldButton } from './ui';

export type ShortcutStep = { tool: string; args: Record<string, unknown> };
export type Shortcut = {
  id: string; name: string; app: string; steps: ShortcutStep[]; createdAt: number; uses: number; lastUsed: number;
  failures: number; learnedMillis: number; source: string;
};

export function loadShortcuts(): Shortcut[] {
  try { return call<Shortcut[]>('shortcuts') ?? []; } catch { return []; }
}

/** One step in words: "Abrir Alight Motion", "Tocar em “Projetos”", "Digitar “céu”". */
export function stepText(s: ShortcutStep): string {
  const a = s.args as Record<string, string>;
  switch (s.tool) {
    case 'open_app': return `Abrir ${a.app}`;
    case 'find_and_tap': return `Tocar em “${a.text}”`;
    case 'tap': return `Tocar em ${a.x}, ${a.y}`;
    case 'type_text': return `Digitar “${String(a.text ?? '').slice(0, 40)}”${a.field ? ` em ${a.field}` : ''}`;
    case 'scroll': return `Rolar ${a.direction === 'up' ? 'para cima' : 'para baixo'}`;
    case 'swipe': case 'swipe_on': return 'Deslizar';
    case 'press_key': return `Botão ${a.key}`;
    case 'wait': return `Esperar ${a.seconds} s`;
    case 'wait_for_text': return `Esperar “${a.text}”`;
    case 'open_url': return `Abrir ${a.url}`;
    default: return s.tool;
  }
}

/** Configurações › Atalhos: paths the agent learned, to rename, delete or run again. */
export function ShortcutsPanel({ onRun, teaching }: { onRun: (name: string) => void; teaching?: boolean }) {
  const [list, setList] = useState<Shortcut[]>(loadShortcuts);
  const [open, setOpen] = useState<string | null>(null);
  const refresh = () => setList(loadShortcuts());
  useEffect(() => onNative((type) => { if (type === 'state') refresh(); }), []);
  const teach = (
    <div className="pcard teach-card">
      <div className="pcard-head"><span className="pcard-name">Me ensina fazendo</span></div>
      <div className="pcard-meta">Faça a tarefa você mesmo uma vez: o Digit vai para a tela inicial e grava o app que você abrir, os botões que tocar e o que digitar. Toque em Salvar na faixa do topo quando terminar. Senhas não são gravadas.</div>
      <div className="row-actions">
        <button className="btn primary" disabled={teaching} onClick={() => { try { call('teachStart'); } catch (e) { notify((e as Error).message); } }}>
          {teaching ? 'Gravando…' : 'Começar a gravar'}
        </button>
      </div>
    </div>
  );
  if (list.length === 0) {
    return (
      <div className="stack">
        <p className="muted sec-lead">Nenhum atalho ainda. Quando uma tarefa termina bem, o caminho que o agente fez (abrir o app, entrar no projeto…) vira um atalho, e na próxima vez ele repete em segundos em vez de procurar tudo de novo. Também dá para pedir: "salva esse caminho como atalho".</p>
        {teach}
      </div>
    );
  }
  return (
    <div className="stack">
      <p className="muted sec-lead">Caminhos que o agente já fez e repete sem pensar. Enviar, pagar e apagar continuam pedindo aprovação.</p>
      {teach}
      {list.map((s) => (
        <div key={s.id} className={`pcard ${s.failures >= 3 ? 'warn' : ''}`}>
          <div className="pcard-head" onClick={() => setOpen(open === s.id ? null : s.id)}>
            <span className="pcard-name">{s.name}</span>
            <span className="grow" />
            <button className="btn sm primary" onClick={(e) => { e.stopPropagation(); onRun(s.name); }}>Rodar</button>
          </div>
          <div className="pcard-meta mono">
            {s.app || 'qualquer app'} · {s.steps.length} passos · usado {s.uses}×{s.learnedMillis ? ` · aprendido em ${Math.round(s.learnedMillis / 1000)} s` : ''}
            {s.failures >= 3 && <span className="bad"> · falhou {s.failures}× seguidas, revise</span>}
          </div>
          {open === s.id && (
            <div className="sc-body">
              <ol className="sc-steps">{s.steps.map((st, i) => <li key={i} className="small">{stepText(st)}</li>)}</ol>
              <div className="row-actions">
                <input defaultValue={s.name} aria-label="Nome do atalho" onBlur={(e) => { if (e.target.value.trim() !== s.name) { call('shortcutRename', { id: s.id, name: e.target.value }); refresh(); } }} />
                <button className="btn sm" onClick={() => { try { call('storePublish', { kind: 'shortcut', id: s.id }); } catch (e) { notify((e as Error).message); } }}>Publicar</button>
                <HoldButton label="Apagar" onConfirm={() => { call('shortcutDelete', { id: s.id }); refresh(); }}><Icon.trash width={18} height={18} /></HoldButton>
              </div>
            </div>
          )}
        </div>
      ))}
    </div>
  );
}
