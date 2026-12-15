import { AnimatePresence, motion } from 'motion/react';
import { ease } from './motion';
import { useEffect, useMemo, useRef, useState } from 'react';
import { call, onNative, type Balance, type CatalogModel, type CatalogProvider, type ModelCaps, type Provider, type Usage, type Settings } from '../bridge';
import { Icon } from './Icons';
import { Field, HoldButton, Tabs, Toggle } from './ui';

type TestResult = { ok: boolean; message: string } | 'pending';

type Draft = Provider & {
  apiKey: string;
  keyHint?: string;
  note?: string;
  autoFetch?: boolean;
  /** The provider's usual model, picked automatically if the key lists it. */
  suggest?: string;
  /** One "Name: value" per line. */
  headersText: string;
  /** One "level=wire name" per line. */
  effortText: string;
};

const levelLabel: Record<string, string> = { off: 'Desligado', minimal: 'Mínimo', low: 'Baixo', medium: 'Médio', high: 'Alto', xhigh: 'Muito alto', max: 'Máximo' };
const allLevels = Object.keys(levelLabel);
const formats = [
  { key: '', label: 'Automático (reasoning_effort)' },
  { key: 'openai', label: 'OpenAI (reasoning_effort)' },
  { key: 'deepseek', label: 'DeepSeek (thinking + effort)' },
  { key: 'zai', label: 'Z.AI / GLM (thinking)' },
  { key: 'qwen', label: 'Qwen (enable_thinking)' },
  { key: 'openrouter', label: 'OpenRouter (reasoning.effort)' },
  { key: 'together', label: 'Together (reasoning.enabled)' },
  { key: 'string-thinking', label: 'Campo thinking em texto' },
  { key: 'ant-ling', label: 'Ant Ling (reasoning.effort)' },
];

const fmtTokens = (n: number) => (n >= 1_000_000 ? `${+(n / 1_000_000).toFixed(1)}M` : n >= 1000 ? `${Math.round(n / 1000)}k` : String(n));
const hostOf = (url: string) => { try { return new URL(url).host; } catch { return url; } };
const sameBase = (a: string, b: string) => a.replace(/\/+$/, '').toLowerCase() === b.replace(/\/+$/, '').toLowerCase();

/** "key<sep>value" per line; only the first separator splits, so header values may contain colons. */
const linesToMap = (text: string, sep: string): Record<string, string> => {
  const out: Record<string, string> = {};
  for (const raw of text.split('\n')) {
    const i = raw.indexOf(sep);
    if (i < 1) continue;
    const key = raw.slice(0, i).trim();
    const value = raw.slice(i + sep.length).trim();
    if (key && value) out[key] = value;
  }
  return out;
};
const mapToLines = (map: Record<string, string> | undefined, sep: string) => Object.entries(map ?? {}).map(([k, v]) => `${k}${sep}${v}`).join('\n');

function toDraft(p: Partial<Provider>, extra: Partial<Draft> = {}): Draft {
  return {
    id: '', name: '', kind: 'OPENAI_COMPATIBLE', baseUrl: '', model: '', vision: false,
    preset: '', headers: {}, contextWindow: 0, maxTokens: 0, reasoning: '', thinkingFormat: '', maxTokensField: '',
    systemRole: 'system', replayReasoning: false, effortMap: {}, retries: 3, favorites: [],
    ...p,
    apiKey: '', headersText: mapToLines(p.headers, ': '), effortText: mapToLines(p.effortMap, '='),
    ...extra,
  };
}

/** A preset only fills the address and the wire details; the models always come from the provider's own list. */
function fromCatalog(c: CatalogProvider): Draft {
  return toDraft(
    {
      name: c.id.startsWith('custom') ? '' : c.name, kind: c.kind, baseUrl: c.baseUrl, model: '', vision: c.vision, preset: c.id, headers: c.headers ?? {},
      thinkingFormat: c.thinkingFormat, maxTokensField: c.maxTokensField, systemRole: c.systemRole || 'system', replayReasoning: c.replayReasoning,
    },
    { keyHint: c.keyHint, note: c.note, suggest: c.defaultModel },
  );
}

type Live = { models: string[]; message?: string } | 'loading' | null;

/** The models the key can use, listed by the provider itself: tap a name to use it, tick the ones to keep at hand in the chat. */
function ModelPicker({ draft, onUse, onType, onFav, onLive, onBase, autoFetch }: {
  draft: Draft; onUse: (id: string) => void; onType: (id: string) => void; onFav: (id: string) => void; onLive: (models: string[]) => void; onBase: (url: string) => void; autoFetch: boolean;
}) {
  const [state, setState] = useState<Live>(null);
  const [filter, setFilter] = useState('');
  const favs = draft.favorites ?? [];

  const liveRef = useRef(onLive);
  liveRef.current = onLive;
  const baseRef = useRef(onBase);
  baseRef.current = onBase;
  useEffect(
    () => onNative((type, p) => {
      if (type !== 'models') return;
      const models: string[] = p.models ?? [];
      setState({ models, message: p.ok ? p.message : p.message ?? 'Falhou' });
      if (p.baseUrl) baseRef.current(p.baseUrl);
      if (models.length) liveRef.current(models);
    }),
    [],
  );

  const fetchModels = () => {
    setState('loading');
    call('listModels', { id: draft.id, kind: draft.kind, baseUrl: draft.baseUrl, apiKey: draft.apiKey, headers: linesToMap(draft.headersText, ':') });
  };
  useEffect(() => { if (autoFetch) fetchModels(); }, []); // eslint-disable-line react-hooks/exhaustive-deps
  // Pasting a key lists its models without a second tap.
  useEffect(() => {
    if (draft.apiKey.trim().length < 8 || !draft.baseUrl) return;
    const t = setTimeout(fetchModels, 700);
    return () => clearTimeout(t);
  }, [draft.apiKey, draft.baseUrl]); // eslint-disable-line react-hooks/exhaustive-deps

  const list = state && state !== 'loading' ? state.models : [];
  const q = filter.trim().toLowerCase();
  // The model in use and the ticked ones first, then the rest in the provider's order.
  const ordered = [...list].sort((a, b) => rank(b) - rank(a));
  function rank(m: string) { return (m === draft.model ? 2 : 0) + (favs.includes(m) ? 1 : 0); }
  const shown = q ? ordered.filter((m) => m.toLowerCase().includes(q)) : ordered;

  return (
    <div className="field">
      <div className="field-row">
        <span className="field-label">Modelos</span>
        <button className="link-btn" disabled={!draft.baseUrl || state === 'loading'} onClick={fetchModels}>
          {state === 'loading' ? 'Buscando…' : list.length ? 'Atualizar lista' : 'Buscar modelos'}
        </button>
      </div>

      {state === null && !draft.model && <p className="empty-hint">Cole a chave e os modelos dela aparecem aqui</p>}
      {state === 'loading' && <div className="mlist"><div className="mrow skeleton" /><div className="mrow skeleton" /><div className="mrow skeleton" /></div>}
      {state && state !== 'loading' && state.message && <span className={`field-hint ${list.length ? '' : 'test bad'}`}>{state.message}</span>}
      {state && state !== 'loading' && list.length === 0 && (
        <input className="mono" value={draft.model} placeholder="Digite o ID do modelo (ex.: gpt-4o-mini)" autoCapitalize="off" spellCheck={false}
          aria-label="ID do modelo" onChange={(e) => onType(e.target.value.trim())} />
      )}

      {list.length > 0 && (
        <>
          {list.length > 6 && (
            <label className="search-box">
              <Icon.search width={16} height={16} />
              <input value={filter} placeholder={`Filtrar ${list.length} modelos`} autoCapitalize="off" spellCheck={false} onChange={(e) => setFilter(e.target.value)} />
            </label>
          )}
          <div className="mlist" role="list">
            {shown.map((m) => {
              const on = favs.includes(m);
              const cur = m === draft.model;
              return (
                <div key={m} role="listitem" className={`mrow ${cur ? 'cur' : ''}`}>
                  <button className="mrow-main" onClick={() => onUse(m)}>
                    <span className="mono">{m}</span>
                    {cur && <small>em uso</small>}
                  </button>
                  <button className={`star ${on ? 'on' : ''}`} onClick={() => onFav(m)} aria-pressed={on} aria-label={`Acesso rápido: ${m}`}>
                    <span className="box">
                      <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden>
                        <path d="M5 12.5l4.5 4.5L19 7.5" pathLength={1} />
                      </svg>
                    </span>
                  </button>
                </div>
              );
            })}
            {shown.length === 0 && <p className="empty-hint">Nenhum modelo com “{filter}”</p>}
          </div>
          <span className="field-hint">Toque no nome para usar. Marque os que quer ter à mão no chat ({favs.length} marcado{favs.length === 1 ? '' : 's'})</span>
        </>
      )}
    </div>
  );
}

function Select({ value, onChange, options }: { value: string; onChange: (v: string) => void; options: { key: string; label: string }[] }) {
  return (
    <select value={value} onChange={(e) => onChange(e.target.value)}>
      {options.map((o) => <option key={o.key} value={o.key}>{o.label}</option>)}
    </select>
  );
}

export function Models({ settings }: { settings: Settings }) {
  const [draft, setDraft] = useState<Draft | null>(null);
  const [adding, setAdding] = useState(false);
  const [tests, setTests] = useState<Record<string, TestResult>>({});
  const [catalog, setCatalog] = useState<CatalogProvider[]>([]);
  const [query, setQuery] = useState('');
  const [importing, setImporting] = useState<string | null>(null);
  const [importError, setImportError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);

  useEffect(() => { try { setCatalog(call<CatalogProvider[]>('catalog') ?? []); } catch { /* the editor still works without presets */ } }, []);
  useEffect(() => onNative((type, p) => type === 'providerTest' && setTests((t) => ({ ...t, [p.id]: p }))), []);
  const [probes, setProbes] = useState<Record<string, { done: number; total: number; finished?: boolean }>>({});
  const [balances, setBalances] = useState<Record<string, Balance>>({});
  useEffect(() => onNative((type, p) => {
    if (type === 'probe') setProbes((s) => ({ ...s, [p.id]: p }));
    if (type === 'balance') setBalances((s) => ({ ...s, [p.id]: p }));
  }), []);

  // Never shown as a list: only used to fill vision and context window when the provider's model happens to be known.
  const metaFor = (d: Draft, id: string): CatalogModel | undefined =>
    (catalog.find((c) => c.id === d.preset) ?? catalog.find((c) => sameBase(c.baseUrl, d.baseUrl)))?.models.find((m) => m.id === id);

  const visible = useMemo(() => {
    const q = query.trim().toLowerCase();
    return q ? catalog.filter((c) => `${c.name} ${c.id} ${c.baseUrl}`.toLowerCase().includes(q)) : catalog;
  }, [catalog, query]);

  const open = (d: Draft) => { setDraft(d); setAdding(false); };

  const save = () => {
    if (!draft) return;
    const { apiKey, keyHint: _k, note: _n, autoFetch: _a, suggest: _s, headersText, effortText, ...rest } = draft;
    const provider: Provider = {
      ...rest, name: rest.name.trim() || hostOf(rest.baseUrl) || 'Meu provedor',
      headers: linesToMap(headersText, ':'), effortMap: linesToMap(effortText, '='),
      favorites: [...new Set([...(rest.favorites ?? []), rest.model].filter(Boolean))],
    };
    const id = call<string>('saveProvider', { provider, apiKey: apiKey || (draft.id ? null : '') });
    setDraft(null);
    setTests((t) => ({ ...t, [id]: 'pending' }));
    call('testProvider', { id });
  };

  const exportDraft = () => {
    if (!draft) return;
    const { apiKey: _key, keyHint: _k, note: _n, autoFetch: _a, suggest: _s, headersText, effortText, id: _id, hasKey: _h, keyPreview: _p, ...rest } = draft;
    call('copy', { text: JSON.stringify({ ...rest, headers: linesToMap(headersText, ':'), effortMap: linesToMap(effortText, '=') }, null, 2) });
    setCopied(true);
    setTimeout(() => setCopied(false), 1800);
  };

  const doImport = () => {
    try {
      const p = JSON.parse(importing ?? '') as Partial<Provider>;
      if (!p || typeof p !== 'object' || !p.baseUrl) throw new Error('O JSON precisa ter pelo menos baseUrl.');
      open(toDraft({ ...p, id: '' }, { keyHint: 'A chave não vai no JSON: cole a sua' }));
      setImporting(null);
      setImportError(null);
    } catch (e) {
      setImportError((e as Error).message);
    }
  };

  if (draft) {
    const set = (patch: Partial<Draft>) => setDraft((d) => (d ? { ...d, ...patch } : d));
    const metaPatch = (d: Draft, id: string) => {
      const m = metaFor(d, id);
      return m ? { vision: m.vision, contextWindow: m.contextWindow, reasoning: d.reasoning && !m.levels.includes(d.reasoning) ? '' : d.reasoning } : {};
    };
    const levels = metaFor(draft, draft.model)?.reasoning ? metaFor(draft, draft.model)!.levels : allLevels;
    const use = (id: string) => set({ model: id, favorites: [...new Set([...(draft.favorites ?? []), id])], ...metaPatch(draft, id) });
    const toggleFav = (id: string) => {
      const favs = draft.favorites ?? [];
      const next = favs.includes(id) ? favs.filter((x) => x !== id) : [...favs, id];
      set({ favorites: next, ...(draft.model ? {} : { model: id, ...metaPatch(draft, id) }) });
    };
    // When the list arrives: drop what the key no longer serves (retired models answer HTTP 410) and, if the model in use
    // is gone or none was chosen, pick a ticked one, the provider's usual model, or the first listed.
    const onLive = (served: string[]) => setDraft((d) => {
      if (!d) return d;
      const favorites = (d.favorites ?? []).filter((m) => served.includes(m));
      const keep = d.model && served.includes(d.model);
      const model = keep ? d.model : favorites[0] ?? (d.suggest && served.includes(d.suggest) ? d.suggest : served[0]) ?? '';
      return { ...d, favorites: favorites.length ? favorites : model ? [model] : [], model, ...(keep ? {} : metaPatch(d, model)) };
    });

    const custom = !draft.preset || draft.preset.startsWith('custom');
    return (
      <div className="form">
        <button className="back" onClick={() => setDraft(null)}><Icon.chevron width={16} height={16} /> Modelos</button>
        <header className="form-head">
          <h3>{draft.id ? draft.name : draft.name ? `Conectar ${draft.name}` : 'Novo provedor'}</h3>
          <p className="muted">{draft.note ?? (draft.baseUrl && draft.baseUrl !== 'https://' ? hostOf(draft.baseUrl) : 'Qualquer API compatível com OpenAI ou Anthropic')}</p>
        </header>
        {custom && (
          <>
            <Field label="Nome do provedor" hint="Como ele aparece no app (ex.: MaiToken)">
              <input value={draft.name} placeholder="Meu provedor" onChange={(e) => set({ name: e.target.value })} />
            </Field>
            <Field label="URL base" hint="O endereço da API, normalmente terminando em /v1 (ex.: https://api.maitoken.net/v1)">
              <input className="mono" value={draft.baseUrl === 'https://' ? '' : draft.baseUrl} placeholder="https://api.exemplo.com/v1" inputMode="url" autoCapitalize="off" spellCheck={false} onChange={(e) => set({ baseUrl: e.target.value.trim() })} />
            </Field>
            <Field label="Protocolo" group>
              <Tabs value={draft.kind} options={[{ key: 'OPENAI_COMPATIBLE', label: 'Compatível com OpenAI' }, { key: 'ANTHROPIC', label: 'Anthropic' }]} onChange={(k) => set({ kind: k })} />
            </Field>
          </>
        )}
        <Field label="Chave de API" hint={draft.id ? 'Vazio mantém a chave salva' : draft.keyHint}>
          <input className="mono" type="password" value={draft.apiKey} autoComplete="off" placeholder={draft.id ? '••••••••' : 'Cole a chave aqui'} onChange={(e) => set({ apiKey: e.target.value })} />
        </Field>
        <ModelPicker draft={draft} onUse={use} onType={(model) => set({ model, favorites: model ? [model] : [] })} onFav={toggleFav} onLive={onLive} onBase={(baseUrl) => set({ baseUrl })} autoFetch={!!draft.autoFetch} />

        <details className="adv">
          <summary>Conexão e ajustes<Icon.chevron className="chev" width={16} height={16} /></summary>
          <div className="adv-body">
            {!custom && (
              <>
                <Field label="Nome"><input value={draft.name} onChange={(e) => set({ name: e.target.value })} /></Field>
                <Field label="URL base"><input className="mono" value={draft.baseUrl} inputMode="url" autoCapitalize="off" spellCheck={false} onChange={(e) => set({ baseUrl: e.target.value })} /></Field>
                <Field label="Protocolo" group>
                  <Tabs value={draft.kind} options={[{ key: 'OPENAI_COMPATIBLE', label: 'Compatível com OpenAI' }, { key: 'ANTHROPIC', label: 'Anthropic' }]} onChange={(k) => set({ kind: k })} />
                </Field>
              </>
            )}
            <Field label="ID do modelo" hint="Só se o provedor não listar os modelos">
              <input className="mono" value={draft.model} aria-label="Modelo em uso" autoCapitalize="off" spellCheck={false} onChange={(e) => set({ model: e.target.value })} />
            </Field>
            <Field label="Preço (US$ por 1 milhão de tokens)" group hint="Da página de preços do provedor. Serve para mostrar o custo de cada pedido e para o gasto máximo em Agente. 0 = não calcular (modelos locais são grátis)">
              <div className="limits">
                <label><small>Entrada</small><input inputMode="decimal" value={draft.priceIn ?? 0} onChange={(e) => set({ priceIn: Number(e.target.value.replace(',', '.')) || 0 })} /></label>
                <label><small>Saída</small><input inputMode="decimal" value={draft.priceOut ?? 0} onChange={(e) => set({ priceOut: Number(e.target.value.replace(',', '.')) || 0 })} /></label>
              </div>
            </Field>
            <Toggle label="Enxerga imagens" hint="Deixa o agente usar capturas de tela e anexos" value={draft.vision} onChange={(v) => set({ vision: v })} />
            <Field label="Raciocínio" hint={draft.kind === 'ANTHROPIC' ? 'Não usado no protocolo Anthropic' : 'Quanto o modelo pensa antes de responder'}>
              <Select value={draft.reasoning ?? ''} onChange={(v) => set({ reasoning: v })} options={[{ key: '', label: 'Padrão do provedor' }, ...levels.map((l) => ({ key: l, label: levelLabel[l] ?? l }))]} />
            </Field>
            <Field label="Janela de contexto" hint="Tokens que o modelo aceita; o Digit resume a conversa antes de estourar. 0 = desconhecida">
              <input type="number" inputMode="numeric" value={draft.contextWindow ?? 0} onChange={(e) => set({ contextWindow: Number(e.target.value) || 0 })} />
            </Field>
            <Field label="Limite de resposta" hint="Tokens por resposta. 0 = deixar com o provedor">
              <input type="number" inputMode="numeric" value={draft.maxTokens ?? 0} onChange={(e) => set({ maxTokens: Number(e.target.value) || 0 })} />
            </Field>
            {draft.kind === 'OPENAI_COMPATIBLE' && (
              <>
                <Field label="Formato do raciocínio" hint="Como o nível viaja na requisição">
                  <Select value={draft.thinkingFormat ?? ''} onChange={(v) => set({ thinkingFormat: v })} options={formats} />
                </Field>
                <Field label="Campo do limite de resposta">
                  <Select value={draft.maxTokensField ?? ''} onChange={(v) => set({ maxTokensField: v })} options={[{ key: '', label: 'Não enviar' }, { key: 'max_tokens', label: 'max_tokens' }, { key: 'max_completion_tokens', label: 'max_completion_tokens' }]} />
                </Field>
                <Field label="Papel do prompt de sistema">
                  <Select value={draft.systemRole ?? 'system'} onChange={(v) => set({ systemRole: v })} options={[{ key: 'system', label: 'system' }, { key: 'developer', label: 'developer' }]} />
                </Field>
                <Toggle label="Devolver o raciocínio" hint="Modelos estilo DeepSeek exigem receber de volta o reasoning_content" value={!!draft.replayReasoning} onChange={(v) => set({ replayReasoning: v })} />
                <Field label="Nomes dos níveis" group hint="Um por linha, nível=nome que o provedor usa. Ex.: max=ultra">
                  <textarea rows={2} className="mono" value={draft.effortText} spellCheck={false} onChange={(e) => set({ effortText: e.target.value })} />
                </Field>
              </>
            )}
            <Field label="Cabeçalhos HTTP" group hint="Um por linha, Nome: valor. A chave de API não vai aqui">
              <textarea rows={3} className="mono" value={draft.headersText} spellCheck={false} autoCapitalize="off" onChange={(e) => set({ headersText: e.target.value })} />
            </Field>
            <Field label="Novas tentativas" hint={`${draft.retries ?? 3} em caso de 429 ou erro do servidor`}>
              <input type="range" min={0} max={5} step={1} value={draft.retries ?? 3} onChange={(e) => set({ retries: Number(e.target.value) })} />
            </Field>
            <button className="btn" onClick={exportDraft}>{copied ? 'Copiado' : 'Copiar configuração (JSON, sem chave)'}</button>
          </div>
        </details>

        <div className="form-foot">
          <button className="btn primary" disabled={!draft.baseUrl || !draft.model} onClick={save}>{draft.model ? 'Salvar e testar' : 'Escolha um modelo'}</button>
        </div>
      </div>
    );
  }

  const showAdd = adding || settings.providers.length === 0;

  return (
    <div className="stack">
      <p className="muted sec-lead">Cole a chave de um provedor. Os modelos vêm da própria API dele.</p>
      {settings.usageToday && settings.usageToday.runs > 0 && <p className="usage-total mono">Hoje: {usageText(settings.usageToday)}</p>}

      {settings.providers.length > 0 && (
        <div className="pcards">
          {settings.providers.map((p) => {
            const active = p.id === settings.activeProviderId;
            const test = tests[p.id];
            const bad = !p.hasKey || (test && test !== 'pending' && !test.ok);
            return (
              <div key={p.id} className={`pcard ${active ? 'on' : ''}`} onClick={() => call('setActiveProvider', { id: p.id })}>
                <div className="pcard-head">
                  <span className="pcard-name">{p.name}</span>
                  <span className={`status ${bad ? 'bad' : 'ok'}`} aria-label={!p.hasKey ? 'Sem chave' : bad ? 'Com erro' : 'Conectado'} />
                  {active && <span className="tag">em uso</span>}
                  <span className="grow" />
                  <button className="btn sm outline" onClick={(e) => { e.stopPropagation(); open(toDraft(p, { autoFetch: !!p.hasKey })); }} aria-label="Editar">Editar</button>
                  <HoldButton label="Remover" onConfirm={() => call('deleteProvider', { id: p.id })}><Icon.trash width={18} height={18} /></HoldButton>
                </div>
                <div className="pcard-meta mono">
                  {p.model || 'nenhum modelo'}{p.contextWindow ? ` · ${fmtTokens(p.contextWindow)}` : ''}{(p.favorites?.length ?? 0) > 1 ? ` · +${p.favorites!.length - 1} à mão` : ''}{p.hasKey ? '' : ' · sem chave'}
                </div>
                {test && <div className={`pcard-test ${test === 'pending' ? '' : test.ok ? 'ok' : 'bad'}`}>{test === 'pending' ? 'Testando conexão…' : test.message}</div>}
                {test && test !== 'pending' && !test.ok && (
                  <button className="btn sm fix" onClick={(e) => { e.stopPropagation(); open(toDraft(p, { autoFetch: true })); }}>Trocar modelo</button>
                )}
                <UsageLine p={p} />
                <BalanceLine p={p} live={balances[p.id]} />
                {p.hasKey && <CapsMatrix p={p} progress={probes[p.id]} />}
              </div>
            );
          })}
        </div>
      )}

      {!showAdd && (
        <button className="add-dashed" onClick={() => setAdding(true)}><Icon.plus width={18} height={18} /> Adicionar provedor</button>
      )}

      <AnimatePresence initial={false}>
        {showAdd && (
          <motion.section className="add-panel" initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: 8 }} transition={{ duration: 0.2, ease }}>
            <div className="add-head">
              <span className="field-label">Adicionar provedor</span>
              {settings.providers.length > 0 && <button className="link-btn" onClick={() => setAdding(false)}>Fechar</button>}
            </div>
            <label className="search-box">
              <Icon.search width={16} height={16} />
              <input value={query} placeholder="Buscar provedor" autoCapitalize="off" onChange={(e) => setQuery(e.target.value)} />
            </label>
            <div className="plist">
              {visible.filter((c) => c.id !== 'custom').map((c) => (
                <button key={c.id} className="prow" onClick={() => open(fromCatalog(c))}>
                  <span className="prow-mark" aria-hidden>{c.name.slice(0, 1)}</span>
                  <span className="prow-main"><span>{c.name}</span><small className="mono">{hostOf(c.baseUrl)}</small></span>
                  <Icon.chevron width={16} height={16} />
                </button>
              ))}
              <button className="prow" onClick={() => open(toDraft({ name: '' }))}>
                <span className="prow-mark" aria-hidden><Icon.plus width={14} height={14} /></span>
                <span className="prow-main"><span>Personalizado</span><small>API compatível com OpenAI ou Anthropic</small></span>
                <Icon.chevron width={16} height={16} />
              </button>
            </div>
            {importing === null ? (
              <button className="link-btn" onClick={() => setImporting('')}>Colar configuração (JSON)</button>
            ) : (
              <div className="import">
                <textarea rows={5} className="mono" value={importing} placeholder='{"name":"Meu gateway","baseUrl":"https://…/v1"}' spellCheck={false} autoCapitalize="off" onChange={(e) => setImporting(e.target.value)} />
                {importError && <p className="test bad small">{importError}</p>}
                <div className="row-actions">
                  <button className="btn" onClick={() => { setImporting(null); setImportError(null); }}>Cancelar</button>
                  <button className="btn primary" disabled={!importing.trim()} onClick={doImport}>Continuar</button>
                </div>
              </div>
            )}
          </motion.section>
        )}
      </AnimatePresence>
    </div>
  );
}


/** Balance from the provider's API (DeepSeek, OpenRouter, one-api gateways) or from a recent "no credit" refusal. */
function BalanceLine({ p, live }: { p: Provider; live?: Balance }) {
  const b = live ?? p.balance ?? null;
  if (!p.hasKey) return null;
  const money = (b: Balance) => b.amount == null ? '' : ` ${b.amount.toFixed(2)}`;
  return (
    <div className={`pcard-balance ${b?.low ? 'bad' : ''}`} onClick={(e) => e.stopPropagation()}>
      {b ? <span>{b.exhausted ? 'Sem saldo' : `Saldo ${money(b)}`}{b.low && !b.exhausted ? ' · baixo' : ''}<small className="muted"> · {b.source}</small></span>
        : <span className="muted">Saldo: o provedor não informa</span>}
      <button className="link-btn" onClick={() => call('checkBalance', { id: p.id })}>Ver saldo</button>
    </div>
  );
}

const mark = (v: boolean | null | undefined) => v === true ? <Icon.check width={14} height={14} className="cap-ok" /> : v === false ? <Icon.close width={14} height={14} className="cap-bad" /> : <span className="muted">—</span>;

/** "Testar modelos": what each model really did with a tool call and an image. */
function CapsMatrix({ p, progress }: { p: Provider; progress?: { done: number; total: number; finished?: boolean } }) {
  const rows = Object.entries(p.caps ?? {}).sort((a, b) => a[0].localeCompare(b[0])) as [string, ModelCaps][];
  const busy = !!progress && !progress.finished;
  return (
    <div className="caps" onClick={(e) => e.stopPropagation()}>
      {rows.length > 0 && (
        <table className="caps-table">
          <thead><tr><th>Modelo</th><th>Ferramentas</th><th>Imagem</th><th>Tempo</th></tr></thead>
          <tbody>
            {rows.map(([m, c]) => (
              <tr key={m} title={c.error ?? ''}>
                <td className="mono">{m}{m === p.model ? ' ·' : ''}</td>
                <td>{mark(c.tools)}</td>
                <td>{mark(c.vision)}</td>
                <td className="mono muted">{c.error ? 'erro' : `{(c.millis / 1000).toFixed(1)} s`}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {rows.some(([, c]) => c.error) && <small className="muted">Passe o dedo na linha com erro para ver o motivo: {rows.find(([, c]) => c.error)?.[1].error}</small>}
      <button className="btn sm outline" disabled={busy} onClick={() => call('probeModels', { id: p.id })}>
        {busy ? `Testando ${progress!.done}/${progress!.total}…` : rows.length ? 'Testar de novo' : 'Testar modelos'}
      </button>
    </div>
  );
}

const fmtTok = (n: number) => (n >= 1_000_000 ? `M` : n >= 1000 ? `k` : String(n));
function usageText(u: Usage) {
  return ` tokens · ${u.costUsd > 0 ? `US$ ${u.costUsd.toFixed(u.costUsd < 0.1 ? 3 : 2)}` : 'sem preço'} · ${u.runs} pedido${u.runs === 1 ? '' : 's'}`;
}

/** Today's spend on this provider, and what the provider itself says is left (headers or its quota error). */
function UsageLine({ p }: { p: Provider }) {
  const q = p.quota;
  const lines: string[] = [];
  if (p.today && p.today.runs > 0) lines.push(`Hoje: ${usageText(p.today)}`);
  if (q?.dailyLimit) lines.push(`Cota diária: ${fmtTok(q.dailyUsed ?? 0)} de ${fmtTok(q.dailyLimit)} usados`);
  if (q?.remainingTokens != null) lines.push(`Restam ${fmtTok(q.remainingTokens)}${q.limitTokens ? ` de ${fmtTok(q.limitTokens)}` : ''} tokens${q.resetTokens ? ` (renova em ${q.resetTokens})` : ''}`);
  if (q?.remainingRequests != null) lines.push(`Restam ${q.remainingRequests}${q.limitRequests ? `/${q.limitRequests}` : ''} pedidos`);
  if (p.blockedUntil && p.blockedUntil > Date.now()) lines.push(`Limite diário atingido · libera às ${new Date(p.blockedUntil).toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' })}`);
  if (!lines.length) return null;
  return <div className="pcard-usage mono">{lines.map((l) => <span key={l} className={l.startsWith('Limite') ? 'bad' : ''}>{l}</span>)}</div>;
}