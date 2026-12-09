import { useEffect, useMemo, useState } from 'react';
import { call, onNative, type RunSummary, type RunTrace, type RunsState, type ScoreRow, type Settings } from '../bridge';
import { Icon } from './Icons';
import { Field, Tabs } from './ui';

const riskLabel: Record<string, string> = { LOW: 'Baixo', MEDIUM: 'Médio', HIGH: 'Alto' };
const decisionLabel: Record<string, string> = { auto: 'automático', aprovado: 'aprovado', negado: 'negado', bloqueado: 'bloqueado' };
const statusLabel: Record<string, string> = { done: 'concluído', stopped: 'parado', cancelled: 'cancelado', error: 'erro', running: 'rodando' };

const usd = (v?: number) => (v && v > 0 ? ` · US$ ${v.toFixed(v < 0.1 ? 4 : 2)}` : '');
const secs = (ms: number) => `${(ms / 1000).toFixed(1)} s`;
const when = (t: number) => new Date(t).toLocaleString('pt-BR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });

function attempt(fn: () => void, onError: (m: string) => void) {
  try { fn(); } catch (e) { onError((e as Error).message); }
}

function Steps({ trace }: { trace: RunTrace }) {
  const [open, setOpen] = useState<number | null>(null);
  const [frames, setFrames] = useState<Record<string, { before: string | null; after: string | null }>>({});
  useEffect(() => { try { setFrames(call('runsStepFrames', { id: trace.id }) ?? {}); } catch { /* no prints */ } }, [trace.id]);
  return (
    <ol className="sb-steps">
      {trace.steps.map((s) => (
        <li key={s.n} className={s.error ? 'err' : ''}>
          <button className="sb-step" onClick={() => setOpen(open === s.n ? null : s.n)}>
            <span className="mono muted">{s.n}</span>
            <span className="mono sb-tool">{s.tool}</span>
            <span className="sb-args mono">{s.args === '{}' ? '' : s.args}</span>
            {s.decision && <span className={`sb-chip ${s.decision}`}>{decisionLabel[s.decision] ?? s.decision}</span>}
            {frames[String(s.n)] && <span className="sb-chip">prints</span>}
            <span className="mono muted">{s.millis ? `${s.millis} ms` : ''}</span>
          </button>
          {open === s.n && (
            <div className="sb-step-detail">
              {s.risk && <small>Risco {riskLabel[s.risk] ?? s.risk}{s.reason ? ` · ${s.reason}` : ''}</small>}
              {frames[String(s.n)] && <BeforeAfter id={trace.id} f={frames[String(s.n)]} />}
              {s.output && <pre>{s.output}</pre>}
            </div>
          )}
        </li>
      ))}
    </ol>
  );
}

/** The screen right before and right after one step, side by side. */
function BeforeAfter({ id, f }: { id: string; f: { before: string | null; after: string | null } }) {
  const load = (name: string | null) => { if (!name) return null; try { return call<string | null>('runsFrame', { id, name }) ?? null; } catch { return null; } };
  const [imgs] = useState(() => [load(f.before), load(f.after)]);
  return (
    <div className="ba">
      {(['Antes', 'Depois'] as const).map((label, i) => (
        <figure key={label}>
          {imgs[i] ? <img src={imgs[i]!} alt={label} /> : <div className="ba-empty muted small">sem print</div>}
          <figcaption className="small muted">{label}</figcaption>
        </figure>
      ))}
    </div>
  );
}

function TraceMeta({ t }: { t: RunTrace }) {
  return (
    <div className="sb-meta small">
      <span>{t.provider} · <span className="mono">{t.model}</span></span>
      <span className="mono">{t.steps.length} passos · {secs((t.endedAt || Date.now()) - t.startedAt)} · ≈{t.tokensIn + t.tokensOut} tokens (estimado) · {t.modelCalls} chamadas{usd(t.costUsd)}</span>
      {t.route && t.route !== 'ativo' && <span>{t.route}</span>}
      {t.stepwise && <span className="warn">passo a passo</span>}
    </div>
  );
}

/** Finishing is not success: only the user's check says the goal was reached. */
function statusOf(r: RunSummary) {
  if (r.verdict === 'ok') return { cls: 'ok', text: 'fez certo' };
  if (r.verdict === 'wrong') return { cls: 'bad', text: 'fez errado' };
  if (r.status === 'done') return { cls: '', text: 'terminou · sem verificação' };
  return { cls: r.status === 'error' ? 'bad' : '', text: statusLabel[r.status] ?? r.status };
}

function History({ runs, settings, fail, onClose }: { runs: RunSummary[]; settings: Settings; fail: (m: string) => void; onClose?: () => void }) {
  const [query, setQuery] = useState('');
  const [open, setOpen] = useState<RunTrace | null>(null);
  const providers = settings.providers.filter((p) => p.hasKey);
  const [replayWith, setReplayWith] = useState(settings.activeProviderId ?? providers[0]?.id ?? '');
  const [copied, setCopied] = useState(false);

  const list = useMemo(() => {
    const q = query.trim().toLowerCase();
    return runs.filter((r) => !q || `${r.prompt} ${r.model} ${r.provider} ${when(r.startedAt)}`.toLowerCase().includes(q));
  }, [runs, query]);

  if (open) {
    const t = open;
    return (
      <div className="stack">
        <button className="back" onClick={() => setOpen(null)}><Icon.chevron width={16} height={16} /> Histórico</button>
        <section className="group">
          <h3>{when(t.startedAt)} · {statusLabel[t.status] ?? t.status}</h3>
          <div className="group-body pad">
            <p className="small">{t.prompt}</p>
            <TraceMeta t={t} />
            {t.plan.length > 0 && <details><summary className="small">Plano aprovado ({t.plan.length} passos)</summary><ol className="sb-plan">{t.plan.map((s, i) => <li key={i}>{s}</li>)}</ol></details>}
            {(t.stopReason || t.error) && <p className="test bad small">{t.stopReason ?? t.error}</p>}
            {t.answer && <p className="sb-answer">{t.answer}</p>}
            {t.notes.length > 0 && <ul className="sb-notes small">{t.notes.map((n, i) => <li key={i}>{n}</li>)}</ul>}
            <Steps trace={t} />
          </div>
        </section>
        <section className="group">
          <h3>Ele fez o que você pediu?</h3>
          <div className="group-body pad">
            <p className="muted small">Só conta como acerto no placar o que você confirmar aqui. Terminar sem erro não basta.</p>
            <div className="row-actions">
              {(['ok', 'wrong'] as const).map((v) => (
                <button key={v} className={`btn ${t.verdict === v ? 'primary' : ''}`} onClick={() => attempt(() => {
                  const next = t.verdict === v ? '' : v;
                  call('runsVerdict', { id: t.id, verdict: next });
                  setOpen({ ...t, verdict: next || null });
                }, fail)}>{v === 'ok' ? 'Fez certo' : 'Fez errado'}</button>
              ))}
            </div>
          </div>
        </section>
        <section className="group">
          <h3>Pedir de novo</h3>
          <div className="group-body pad">
            <Field label="Com o modelo">
              <select value={replayWith} onChange={(e) => setReplayWith(e.target.value)}>
                {providers.map((p) => <option key={p.id} value={p.id}>{p.name} · {p.model}</option>)}
              </select>
            </Field>
            <p className="muted small">Abre uma conversa nova e manda o mesmo pedido. Roda no celular de verdade, com as mesmas aprovações.</p>
            <button className="btn primary" disabled={!replayWith} onClick={() => attempt(() => {
              call('setActiveProvider', { id: replayWith });
              call('newConversation');
              call('send', { text: t.prompt });
              onClose?.();
            }, fail)}>Pedir de novo</button>
          </div>
        </section>
        <ReplayGif id={t.id} />
        <div className="row-actions">
          <button className="btn" onClick={() => attempt(() => { call('runsExport', { id: t.id }); setCopied(true); setTimeout(() => setCopied(false), 1500); }, fail)}>{copied ? 'Copiado' : 'Copiar JSON'}</button>
          <button className="btn" onClick={() => attempt(() => { call('runsDelete', { id: t.id }); setOpen(null); }, fail)}>Apagar</button>
        </div>
      </div>
    );
  }

  return (
    <div className="stack">
      <label className="search-box">
        <Icon.search width={16} height={16} />
        <input value={query} placeholder="Buscar pedido, modelo ou data (07/12 15:)" onChange={(e) => setQuery(e.target.value)} />
      </label>
      <section className="group">
        <div className="group-body">
          {list.length === 0 && <p className="muted small pad">{runs.length ? 'Nada com essa busca.' : 'Nenhum pedido ainda. Cada pedido feito no chat aparece aqui.'}</p>}
          {list.map((r) => {
            const s = statusOf(r);
            return (
              <button key={r.id} className="row" onClick={() => attempt(() => setOpen(call<RunTrace>('runsTrace', { id: r.id })), fail)}>
                <span className={`sb-dot ${s.cls}`} />
                <div className="row-main">
                  <span>{r.prompt}</span>
                  <small className="mono">{r.model} · {r.steps} passos · {secs(r.durationMillis)} · ≈{r.tokens} tok{usd(r.costUsd)}</small>
                  <small>{when(r.startedAt)} · {s.text}{r.stopReason ? ` · ${r.stopReason}` : ''}</small>
                </div>
                <Icon.chevron className="row-end" width={16} height={16} />
              </button>
            );
          })}
        </div>
      </section>
    </div>
  );
}

function useRuns(): RunsState {
  const [state, setState] = useState<RunsState>(() => call<{ runs: RunsState }>('snapshot').runs ?? { runs: [] });
  useEffect(() => onNative((type, p) => { if (type === 'runs') setState(p); }), []);
  return state;
}

/** History and per-model scoreboard of the requests run on this phone, for the Agente section. */
export function RunsPanel({ settings, onClose }: { settings: Settings; onClose?: () => void }) {
  const { runs } = useRuns();
  const [view, setView] = useState<'history' | 'score'>('history');
  const [error, setError] = useState<string | null>(null);
  return (
    <div className="stack">
      <Tabs value={view} onChange={setView} options={[{ key: 'history', label: `Histórico (${runs.length})` }, { key: 'score', label: 'Placar' }]} />
      {view === 'score' && <Health runs={runs} />}
      {error && <p className="test bad small">{error}</p>}
      {view === 'history' ? <History runs={runs} settings={settings} fail={setError} onClose={onClose} /> : <Score runs={runs} />}
    </div>
  );
}

/** Saúde do agente nos últimos 7 dias: how often it finished, was right, hit limits, and what it cost. */
function Health({ runs }: { runs: RunSummary[] }) {
  const week = runs.filter((r) => Date.now() - r.startedAt < 7 * 86_400_000 && r.status !== 'running');
  if (week.length === 0) return null;
  const pct = (n: number, d: number) => (d ? `${Math.round((n * 100) / d)}%` : '—');
  const checked = week.filter((r) => r.verdict);
  const reasons = new Map<string, number>();
  week.filter((r) => r.status === 'stopped' || r.status === 'error').forEach((r) => {
    const k = (r.stopReason ?? r.status).replace(/\d[\d.,]*/g, 'N').slice(0, 60);
    reasons.set(k, (reasons.get(k) ?? 0) + 1);
  });
  const top = [...reasons.entries()].sort((a, b) => b[1] - a[1])[0];
  const avg = (f: (r: RunSummary) => number) => week.reduce((s, r) => s + f(r), 0) / week.length;
  const cells: [string, string][] = [
    ['Tarefas', String(week.length)],
    ['Terminaram', pct(week.filter((r) => r.status === 'done').length, week.length)],
    ['Acertou', checked.length ? pct(checked.filter((r) => r.verdict === 'ok').length, checked.length) : '—'],
    ['Pararam em limite', pct(week.filter((r) => r.status === 'stopped').length, week.length)],
    ['Passos/tarefa', avg((r) => r.steps).toFixed(1)],
    ['Tempo médio', `${Math.round(avg((r) => r.durationMillis) / 1000)} s`],
    ['Tokens/tarefa', `${Math.round(avg((r) => r.tokens) / 1000)}k`],
    ['Gasto 7 dias', `US$ ${week.reduce((s, r) => s + (r.costUsd ?? 0), 0).toFixed(2)}`],
  ];
  return (
    <section className="health">
      <h3 className="small muted">Últimos 7 dias</h3>
      <div className="health-grid">{cells.map(([k, v]) => <div key={k}><span className="mono">{v}</span><small className="muted">{k}</small></div>)}</div>
      {top && <p className="small muted">Motivo de parada mais comum: {top[0]} ({top[1]}×)</p>}
    </section>
  );
}


function Score({ runs }: { runs: RunSummary[] }) {
  const rows = useMemo(() => { try { return call<ScoreRow[]>('runsScore') ?? []; } catch { return []; } }, [runs]);
  return (
    <div className="stack">
      {rows.length === 0 ? <p className="muted small">Use modelos diferentes no chat e marque em cada pedido do histórico se ele fez certo, para comparar.</p> : (
        <div className="sb-table">
          <div className="sb-tr sb-th"><span>Modelo</span><span>Acerto</span><span>Passos</span><span>Tempo</span><span>Tokens</span></div>
          {rows.map((r) => (
            <div key={r.provider + r.model} className="sb-tr">
              <span><span className="mono">{r.model}</span><small>{r.provider} · {r.runs} pedidos · {r.unverified} sem verificação</small>{r.topFailures.length > 0 && <small className="muted">{r.topFailures.join(' · ')}</small>}</span>
              <span className="mono">{r.successRate == null ? '—' : `${Math.round(r.successRate * 100)}% (${r.correct}/${r.verified})`}</span>
              <span className="mono">{r.avgSteps.toFixed(1)}</span>
              <span className="mono">{r.avgSeconds.toFixed(1)} s</span>
              <span className="mono">≈{Math.round(r.avgTokens)}{usd(r.avgCostUsd)}</span>
            </div>
          ))}
        </div>
      )}
      <p className="muted small">Tokens são estimados (cerca de 4 caracteres por token). Tudo fica só neste aparelho.</p>
    </div>
  );
}

/** The run as a GIF from the screenshots kept while it ran (Agente › Gravar prints das tarefas). */
function ReplayGif({ id }: { id: string }) {
  const [frames, setFrames] = useState<number | null>(null);
  const [state, setState] = useState<{ busy?: boolean; saved?: string; error?: string }>({});
  useEffect(() => { try { setFrames(call<number>('runsFrames', { id }) ?? 0); } catch { setFrames(0); } }, [id]);
  return (
    <section className="group">
      <h3>Vídeo da execução</h3>
      <div className="group-body pad">
        {frames ? (
          <>
            <p className="muted small">{frames} prints gravados. O GIF vai para a galeria (Pictures/Digit) só quando você tocar.</p>
            <button className="btn" disabled={state.busy} onClick={() => {
              setState({ busy: true });
              setTimeout(() => {
                try { setState({ saved: call<string>('runsGif', { id }) ?? '' }); }
                catch (e) { setState({ error: e instanceof Error ? e.message : 'Falhou' }); }
              }, 30);
            }}>{state.busy ? 'Montando GIF…' : 'Salvar GIF na galeria'}</button>
            {state.saved && <p className="small">Salvo em {state.saved}</p>}
            {state.error && <p className="test bad small">{state.error}</p>}
          </>
        ) : (
          <p className="muted small">Sem prints. Ligue "Gravar prints das tarefas" em Configurações › Agente para as próximas execuções virarem GIF.</p>
        )}
      </div>
    </section>
  );
}
