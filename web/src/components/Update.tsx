import { useEffect, useState } from 'react';
import { call, onNative, type UpdateInfo } from '../bridge';
import { Icon } from './Icons';

export function useUpdate() {
  const [info, setInfo] = useState<UpdateInfo | null>(null);
  useEffect(() => onNative((type, p) => { if (type === 'update') setInfo(p); }), []);
  return info;
}

const run = (method: string) => {
  try {
    call(method);
  } catch {
    // The native side reports failures through the "update" state.
  }
};

/** The download/install button for the current state; null when there is nothing to do. */
function Action({ info, compact }: { info: UpdateInfo; compact?: boolean }) {
  const cls = `btn ${compact ? 'sm' : ''} primary`;
  switch (info.status) {
    case 'available': return <button className={cls} onClick={() => run('downloadUpdate')}>Baixar {info.version}</button>;
    case 'downloading': return <button className={cls} disabled>Baixando{info.percent != null && info.percent >= 0 ? ` ${info.percent}%` : '…'}</button>;
    case 'ready': return <button className={cls} onClick={() => run('installUpdate')}>Instalar</button>;
    default: return null;
  }
}

/** Slim bar under the header while a newer version exists. */
export function UpdateBanner({ info, onDetails }: { info: UpdateInfo | null; onDetails: () => void }) {
  const [hidden, setHidden] = useState<string | null>(null);
  if (!info || !['available', 'downloading', 'ready'].includes(info.status) || hidden === info.version) return null;
  return (
    <div className="update-banner" role="status">
      <Icon.sparkle width={16} height={16} />
      <button className="update-text" onClick={onDetails}>
        {info.status === 'ready' ? 'Atualização pronta para instalar' : `Nova versão ${info.version} disponível`}
      </button>
      <Action info={info} compact />
      {info.status === 'available' && (
        <button className="icon-btn" aria-label="Agora não" onClick={() => setHidden(info.version ?? '')}><Icon.close width={16} height={16} /></button>
      )}
    </div>
  );
}

/** Settings › Sobre: current version, check now, download progress and install. */
export function UpdateCard({ info }: { info: UpdateInfo | null }) {
  const status = info?.status ?? 'idle';
  const pct = info?.percent ?? -1;
  return (
    <div className="pad update-card">
      <div className="update-head">
        <span className="hero-mark small" aria-hidden="true"><span /></span>
        <div className="row-main">
          <span>Digit {info?.current ?? ''}</span>
          <small>
            {status === 'checking' && 'Procurando atualização…'}
            {status === 'upToDate' && 'Você está na versão mais recente.'}
            {status === 'available' && `Versão ${info?.version} disponível.`}
            {status === 'downloading' && `Baixando a versão ${info?.version}…`}
            {status === 'ready' && `Versão ${info?.version} baixada e verificada.`}
            {status === 'idle' && 'As atualizações vêm do GitHub do projeto.'}
          </small>
        </div>
      </div>
      {status === 'downloading' && (
        <div className="progress" aria-label="Progresso do download">
          <span style={{ width: pct >= 0 ? `${pct}%` : '35%' }} className={pct < 0 ? 'indeterminate' : ''} />
        </div>
      )}
      {status === 'error' && <p className="test bad small" role="alert">{info?.message}</p>}
      {info?.notes && ['available', 'downloading', 'ready'].includes(status) && <p className="muted small update-notes">{info.notes}</p>}
      {info && <Action info={info} />}
      {['idle', 'upToDate', 'error'].includes(status) && (
        <button className="btn" onClick={() => run('checkUpdate')}>
          {status === 'error' ? 'Tentar de novo' : 'Verificar atualização'}
        </button>
      )}
      {status === 'ready' && <p className="muted small">O Android vai pedir para confirmar. Suas conversas e configurações continuam.</p>}
    </div>
  );
}
