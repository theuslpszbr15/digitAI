import { useEffect, useMemo, useState } from 'react';
import { call, onNative, type CatalogModel, type CatalogProvider, type Provider, type Settings } from '../bridge';
import { Icon } from './Icons';
import { Field, Group, HoldButton, Tabs, Toggle } from './ui';

type TestResult = { ok: boolean; message: string } | 'pending';

type Draft = Provider & {
  apiKey: string;
  keyHint?: string;
  note?: string;
  autoFetch?: boolean;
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

function fromCatalog(c: CatalogProvider): Draft {
  const m = c.models.find((x) => x.id === c.defaultModel) ?? c.models[0];
  return toDraft(
    {
      name: c.name, kind: c.kind, baseUrl: c.baseUrl, model: c.defaultModel, vision: m?.vision ?? c.vision, preset: c.id,
      headers: c.headers ?? {}, contextWindow: m?.contextWindow ?? 0,
      thinkingFormat: c.thinkingFormat, maxTokensField: c.maxTokensField, systemRole: c.systemRole || 'system', replayReasoning: c.replayReasoning,
    },
    { keyHint: c.keyHint, note: c.note },
  );
}

/** Model field with the catalog's models for this provider, and a live list fetched from the provider itself. */
function ModelPicker({ draft, models, onPick, onFav, autoFetch }: { draft: Draft; models: CatalogModel[]; onPick: (id: string, m?: CatalogModel) => void; onFav: (id: string) => void; autoFetch: boolean }) {
  const [state, setState] = useState<{ models: string[]; message?: string } | 'loading' | null>(null);
  const [filter, setFilter] = useState('');
  const favs = draft.favorites ?? [];

  useEffect(
    () => onNative((type, p) => { if (type === 'models') setState({ models: p.models ?? [], message: p.ok ? p.message : p.message ?? 'Falhou' }); }),
    [],
  );

  const fetchModels = () => {
    setState('loading');
    call('listModels', { id: draft.id, kind: draft.kind, baseUrl: draft.baseUrl, apiKey: draft.apiKey, headers: linesToMap(draft.headersText, ':') });
  };
  useEffect(() => { if (autoFetch) fetchModels(); }, []); // eslint-disable-line react-hooks/exhaustive-deps
  // Pasting a key lists the models it can use, without a second tap.
  useEffect(() => {
    if (draft.apiKey.trim().length < 8 || !draft.baseUrl) return;
    const t = setTimeout(fetchModels, 700);
    return () => clearTimeout(t);
  }, [draft.apiKey, draft.baseUrl]); // eslint-disable-line react-hooks/exhaustive-deps

  const live = state && state !== 'loading' ? state.models.filter((m) => m.toLowerCase().includes(filter.trim().toLowerCase())) : [];
  // Once the provider has listed what the key can use, catalog entries it no longer serves (retired models) are dropped.
  const served = state && state !== 'loading' && state.models.length > 0 ? new Set(state.models) : null;
  const shown = served ? models.filter((m) => served.has(m.id)) : models;

  return (
    <div className="field">
      <span className="field-label">Modelos</span>
      <div className="model-row">
        <input className="mono" value={draft.model} aria-label="Modelo em uso" autoCapitalize="off" spellCheck={false} onChange={(e) => onPick(e.target.value, models.find((m) => m.id === e.target.value))} />
        <button className="btn sm" disabled={!draft.baseUrl || state === 'loading'} onClick={fetchModels}>{state === 'loading' ? 'Buscando…' : 'Buscar modelos'}</button>
      </div>
      <span className="field-hint">O de cima é o modelo em uso. Marque os que quer ter à mão no chat ({favs.length} marcado{favs.length === 1 ? '' : 's'})</span>
      {shown.length > 0 && (
        <>
          <span className="field-hint">{served ? `Do catálogo, disponíveis agora (${shown.length})` : `Do catálogo (${models.length})`}</span>
          <div className="model-cards">
            {shown.map((m) => (
              <div key={m.id} className={`model-card ${m.id === draft.model ? 'on' : ''}`}>
                <button className="model-card-main" onClick={() => onPick(m.id, m)}>
                  <span className="mono">{m.id}</span>
                  <small>{[m.contextWindow ? `${fmtTokens(m.contextWindow)} de contexto` : '', m.vision ? 'visão' : '', m.reasoning ? 'raciocínio' : ''].filter(Boolean).join(' · ')}</small>
                </button>
                <button className={`star ${favs.includes(m.id) ? 'on' : ''}`} onClick={() => onFav(m.id)} aria-pressed={favs.includes(m.id)} aria-label={`Acesso rápido: ${m.id}`}>
                  <span className="box">
                    <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden>
                      <path d="M5 12.5l4.5 4.5L19 7.5" pathLength={1} />
                    </svg>
                  </span>
                </button>
              </div>
            ))}
          </div>
        </>
      )}
      {state === 'loading' && <span className="field-hint">Buscando os modelos da sua chave…</span>}
      {state && state !== 'loading' && (
        <>
          {state.message && <span className={`field-hint ${state.models.length ? '' : 'test bad'}`}>{state.message}</span>}
          {state.models.length > 0 && <span className="field-hint">Disponíveis para a sua chave ({state.models.length}). Toque para marcar</span>}
          {state.models.length > 8 && <input className="mono" value={filter} placeholder="Filtrar modelos" autoCapitalize="off" onChange={(e) => setFilter(e.target.value)} />}
          {state.models.length > 0 && (
            <div className="model-list">
              {live.map((m) => <button key={m} className={`chip ${favs.includes(m) || m === draft.model ? 'on' : ''}`} onClick={() => onFav(m)}>{m}</button>)}
            </div>
          )}
        </>
      )}
      {!state && models.length === 0 && <span className="field-hint">Cole a chave e a lista dos modelos que ela pode usar aparece aqui</span>}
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
  const [tests, setTests] = useState<Record<string, TestResult>>({});
  const [catalog, setCatalog] = useState<CatalogProvider[]>([]);
  const [query, setQuery] = useState('');
  const [importing, setImporting] = useState<string | null>(null);
  const [importError, setImportError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [addTab, setAddTab] = useState<'list' | 'custom'>('list');

  useEffect(() => { try { setCatalog(call<CatalogProvider[]>('catalog') ?? []); } catch { /* the editor still works without suggestions */ } }, []);
  useEffect(() => onNative((type, p) => type === 'providerTest' && setTests((t) => ({ ...t, [p.id]: p }))), []);

  const modelsFor = (d: Draft): CatalogModel[] =>
    (catalog.find((c) => c.id === d.preset) ?? catalog.find((c) => c.models.length && sameBase(c.baseUrl, d.baseUrl)))?.models ?? [];

  const visible = useMemo(() => {
    const q = query.trim().toLowerCase();
    return q ? catalog.filter((c) => `${c.name} ${c.id} ${c.baseUrl}`.toLowerCase().includes(q)) : catalog;
  }, [catalog, query]);

  const save = () => {
    if (!draft) return;
    const { apiKey, keyHint: _k, note: _n, autoFetch: _a, headersText, effortText, ...rest } = draft;
    const provider: Provider = {
      ...rest, headers: linesToMap(headersText, ':'), effortMap: linesToMap(effortText, '='),
      favorites: [...new Set([...(rest.favorites ?? []), rest.model].filter(Boolean))],
    };
    const id = call<string>('saveProvider', { provider, apiKey: apiKey || (draft.id ? null : '') });
    setDraft(null);
    setTests((t) => ({ ...t, [id]: 'pending' }));
    call('testProvider', { id });
  };

  const exportDraft = () => {
    if (!draft) return;
    const { apiKey: _key, keyHint: _k, note: _n, autoFetch: _a, headersText, effortText, id: _id, hasKey: _h, keyPreview: _p, ...rest } = draft;
    call('copy', { text: JSON.stringify({ ...rest, headers: linesToMap(headersText, ':'), effortMap: linesToMap(effortText, '=') }, null, 2) });
    setCopied(true);
    setTimeout(() => setCopied(false), 1800);
  };

  const doImport = () => {
    try {
      const p = JSON.parse(importing ?? '') as Partial<Provider>;
      if (!p || typeof p !== 'object' || !p.baseUrl) throw new Error('O JSON precisa ter pelo menos baseUrl e model.');
      setDraft(toDraft({ ...p, id: '' }, { keyHint: 'A chave não vai no JSON: cole a sua' }));
      setImporting(null);
      setImportError(null);
    } catch (e) {
      setImportError((e as Error).message);
    }
  };

  if (draft) {
    const set = (patch: Partial<Draft>) => setDraft({ ...draft, ...patch });
    const models = modelsFor(draft);
    const current = models.find((m) => m.id === draft.model);
    const levels = current?.reasoning ? current.levels : allLevels;
    const pick = (id: string, m?: CatalogModel) => {
      const keep = m && draft.reasoning && !m.levels.includes(draft.reasoning) ? '' : draft.reasoning;
      set(m ? { model: id, vision: m.vision, contextWindow: m.contextWindow, reasoning: keep, favorites: [...new Set([...(draft.favorites ?? []), id])] } : { model: id });
    };
    // Ticking is the quick-access list; the first model ticked also becomes the one in use when none was chosen yet.
    const toggleFav = (id: string) => {
      const favs = draft.favorites ?? [];
      const next = favs.includes(id) ? favs.filter((x) => x !== id) : [...favs, id];
      const inUse = draft.model || (next.includes(id) ? id : '');
      const m = models.find((x) => x.id === id);
      set({ favorites: next, model: inUse, ...(!draft.model && m ? { vision: m.vision, contextWindow: m.contextWindow } : {}) });
    };
    return (
      <div className="form">
        <button className="back" onClick={() => setDraft(null)}><Icon.chevron width={16} height={16} /> Modelos</button>
        <Field label="Nome"><input value={draft.name} onChange={(e) => set({ name: e.target.value })} /></Field>
        <Field label="Protocolo" group>
          <Tabs value={draft.kind} options={[{ key: 'OPENAI_COMPATIBLE', label: 'Compatível com OpenAI' }, { key: 'ANTHROPIC', label: 'Anthropic' }]} onChange={(k) => set({ kind: k })} />
        </Field>
        <Field label="URL base"><input className="mono" value={draft.baseUrl} inputMode="url" autoCapitalize="off" spellCheck={false} onChange={(e) => set({ baseUrl: e.target.value })} /></Field>
        <Field label="Chave de API" hint={draft.id ? 'Vazio mantém a chave salva' : draft.keyHint}>
          <input className="mono" type="password" value={draft.apiKey} autoComplete="off" placeholder={draft.id ? '••••••••' : 'Cole a chave aqui'} onChange={(e) => set({ apiKey: e.target.value })} />
        </Field>
        {draft.note && <p className="muted small">{draft.note}</p>}
        <ModelPicker draft={draft} models={models} onPick={pick} onFav={toggleFav} autoFetch={!!draft.autoFetch} />
        <Toggle label="Enxerga imagens" hint="Deixa o agente usar capturas de tela e anexos" value={draft.vision} onChange={(v) => set({ vision: v })} />
        <Field label="Raciocínio" hint={draft.kind === 'ANTHROPIC' ? 'Não usado no protocolo Anthropic' : 'Quanto o modelo pensa antes de responder. Padrão: o do provedor'}>
          <Select value={draft.reasoning ?? ''} onChange={(v) => set({ reasoning: v })} options={[{ key: '', label: 'Padrão do provedor' }, ...levels.map((l) => ({ key: l, label: levelLabel[l] ?? l }))]} />
        </Field>

        <details className="adv">
          <summary>Avançado</summary>
          <div className="adv-body">
            <Field label="Janela de contexto" hint="Tokens que o modelo aceita; o Digit resume a conversa antes de estourar. 0 = desconhecida">
              <input type="number" inputMode="numeric" value={draft.contextWindow ?? 0} onChange={(e) => set({ contextWindow: Number(e.target.value) || 0 })} />
            </Field>
            <Field label="Limite de resposta" hint="Tokens por resposta. 0 = deixar com o provedor (recomendado; o protocolo Anthropic sempre envia um)">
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
                <Toggle label="Devolver o raciocínio" hint="Modelos de raciocínio estilo DeepSeek exigem receber de volta o reasoning_content" value={!!draft.replayReasoning} onChange={(v) => set({ replayReasoning: v })} />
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
          </div>
        </details>

        <button className="btn primary" disabled={!draft.baseUrl || !draft.model} onClick={save}>Salvar e testar</button>
        <button className="btn" onClick={exportDraft}>{copied ? 'Copiado' : 'Copiar configuração (JSON, sem chave)'}</button>
      </div>
    );
  }

  return (
    <div className="stack">
      {settings.providers.length > 0 && (
        <Group title="Seus modelos">
          {settings.providers.map((p) => {
            const active = p.id === settings.activeProviderId;
            const test = tests[p.id];
            return (
              <div key={p.id} className="row" onClick={() => call('setActiveProvider', { id: p.id })}>
                <span className={`status ${!p.hasKey ? 'off' : test && test !== 'pending' && !test.ok ? 'bad' : 'ok'}`} aria-label={!p.hasKey ? 'Sem chave' : 'Com chave'} />
                <div className="row-main">
                  <span>{p.name}{active && <small className="inuse">em uso</small>}</span>
                  <small className="mono">{p.model}{p.contextWindow ? ` · ${fmtTokens(p.contextWindow)}` : ''}{p.reasoning ? ` · raciocínio ${levelLabel[p.reasoning] ?? p.reasoning}` : ''}{p.hasKey ? '' : ' · sem chave'}</small>
                  {(p.favorites?.length ?? 0) > 1 && <small>{p.favorites!.length} modelos no acesso rápido</small>}
                  {p.keyPreview && <small className="mono">chave {p.keyPreview}</small>}
                  {test && <small className={`test ${test === 'pending' ? '' : test.ok ? 'ok' : 'bad'}`}>{test === 'pending' ? 'Testando conexão…' : test.message}</small>}
                  {test && test !== 'pending' && !test.ok && (
                    <button className="btn sm fix" onClick={(e) => { e.stopPropagation(); setDraft(toDraft(p, { autoFetch: true })); }}>Trocar modelo</button>
                  )}
                </div>
                <button className="icon-btn" onClick={(e) => { e.stopPropagation(); setDraft(toDraft(p)); }} aria-label="Editar"><Icon.edit width={18} height={18} /></button>
                <HoldButton label="Remover" onConfirm={() => call('deleteProvider', { id: p.id })}><Icon.trash width={18} height={18} /></HoldButton>
              </div>
            );
          })}
        </Group>
      )}
      <Group title="Adicionar provedor">
        <div className="pad">
          <Tabs value={addTab} options={[{ key: 'list', label: `Da lista${catalog.length ? ` (${catalog.length})` : ''}` }, { key: 'custom', label: 'Personalizado' }]} onChange={setAddTab} />
          {addTab === 'list' && <input className="search" value={query} placeholder="Buscar provedor" autoCapitalize="off" onChange={(e) => setQuery(e.target.value)} />}
          {addTab === 'custom' && (
            <>
              <p className="muted small">Qualquer servidor compatível com OpenAI (OpenRouter, NVIDIA, LM Studio, um gateway seu) ou com a API da Anthropic. Informe a URL base, a chave e os modelos.</p>
              <button className="btn primary" onClick={() => setDraft(toDraft({}))}>Novo provedor personalizado</button>
            </>
          )}
        </div>
        {addTab === 'list' && visible.map((c) => (
          <button key={c.id} className="row" onClick={() => setDraft(fromCatalog(c))}>
            <div className="row-main">
              <span>{c.name}</span>
              <small className="mono">{hostOf(c.baseUrl)}{c.models.length ? ` · ${c.models.length} modelos` : ''}</small>
            </div>
            <Icon.plus className="row-end" width={18} height={18} />
          </button>
        ))}
        {addTab === 'list' && visible.length === 0 && <p className="muted small pad">Nenhum provedor com esse nome. Use Personalizado.</p>}
      </Group>
      <Group title="Importar">
        <div className="pad">
          {importing === null ? (
            <button className="btn" onClick={() => setImporting('')}>Colar configuração (JSON)</button>
          ) : (
            <>
              <textarea rows={6} className="mono" value={importing} placeholder='{"name":"Meu gateway","baseUrl":"https://…/v1","model":"…"}' spellCheck={false} autoCapitalize="off" onChange={(e) => setImporting(e.target.value)} />
              {importError && <p className="test bad small">{importError}</p>}
              <div className="row-actions">
                <button className="btn" onClick={() => { setImporting(null); setImportError(null); }}>Cancelar</button>
                <button className="btn primary" disabled={!importing.trim()} onClick={doImport}>Continuar</button>
              </div>
            </>
          )}
        </div>
      </Group>
    </div>
  );
}
