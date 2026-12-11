import { Reorder, useDragControls } from 'motion/react';
import { useEffect, useState } from 'react';
import { call, notify, type Settings } from '../bridge';
import { Icon } from './Icons';
import { Field, Group, HoldButton } from './ui';

export type RoutineTrigger = { kind: string; time: string; days: number[]; ssid: string; app: string; text: string };
export type RoutineAction = { kind: string; app: string; text: string; contact: string; field: string; seconds: number };
export type RoutineView = {
  id: string; name: string; enabled: boolean; lastRunAt: number; trigger: RoutineTrigger; actions: RoutineAction[];
  when: string; preview: string[]; problems: string[]; next?: number;
};

const TRIGGERS: [string, string][] = [['time', 'Horário'], ['wifi', 'Chegar num lugar (Wi-Fi)'], ['notification', 'Notificação'], ['charging', 'Começar a carregar'], ['headset', 'Conectar o fone']];
const ACTIONS: [string, string][] = [['open_app', 'Abrir app'], ['media', 'Música'], ['tap', 'Tocar'], ['type', 'Digitar'], ['message', 'Mandar mensagem'], ['wait', 'Esperar'], ['back', 'Voltar'], ['home', 'Tela inicial']];
const MEDIA: [string, string][] = [['play', 'Dar play'], ['pause', 'Pausar'], ['next', 'Próxima'], ['previous', 'Anterior']];
const DAYS = ['', 'D', 'S', 'T', 'Q', 'Q', 'S', 'S'];
const blank = (kind: string): RoutineAction => ({ kind, app: kind === 'message' ? 'WhatsApp' : '', text: kind === 'media' ? 'play' : '', contact: '', field: '', seconds: kind === 'wait' ? 3 : 0 });

type Draft = { id: string; name: string; trigger: RoutineTrigger; actions: (RoutineAction & { key: number })[] };
let keySeq = 1;

/** Configurações › Rotinas: trigger + action blocks; each routine shows what it will do and starts paused. */
export function RoutinesPanel({ settings, onClose }: { settings: Settings; onClose?: () => void }) {
  const routines = settings.routines ?? [];
  const [draft, setDraft] = useState<Draft | null>(null);
  const [apps, setApps] = useState<{ pkg: string; label: string }[]>([]);
  useEffect(() => { try { setApps(call<{ pkg: string; label: string }[]>('listApps') ?? []); } catch { /* no list */ } }, []);
  const attempt = (fn: () => void) => { try { fn(); } catch (e) { notify((e as Error).message); } };

  if (draft) return <Editor draft={draft} setDraft={setDraft} apps={apps} locationGranted={!!settings.locationGranted} onDone={() => setDraft(null)} />;

  return (
    <div className="stack">
      <p className="muted sec-lead">Automação montada com blocos, sem escrever para o modelo: um gatilho e as ações em ordem. Toda rotina mostra o que vai fazer antes de ativar. Enviar, pagar e apagar sempre pedem sua aprovação, mesmo em rotina.</p>
      {routines.map((r) => (
        <div key={r.id} className={`pcard routine ${r.enabled ? 'on' : ''}`}>
          <div className="pcard-head">
            <span className="pcard-name">{r.name}</span>
            <span className="grow" />
            <label className="switch-inline">
              <input type="checkbox" checked={r.enabled} aria-label={r.enabled ? `Pausar ${r.name}` : `Ativar ${r.name}`}
                onChange={(e) => attempt(() => call('toggleRoutine', { id: r.id, enabled: e.target.checked }))} />
            </label>
          </div>
          <div className="pcard-meta">{r.when}{r.next ? ` · próxima: ${new Date(r.next).toLocaleString('pt-BR', { weekday: 'short', hour: '2-digit', minute: '2-digit' })}` : ''}{r.enabled ? '' : ' · pausada'}</div>
          <ol className="routine-preview small">{r.preview.map((p, i) => <li key={i} className={p.includes('aprovação') ? 'warn' : ''}>{p}</li>)}</ol>
          {r.problems.length > 0 && <p className="small bad">{r.problems[0]}</p>}
          <div className="row-actions">
            <button className="btn sm" onClick={() => setDraft({ id: r.id, name: r.name, trigger: r.trigger, actions: r.actions.map((a) => ({ ...a, key: keySeq++ })) })}>Editar</button>
            <button className="btn sm" disabled={r.problems.length > 0} onClick={() => attempt(() => call('runRoutineNow', { id: r.id }))}>Testar agora</button>
            <span className="grow" />
            <HoldButton label="Apagar" onConfirm={() => call('deleteRoutine', { id: r.id })}><Icon.trash width={18} height={18} /></HoldButton>
          </div>
        </div>
      ))}
      <button className="btn primary" onClick={() => setDraft({ id: '', name: '', trigger: { kind: 'time', time: '08:00', days: [], ssid: '', app: '', text: '' }, actions: [] })}>Nova rotina</button>
      {onClose && (
        <>
          <button className="btn" onClick={() => {
            onClose();
            window.digit.receive('voice', { text: 'Cria uma rotina:' });
            if (settings.voiceAvailable) setTimeout(() => call('voiceInput'), 300);
          }}><Icon.mic width={16} height={16} /> Criar falando</button>
          <p className="muted small">Diga, por exemplo, “toda vez que eu conectar o fone, dá play no Spotify”. O agente monta os blocos e a rotina chega aqui pausada para você conferir</p>
        </>
      )}
    </div>
  );
}

function Editor({ draft, setDraft, apps, locationGranted, onDone }: { draft: Draft; setDraft: (d: Draft) => void; apps: { pkg: string; label: string }[]; locationGranted: boolean; onDone: () => void }) {
  const t = draft.trigger;
  const setT = (p: Partial<RoutineTrigger>) => setDraft({ ...draft, trigger: { ...t, ...p } });
  const setA = (key: number, p: Partial<RoutineAction>) => setDraft({ ...draft, actions: draft.actions.map((a) => (a.key === key ? { ...a, ...p } : a)) });
  const save = () => {
    try {
      call('saveRoutine', { routine: { id: draft.id, name: draft.name, trigger: t, actions: draft.actions.map(({ key: _k, ...a }) => a), enabled: false } });
      onDone();
    } catch (e) { notify((e as Error).message); }
  };
  return (
    <div className="stack">
      <datalist id="routine-apps">{apps.map((a) => <option key={a.pkg} value={a.label} />)}</datalist>
      <Group title="Nome">
        <div className="pad"><input value={draft.name} placeholder="Cheguei em casa" onChange={(e) => setDraft({ ...draft, name: e.target.value })} /></div>
      </Group>
      <Group title="Quando">
        <div className="pad stack">
          <div className="chips">
            {TRIGGERS.map(([k, label]) => <button key={k} className={`chip ${t.kind === k ? 'on' : ''}`} onClick={() => setT({ kind: k })}>{label}</button>)}
          </div>
          {t.kind === 'time' && (
            <>
              <input type="time" value={t.time} onChange={(e) => setT({ time: e.target.value })} aria-label="Horário" />
              <div className="chips" aria-label="Dias">
                {[1, 2, 3, 4, 5, 6, 7].map((d) => (
                  <button key={d} className={`chip day ${t.days.includes(d) ? 'on' : ''}`} onClick={() => setT({ days: t.days.includes(d) ? t.days.filter((x) => x !== d) : [...t.days, d] })}>{DAYS[d]}</button>
                ))}
              </div>
              <small className="muted">Sem dia marcado = todo dia</small>
            </>
          )}
          {t.kind === 'wifi' && (
            <Field label="Nome do Wi-Fi" hint="Ex.: o Wi-Fi de casa. Vazio = qualquer Wi-Fi. Para ler o nome da rede, o Android exige a permissão de localização">
              <input value={t.ssid} placeholder="MinhaCasa_5G" onChange={(e) => setT({ ssid: e.target.value })} />
              {t.ssid && !locationGranted && <button className="btn sm" onClick={() => call('requestLocation')}>Permitir localização</button>}
            </Field>
          )}
          {t.kind === 'notification' && (
            <>
              <Field label="App"><input list="routine-apps" value={t.app} placeholder="WhatsApp" onChange={(e) => setT({ app: e.target.value })} /></Field>
              <Field label="Contendo (opcional)"><input value={t.text} placeholder="pedido saiu para entrega" onChange={(e) => setT({ text: e.target.value })} /></Field>
              <small className="muted">Precisa do “Acesso a notificações” do Digit (Agente › Automação por notificação)</small>
            </>
          )}
        </div>
      </Group>
      <Group title="Fazer, em ordem">
        <div className="pad stack">
          <Reorder.Group axis="y" values={draft.actions} onReorder={(actions) => setDraft({ ...draft, actions })} className="blocks">
            {draft.actions.map((a, i) => <Block key={a.key} a={a} i={i} setA={setA} remove={() => setDraft({ ...draft, actions: draft.actions.filter((x) => x.key !== a.key) })} />)}
          </Reorder.Group>
          {draft.actions.length === 0 && <p className="muted small">Toque num bloco abaixo para adicionar. Arraste pela alça para mudar a ordem.</p>}
          <div className="chips">
            {ACTIONS.map(([k, label]) => <button key={k} className="chip" onClick={() => setDraft({ ...draft, actions: [...draft.actions, { ...blank(k), key: keySeq++ }] })}><Icon.plus width={12} height={12} /> {label}</button>)}
          </div>
        </div>
      </Group>
      <div className="row-actions">
        <button className="btn" onClick={onDone}>Cancelar</button>
        <button className="btn primary" onClick={save}>Salvar e revisar</button>
      </div>
      <small className="muted">Depois de salvar, a rotina fica pausada até você conferir a prévia e ativar.</small>
    </div>
  );
}

function Block({ a, i, setA, remove }: { a: RoutineAction & { key: number }; i: number; setA: (key: number, p: Partial<RoutineAction>) => void; remove: () => void }) {
  const controls = useDragControls();
  const label = ACTIONS.find(([k]) => k === a.kind)?.[1] ?? a.kind;
  return (
    <Reorder.Item value={a} dragListener={false} dragControls={controls} className="block">
      <div className="block-head">
        <span className="block-handle" onPointerDown={(e) => controls.start(e)} aria-label="Arrastar para mudar a ordem" style={{ touchAction: 'none' }}><Icon.menu width={16} height={16} /></span>
        <span className="mono muted small">{i + 1}</span>
        <span>{label}</span>
        <span className="grow" />
        <button className="icon-btn" aria-label={`Tirar ${label}`} onClick={remove}><Icon.close width={14} height={14} /></button>
      </div>
      {(a.kind === 'open_app' || a.kind === 'message') && <input list="routine-apps" value={a.app} placeholder="App" onChange={(e) => setA(a.key, { app: e.target.value })} />}
      {a.kind === 'message' && <input value={a.contact} placeholder="Contato ou grupo" onChange={(e) => setA(a.key, { contact: e.target.value })} />}
      {a.kind === 'media' && (
        <div className="chips">
          {MEDIA.map(([k, l]) => <button key={k} className={`chip ${a.text === k ? 'on' : ''}`} onClick={() => setA(a.key, { text: k })}>{l}</button>)}
        </div>
      )}
      {a.kind === 'media' && <input list="routine-apps" value={a.app} placeholder="Player (opcional, ex.: Spotify)" onChange={(e) => setA(a.key, { app: e.target.value })} />}
      {a.kind === 'media' && <small className="muted">Toca por trás, sem abrir o app nem tirar você do que está fazendo. Funciona melhor com o acesso às notificações do Digit ligado. Não precisa do bloco Abrir app</small>}
      {(a.kind === 'tap') && <input value={a.text} placeholder="Texto do botão na tela (ex.: Seguir)" onChange={(e) => setA(a.key, { text: e.target.value })} />}
      {(a.kind === 'type' || a.kind === 'message') && <input value={a.text} placeholder={a.kind === 'message' ? 'Mensagem (ex.: cheguei)' : 'Texto'} onChange={(e) => setA(a.key, { text: e.target.value })} />}
      {a.kind === 'type' && <input value={a.field} placeholder="Campo (opcional, ex.: Pesquisar)" onChange={(e) => setA(a.key, { field: e.target.value })} />}
      {a.kind === 'wait' && <input type="number" min={1} max={60} value={a.seconds} onChange={(e) => setA(a.key, { seconds: Number(e.target.value) })} aria-label="Segundos" />}
      {a.kind === 'message' && <small className="warn">Antes de enviar, o Digit pede sua aprovação</small>}
    </Reorder.Item>
  );
}
