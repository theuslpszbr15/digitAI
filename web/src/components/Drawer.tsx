import { AnimatePresence, motion } from 'motion/react';
import { useMemo, useState } from 'react';
import { call, type ConversationMeta, type Settings } from '../bridge';
import { Icon } from './Icons';
import { ease } from './Message';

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

  const groups = useMemo(() => {
    const q = query.trim().toLowerCase();
    const now = Date.now();
    const out: { name: string; items: ConversationMeta[] }[] = [];
    for (const c of conversations) {
      if (q && !c.title.toLowerCase().includes(q)) continue;
      const name = groupOf(c.updatedAt, now);
      const g = out.find((x) => x.name === name) ?? out[out.push({ name, items: [] }) - 1];
      g.items.push(c);
    }
    return out;
  }, [conversations, query]);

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
            <div className="drawer-brand">
              <span className="brand-mark" aria-hidden="true"><span /></span>
              <span>Digit</span>
            </div>
            <button
              className="new-chat-row"
              disabled={running}
              onClick={() => { call('newConversation'); onClose(); }}
            >
              <Icon.newChat width={18} height={18} />
              <span>Nova conversa</span>
            </button>
            <div className="drawer-top">
              <label className="search">
                <Icon.search width={16} height={16} />
                <input value={query} placeholder="Buscar conversas" aria-label="Buscar conversas" onChange={(e) => setQuery(e.target.value)} />
              </label>
            </div>

            <nav className="chats">
              {groups.length === 0 && <p className="chats-empty">{query ? 'Nada encontrado' : 'Suas conversas aparecem aqui'}</p>}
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

            <div className="drawer-foot">
            <button className="account" onClick={onAccount}>
              <span className="avatar">{cloud.signedIn && cloud.email ? cloud.email[0].toUpperCase() : <Icon.cloud width={16} height={16} />}</span>
              <span className="row-main">
                <span>{cloud.signedIn ? cloud.email : 'Entrar na conta'}</span>
                <small>
                  {!cloud.signedIn
                    ? 'Sincronize conversas pela Cloudflare'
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
