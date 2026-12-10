import { useEffect, useState } from 'react';
import { call, notify, type Settings } from '../bridge';
import { Group, HoldButton, Toggle } from './ui';
import { Icon } from './Icons';

type AppRow = { pkg: string; label: string; serviceMillis: number; serviceStarts: number; foregroundMillis: number; lastUsed: number; never: string | null };
export type HibernateView = { pkg: string; label: string; allowSync: boolean; autoOnLeave: boolean; preview: string; adb: string; adbUndo: string };

const mins = (ms: number) => (ms < 60_000 ? `${Math.round(ms / 1000)} s` : ms < 3_600_000 ? `${Math.round(ms / 60_000)} min` : `${(ms / 3_600_000).toFixed(1).replace('.', ',')} h`);

/** Configurações › Hibernar apps. Nothing hibernates without the user picking the app and confirming the preview. */
export function HibernatePanel({ settings }: { settings: Settings }) {
  const chosen = settings.hibernate ?? [];
  const [list, setList] = useState<{ granted: boolean; apps?: AppRow[] } | null>(null);
  const [draft, setDraft] = useState<{ pkg: string; label: string; allowSync: boolean; autoOnLeave: boolean } | null>(null);
  const [confirm, setConfirm] = useState<{ pkg: string; text: string } | null>(null);
  const load = () => { try { setList(call('hibernateList')); } catch (e) { notify((e as Error).message); } };
  useEffect(load, []);
  const attempt = (fn: () => void) => { try { fn(); } catch (e) { notify((e as Error).message); } };

  if (draft) {
    return (
      <div className="stack">
        <Group title={draft.label}>
          <div className="pad stack">
            <Toggle label="Permitir sincronizar" hint="Só encerra os processos em segundo plano: as notificações continuam chegando na hora. Desligado, o app para por completo e só volta quando você abrir"
              value={draft.allowSync} onChange={(v) => setDraft({ ...draft, allowSync: v })} />
            <Toggle label="Hibernar ao sair do app" hint="20 segundos depois de você sair dele (com a tela ligada e o agente parado). Sem sincronizar, a tela de configurações do app aparece por um instante"
              value={draft.autoOnLeave} onChange={(v) => setDraft({ ...draft, autoOnLeave: v })} />
            <div className="row-actions">
              <button className="btn" onClick={() => setDraft(null)}>Cancelar</button>
              <button className="btn primary" onClick={() => attempt(() => {
                const text = call<string>('setHibernateRule', { rule: draft });
                setConfirm({ pkg: draft.pkg, text }); setDraft(null);
              })}>Revisar</button>
            </div>
          </div>
        </Group>
      </div>
    );
  }

  return (
    <div className="stack">
      <p className="muted sec-lead">Pare os apps que ficam trabalhando em segundo plano. Você escolhe cada app; antes de confirmar, o Digit mostra o que vai parar e quando volta. WhatsApp, bancos, alarme, a tela inicial, o próprio Digit e apps do sistema nunca são hibernados.</p>
      {confirm && (
        <div className="approval">
          <div className="approval-head"><span>Antes de hibernar</span></div>
          <p className="small">{confirm.text}</p>
          <div className="actions">
            <button className="btn" onClick={() => setConfirm(null)}>Agora não</button>
            <button className="btn primary" onClick={() => attempt(() => { call('hibernateNow', { pkg: confirm.pkg }); setConfirm(null); })}>Hibernar agora</button>
          </div>
        </div>
      )}
      {chosen.length > 0 && (
        <Group title="Escolhidos">
          <div className="pad stack">
            {chosen.map((r) => (
              <div key={r.pkg} className="pcard">
                <div className="pcard-head"><span className="pcard-name">{r.label}</span><span className="grow" />{r.autoOnLeave && <span className="small muted">ao sair</span>}</div>
                <div className="pcard-meta">{r.preview}</div>
                <details className="small"><summary className="muted">Alternativa pelo computador (adb), sobrevive a reiniciar</summary>
                  <code className="mono hib-cmd">{r.adb}</code><span className="muted">Para desfazer:</span><code className="mono hib-cmd">{r.adbUndo}</code>
                </details>
                <div className="row-actions">
                  <button className="btn sm primary" onClick={() => setConfirm({ pkg: r.pkg, text: r.preview })}>Hibernar agora</button>
                  <button className="btn sm" onClick={() => setDraft({ pkg: r.pkg, label: r.label, allowSync: r.allowSync, autoOnLeave: r.autoOnLeave })}>Ajustar</button>
                  <span className="grow" />
                  <HoldButton label="Tirar da lista" onConfirm={() => call('removeHibernateRule', { pkg: r.pkg })}><Icon.trash width={18} height={18} /></HoldButton>
                </div>
              </div>
            ))}
          </div>
        </Group>
      )}
      <Group title="Mais ativos em segundo plano (24 h)">
        <div className="pad stack">
          {list && !list.granted && (
            <>
              <p className="small">Para saber quais apps trabalham escondidos, o Digit precisa do “Acesso ao uso”. Ele só lê quanto tempo cada app ficou ativo; nada sai do celular.</p>
              <button className="btn" onClick={() => call('openUsageAccess')}>Liberar acesso ao uso</button>
              <button className="btn sm" onClick={load}>Já liberei</button>
            </>
          )}
          {list?.granted && (list.apps?.length ?? 0) === 0 && <p className="muted small">Nenhum app trabalhou em segundo plano nas últimas 24 h.</p>}
          {list?.apps?.map((a) => (
            <div key={a.pkg} className={`hib-row ${a.never ? 'locked' : ''}`}>
              <span className="grow"><span className="small">{a.label}</span>
                <small className="muted">{mins(a.serviceMillis)} de serviço em segundo plano · {a.serviceStarts}× · na tela {mins(a.foregroundMillis)}</small>
                {a.never && <small className="muted">Nunca hibernar: {a.never}</small>}
              </span>
              {!a.never && !chosen.some((c) => c.pkg === a.pkg) && <button className="btn sm" onClick={() => setDraft({ pkg: a.pkg, label: a.label, allowSync: false, autoOnLeave: false })}>Escolher</button>}
            </div>
          ))}
          {list?.granted && <small className="muted">Estimado pelo tempo de serviço em primeiro plano que o Android registra; o Android não informa bateria por app para outros apps.</small>}
        </div>
      </Group>
    </div>
  );
}
