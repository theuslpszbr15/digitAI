import { useState } from 'react';
import { call, type Project, type Settings, type TriggerRule } from '../bridge';
import { Icon } from './Icons';
import { Field, HoldButton, Toggle } from './ui';

/** Configurações › Projetos: named instructions; the active project tags new conversations and filters the list. */
export function ProjectsPanel({ settings }: { settings: Settings }) {
  const projects = settings.projects ?? [];
  const [name, setName] = useState('');
  const save = (next: Project[]) => call('updateAgent', { projects: next });
  return (
    <div className="stack">
      <p className="muted sec-lead">Um projeto junta conversas sobre o mesmo assunto e dá ao agente instruções fixas (ex.: "Paisagens no Alight Motion: sempre 1080×1920, paleta fria"). Com um projeto ativo, as conversas novas entram nele e a lista mostra só as dele.</p>
      {projects.map((p) => {
        const active = p.id === settings.activeProjectId;
        return (
          <div key={p.id} className={`pcard ${active ? 'on' : ''}`}>
            <div className="pcard-head">
              <input className="pcard-name" defaultValue={p.name} aria-label="Nome do projeto"
                onBlur={(e) => e.target.value.trim() && e.target.value !== p.name && save(projects.map((x) => (x.id === p.id ? { ...x, name: e.target.value.trim() } : x)))} />
              <span className="grow" />
              <button className={`btn sm ${active ? '' : 'primary'}`} onClick={() => call('updateAgent', { activeProjectId: active ? '' : p.id })}>{active ? 'Sair' : 'Usar'}</button>
              <HoldButton label="Apagar" onConfirm={() => { save(projects.filter((x) => x.id !== p.id)); if (active) call('updateAgent', { activeProjectId: '' }); }}><Icon.trash width={18} height={18} /></HoldButton>
            </div>
            <textarea rows={3} defaultValue={p.instructions} placeholder="Instruções para o agente neste projeto"
              onBlur={(e) => e.target.value !== p.instructions && save(projects.map((x) => (x.id === p.id ? { ...x, instructions: e.target.value } : x)))} />
          </div>
        );
      })}
      <div className="notif-add">
        <input value={name} placeholder="Nome do novo projeto" onChange={(e) => setName(e.target.value)} />
        <button className="btn" disabled={!name.trim()} onClick={() => {
          const id = Math.random().toString(36).slice(2, 10);
          save([...projects, { id, name: name.trim(), instructions: '' }]);
          call('updateAgent', { activeProjectId: id });
          setName('');
        }}>Criar</button>
      </div>
    </div>
  );
}

const EVENTS: { key: TriggerRule['event']; label: string; hint: string }[] = [
  { key: 'charging', label: 'Ao começar a carregar', hint: 'Ex.: resuma minhas mensagens não lidas' },
  { key: 'headset', label: 'Ao conectar o fone', hint: 'Ex.: abra o Spotify e toque minha playlist de foco' },
  { key: 'wifi', label: 'Ao conectar no Wi-Fi', hint: 'Ex.: veja se chegou e-mail do trabalho' },
];

/** Gatilhos: a routine per system event; it runs like a scheduled task (whatever would ask is refused). */
export function Triggers({ settings }: { settings: Settings }) {
  const rules = settings.triggers ?? [];
  const save = (ev: TriggerRule['event'], patch: Partial<TriggerRule>) => {
    const cur = rules.find((r) => r.event === ev) ?? { id: ev, event: ev, routine: '', enabled: false };
    call('updateAgent', { triggers: [...rules.filter((r) => r.event !== ev), { ...cur, ...patch }] });
  };
  return (
    <Field label="Gatilhos" group hint="Rodam sozinhos, no máximo uma vez a cada 10 minutos, enquanto a Acessibilidade do Digit está ligada. Como numa tarefa agendada, o que pediria aprovação é negado; tudo fica em Execuções">
      {EVENTS.map((e) => {
        const r = rules.find((x) => x.event === e.key);
        return (
          <div key={e.key} className="notif-rule">
            <Toggle label={e.label} value={!!r?.enabled} onChange={(v) => save(e.key, { enabled: v })} />
            {r?.enabled && <textarea rows={2} defaultValue={r.routine} placeholder={e.hint} onBlur={(ev) => save(e.key, { routine: ev.target.value })} />}
          </div>
        );
      })}
    </Field>
  );
}
