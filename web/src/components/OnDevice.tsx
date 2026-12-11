import { useEffect, useState } from 'react';
import { call, notify, onNative, type Settings } from '../bridge';
import { Icon } from './Icons';
import { Group, HoldButton } from './ui';

type Local = { folder: string; active: boolean; models: { name: string; label: string; sizeMb: number; context: number; selected: boolean }[] };

/** Configurações › IA no celular: model files in a folder the user fills, run on the phone with no internet and no key. */
export function OnDevicePanel({ settings }: { settings: Settings }) {
  const [data, setData] = useState<Local | null>(null);
  const load = () => { try { setData(call<Local>('onDeviceList')); } catch { /* not available */ } };
  // The folder fills from outside (file manager, USB cable): look again when the user comes back, and after imports.
  useEffect(() => {
    load();
    const again = () => document.visibilityState === 'visible' && load();
    document.addEventListener('visibilitychange', again);
    return () => document.removeEventListener('visibilitychange', again);
  }, [settings.providers.length, settings.activeProviderId]);
  useEffect(() => onNative((type) => { if (type === 'settings') load(); }), []);
  const run = (m: string, a?: Record<string, unknown>) => { try { call(m, a); load(); } catch (e) { notify((e as Error).message); } };
  const gb = (mb: number) => (mb >= 1024 ? `${(mb / 1024).toFixed(1).replace('.', ',')} GB` : `${Math.round(mb)} MB`);

  return (
    <div className="stack">
      <p className="muted sec-lead">Um modelo de IA rodando dentro do celular: funciona sem internet, sem chave e sem gastar nada. É mais lento e erra mais que os modelos da nuvem; bom para conversar, resumir e comandos simples.</p>
      <Group title="Seus modelos">
        {data?.models.length ? data.models.map((m) => (
          <div key={m.name} className="row">
            <span className={`ring ${m.selected && data.active ? 'done' : ''}`} />
            <div className="row-main"><span>{m.label}</span><small className="mono">{gb(m.sizeMb)} · contexto {m.context}</small></div>
            {m.selected && data.active ? <small className="muted">Em uso</small> : <button className="btn sm" onClick={() => run('onDeviceUse', { name: m.name })}>Usar</button>}
            <HoldButton label={`Apagar ${m.label}`} onConfirm={() => run('onDeviceDelete', { name: m.name })}><Icon.trash width={18} height={18} /></HoldButton>
          </div>
        )) : <p className="muted small pad">Nenhum modelo na pasta ainda</p>}
        <div className="row-actions pad">
          <button className="btn" onClick={() => run('onDeviceImport')}>Escolher arquivo</button>
          <button className="btn" onClick={load}>Procurar de novo</button>
        </div>
      </Group>
      <Group title="Pasta da IA local">
        <div className="pad stack">
          <span className="mono small mirror-url">{data?.folder ?? 'Android/media/ai.digit.agent/IA-local'}</span>
          <p className="muted small">Coloque aqui um arquivo <b>.task</b> ou <b>.litertlm</b> pelo app Arquivos, ou pelo cabo USB no PC (pasta Android › media › ai.digit.agent › IA-local). Depois toque em Procurar de novo e em Usar. Também dá para tocar em Escolher arquivo, que copia para cá</p>
        </div>
      </Group>
      <Group title="Qual modelo baixar">
        <ul className="policy-list small pad">
          <li><b>Gemma 3 1B</b> (cerca de 550 MB): o mais leve, roda na maioria dos celulares. Procure o arquivo que termina em <span className="mono">q4_ekv4096.task</span></li>
          <li><b>Qwen 2.5 1.5B</b> (cerca de 1,6 GB): entende melhor português e ferramentas; precisa de 6 GB de RAM ou mais</li>
          <li>Os arquivos ficam na página litert-community do Hugging Face. Alguns pedem para aceitar a licença com uma conta antes de baixar</li>
        </ul>
        <div className="row-actions pad">
          <button className="btn" onClick={() => call('openUrl', { url: 'https://huggingface.co/litert-community' })}>Abrir a página dos modelos</button>
        </div>
      </Group>
      <p className="muted small">Com a IA no celular em uso, o agente usa só as ferramentas principais (tela, toques, apps, música, alarmes) para caber na memória do modelo. Para tarefas longas, troque para um modelo da nuvem no seletor do chat</p>
    </div>
  );
}
