import { useEffect, useState } from 'react';
import { call, notify, type Settings } from '../bridge';
import { Icon } from './Icons';
import { Logo } from './Logo';
import { Group } from './ui';
import type { Tab } from './Settings';

type Perm = { key: string; ok: boolean; title: string; why: string; action: string; label: string };

/**
 * Recursos: every permission with what it unlocks, and where each feature lives, with a button that goes there.
 * Opens first in Configurações because several features sit deep inside other sections.
 */
export function FeaturesPanel({ settings, go }: { settings: Settings; go: (t: Tab) => void }) {
  // Permissions change on other screens: read them again whenever the user comes back to the app.
  const [, setTick] = useState(0);
  useEffect(() => {
    const again = () => { if (document.visibilityState === 'visible') setTick((n) => n + 1); };
    document.addEventListener('visibilitychange', again);
    return () => document.removeEventListener('visibilitychange', again);
  }, []);
  const p = settings.permissions;
  const run = (m: string, a?: Record<string, unknown>) => { try { call(m, a); } catch (e) { notify((e as Error).message); } };

  const perms: Perm[] = [
    { key: 'a11y', ok: p.accessibilityConnected, title: 'Controle da tela', why: 'Ler a tela, tocar e digitar. Sem isso o agente não age', action: 'openAccessibility', label: 'Ligar' },
    { key: 'notif', ok: p.notifications, title: 'Notificações do Digit', why: 'Progresso, aprovações e avisos das rotinas', action: 'requestNotifications', label: 'Permitir' },
    { key: 'listen', ok: !!settings.notifAccess, title: 'Acesso às notificações', why: 'Rotinas por notificação, modo carro e música por trás', action: 'openNotifAccess', label: 'Ligar' },
    { key: 'mic', ok: !!settings.micGranted, title: 'Microfone', why: 'Ok Digit, falar pedidos e modo carro', action: 'requestMic', label: 'Permitir' },
    { key: 'loc', ok: !!settings.locationGranted, title: 'Localização', why: 'Saber o nome do Wi-Fi nas rotinas “chegar num lugar”', action: 'requestLocation', label: 'Permitir' },
    { key: 'usage', ok: !!p.usage, title: 'Acesso ao uso', why: 'Ver quais apps trabalham escondidos, para Hibernar apps', action: 'openUsageAccess', label: 'Ligar' },
    { key: 'alarms', ok: settings.exactAlarms, title: 'Alarmes exatos', why: 'Rotinas e agenda rodam na hora certa', action: 'openExactAlarmSettings', label: 'Ligar' },
  ];
  const missing = perms.filter((x) => !x.ok).length;

  const features: { title: string; text: string; tab?: Tab; icon: keyof typeof Icon }[] = [
    { title: 'Tela no PC', text: 'Ver, tocar, pedir ao agente e trocar arquivos pelo navegador do computador', tab: 'pc', icon: 'monitor' },
    { title: 'Controlar o PC', text: 'O contrário: ver e usar o computador pelo celular, e o agente mexendo nele', tab: 'pccontrol', icon: 'cursor' },
    { title: 'Traduzir e ler a tela', text: 'Blocos “Traduzir a tela” e “Ler em voz alta” nas configurações rápidas do Android, ou /traduzir e /ler no chat', icon: 'globe' },
    { title: 'Rotinas', text: 'Gatilho + blocos; também dá para pedir no chat: “toda vez que eu conectar o fone, dá play”', tab: 'routines', icon: 'repeat' },
    { title: 'Hibernar apps', text: 'Parar apps que gastam bateria escondidos', tab: 'hibernate', icon: 'moon' },
    { title: 'Atalhos', text: 'Caminhos que o agente repete em segundos', tab: 'shortcuts', icon: 'bolt' },
    { title: 'Ok Digit, conversa por voz, modo carro, lições e memória', text: 'Ficam em Agente', tab: 'agent', icon: 'shield' },
    { title: 'Loja', text: 'Skills e atalhos de outras pessoas', tab: 'store', icon: 'bag' },
    { title: 'Gastos', text: 'Quanto cada modelo gastou e qual acerta mais', tab: 'costs', icon: 'receipt' },
    { title: 'Replay de uma tarefa', text: 'No chat, toque no cérebro ao lado do modelo › Gravar esta tarefa; depois abra em Agente › Execuções', icon: 'camera' },
  ];

  return (
    <div className="stack">
      <Group title={missing ? `Permissões · falta${missing > 1 ? 'm' : ''} ${missing}` : 'Permissões · tudo ligado'}>
        {perms.map((x) => (
          <div key={x.key} className="row">
            <span className={`ring ${x.ok ? 'done' : ''}`} />
            <div className="row-main"><span>{x.title}</span><small>{x.why}</small></div>
            {!x.ok && <button className="btn sm" onClick={() => run(x.action)}>{x.label}</button>}
          </div>
        ))}
        <p className="muted small pad">Se o Android disser “configuração restrita” ou “acesso negado”: toque em Info do app › ⋮ (canto de cima) › Permitir configurações restritas, e tente de novo</p>
        <div className="row-actions pad"><button className="btn sm" onClick={() => run('openAppInfo')}>Info do app</button></div>
      </Group>

      <Group title="Teclado do Digit">
        <div className="row">
          <span className={`ring ${settings.keyboardEnabled ? 'done' : ''}`} />
          <div className="row-main"><span>1. Ativar o teclado</span><small>Na lista de teclados do Android, ligue “Digit”</small></div>
          <button className="btn sm" onClick={() => run('openKeyboardSettings')}>{settings.keyboardEnabled ? 'Ativado' : 'Ativar'}</button>
        </div>
        <div className="row">
          <span className={`ring ${p.keyboardActive ? 'done' : ''}`} />
          <div className="row-main"><span>2. Usar o Digit como teclado</span><small>{p.keyboardActive ? 'Em uso' : 'Escolha “Digit” na lista que abrir'}</small></div>
          <button className="btn sm" disabled={!settings.keyboardEnabled} onClick={() => run('pickKeyboard')}>Escolher</button>
        </div>
        <p className="muted small pad">
          No WhatsApp: abra uma conversa, toque no campo de mensagem e a barra do Digit aparece em cima das teclas, com Completar, Reescrever, Resumir e Preencher.
          O texto sempre aparece antes; só entra no campo quando você toca em Inserir. Para voltar ao teclado de antes, toque no ícone de teclado na barra de baixo do Android
        </p>
      </Group>

      <Group title="Onde fica cada coisa">
        {features.map((f) => {
          const I = Icon[f.icon] as (p: React.SVGProps<SVGSVGElement>) => JSX.Element;
          return (
            <button key={f.title} className="set-row" disabled={!f.tab} onClick={() => f.tab && go(f.tab)}>
              <span className="set-icon"><I width={18} height={18} /></span>
              <span className="set-main"><span>{f.title}</span><small>{f.text}</small></span>
              {f.tab && <Icon.chevron className="set-chev" width={16} height={16} />}
            </button>
          );
        })}
      </Group>

      <Group title="Widgets na tela inicial">
        <p className="muted small pad">Pedir, falar, “O que é isso?” e seus atalhos; ou suas rotinas, cada uma com um toque</p>
        <div className="row-actions pad">
          <button className="btn" onClick={() => run('pinWidget', { kind: 'digit' })}>Widget do Digit</button>
          <button className="btn" onClick={() => run('pinWidget', { kind: 'routines' })}>Widget de rotinas</button>
        </div>
      </Group>

      <Group title="Backup">
        <p className="muted small pad">Configurações, modelos, rotinas, atalhos, skills, memória e lições num arquivo, para outro celular ou depois de reinstalar. Chaves de API e tokens não vão junto: cole de novo em Modelos</p>
        <div className="row-actions pad">
          <button className="btn" onClick={() => run('exportBackup')}>Salvar backup</button>
          <button className="btn" onClick={() => run('importBackup')}>Restaurar</button>
        </div>
      </Group>
    </div>
  );
}

type Lesson = { id: string; app: string; text: string; createdAt: number };

/** Lições: what the agent learned from being corrected, one per app, each deletable. */
export function LessonsGroup() {
  const [list, setList] = useState<Lesson[]>([]);
  const load = () => { try { setList(call<Lesson[]>('lessons') ?? []); } catch { /* none */ } };
  useEffect(load, []);
  return (
    <Group title="Lições">
      {list.length === 0 && <p className="muted small pad">Quando você corrige o agente (“não, é o outro botão”) e a tarefa dá certo, ele guarda aqui o que aprendeu e segue isso nas próximas vezes naquele app</p>}
      {list.map((l) => (
        <div key={l.id} className="row">
          <div className="row-main"><span>{l.text}</span><small>{l.app}</small></div>
          <button className="icon-btn" aria-label="Esquecer lição" onClick={() => { call('lessonDelete', { id: l.id }); setList(list.filter((x) => x.id !== l.id)); }}><Icon.trash width={18} height={18} /></button>
        </div>
      ))}
    </Group>
  );
}

const BUBBLE_COLORS = ['#FF5B1F', '#F6F1EA', '#F2B33D', '#6EA8FE', '#F472B6'];
const BUBBLE_SHOWS: [string, string][] = [['acao', 'O que faz'], ['tokens', 'Tokens'], ['passo', 'Passo'], ['app', 'App']];

/** Agente › Bolha: ring color, size and what the label beside it shows. */
export function BubbleStyleField({ settings }: { settings: Settings }) {
  const color = settings.bubbleColor ?? BUBBLE_COLORS[0];
  const size = settings.bubbleSize ?? 'M';
  const shows = settings.bubbleShows ?? ['acao'];
  const ring = size === 'P' ? 32 : size === 'G' ? 48 : 40;
  const toggle = (k: string) => call('updateAgent', { bubbleShows: shows.includes(k) ? shows.filter((x) => x !== k) : [...shows, k] });
  const sample = [shows.includes('acao') && 'Desenhando as estrelas', [shows.includes('tokens') && '48 mil tokens · 16%', shows.includes('passo') && 'passo 7 de 30', shows.includes('app') && 'Alight Motion'].filter(Boolean).join(' · ')].filter(Boolean);
  return (
    <div className="bubble-style">
      <div className="bubble-preview" aria-hidden>
        {sample.length > 0 && <span className="bubble-label">{sample.map((l, i) => <span key={i}>{l}</span>)}</span>}
        <span className="bubble-ring" style={{ width: ring, height: ring, boxShadow: `0 0 0 2px ${color}` }}><Logo size={ring * 0.6} /></span>
      </div>
      <div className="chips" role="radiogroup" aria-label="Cor da bolha">
        {BUBBLE_COLORS.map((c) => (
          <button key={c} role="radio" aria-checked={c === color} aria-label={`Cor ${c}`} className={`swatch ${c === color ? 'on' : ''}`} style={{ background: c }} onClick={() => call('updateAgent', { bubbleColor: c })} />
        ))}
      </div>
      <div className="chips" role="radiogroup" aria-label="Tamanho da bolha">
        {[['P', 'Pequena'], ['M', 'Média'], ['G', 'Grande']].map(([k, l]) => (
          <button key={k} role="radio" aria-checked={k === size} className={`chip ${k === size ? 'on' : ''}`} onClick={() => call('updateAgent', { bubbleSize: k })}>{l}</button>
        ))}
      </div>
      <div className="chips" aria-label="O que aparece ao lado">
        {BUBBLE_SHOWS.map(([k, l]) => <button key={k} className={`chip ${shows.includes(k) ? 'on' : ''}`} aria-pressed={shows.includes(k)} onClick={() => toggle(k)}>{l}</button>)}
      </div>
    </div>
  );
}
