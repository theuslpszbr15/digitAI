import { useEffect, useRef, useState } from 'react';
import { call, notify, onNative, type Settings } from '../bridge';
import { Group } from './ui';

type Frame = { image?: string; width?: number; height?: number; hidden?: boolean; error?: string };

const KEYS: [string, string][] = [
  ['enter', 'Enter'], ['backspace', 'Apagar'], ['esc', 'Esc'], ['tab', 'Tab'], ['win', 'Win'], ['alt+tab', 'Alt+Tab'],
  ['ctrl+c', 'Copiar'], ['ctrl+v', 'Colar'], ['ctrl+z', 'Desfazer'], ['up', 'Cima'], ['down', 'Baixo'], ['win+d', 'Área de trabalho'],
];

const send = (action: Record<string, unknown>) => { try { call('pcInput', { action }); } catch (e) { notify((e as Error).message); } };

/** Configurações › Controlar o PC: pair with Digit PC on a computer of the same Wi-Fi, then see and use it from here. */
export function PcControlPanel({ settings }: { settings: Settings }) {
  const pc = settings.pc;
  return pc?.paired ? <PcScreen name={pc.name} /> : <PcPair host={pc?.host ?? ''} download={pc?.download ?? ''} />;
}

function PcPair({ host, download }: { host: string; download: string }) {
  const [address, setAddress] = useState(host);
  const [code, setCode] = useState('');
  const [state, setState] = useState<{ busy: boolean; message?: string; ok?: boolean }>({ busy: false });
  const waiting = useRef(false);
  useEffect(() => onNative((type, p) => {
    if (type !== 'pcPair' || !waiting.current) return;
    waiting.current = false;
    setState({ busy: false, message: p.message, ok: p.ok });
  }), []);
  const connect = () => {
    waiting.current = true;
    setState({ busy: true, message: 'Toque em Sim na janela que abriu no PC' });
    try { call('pcPair', { address, code }); } catch (e) { waiting.current = false; setState({ busy: false, message: (e as Error).message }); }
  };
  return (
    <div className="stack">
      <p className="muted sec-lead">Veja e use o computador pelo celular, e deixe o agente fazer tarefas nele. Funciona com o PC e o celular no mesmo Wi-Fi.</p>
      <Group title="No computador">
        <ol className="oem-steps small pad">
          <li>Baixe o Digit PC (Windows) e descompacte</li>
          <li>Abra <b>DigitPC.cmd</b>. Se o Windows perguntar sobre o Firewall, permita em <b>redes privadas</b></li>
          <li>A janela mostra o endereço e o código. Deixe ela aberta; fechar desliga</li>
        </ol>
        <div className="row-actions pad">
          <button className="btn" onClick={() => call('openUrl', { url: download })}>Baixar o Digit PC</button>
          <button className="btn" onClick={() => { call('copy', { text: download }); notify('Link copiado. Abra no navegador do PC'); }}>Copiar link</button>
        </div>
      </Group>
      <Group title="No celular">
        <div className="pad stack">
          <label className="field-inline"><small>Endereço</small>
            <input className="mono" value={address} inputMode="decimal" placeholder="192.168.0.10:8766" autoCapitalize="off" spellCheck={false} onChange={(e) => setAddress(e.target.value)} />
          </label>
          <label className="field-inline"><small>Código</small>
            <input className="mono pc-code" value={code} inputMode="numeric" maxLength={6} placeholder="000000" onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} />
          </label>
          <button className="btn primary" disabled={state.busy || !address || code.length !== 6} onClick={connect}>{state.busy ? 'Esperando o PC…' : 'Conectar'}</button>
          {state.message && <p className={`small ${state.ok ? 'muted' : state.busy ? 'muted' : 'bad'}`}>{state.message}</p>}
          <p className="muted small">O PC sempre pergunta antes de deixar um celular entrar. Para cortar o acesso, feche a janela do Digit PC</p>
        </div>
      </Group>
    </div>
  );
}

function PcScreen({ name }: { name: string }) {
  const [frame, setFrame] = useState<Frame | null>(null);
  const [scrollMode, setScrollMode] = useState(false);
  const [text, setText] = useState('');
  const alive = useRef(true);
  const img = useRef<HTMLImageElement>(null);

  // One frame at a time: ask for the next only after the previous arrived, so a slow Wi-Fi never piles up requests.
  useEffect(() => {
    alive.current = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const ask = () => { if (alive.current && document.visibilityState === 'visible') { try { call('pcFrame'); } catch { /* retried below */ } } else timer = setTimeout(ask, 600); };
    const off = onNative((type, p) => {
      if (type !== 'pcFrame' || !alive.current) return;
      setFrame(p);
      timer = setTimeout(ask, p.error ? 2000 : 250);
    });
    ask();
    return () => { alive.current = false; off(); if (timer) clearTimeout(timer); };
  }, []);

  const down = useRef<{ x: number; y: number; t: number } | null>(null);
  const holdTimer = useRef<ReturnType<typeof setTimeout>>();
  const frac = (e: React.PointerEvent) => {
    const r = img.current!.getBoundingClientRect();
    return { x: Math.min(1, Math.max(0, (e.clientX - r.left) / r.width)), y: Math.min(1, Math.max(0, (e.clientY - r.top) / r.height)), t: Date.now() };
  };
  const onDown = (e: React.PointerEvent) => {
    if (!img.current) return;
    down.current = frac(e);
    holdTimer.current = setTimeout(() => {
      // Held still: right click, like a long press.
      if (down.current) { send({ type: 'click', x: down.current.x, y: down.current.y, button: 'right' }); down.current = null; navigator.vibrate?.(20); }
    }, 550);
  };
  const onUp = (e: React.PointerEvent) => {
    clearTimeout(holdTimer.current);
    const start = down.current;
    down.current = null;
    if (!start || !img.current) return;
    const end = frac(e);
    const moved = Math.hypot(end.x - start.x, end.y - start.y) > 0.02;
    if (moved && scrollMode) send({ type: 'scroll', dy: Math.round((end.y - start.y) * 20), x: start.x, y: start.y });
    else if (moved) send({ type: 'drag', x1: start.x, y1: start.y, x2: end.x, y2: end.y });
    else send({ type: 'click', x: start.x, y: start.y });
  };
  const onMove = (e: React.PointerEvent) => {
    if (down.current) { const p = frac(e); if (Math.hypot(p.x - down.current.x, p.y - down.current.y) > 0.02) clearTimeout(holdTimer.current); }
  };

  const ratio = frame?.width && frame?.height ? `${frame.width} / ${frame.height}` : '16 / 9';
  return (
    <div className="stack">
      <div className="pc-head">
        <span className="ring done" />
        <span className="grow">Conectado ao <b>{name}</b></span>
        <button className="btn sm" onClick={() => call('pcDisconnect')}>Desconectar</button>
      </div>
      <div className="pc-screen" style={{ aspectRatio: ratio }} onPointerDown={onDown} onPointerUp={onUp} onPointerMove={onMove} onPointerCancel={() => { clearTimeout(holdTimer.current); down.current = null; }}>
        {frame?.image && <img ref={img} src={frame.image} alt={`Tela do ${name}`} draggable={false} />}
        {!frame && <p className="muted small pc-msg">Carregando a tela…</p>}
        {frame?.hidden && <p className="muted small pc-msg">O Windows está escondendo a tela (bloqueio ou pedido de administrador). Desbloqueie o PC</p>}
        {frame?.error && <p className="small bad pc-msg">{frame.error}</p>}
      </div>
      <p className="muted small">Toque para clicar, segure para o botão direito, arraste para arrastar.{' '}
        <button className={`chip ${scrollMode ? 'on' : ''}`} aria-pressed={scrollMode} onClick={() => setScrollMode((v) => !v)}>Arrastar rola a página</button>
      </p>
      <form className="pc-type" onSubmit={(e) => { e.preventDefault(); if (text) { send({ type: 'text', text }); setText(''); } }}>
        <input value={text} placeholder="Digitar no PC" onChange={(e) => setText(e.target.value)} />
        <button className="btn">Enviar</button>
      </form>
      <div className="chips">
        {KEYS.map(([k, l]) => <button key={k} className="chip" onClick={() => send({ type: 'key', keys: k })}>{l}</button>)}
      </div>
      <p className="muted small">Também dá para pedir no chat: “no PC, abre o bloco de notas e escreve a lista de compras”. O agente pede sua permissão antes da primeira ação no PC em cada tarefa</p>
    </div>
  );
}
