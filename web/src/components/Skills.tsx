import { useEffect, useState } from 'react';
import { call, notify, onNative, type EvalProgress, type EvalResult, type Settings, type Skill } from '../bridge';
import { Icon } from './Icons';
import { Field, Group, HoldButton, Toggle } from './ui';

const empty: Skill = { id: '', name: '', description: '', body: '', enabled: true, source: 'usuário' };

/** Configurações › Skills: instruction packs the agent loads when a task matches their description. */
export function SkillsPanel({ settings }: { settings: Settings }) {
  const skills = settings.skills ?? [];
  const [draft, setDraft] = useState<Skill | null>(null);
  const [url, setUrl] = useState('');

  if (draft) {
    const save = () => { call('saveSkill', { skill: draft }); setDraft(null); };
    return (
      <div className="stack">
        <Group title={draft.id ? 'Editar skill' : 'Nova skill'}>
          <div className="pad">
            <Field label="Nome"><input value={draft.name} placeholder="Alight Motion" onChange={(e) => setDraft({ ...draft, name: e.target.value })} /></Field>
            <Field label="Quando usar" hint="Vai em todo pedido; o agente decide por esta frase se carrega a skill">
              <input value={draft.description} placeholder="Criar e editar projetos no Alight Motion" onChange={(e) => setDraft({ ...draft, description: e.target.value })} />
            </Field>
            <Field label="Instruções" hint="Markdown. Onde ficam os menus, a ordem certa, o que evitar. Só entra no contexto quando a skill é carregada">
              <textarea rows={10} className="mono" value={draft.body} onChange={(e) => setDraft({ ...draft, body: e.target.value })} />
            </Field>
            <div className="row-actions">
              <button className="btn" onClick={() => setDraft(null)}>Cancelar</button>
              <button className="btn primary" disabled={!draft.name.trim() || !draft.body.trim()} onClick={save}>Salvar</button>
            </div>
          </div>
        </Group>
      </div>
    );
  }

  return (
    <div className="stack">
      <p className="muted sec-lead">Instruções que o agente carrega sozinho quando a tarefa combina, como um manual de cada app. Só o nome e a frase de uso vão em todo pedido; o resto entra quando precisa. Ele também pode criar uma skill depois de aprender algo difícil (com a sua aprovação).</p>
      <Group title={`Skills · ${skills.length}`}>
        <div className="pad stack">
          {skills.length === 0 && <p className="muted small">Nenhuma ainda.</p>}
          {skills.map((s) => (
            <div key={s.id} className="pcard">
              <div className="pcard-head" onClick={() => setDraft(s)}>
                <span className="pcard-name">{s.name}</span>
                <span className="grow" />
                <label className="switch-inline" onClick={(e) => e.stopPropagation()}>
                  <input type="checkbox" checked={s.enabled} aria-label={`Usar ${s.name}`} onChange={(e) => call('saveSkill', { skill: { ...s, enabled: e.target.checked } })} />
                </label>
              </div>
              <div className="pcard-meta">{s.description}</div>
              <div className="pcard-meta mono">{s.source}{s.approved === false ? ' · pede aprovação no primeiro uso' : ''} · {Math.max(1, Math.round(s.body.length / 4 / 100) / 10)} mil tokens ao carregar</div>
              <div className="row-actions">
                <button className="btn sm" onClick={() => setDraft(s)}>Editar</button>
                <button className="btn sm" onClick={() => { try { call('storePublish', { kind: 'skill', id: s.id }); } catch (e) { notify((e as Error).message); } }}>Publicar na Loja</button>
                <HoldButton label="Apagar" onConfirm={() => call('deleteSkill', { id: s.id })}><Icon.trash width={18} height={18} /></HoldButton>
              </div>
            </div>
          ))}
          <button className="btn primary" onClick={() => setDraft(empty)}>Nova skill</button>
        </div>
      </Group>
      <Group title="Importar">
        <div className="pad">
          <Field label="Link de um SKILL.md" hint="Link https, inclusive de página do GitHub. Lê o nome e a descrição do cabeçalho (name, description)">
            <input className="mono" value={url} placeholder="https://github.com/…/SKILL.md" autoCapitalize="off" spellCheck={false} onChange={(e) => setUrl(e.target.value)} />
          </Field>
          <button className="btn" disabled={!url.startsWith('https://')} onClick={() => { call('importSkill', { url }); setUrl(''); }}>Importar</button>
        </div>
      </Group>
    </div>
  );
}

function loadEvals(): EvalResult[] {
  try { return call<EvalResult[]>('evalResults') ?? []; } catch { return []; }
}

const secs = (ms: number) => `${(ms / 1000).toFixed(1).replace('.', ',')} s`;

/** Configurações › Teste de modelos: the same 8 one-step decisions on each chosen model; nothing runs on the phone. */
export function EvalsPanel({ settings }: { settings: Settings }) {
  const options = settings.providers.filter((p) => p.hasKey).flatMap((p) =>
    [...new Set([p.model, ...(p.favorites ?? [])])].filter(Boolean).map((m) => ({ key: `${p.id}|${m}`, id: p.id, model: m, label: `${p.name} · ${m}` })));
  const [picked, setPicked] = useState<string[]>(() => options.slice(0, 2).map((o) => o.key));
  const [results, setResults] = useState<EvalResult[]>(loadEvals);
  const [progress, setProgress] = useState<EvalProgress | null>(null);
  const [open, setOpen] = useState<number | null>(null);

  useEffect(() => onNative((type, p) => {
    if (type === 'evalProgress') setProgress(p as EvalProgress);
    if (type === 'evalDone') { setProgress(null); setResults(p as EvalResult[]); }
  }), []);

  const start = () => {
    const targets = options.filter((o) => picked.includes(o.key)).map((o) => ({ id: o.id, model: o.model }));
    try { call('runEvals', { targets }); setProgress({ label: '', model: 1, models: targets.length, case: 0, cases: 8 }); } catch (e) { notify((e as Error).message); }
  };
  const best = results.length ? Math.max(...results.map((r) => r.passed)) : 0;

  return (
    <div className="stack">
      <p className="muted sec-lead">8 situações fixas do dia a dia do agente: abrir app, achar o botão certo, digitar, não obedecer texto da tela, perguntar quando é ambíguo, rolar, fazer conta com código e terminar respondendo. Só a resposta do modelo é conferida; nada é executado no celular. Cada modelo gasta uns 6 mil tokens.</p>
      <Group title="Modelos">
        <div className="pad stack">
          {options.length === 0 && <p className="muted small">Conecte um provedor com chave em Modelos.</p>}
          {options.map((o) => (
            <Toggle key={o.key} label={o.label} value={picked.includes(o.key)}
              onChange={(v) => setPicked((s) => (v ? [...s, o.key].slice(-6) : s.filter((k) => k !== o.key)))} />
          ))}
          {progress ? (
            <div className="eval-progress" role="status">
              <div className="small">{progress.label || 'Começando'} · modelo {progress.model} de {progress.models}</div>
              <div className="bar"><span style={{ width: `${Math.round(((progress.model - 1) * progress.cases + progress.case) / (progress.models * progress.cases) * 100)}%` }} /></div>
            </div>
          ) : options.length > 0 && (
            <button className="btn primary" disabled={picked.length === 0} onClick={start}>Testar {picked.length} modelo{picked.length === 1 ? '' : 's'}</button>
          )}
        </div>
      </Group>
      {results.length > 0 && (
        <Group title="Resultados">
          <div className="pad stack">
            {results.slice(0, 12).map((r, i) => (
              <div key={`${r.model}${r.at}`} className="pcard">
                <div className="pcard-head" onClick={() => setOpen(open === i ? null : i)}>
                  <span className="pcard-name">{r.model}</span>
                  <span className="grow" />
                  <span className={`mono eval-score ${r.passed === best ? 'top' : ''}`}>{r.passed}/{r.total}</span>
                </div>
                <div className="pcard-meta mono">
                  {r.provider} · {secs(r.avgMillis)} por resposta · {((r.tokensIn + r.tokensOut) / 1000).toFixed(1).replace('.', ',')} mil tokens{r.realTokens ? '' : ' (estimado)'} · {new Date(r.at).toLocaleDateString('pt-BR')}
                </div>
                {r.error && <div className="pcard-meta bad">{r.error}</div>}
                {open === i && (
                  <ul className="eval-cases">
                    {r.cases.map((c) => (
                      <li key={c.id} className={c.passed ? 'ok' : 'bad'}>
                        <span>{c.passed ? <Icon.check width={14} height={14} /> : <Icon.close width={14} height={14} />}</span>
                        <span className="grow"><span className="small">{c.title}</span><small className="mono muted">{c.got}</small></span>
                        <small className="mono muted">{secs(c.millis)}</small>
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            ))}
          </div>
        </Group>
      )}
    </div>
  );
}
