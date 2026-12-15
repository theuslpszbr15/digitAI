import { useEffect, useState } from 'react';
import { call, notify } from '../bridge';
import { Group } from './ui';

type ModelRow = { provider: string; model: string; runs: number; costUsd: number; tokens: number; verified: number; correct: number; successRate: number | null; avgCostUsd: number; realTokensShare: number; priced: boolean };
type RunRow = { id: string; prompt: string; provider: string; model: string; startedAt: number; costUsd: number; tokens: number; realTokens: boolean; verdict: string | null };
type Month = { year: number; month: number; totalUsd: number; todayUsd: number; dailyLimitUsd: number; models: ModelRow[]; expensiveRuns: RunRow[]; suggestion: { provider: string; model: string; instead: string; savingPct: number; reason: string } | null };

const usd = (v: number) => `US$ ${v < 0.1 ? v.toFixed(3) : v.toFixed(2)}`.replace('.', ',');
const tok = (n: number) => (n >= 1_000_000 ? `${(n / 1_000_000).toFixed(1)} mi` : `${Math.round(n / 1000)} mil`).replace('.', ',');
const MONTHS = ['janeiro', 'fevereiro', 'março', 'abril', 'maio', 'junho', 'julho', 'agosto', 'setembro', 'outubro', 'novembro', 'dezembro'];

/** Configurações › Gastos: cost per model and per run in the month, who gets it right, and a cheaper option. */
export function CostsPanel() {
  const now = new Date();
  const [ym, setYm] = useState({ y: now.getFullYear(), m: now.getMonth() + 1 });
  const [data, setData] = useState<Month | null>(null);
  useEffect(() => { try { setData(call<Month>('runsCosts', { year: ym.y, month: ym.m })); } catch { setData(null); } }, [ym]);
  const shift = (d: number) => setYm(({ y, m }) => { const t = new Date(y, m - 1 + d, 1); return { y: t.getFullYear(), m: t.getMonth() + 1 }; });
  const top = data ? Math.max(0.000001, ...data.models.map((r) => r.costUsd)) : 1;
  const use = (mode: 'router' | 'active') => {
    if (!data?.suggestion) return;
    try { call('useCheaper', { provider: data.suggestion.provider, model: data.suggestion.model, mode }); notify(mode === 'router' ? 'Pedidos simples vão para o modelo mais barato' : 'Modelo em uso trocado'); }
    catch (e) { notify((e as Error).message); }
  };
  return (
    <div className="stack">
      <div className="row-actions cost-month">
        <button className="btn sm" onClick={() => shift(-1)}>Anterior</button>
        <span className="grow center">{MONTHS[ym.m - 1]} de {ym.y}</span>
        <button className="btn sm" disabled={ym.y === now.getFullYear() && ym.m === now.getMonth() + 1} onClick={() => shift(1)}>Próximo</button>
      </div>
      {data && (
        <>
          <div className="cost-hero">
            <span className="muted small">Gasto no mês (estimado)</span>
            <span className="cost-total mono">{usd(data.totalUsd)}</span>
            <span className="muted small">Hoje {usd(data.todayUsd)}{data.dailyLimitUsd > 0 ? ` de ${usd(data.dailyLimitUsd)} do limite por dia` : ' · sem limite por dia (Agente › Modelos e limites)'}</span>
            {data.dailyLimitUsd > 0 && <div className="cost-bar"><span style={{ width: `${Math.min(100, (data.todayUsd / data.dailyLimitUsd) * 100)}%` }} /></div>}
          </div>
          <p className="muted small">Custo estimado = tokens × o preço que você informou em cada modelo. Os provedores não informam o valor cobrado por pedido.</p>
          {data.suggestion && (
            <Group title="Dá para gastar menos">
              <div className="pad stack">
                <p className="small"><b>{data.suggestion.model}</b> ({data.suggestion.provider}) {data.suggestion.reason}.</p>
                <div className="row-actions">
                  <button className="btn" onClick={() => use('router')}>Só em pedidos simples</button>
                  <button className="btn primary" onClick={() => use('active')}>Usar sempre</button>
                </div>
              </div>
            </Group>
          )}
          <Group title="Por modelo">
            <div className="pad stack">
              {data.models.length === 0 && <p className="muted small">Nenhuma tarefa neste mês.</p>}
              {data.models.map((r) => (
                <div key={r.provider + r.model} className="cost-row">
                  <div className="cost-row-head"><span className="mono small">{r.model}</span><span className="grow" /><span className="mono small">{r.priced ? usd(r.costUsd) : 'sem preço'}</span></div>
                  <div className="cost-bar"><span style={{ width: `${(r.costUsd / top) * 100}%` }} /></div>
                  <small className="muted">
                    {r.provider} · {r.runs} {r.runs === 1 ? 'tarefa' : 'tarefas'} · {tok(r.tokens)} tokens{r.realTokensShare < 1 ? ' (parte estimada)' : ''} · {r.successRate == null ? 'acerto: confira em “Fez certo?”' : `acertou ${Math.round(r.successRate * 100)}% de ${r.verified}`}{r.priced ? ` · ${usd(r.avgCostUsd)} por tarefa` : ''}
                  </small>
                </div>
              ))}
            </div>
          </Group>
          {data.expensiveRuns.length > 0 && (
            <Group title="Tarefas mais caras">
              <div className="pad stack">
                {data.expensiveRuns.map((r) => (
                  <div key={r.id} className="cost-run small">
                    <span className="grow">{r.prompt}</span>
                    <span className="mono">{usd(r.costUsd)}</span>
                    <small className="muted mono">{r.model} · {tok(r.tokens)}{r.realTokens ? '' : ' est.'}</small>
                  </div>
                ))}
              </div>
            </Group>
          )}
        </>
      )}
    </div>
  );
}
