import { AnimatePresence, motion } from 'motion/react';
import { useEffect, useMemo, useState } from 'react';
import { call, onNative, type RunSummary, type RunTrace, type SandboxEl, type SandboxState, type ScoreRow, type Settings } from '../bridge';
import { Icon } from './Icons';
import { ease } from './Message';
import { Field, Tabs, Toggle } from './ui';

type View = 'run' | 'history' | 'score';

const riskLabel: Record<string, string> = { LOW: 'Baixo', MEDIUM: 'Médio', HIGH: 'Alto' };
const decisionLabel: Record<string, string> = { auto: 'automático', aprovado: 'aprovado', negado: 'negado', bloqueado: 'bloqueado' };

const secs = (ms: number) => `${(ms / 1000).toFixed(1)} s`;
const when = (t: number) => new Date(t).toLocaleString('pt-BR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });

function attempt(fn: () => void, onError: (m: string) => void) {
  try { fn(); } catch (e) { onError((e as Error).message); }
}

/** The fake phone, drawn from the elements the agent reads. */
function Phone({ app, elements, small }: { app: string; elements: SandboxEl[]; small?: boolean }) {
  return (
    <div className={`phone ${small ? 'small' : ''}`} aria-label={`Tela falsa: ${app}`}>
      <div className="phone-bar"><span>{app}</span><span className="mono">dados fictícios</span></div>
      <div className="phone-body">
        {elements.map((e, i) => {
          if (e.kind === 'title') return <h4 key={i}>{e.label}</h4>;
          if (e.kind === 'text') return <p key={i} className={e.id === 'msg' ? 'phone-msg' : ''}>{e.label}</p>;
          if (e.kind === 'field') return (
            <div key={i} className="phone-field">
              <span>{e.label}</span>
              <span className={e.value ? 'mono' : 'mono hint'}>{e.value || e.hint || ' '}</span>
            </div>
          );
          if (e.kind === 'toggle') return (
            <div key={i} className="phone-toggle"><span>{e.label}</span><span className={`switch ${e.checked ? 'on' : ''}`}><span className="knob" /></span></div>
          );
          return <span key={i} className={`phone-btn ${e.sensitive ? 'sensitive' : ''}`}>{e.label}</span>;
        })}
      </div>
    </div>
  );
}

function Steps({ trace }: { trace: RunTrace }) {
  const [open, setOpen] = useState<number | null>(null);
  return (
    <ol className="sb-steps">
      {trace.steps.map((s) => (
        <li key={s.n} className={s.error ? 'err' : ''}>
          <button className="sb-step" onClick={() => setOpen(open === s.n ? null : s.n)}>
            <span className="mono muted">{s.n}</span>
            <span className="mono sb-tool">{s.tool}</span>
            <span className="sb-args mono">{s.args === '{}' ? '' : s.args}</span>
            {s.decision && <span className={`sb-chip ${s.decision}`}>{decisionLabel[s.decision] ?? s.decision}</span>}
            <span className="mono muted">{s.millis ? `${s.millis} ms` : ''}</span>
          </button>
          {open === s.n && (
            <div className="sb-step-detail">
              {s.risk && <small>Risco {riskLabel[s.risk] ?? s.risk}{s.reason ? ` · ${s.reason}` : ''}</small>}
              {s.output && <pre>{s.output}</pre>}
              {s.screenBefore && <details><summary>Tela antes deste passo</summary><pre>{s.screenBefore}</pre></details>}
            </div>
          )}
        </li>
      ))}
    </ol>
  );
}

function TraceMeta({ t }: { t: RunTrace }) {
  return (
    <div className="sb-meta small">
      <span>{t.provider} · <span className="mono">{t.model}</span></span>
      <span className="mono">{t.steps.length} passos · {secs((t.endedAt || Date.now()) - t.startedAt)} · ≈{t.tokensIn + t.tokensOut} tokens (estimado) · {t.modelCalls} chamadas</span>
      {(t.trustMedium || t.trustHigh || t.stepwise) && (
        <span className="warn">{[t.trustMedium && 'digitação e toques sem perguntar', t.trustHigh && 'ações sensíveis sem perguntar', t.stepwise && 'passo a passo'].filter(Boolean).join(' · ')}</span>
      )}
    </div>
  );
}

export function Sandbox({ sb, settings, onExit, onSettings }: { sb: SandboxState; settings: Settings; onExit: () => void; onSettings: () => void }) {
  const [view, setView] = useState<View>('run');
  const [error, setError] = useState<string | null>(null);
  const fail = (m: string) => setError(m);

  useEffect(() => { if (!error) return; const t = setTimeout(() => setError(null), 5000); return () => clearTimeout(t); }, [error]);

  return (
    <div className="sandbox">
      <header className="sb-head">
        <span className="sb-badge" role="status">SANDBOX</span>
        <span className="sb-title">Apps falsos · nada real é tocado</span>
        <button className="icon-btn" onClick={onSettings} aria-label="Configurações"><Icon.settings /></button>
        <button className="btn sm" onClick={onExit} disabled={sb.running}>Sair</button>
      </header>
      <Tabs className="sb-tabs" label="Sandbox" value={view} onChange={setView}
        options={[{ key: 'run', label: 'Executar' }, { key: 'history', label: `Histórico (${sb.runs.length})` }, { key: 'score', label: 'Placar' }]} />
      {error && <p className="note note-error sb-error" role="alert"><Icon.alert width={16} height={16} /><span>{error}</span></p>}
      <div className="sb-body">
        {view === 'run' && <RunView sb={sb} settings={settings} fail={fail} />}
        {view === 'history' && <History sb={sb} settings={settings} fail={fail} onReplayed={() => setView('run')} />}
        {view === 'score' && <Score sb={sb} />}
      </div>
    </div>
  );
}

/** Every configured provider: local servers (Ollama, LM Studio) run without a key. */
function usableProviders(settings: Settings) {
  return settings.providers;
}

function RunView({ sb, settings, fail }: { sb: SandboxState; settings: Settings; fail: (m: string) => void }) {
  const providers = usableProviders(settings);
  const [scenarioId, setScenarioId] = useState<string>(sb.scenarios[0]?.id ?? '');
  const [prompt, setPrompt] = useState('');
  const [providerId, setProviderId] = useState(settings.activeProviderId ?? providers[0]?.id ?? '');
  const [plan, setPlan] = useState(false);
  const [trustMedium, setTrustMedium] = useState(false);
  const [trustHigh, setTrustHigh] = useState(false);
  const [maxSteps, setMaxSteps] = useState(30);
  const [maxMinutes, setMaxMinutes] = useState(5);
  const [maxTokens, setMaxTokens] = useState(0);
  const [answer, setAnswer] = useState('');
  const scenario = sb.scenarios.find((s) => s.id === scenarioId);
  const base = { providerId, trustMedium, trustHigh, maxSteps, maxMinutes, maxTokens };
  const live = sb.live;

  const run = () => attempt(() => call('sandboxRun', { ...base, plan, scenarioId: scenario ? scenarioId : '', prompt }), fail);

  return (
    <div className="stack">
      <div className="sb-runbar">
        <div className="sb-status">
          {sb.running && <span className="ring live" />}
          <span>{sb.batch ? `${sb.batch} · ` : ''}{sb.status || 'Pronto'}</span>
        </div>
        {sb.running ? (
          <div className="row-actions sb-controls">
            <button className="btn sm" onClick={() => call('sandboxPause', { on: !sb.paused })}>{sb.paused ? 'Retomar' : 'Pausar'}</button>
            <button className="btn sm primary" onClick={() => call('sandboxStop')}>Parar</button>
          </div>
        ) : (
          <button className="btn sm" onClick={() => attempt(() => call('sandboxReset'), fail)}>Resetar dados falsos</button>
        )}
      </div>
      <AnimatePresence>
        {sb.plan && (
          <motion.section key="plan" className="approval" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }}>
            <div className="approval-head"><Icon.shield width={16} height={16} /><span>Plano (nada foi executado ainda)</span></div>
            <div className="sb-split">
              <ol className="sb-plan">{sb.plan.steps.map((s, i) => <li key={i}>{s}</li>)}</ol>
              <Phone app={sb.app} elements={sb.elements} small />
            </div>
            <div className="actions">
              <button className="btn" onClick={() => call('sandboxPlan', { mode: 'cancel' })}>Cancelar</button>
              <button className="btn" onClick={() => call('sandboxPlan', { mode: 'step' })}>Passo a passo</button>
              <button className="btn primary" onClick={() => call('sandboxPlan', { mode: 'all' })}>Aprovar tudo</button>
            </div>
          </motion.section>
        )}
        {sb.approval && (
          <motion.section key={`a${sb.approval.id}`} className="approval" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }}>
            <div className="approval-head">
              <Icon.shield width={16} height={16} />
              <span>Permitir <span className="mono">{sb.approval.tool}</span></span>
              <span className={`sb-risk ${sb.approval.risk}`}>Risco {riskLabel[sb.approval.risk] ?? sb.approval.risk}</span>
            </div>
            <div className="sb-split">
              <div><pre>{sb.approval.detail}</pre><small className="muted">{sb.approval.reason}</small></div>
              <Phone app={sb.app} elements={sb.elements} small />
            </div>
            <div className="actions">
              <button className="btn" onClick={() => call('sandboxApprove', { id: sb.approval!.id, allow: false })}>Negar</button>
              <button className="btn primary" onClick={() => call('sandboxApprove', { id: sb.approval!.id, allow: true })}>Permitir</button>
            </div>
          </motion.section>
        )}
        {sb.question && (
          <motion.section key={`q${sb.question.id}`} className="question" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }}>
            <p>{sb.question.text}</p>
            <div className="options">
              {sb.question.options.map((o) => <button key={o} className="option" onClick={() => call('sandboxAnswer', { id: sb.question!.id, answer: o })}>{o}</button>)}
            </div>
            <div className="model-row">
              <input value={answer} placeholder="Ou escreva a resposta" onChange={(e) => setAnswer(e.target.value)} />
              <button className="btn sm" disabled={!answer.trim()} onClick={() => { call('sandboxAnswer', { id: sb.question!.id, answer }); setAnswer(''); }}>Responder</button>
            </div>
          </motion.section>
        )}
      </AnimatePresence>

      <section className="sb-stage">
        <Phone app={sb.app} elements={sb.elements} />
      </section>

      {live && (
        <section className="group">
          <h3>{live.scenarioTitle ?? 'Pedido livre'} · {live.status === 'running' ? 'ao vivo' : live.status}</h3>
          <div className="group-body pad">
            <TraceMeta t={live} />
            {live.steps.length > 0 ? <Steps trace={live} /> : <p className="muted small">Esperando o primeiro passo…</p>}
            {live.answer && <p className="sb-answer">{live.answer}</p>}
            {live.assertions.length > 0 && <Checks t={live} />}
            {live.notes.length > 0 && <ul className="sb-notes small">{live.notes.map((n, i) => <li key={i}>{n}</li>)}</ul>}
          </div>
        </section>
      )}

      {!sb.running && (
        <section className="group">
          <h3>Novo run</h3>
          <div className="group-body pad">
            <div className="chips">
              {sb.scenarios.map((s) => (
                <button key={s.id} className={`chip ${scenarioId === s.id ? 'on' : ''}`} onClick={() => setScenarioId(s.id)}>{s.title}</button>
              ))}
              <button className={`chip ${!scenario ? 'on' : ''}`} onClick={() => setScenarioId('')}>Pedido livre</button>
            </div>
            {scenario ? (
              <p className="muted small">{scenario.prompt} · {scenario.checks} checagens no final. Começa dos dados iniciais.</p>
            ) : (
              <textarea rows={3} value={prompt} placeholder="Ex.: preenche esse formulário com os meus dados de teste" onChange={(e) => setPrompt(e.target.value)} />
            )}
            <Field label="Modelo">
              <select value={providerId} onChange={(e) => setProviderId(e.target.value)}>
                {providers.length === 0 && <option value="">Configure um modelo em Configurações</option>}
                {providers.map((p) => <option key={p.id} value={p.id}>{p.name} · {p.model}</option>)}
              </select>
            </Field>
            <Toggle label="Planejar antes (dry-run)" hint="O modelo mostra os passos e nada roda até você aprovar tudo ou passo a passo" value={plan} onChange={setPlan} />
            <Toggle label="Digitação e toques sem perguntar" hint="Só neste run. Ações sensíveis continuam pedindo" value={trustMedium} onChange={setTrustMedium} />
            <Toggle label="Ações sensíveis sem perguntar" hint="Só neste run e só na sandbox: enviar, pagar e apagar nos apps falsos rodam sozinhos. Fica registrado no trace" value={trustHigh} onChange={setTrustHigh} />
            <div className="sb-limits">
              <Field label="Passos"><input type="number" inputMode="numeric" value={maxSteps} onChange={(e) => setMaxSteps(Number(e.target.value) || 1)} /></Field>
              <Field label="Minutos"><input type="number" inputMode="numeric" value={maxMinutes} onChange={(e) => setMaxMinutes(Number(e.target.value) || 1)} /></Field>
              <Field label="Tokens" hint="0 = sem limite"><input type="number" inputMode="numeric" value={maxTokens} onChange={(e) => setMaxTokens(Number(e.target.value) || 0)} /></Field>
            </div>
            <div className="row-actions">
              <button className="btn" disabled={!providerId} onClick={() => attempt(() => call('sandboxRunAll', base), fail)}>Rodar todos os cenários</button>
              <button className="btn primary" disabled={!providerId || (!scenario && !prompt.trim())} onClick={run}>Rodar</button>
            </div>
          </div>
        </section>
      )}
    </div>
  );
}

function Checks({ t }: { t: RunTrace }) {
  return (
    <ul className="sb-checks">
      {t.assertions.map((a, i) => (
        <li key={i} className={a.ok ? 'ok' : 'bad'}>
          <span className="sb-dot" />
          <span>{a.label}</span>
          {!a.ok && <small className="mono">esperado {a.expected}, veio {a.actual ?? 'nada'}</small>}
        </li>
      ))}
    </ul>
  );
}

function statusOf(r: RunSummary) {
  if (r.passed === true) return { cls: 'ok', text: 'passou' };
  if (r.passed === false) return { cls: 'bad', text: 'falhou' };
  return { cls: r.status === 'error' ? 'bad' : '', text: { done: 'concluído', stopped: 'parado', cancelled: 'cancelado', error: 'erro', running: 'rodando' }[r.status] ?? r.status };
}

function History({ sb, settings, fail, onReplayed }: { sb: SandboxState; settings: Settings; fail: (m: string) => void; onReplayed: () => void }) {
  const [query, setQuery] = useState('');
  const [mode, setMode] = useState<'all' | 'sandbox' | 'real'>('all');
  const [open, setOpen] = useState<RunTrace | null>(null);
  const providers = usableProviders(settings);
  const [replayWith, setReplayWith] = useState(providers[0]?.id ?? '');
  const [copied, setCopied] = useState(false);

  const list = useMemo(() => {
    const q = query.trim().toLowerCase();
    return sb.runs.filter((r) => (mode === 'all' || r.mode === mode) &&
      (!q || `${r.prompt} ${r.model} ${r.provider} ${r.scenarioTitle ?? ''} ${when(r.startedAt)}`.toLowerCase().includes(q)));
  }, [sb.runs, query, mode]);

  if (open) {
    const t = open;
    return (
      <div className="stack">
        <button className="back" onClick={() => setOpen(null)}><Icon.chevron width={16} height={16} /> Histórico</button>
        <section className="group">
          <h3>{t.scenarioTitle ?? 'Pedido livre'} · {t.mode === 'sandbox' ? 'sandbox' : 'celular real'} · {when(t.startedAt)}</h3>
          <div className="group-body pad">
            <p className="small">{t.prompt}</p>
            <TraceMeta t={t} />
            {t.plan.length > 0 && <details><summary className="small">Plano aprovado ({t.plan.length} passos)</summary><ol className="sb-plan">{t.plan.map((s, i) => <li key={i}>{s}</li>)}</ol></details>}
            {t.assertions.length > 0 && <Checks t={t} />}
            {(t.stopReason || t.error) && <p className="test bad small">{t.stopReason ?? t.error}</p>}
            {t.answer && <p className="sb-answer">{t.answer}</p>}
            {t.notes.length > 0 && <ul className="sb-notes small">{t.notes.map((n, i) => <li key={i}>{n}</li>)}</ul>}
            <Steps trace={t} />
          </div>
        </section>
        <section className="group">
          <h3>Repetir</h3>
          <div className="group-body pad">
            <Field label="Com o modelo">
              <select value={replayWith} onChange={(e) => setReplayWith(e.target.value)}>
                {providers.map((p) => <option key={p.id} value={p.id}>{p.name} · {p.model}</option>)}
              </select>
            </Field>
            <p className="muted small">Roda o mesmo {t.scenarioId ? 'cenário, a partir dos dados iniciais,' : 'pedido'} na sandbox. Nada real é tocado.</p>
            <div className="row-actions">
              <button className="btn primary" disabled={!replayWith || sb.running || !sb.enabled} onClick={() => attempt(() => {
                call('sandboxReplay', { id: t.id, providerId: replayWith, maxSteps: t.maxSteps || 30, maxMinutes: Math.max(1, Math.round((t.maxMillis || 300000) / 60000)), maxTokens: t.maxTokens });
                onReplayed();
              }, fail)}>Repetir na sandbox</button>
            </div>
          </div>
        </section>
        <div className="row-actions">
          <button className="btn" onClick={() => attempt(() => { call('sandboxExport', { id: t.id }); setCopied(true); setTimeout(() => setCopied(false), 1500); }, fail)}>{copied ? 'Copiado' : 'Copiar JSON'}</button>
          {t.mode === 'sandbox' && <button className="btn" disabled={sb.running} onClick={() => attempt(() => call('sandboxRestore', { id: t.id }), fail)}>Restaurar estado anterior</button>}
          <button className="btn" onClick={() => attempt(() => { call('sandboxDelete', { id: t.id }); setOpen(null); }, fail)}>Apagar</button>
        </div>
      </div>
    );
  }

  return (
    <div className="stack">
      <div className="pad-0">
        <input className="search" value={query} placeholder="Buscar (pedido, modelo, data como 07/12 15:)" onChange={(e) => setQuery(e.target.value)} />
      </div>
      <Tabs value={mode} onChange={setMode} options={[{ key: 'all', label: 'Todos' }, { key: 'sandbox', label: 'Sandbox' }, { key: 'real', label: 'Celular real' }]} />
      <section className="group">
        <div className="group-body">
          {list.length === 0 && <p className="muted small pad">Nenhum run ainda. Os traces ficam só neste aparelho.</p>}
          {list.map((r) => {
            const s = statusOf(r);
            return (
              <button key={r.id} className="row" onClick={() => attempt(() => setOpen(call<RunTrace>('sandboxTrace', { id: r.id })), fail)}>
                <span className={`sb-dot ${s.cls}`} />
                <div className="row-main">
                  <span>{r.scenarioTitle ?? r.prompt}</span>
                  <small className="mono">{r.model} · {r.steps} passos · {secs(r.durationMillis)} · ≈{r.tokens} tok</small>
                  <small>{when(r.startedAt)} · {r.mode === 'sandbox' ? 'sandbox' : 'real'} · {s.text}{r.stopReason ? ` · ${r.stopReason}` : ''}</small>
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

/** Sandbox state anywhere in the UI: the snapshot first, then every "sandbox" push. */
export function useSandbox(): SandboxState {
  const [sb, setSb] = useState<SandboxState>(() => call<{ sandbox: SandboxState }>('snapshot').sandbox);
  useEffect(() => onNative((type, p) => { if (type === 'sandbox') setSb(p); }), []);
  return sb;
}

/** History and scoreboard of every run (real and sandbox), for the Agente tab. */
export function RunsPanel({ settings }: { settings: Settings }) {
  const sb = useSandbox();
  const [view, setView] = useState<'history' | 'score'>('history');
  const [error, setError] = useState<string | null>(null);
  return (
    <div className="stack">
      <Tabs value={view} onChange={setView} options={[{ key: 'history', label: `Histórico (${sb.runs.length})` }, { key: 'score', label: 'Placar' }]} />
      {error && <p className="test bad small">{error}</p>}
      {view === 'history' ? <History sb={sb} settings={settings} fail={setError} onReplayed={() => setError('Rodando na sandbox: abra a Sandbox na tela principal para acompanhar')} /> : <Score sb={sb} />}
    </div>
  );
}

function Score({ sb }: { sb: SandboxState }) {
  const [scenarioId, setScenarioId] = useState('');
  const rows = useMemo(() => { try { return call<ScoreRow[]>('sandboxScore', { scenarioId }); } catch { return []; } }, [scenarioId, sb.runs]);
  return (
    <div className="stack">
      <Field label="Cenário">
        <select value={scenarioId} onChange={(e) => setScenarioId(e.target.value)}>
          <option value="">Todos</option>
          {sb.scenarios.map((s) => <option key={s.id} value={s.id}>{s.title}</option>)}
        </select>
      </Field>
      {rows.length === 0 ? <p className="muted small">Rode cenários com modelos diferentes para comparar.</p> : (
        <div className="sb-table">
          <div className="sb-tr sb-th"><span>Modelo</span><span>Acerto</span><span>Passos</span><span>Tempo</span><span>Tokens</span></div>
          {rows.map((r) => (
            <div key={r.provider + r.model} className="sb-tr">
              <span><span className="mono">{r.model}</span><small>{r.provider} · {r.runs} runs</small>{r.topFailures.length > 0 && <small className="muted">{r.topFailures.join(' · ')}</small>}</span>
              <span className="mono">{r.passRate == null ? '—' : `${Math.round(r.passRate * 100)}% (${r.passed}/${r.scenarioRuns})`}</span>
              <span className="mono">{r.avgSteps.toFixed(1)}</span>
              <span className="mono">{r.avgSeconds.toFixed(1)} s</span>
              <span className="mono">≈{Math.round(r.avgTokens)}</span>
            </div>
          ))}
        </div>
      )}
      <p className="muted small">Tokens são estimados (cerca de 4 caracteres por token); custo em dinheiro ainda não é calculado.</p>
    </div>
  );
}
