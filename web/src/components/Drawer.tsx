import { AnimatePresence, motion } from 'motion/react';
import { useEffect, useMemo, useState } from 'react';
import { call, type ConversationMeta, type Settings } from '../bridge';
import { Icon } from './Icons';
import { HoldButton, Tabs } from './ui';
import { ease } from './motion';

interface Props {
  open: boolean;
  conversations: ConversationMeta[];
  currentId: string | null;
  running: boolean;
  settings: Settings;
  sync: { busy: boolean; error: string | null };
  onClose: () => void;
  onAccount: () => void;
  onSettings: () => void;
}

const DAY = 86_400_000;
const AUTO_LABEL: Record<string, string> = { rotina: 'Rotina', agendada: 'Agendada', gatilho: 'Gatilho', 'notificação': 'Notificação' };

function groupOf(updatedAt: number, now: number) {
  const start = new Date(now).setHours(0, 0, 0, 0);
  if (updatedAt >= start) return 'Hoje';
  if (updatedAt >= start - DAY) return 'Ontem';
  if (updatedAt >= start - 7 * DAY) return 'Últimos 7 dias';
  if (updatedAt >= start - 30 * DAY) return 'Últimos 30 dias';
  return 'Mais antigas';
}

export function Drawer({ open, conversations, currentId, running, settings, sync, onClose, onAccount, onSettings }: Props) {
  const [query, setQuery] = useState('');
  const [menuFor, setMenuFor] = useState<string | null>(null);
  const [renaming, setRenaming] = useState<{ id: string; title: string } | null>(null);

  const [view, setView] = useState<'chats' | 'auto'>('chats');
  const autoCount = conversations.filter((c) => c.auto).length;
  const [hits, setHits] = useState<{ id: string; title: string; updatedAt: number; snippet: string }[] | null>(null);
  // Content search: past the title, inside the messages (native side reads the saved conversations).
  useEffect(() => {
    const q = query.trim();
    if (q.length < 3) { setHits(null); return; }
    const t = setTimeout(() => { try { setHits(call('searchConversations', { query: q }) ?? []); } catch { setHits(null); } }, 250);
    return () => clearTimeout(t);
  }, [query]);
  const project = settings.projects?.find((p) => p.id === settings.activeProjectId);

  const groups = useMemo(() => {
    const q = query.trim().toLowerCase();
    const now = Date.now();
    const out: { name: string; items: ConversationMeta[] }[] = [];
    const found = new Set(hits?.map((h) => h.id) ?? []);
    for (const c of conversations) {
      if ((view === 'auto') !== !!c.auto) continue;
      if (project && view === 'chats' && c.projectId !== project.id) continue;
      if (q && !c.title.toLowerCase().includes(q) && !found.has(c.id)) continue;
      const name = groupOf(c.updatedAt, now);
      const g = out.find((x) => x.name === name) ?? out[out.push({ name, items: [] }) - 1];
      g.items.push(c);
    }
    return out;
  }, [conversations, query, hits, project, view]);
  const snippetOf = (id: string) => hits?.find((h) => h.id === id)?.snippet;

  const choose = (id: string) => {
    if (running) return;
    call('openConversation', { id });
    onClose();
  };

  const cloud = settings.cloud;

  return (
    <AnimatePresence>
      {open && (
        <motion.div className="drawer-scrim" key="scrim" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.2, ease }} onClick={onClose}>
          <motion.aside
            className="drawer"
            aria-label="Conversas"
            initial={{ x: '-100%' }}
            animate={{ x: 0 }}
            exit={{ x: '-100%' }}
            transition={{ duration: 0.28, ease }}
            onClick={(e) => { e.stopPropagation(); setMenuFor(null); }}
          >
            <div className="drawer-top">
              <label className="search">
                <Icon.search width={16} height={16} />
                <input value={query} placeholder="Buscar" aria-label="Buscar conversas" onChange={(e) => setQuery(e.target.value)} />
              </label>
            </div>
            <button
              className="drawer-new"
              disabled={running}
              onClick={() => { call('newConversation'); onClose(); }}
            >
              <Icon.newChat width={20} height={20} /><span>Nova conversa</span>
            </button>

            <nav className="chats">
              {project && (
                <div className="project-bar">
                  <span>Projeto · {project.name}</span>
                  <button className="link-btn small" onClick={() => call('updateAgent', { activeProjectId: '' })}>Ver todas</button>
                </div>
              )}
              {autoCount > 0 && (
                <div className="chats-tabs">
                  <Tabs value={view} options={[{ key: 'chats', label: 'Chats' }, { key: 'auto', label: 'Automações' }]} onChange={setView} label="Conversas ou automações" />
                </div>
              )}
              {view === 'auto' && autoCount > 0 && (
                <div className="project-bar">
                  <span>{autoCount} {autoCount === 1 ? 'execução automática' : 'execuções automáticas'}</span>
                  <HoldButton label="Apagar todas as automações" onConfirm={() => conversations.filter((c) => c.auto && c.id !== currentId).forEach((c) => call('deleteConversation', { id: c.id }))}><Icon.trash width={16} height={16} /></HoldButton>
                </div>
              )}
              {groups.length === 0 && <p className="chats-empty">{query ? 'Nada encontrado' : view === 'auto' ? 'Nenhuma automação rodou ainda' : 'Suas conversas aparecem aqui'}</p>}
              {groups.map((g) => (
                <section key={g.name}>
                  <h3>{g.name}</h3>
                  {g.items.map((c) =>
                    renaming?.id === c.id ? (
                      <form
                        key={c.id}
                        className="chat-rename"
                        onSubmit={(e) => { e.preventDefault(); call('renameConversation', renaming); setRenaming(null); }}
                      >
                        <input
                          autoFocus
                          value={renaming.title}
                          onChange={(e) => setRenaming({ ...renaming, title: e.target.value })}
                          onBlur={() => { call('renameConversation', renaming); setRenaming(null); }}
                        />
                      </form>
                    ) : (
                      <div key={c.id} className={`chat ${c.id === currentId ? 'on' : ''}`}>
                        <button className="chat-title" onClick={() => choose(c.id)} disabled={running && c.id !== currentId}>
                          {c.title}
                          {snippetOf(c.id) && <small className="chat-snippet">{snippetOf(c.id)}</small>}
                          {c.auto && !snippetOf(c.id) && <small className="chat-snippet">{AUTO_LABEL[c.auto] ?? c.auto} · {new Date(c.updatedAt).toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' })}</small>}
                        </button>
                        <button className="chat-more" aria-label="Opções" onClick={(e) => { e.stopPropagation(); setMenuFor(menuFor === c.id ? null : c.id); }}>
                          <Icon.more width={16} height={16} />
                        </button>
                        <AnimatePresence>
                          {menuFor === c.id && (
                            <motion.div className="menu" initial={{ opacity: 0, y: -4 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: 0.14, ease }}>
                              <button onClick={() => { setRenaming({ id: c.id, title: c.title }); setMenuFor(null); }}>
                                <Icon.edit width={16} height={16} /> Renomear
                              </button>
                              <button
                                className="danger"
                                disabled={running && c.id === currentId}
                                onClick={() => { call('deleteConversation', { id: c.id }); setMenuFor(null); }}
                              >
                                <Icon.trash width={16} height={16} /> Apagar
                              </button>
                            </motion.div>
                          )}
                        </AnimatePresence>
                      </div>
                    ),
                  )}
                </section>
              ))}
            </nav>

            {settings.usageToday && settings.usageToday.runs > 0 && (
              <div className="drawer-usage mono">
                Hoje · {settings.usageToday.tokens >= 1000 ? `${Math.round(settings.usageToday.tokens / 1000)}k` : settings.usageToday.tokens} tokens
                {settings.usageToday.costUsd > 0 ? ` · US$ ${settings.usageToday.costUsd.toFixed(2)}` : ''} · {settings.usageToday.runs} pedido{settings.usageToday.runs === 1 ? '' : 's'}
              </div>
            )}

            <div className="drawer-foot">
            <button className={`account ${cloud.signedIn ? '' : 'quiet'}`} onClick={onAccount}>
              <span className="avatar">{cloud.signedIn && cloud.email ? cloud.email[0].toUpperCase() : <Icon.cloud width={16} height={16} />}</span>
              <span className="row-main">
                <span>{cloud.signedIn ? cloud.email : 'Sincronizar conversas'}</span>
                <small>
                  {!cloud.signedIn
                    ? 'Use o Digit também sem conta'
                    : sync.busy
                      ? 'Sincronizando…'
                      : sync.error
                        ? sync.error
                        : cloud.lastSyncAt
                          ? `Sincronizado ${relative(cloud.lastSyncAt)}`
                          : 'Ainda não sincronizado'}
                </small>
              </span>
            </button>
            <button className="icon-btn" onClick={onSettings} aria-label="Configurações"><Icon.settings /></button>
            </div>
          </motion.aside>
        </motion.div>
      )}
    </AnimatePresence>
  );
}

function relative(ts: number) {
  const min = Math.round((Date.now() - ts) / 60_000);
  if (min < 1) return 'agora';
  if (min < 60) return `há ${min} min`;
  const h = Math.round(min / 60);
  if (h < 24) return `há ${h} h`;
  return new Date(ts).toLocaleDateString('pt-BR');
}
