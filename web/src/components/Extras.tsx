import { useEffect, useState } from 'react';
import { call, notify, onNative, type AgentState, type MirrorStatus, type Settings, type SubAgentCard } from '../bridge';
import { Icon } from './Icons';
import { Group, Toggle } from './ui';

const elapsed = (from: number, to: number) => {
  const s = Math.max(0, Math.round((to - from) / 1000));
  return s < 60 ? `${s} s` : `${Math.floor(s / 60)} min ${s % 60} s`;
};

/** Time de agentes: one card per subagent of this task, side by side, each with its own Pausar/Parar. */
export function TeamStrip({ cards }: { cards: SubAgentCard[] }) {
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    if (!cards.some((c) => c.status === 'running' || c.status === 'paused')) return;
    const t = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(t);
  }, [cards]);
  if (cards.length === 0) return null;
  return (
    <div className="team" role="list" aria-label="Subagentes">
      {cards.map((c) => {
        const live = c.status === 'running' || c.status === 'paused';
        return (
          <div key={c.id} role="listitem" className={`team-card ${c.status}`}>
            <div className="team-head">
              <span className={`team-dot ${c.status}`} />
              <span className="small">{c.kind}</span>
              <span className="grow" />
              <span className="mono muted small">{elapsed(c.startedAt, c.endedAt || now)}</span>
            </div>
            <p className="team-task small">{c.task}</p>
            <p className="small">{c.status === 'paused' ? 'Pausado' : c.doing}{c.place ? <span className="muted"> · {c.place}</span> : null}</p>
            <p className="mono muted small">{c.model} · passo {c.step}</p>
            {live && (
              <div className="row-actions">
                <button className="btn sm" onClick={() => call('subagentPause', { id: c.id, on: c.status !== 'paused' })}>{c.status === 'paused' ? 'Continuar' : 'Pausar'}</button>
                <button className="btn sm" onClick={() => call('subagentStop', { id: c.id })}><Icon.stop width={12} height={12} /> Parar</button>
              </div>
            )}
          </div>
        );
      })}
    </div>
  );
}

/** The latest pushed agent state, for panels inside the settings sheet (which only gets settings). */
export function useAgentState(): AgentState | null {
  const [state, setState] = useState<AgentState | null>(() => { try { return call<{ state: AgentState }>('snapshot').state; } catch { return null; } });
  useEffect(() => onNative((type, p) => { if (type === 'state') setState(p as AgentState); }), []);
  return state;
}

/** Agente › Modo carro: which apps may be read aloud, and the button that starts it. */
export function CarModeField({ carApps }: { carApps: string[] }) {
  const [apps, setApps] = useState<{ pkg: string; label: string }[]>([]);
  const [picking, setPicking] = useState(false);
  useEffect(() => { if (picking && apps.length === 0) { try { setApps(call<{ pkg: string; label: string }[]>('listApps') ?? []); } catch { /* none */ } } }, [picking, apps.length]);
  const label = (pkg: string) => apps.find((a) => a.pkg === pkg)?.label ?? pkg;
  const toggle = (pkg: string) => call('setCarApps', { apps: carApps.includes(pkg) ? carApps.filter((p) => p !== pkg) : [...carApps, pkg] });
  return (
    <div className="stack">
      <span className="small">Modo carro</span>
      <small className="muted">Tela gigante, só voz: lê as mensagens dos apps abaixo e responde por você, sempre lendo a resposta e esperando você dizer “sim” antes de enviar. Desliga sozinho quando o som do carro (Bluetooth ou cabo) desconecta, depois de 3 horas ou ao dizer “sair do modo carro”.</small>
      <div className="chips">
        {carApps.map((p) => <button key={p} className="chip on" onClick={() => toggle(p)} aria-label={`Tirar ${label(p)}`}>{label(p)} <Icon.close width={12} height={12} /></button>)}
        <button className="chip" onClick={() => setPicking((v) => !v)}><Icon.plus width={12} height={12} /> App</button>
      </div>
      {picking && (
        <div className="chips app-pick">
          {apps.filter((a) => !carApps.includes(a.pkg)).slice(0, 40).map((a) => <button key={a.pkg} className="chip" onClick={() => toggle(a.pkg)}>{a.label}</button>)}
        </div>
      )}
      <button className="btn" disabled={carApps.length === 0} onClick={() => { try { call('startCarMode'); } catch (e) { notify((e as Error).message); } }}>Entrar no modo carro</button>
    </div>
  );
}

/** Configurações › Agente › Memória visual: prints kept on request, newest first, one tap to delete. */
export function VisualMemoryPanel() {
  type V = { id: string; note: string; app: string; screen: string; createdAt: number; thumb?: string };
  const load = () => { try { return call<V[]>('visualList') ?? []; } catch { return []; } };
  const [list, setList] = useState<V[]>(load);
  const [big, setBig] = useState<string | null>(null);
  useEffect(() => onNative((type) => { if (type === 'state') setList(load()); }), []);
  return (
    <Group title="Memória visual">
      <div className="pad stack">
        <p className="muted small">Prints que você pediu para o Digit lembrar (“lembra desse preço”). Ficam só neste aparelho, fora da galeria. Banco, senha e dados sensíveis nunca são guardados.</p>
        {list.length === 0 && <p className="muted small">Nada guardado.</p>}
        {list.map((m) => (
          <div key={m.id} className="vmem">
            {m.thumb ? <button className="vmem-thumb" onClick={() => { try { setBig(call<string | null>('visualImage', { id: m.id }) ?? null); } catch { /* gone */ } }}><img src={m.thumb} alt={m.note} /></button> : <span className="vmem-thumb" />}
            <span className="grow"><span className="small">{m.note}</span><small className="muted">{m.app}{m.screen ? ` · ${m.screen}` : ''} · {new Date(m.createdAt).toLocaleString('pt-BR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' })}</small></span>
            <button className="icon-btn" aria-label={`Apagar ${m.note}`} onClick={() => { call('visualDelete', { id: m.id }); setList(load()); }}><Icon.trash width={18} height={18} /></button>
          </div>
        ))}
        {big && <button className="vmem-big" onClick={() => setBig(null)} aria-label="Fechar"><img src={big} alt="" /></button>}
      </div>
    </Group>
  );
}

/** Configurações › Tela no PC. */
export function MirrorPanel({ settings }: { settings?: Settings }) {
  const state = useAgentState();
  const m: MirrorStatus | undefined = state?.mirror;
  const [confirming, setConfirming] = useState(false);
  const start = () => { try { call('mirrorStart'); } catch (e) { notify((e as Error).message); } setConfirming(false); };
  const remote = !!settings?.mirrorRemote;
  const setRemote = (on: boolean) => { try { call('setMirrorRemote', { on }); } catch (e) { notify((e as Error).message); } };

  return (
    <div className="stack">
      <p className="muted sec-lead">Veja e controle o celular pelo navegador do computador, com o agente trabalhando ao vivo e o que ele faz ao lado. No mesmo Wi-Fi, ou de qualquer lugar com “Fora de casa”.</p>
      {!m?.running && (
        <Toggle
          label="Fora de casa"
          hint={settings?.cloudSignedIn
            ? 'Também abre pela internet, em qualquer computador: entre com a sua conta do Digit na página e toque em Permitir aqui. Fica mais lento que no mesmo Wi-Fi'
            : 'Precisa da sua conta do Digit (Configurações › Conta). Aí qualquer computador com a sua senha pode pedir para ver, e você permite aqui'}
          value={remote}
          onChange={setRemote}
        />
      )}
      {m?.running ? (
        <Group title="Espelhando">
          <div className="pad stack">
            {m.address && (
              <div className="mirror-addr">
                <span className="small muted">No mesmo Wi-Fi, abra no computador</span>
                <span className="mono mirror-url">{m.address}</span>
                <span className="small muted">e digite o código</span>
                <span className="mono mirror-code">{m.code}</span>
              </div>
            )}
            {m.remote && (
              <div className="mirror-addr">
                <span className="small muted">De qualquer lugar, abra {m.remoteConnected ? '' : '(conectando…)'}</span>
                <span className="mono mirror-url">{m.remotePage ?? '…'}</span>
                <span className="small muted">e entre com a sua conta do Digit</span>
                {m.remotePage && <button className="btn sm" onClick={() => { call('copy', { text: m.remotePage }); notify('Link copiado'); }}>Copiar link</button>}
              </div>
            )}
            {m.remoteError && <p className="small bad">{m.remoteError}</p>}
            {m.pendingIp && (
              <div className="approval">
                <div className="approval-head"><span>{m.pendingIp.startsWith('pela internet') ? `Um navegador ${m.pendingIp}` : `O computador ${m.pendingIp}`} quer ver e tocar na tela</span></div>
                <div className="actions">
                  <button className="btn" onClick={() => call('mirrorDecide', { id: m.pendingId, allow: false })}>Negar</button>
                  <button className="btn primary" onClick={() => call('mirrorDecide', { id: m.pendingId, allow: true })}>Permitir</button>
                </div>
              </div>
            )}
            <p className="small muted">{m.clients.length ? `Vendo agora: ${m.clients.join(', ')}` : 'Nenhum computador conectado.'} Apps de banco e sensíveis ficam escondidos no PC.</p>
            <button className="btn" onClick={() => call('mirrorStop')}>Parar de espelhar</button>
          </div>
        </Group>
      ) : confirming ? (
        <Group title="Antes de começar">
          <div className="pad stack">
            <ul className="policy-list small">
              <li>Qualquer computador {remote ? 'com a sua senha do Digit, ou nesta rede com o código,' : 'nesta rede que tiver o código'} e for aprovado aqui verá a tela e poderá tocar nela.</li>
              <li>Cada computador pede a sua permissão no celular antes de entrar.</li>
              <li>Bancos e apps sensíveis ficam escondidos; senhas e cartões saem tarjados.</li>
              {remote
                ? <li>Pela internet, a tela passa pelo servidor do Digit sem ficar guardada; só vai para navegadores que você permitiu.</li>
                : <li>Fora da rede local não funciona; para isso, ligue “Fora de casa”.</li>}
            </ul>
            <div className="row-actions">
              <button className="btn" onClick={() => setConfirming(false)}>Cancelar</button>
              <button className="btn primary" onClick={start}>Começar a espelhar</button>
            </div>
          </div>
        </Group>
      ) : (
        <button className="btn primary" onClick={() => setConfirming(true)}>Espelhar no PC</button>
      )}
      {m?.error && <p className="small bad">{m.error}</p>}
      <Group title="O que dá para fazer no computador">
        <ul className="policy-list small pad">
          <li>Ver a tela ao vivo, clicar, arrastar e usar Voltar, Início e Recentes</li>
          <li>Pedir ao Digit pela caixa “Peça ao Digit”, digitando no teclado do PC</li>
          <li>Arrastar arquivos para a página: eles chegam em Downloads/Digit no celular</li>
          <li>Baixar no PC os arquivos que você mandar daqui (abaixo)</li>
        </ul>
      </Group>
      <OutboxGroup />
    </div>
  );
}

/** Files waiting to be downloaded on the computer page (workspace/para-o-pc). */
function OutboxGroup() {
  const [files, setFiles] = useState<{ name: string; size: number }[]>([]);
  const load = () => { try { setFiles(call<{ name: string; size: number }[]>('mirrorOutbox') ?? []); } catch { /* none */ } };
  useEffect(() => { load(); const t = setInterval(load, 3000); return () => clearInterval(t); }, []);
  const size = (n: number) => n < 1_048_576 ? `${Math.max(1, Math.round(n / 1024))} KB` : `${(n / 1_048_576).toFixed(1).replace('.', ',')} MB`;
  return (
    <Group title="Mandar para o PC">
      <p className="muted small pad">Escolha arquivos do celular; eles aparecem na página do computador para baixar. O agente também pode deixar arquivos aqui</p>
      {files.map((f) => (
        <div key={f.name} className="row">
          <div className="row-main"><span>{f.name}</span><small className="mono">{size(f.size)}</small></div>
          <button className="icon-btn" aria-label={`Tirar ${f.name}`} onClick={() => { call('mirrorOutboxDelete', { name: f.name }); load(); }}><Icon.trash width={18} height={18} /></button>
        </div>
      ))}
      <div className="row-actions pad"><button className="btn" onClick={() => call('mirrorSendFiles')}>Escolher arquivos</button></div>
    </Group>
  );
}
