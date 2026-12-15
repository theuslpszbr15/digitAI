/**
 * Digit sync backend: accounts + conversation/settings sync for the Android app.
 * API keys never reach this server; the app only uploads chats and non-secret settings.
 */
import remotePage from './remote.html';
export { Relay } from './relay.js';

const SESSION_DAYS = 90;
const MAX_BODY = 1_000_000;
const PBKDF2_ITERATIONS = 100_000; // Workers' WebCrypto upper limit
const ID_RE = /^[A-Za-z0-9_-]{1,64}$/;

export default {
  async fetch(request, env) {
    try {
      return await route(request, env);
    } catch (e) {
      if (e instanceof HttpError) return json({ error: e.message }, e.status);
      console.error(e);
      return json({ error: 'Erro interno' }, 500);
    }
  },
};

class HttpError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

async function route(request, env) {
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, '') || '/';
  const method = request.method;

  if (path === '/health') return json({ ok: true, service: 'digit-sync' });

  // Tela no PC pela internet: the page, and the two WebSocket ends of the relay (see relay.js).
  if (method === 'GET' && path === '/pc') return new Response(remotePage, { headers: { 'Content-Type': 'text/html; charset=utf-8', 'X-Frame-Options': 'DENY', 'Referrer-Policy': 'no-referrer', 'Cache-Control': 'no-store' } });
  if (path === '/v1/relay/phone' || path === '/v1/relay/viewer') {
    if (request.headers.get('Upgrade') !== 'websocket') throw new HttpError(426, 'WebSocket esperado');
    // Browsers cannot set headers on a WebSocket: the viewer sends its session token as the second subprotocol.
    const viewer = path.endsWith('/viewer');
    let auth = request;
    if (viewer) {
      const protocols = (request.headers.get('Sec-WebSocket-Protocol') ?? '').split(',').map((s) => s.trim());
      if (protocols[0] !== 'digit' || !protocols[1]) throw new HttpError(401, 'Faça login');
      auth = new Request(request.url, { headers: { Authorization: `Bearer ${protocols[1]}` } });
    }
    const user = await authenticate(auth, env);
    const stub = env.RELAY.get(env.RELAY.idFromName(user.id));
    const forward = new Request(request.url, request);
    forward.headers.set('X-Digit-Role', viewer ? 'viewer' : 'phone');
    return stub.fetch(forward);
  }

  if (method === 'POST' && path === '/v1/auth/register') return register(request, env);
  if (method === 'POST' && path === '/v1/auth/login') return login(request, env);

  // Loja: browsing and reading are open; publishing, rating and removing need an account.
  if (method === 'GET' && path === '/v1/store') return storeList(url, env);
  const storeItem = path.match(/^\/v1\/store\/([A-Za-z0-9_-]{1,64})$/);
  if (method === 'GET' && storeItem) return storeGet(env, storeItem[1]);

  const user = await authenticate(request, env);

  if (method === 'POST' && path === '/v1/store') return storePublish(request, env, user);
  const rate = path.match(/^\/v1\/store\/([A-Za-z0-9_-]{1,64})\/rate$/);
  if (method === 'POST' && rate) return storeRate(request, env, user, rate[1]);
  if (method === 'DELETE' && storeItem) {
    const r = await env.DB.prepare('DELETE FROM store_items WHERE id = ? AND author_id = ?').bind(storeItem[1], user.id).run();
    if (!r.meta.changes) throw new HttpError(404, 'Item não encontrado ou não é seu');
    return new Response(null, { status: 204 });
  }

  if (method === 'POST' && path === '/v1/auth/logout') {
    await env.DB.prepare('DELETE FROM sessions WHERE token_hash = ?').bind(user.tokenHash).run();
    return new Response(null, { status: 204 });
  }
  if (method === 'GET' && path === '/v1/me') return json({ email: user.email });
  // Right to erasure: removes the account and everything stored for it (chats, settings, sessions).
  if (method === 'DELETE' && path === '/v1/me') {
    await env.DB.batch([
      env.DB.prepare('DELETE FROM store_ratings WHERE user_id = ?').bind(user.id),
      env.DB.prepare('DELETE FROM store_ratings WHERE item_id IN (SELECT id FROM store_items WHERE author_id = ?)').bind(user.id),
      env.DB.prepare('DELETE FROM store_items WHERE author_id = ?').bind(user.id),
      env.DB.prepare('DELETE FROM conversations WHERE user_id = ?').bind(user.id),
      env.DB.prepare('DELETE FROM settings WHERE user_id = ?').bind(user.id),
      env.DB.prepare('DELETE FROM sessions WHERE user_id = ?').bind(user.id),
      env.DB.prepare('DELETE FROM users WHERE id = ?').bind(user.id),
    ]);
    return new Response(null, { status: 204 });
  }

  if (path === '/v1/conversations' && method === 'GET') {
    const { results } = await env.DB
      .prepare('SELECT id, title, updated_at, deleted FROM conversations WHERE user_id = ? ORDER BY updated_at DESC')
      .bind(user.id)
      .all();
    return json({ items: results.map((r) => ({ id: r.id, title: r.title, updatedAt: r.updated_at, deleted: !!r.deleted })) });
  }

  const conv = path.match(/^\/v1\/conversations\/([^/]+)$/);
  if (conv) {
    let id;
    try { id = decodeURIComponent(conv[1]); } catch { throw new HttpError(400, 'id inválido'); }
    if (!ID_RE.test(id)) throw new HttpError(400, 'id inválido');
    if (method === 'GET') return getConversation(env, user, id);
    if (method === 'PUT') return putConversation(request, env, user, id);
    if (method === 'DELETE') return deleteConversation(env, user, id);
  }

  if (path === '/v1/settings') {
    if (method === 'GET') {
      const row = await env.DB.prepare('SELECT data, updated_at FROM settings WHERE user_id = ?').bind(user.id).first();
      if (!row) throw new HttpError(404, 'Sem configurações');
      return json({ data: JSON.parse(row.data), updatedAt: row.updated_at });
    }
    if (method === 'PUT') {
      const body = await readJson(request);
      if (typeof body.data !== 'object' || body.data === null) throw new HttpError(400, 'data obrigatório');
      const updatedAt = num(body.updatedAt) ?? Date.now();
      await env.DB
        .prepare(
          `INSERT INTO settings (user_id, data, updated_at) VALUES (?, ?, ?)
           ON CONFLICT(user_id) DO UPDATE SET data = excluded.data, updated_at = excluded.updated_at
           WHERE excluded.updated_at >= settings.updated_at`,
        )
        .bind(user.id, JSON.stringify(body.data), updatedAt)
        .run();
      return json({ ok: true });
    }
  }

  throw new HttpError(404, 'Rota não encontrada');
}

/* ---------------- auth ---------------- */

async function register(request, env) {
  const { email, password, inviteCode } = await credentials(request);
  // Closed by default: an account needs the invite code (wrangler secret put SIGNUP_CODE). A Worker without one
  // refuses sign-ups, unless the operator opts in to open registration with the ALLOW_OPEN_SIGNUP variable.
  if (env.SIGNUP_CODE) {
    if (!timingSafeEqual(inviteCode, String(env.SIGNUP_CODE))) throw new HttpError(403, 'Código de convite inválido');
  } else if (String(env.ALLOW_OPEN_SIGNUP) !== 'true') {
    throw new HttpError(403, 'Cadastro desativado neste servidor: o dono precisa definir SIGNUP_CODE');
  }
  if (password.length < 8) throw new HttpError(400, 'A senha precisa de pelo menos 8 caracteres');
  const exists = await env.DB.prepare('SELECT 1 FROM users WHERE email = ?').bind(email).first();
  if (exists) throw new HttpError(409, 'Este e-mail já tem conta');
  const salt = randomHex(16);
  const id = crypto.randomUUID();
  await env.DB
    .prepare('INSERT INTO users (id, email, pass_hash, salt, created_at) VALUES (?, ?, ?, ?, ?)')
    .bind(id, email, await hashPassword(password, salt), salt, Date.now())
    .run();
  return json({ token: await createSession(env, id), email }, 201);
}

async function login(request, env) {
  const { email, password } = await credentials(request);
  const row = await env.DB.prepare('SELECT id, pass_hash, salt FROM users WHERE email = ?').bind(email).first();
  // Hash even when the user is missing so response time does not reveal which e-mails exist.
  const hash = await hashPassword(password, row?.salt ?? '00');
  if (!row || !timingSafeEqual(hash, row.pass_hash)) throw new HttpError(401, 'E-mail ou senha incorretos');
  return json({ token: await createSession(env, row.id), email });
}

async function credentials(request) {
  const body = await readJson(request);
  const email = String(body.email ?? '').trim().toLowerCase();
  const password = String(body.password ?? '');
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) throw new HttpError(400, 'E-mail inválido');
  if (!password) throw new HttpError(400, 'Senha obrigatória');
  return { email, password, inviteCode: String(body.inviteCode ?? '').trim() };
}

async function createSession(env, userId) {
  const token = randomHex(32);
  const now = Date.now();
  await env.DB
    .prepare('INSERT INTO sessions (token_hash, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)')
    .bind(await sha256(token), userId, now, now + SESSION_DAYS * 86_400_000)
    .run();
  return token;
}

async function authenticate(request, env) {
  const header = request.headers.get('Authorization') ?? '';
  const token = header.startsWith('Bearer ') ? header.slice(7).trim() : '';
  if (!token) throw new HttpError(401, 'Faça login');
  const tokenHash = await sha256(token);
  const row = await env.DB
    .prepare(
      `SELECT u.id, u.email, s.expires_at FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = ?`,
    )
    .bind(tokenHash)
    .first();
  if (!row || row.expires_at < Date.now()) throw new HttpError(401, 'Sessão expirada, entre de novo');
  return { id: row.id, email: row.email, tokenHash };
}

/* ---------------- conversations ---------------- */

async function getConversation(env, user, id) {
  const row = await env.DB
    .prepare('SELECT title, updated_at, deleted, data FROM conversations WHERE user_id = ? AND id = ?')
    .bind(user.id, id)
    .first();
  if (!row || row.deleted) throw new HttpError(404, 'Conversa não encontrada');
  return json({ id, title: row.title, updatedAt: row.updated_at, data: JSON.parse(row.data) });
}

async function putConversation(request, env, user, id) {
  const body = await readJson(request);
  const updatedAt = num(body.updatedAt);
  if (updatedAt == null) throw new HttpError(400, 'updatedAt obrigatório');
  if (typeof body.data !== 'object' || body.data === null) throw new HttpError(400, 'data obrigatório');
  const title = String(body.title ?? '').slice(0, 200);
  // Last write wins: an older copy never overwrites a newer one (or a newer deletion).
  const result = await env.DB
    .prepare(
      `INSERT INTO conversations (user_id, id, title, updated_at, deleted, data) VALUES (?, ?, ?, ?, 0, ?)
       ON CONFLICT(user_id, id) DO UPDATE SET title = excluded.title, updated_at = excluded.updated_at, deleted = 0, data = excluded.data
       WHERE excluded.updated_at > conversations.updated_at`,
    )
    .bind(user.id, id, title, updatedAt, JSON.stringify(body.data))
    .run();
  return json({ ok: true, applied: result.meta.changes > 0 });
}

async function deleteConversation(env, user, id) {
  const now = Date.now();
  await env.DB
    .prepare(
      `INSERT INTO conversations (user_id, id, title, updated_at, deleted, data) VALUES (?, ?, '', ?, 1, NULL)
       ON CONFLICT(user_id, id) DO UPDATE SET deleted = 1, data = NULL, title = '', updated_at = excluded.updated_at`,
    )
    .bind(user.id, id, now)
    .run();
  return new Response(null, { status: 204 });
}

/* ---------------- loja ---------------- */

const STORE_TOOLS = new Set(['open_app', 'find_and_tap', 'tap', 'type_text', 'swipe', 'swipe_on', 'scroll', 'press_key', 'wait', 'wait_for_text', 'open_url']);

/** CPF (with check digits), card numbers (Luhn) and "senha: x"-like secrets anywhere in the text. */
export function containsSensitive(text) {
  const s = String(text ?? '');
  for (const m of s.matchAll(/(?<!\d)\d{3}[.\s]?\d{3}[.\s]?\d{3}[-\s]?\d{2}(?!\d)/g)) if (validCpf(m[0].replace(/\D/g, ''))) return true;
  for (const m of s.matchAll(/(?<!\d)(?:\d[ -]?){12,18}\d(?!\d)/g)) { const d = m[0].replace(/\D/g, ''); if (d.length >= 13 && luhn(d)) return true; }
  return /\b(senha|password|pin|cvv|cvc|token)\b\s*[:=]?\s*\S+/i.test(s);
}

function validCpf(d) {
  if (d.length !== 11 || /^(\d)\1{10}$/.test(d)) return false;
  const check = (len) => { let sum = 0; for (let i = 0; i < len; i++) sum += Number(d[i]) * (len + 1 - i); const r = (sum * 10) % 11; return r === 10 ? 0 : r; };
  return check(9) === Number(d[9]) && check(10) === Number(d[10]);
}

function luhn(d) {
  let sum = 0;
  for (let i = 0; i < d.length; i++) { let n = Number(d[d.length - 1 - i]); if (i % 2) { n *= 2; if (n > 9) n -= 9; } sum += n; }
  return sum % 10 === 0;
}

const view = (r) => ({
  id: r.id, kind: r.kind, name: r.name, description: r.description, apps: JSON.parse(r.apps), asks: JSON.parse(r.asks),
  author: r.author_name, createdAt: r.created_at, downloads: r.downloads,
  rating: r.rating_count ? Math.round((r.rating_sum / r.rating_count) * 10) / 10 : null, ratings: r.rating_count,
});

async function storeList(url, env) {
  const kind = url.searchParams.get('kind');
  const q = (url.searchParams.get('q') ?? '').trim().toLowerCase().slice(0, 60);
  const where = []; const args = [];
  if (kind === 'skill' || kind === 'shortcut') { where.push('kind = ?'); args.push(kind); }
  if (q) { where.push('(lower(name) LIKE ? OR lower(description) LIKE ?)'); args.push(`%${q}%`, `%${q}%`); }
  const sql = `SELECT * FROM store_items ${where.length ? 'WHERE ' + where.join(' AND ') : ''}
    ORDER BY (CASE WHEN rating_count > 0 THEN rating_sum * 1.0 / rating_count ELSE 0 END) DESC, downloads DESC, created_at DESC LIMIT 60`;
  const { results } = await env.DB.prepare(sql).bind(...args).all();
  return json({ items: results.map(view) });
}

async function storeGet(env, id) {
  const r = await env.DB.prepare('SELECT * FROM store_items WHERE id = ?').bind(id).first();
  if (!r) throw new HttpError(404, 'Item não encontrado');
  await env.DB.prepare('UPDATE store_items SET downloads = downloads + 1 WHERE id = ?').bind(id).run();
  return json({ ...view(r), body: JSON.parse(r.body) });
}

async function storePublish(request, env, user) {
  const b = await readJson(request);
  const kind = b.kind;
  if (kind !== 'skill' && kind !== 'shortcut') throw new HttpError(400, 'Tipo inválido');
  const name = String(b.name ?? '').trim().slice(0, 60);
  const description = String(b.description ?? '').trim().slice(0, 400);
  if (!name || !description) throw new HttpError(400, 'Nome e descrição são obrigatórios');
  let body;
  if (kind === 'skill') {
    const text = String(b.body?.text ?? '').slice(0, 40_000);
    if (!text.trim()) throw new HttpError(400, 'A skill está vazia');
    body = { text };
  } else {
    const steps = Array.isArray(b.body?.steps) ? b.body.steps.slice(0, 60) : [];
    if (!steps.length) throw new HttpError(400, 'O atalho não tem passos');
    for (const s of steps) if (!STORE_TOOLS.has(s?.tool) || typeof s.args !== 'object') throw new HttpError(400, `Passo não permitido na loja: ${s?.tool}`);
    body = { steps, app: String(b.body?.app ?? '').slice(0, 60) };
  }
  if (containsSensitive(JSON.stringify(body)) || containsSensitive(name + ' ' + description)) {
    throw new HttpError(422, 'Tem CPF, cartão ou senha no conteúdo. Tire antes de publicar.');
  }
  const apps = (Array.isArray(b.apps) ? b.apps : []).map((a) => String(a).slice(0, 40)).slice(0, 10);
  const asks = (Array.isArray(b.asks) ? b.asks : []).map((a) => String(a).slice(0, 80)).slice(0, 12);
  const id = crypto.randomUUID().replace(/-/g, '').slice(0, 16);
  await env.DB.prepare(
    `INSERT INTO store_items (id, kind, name, description, apps, asks, body, author_id, author_name, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
  ).bind(id, kind, name, description, JSON.stringify(apps), JSON.stringify(asks), JSON.stringify(body), user.id, user.email.split('@')[0], Date.now()).run();
  return json({ id }, 201);
}

async function storeRate(request, env, user, id) {
  const stars = Math.round(Number((await readJson(request)).stars));
  if (!(stars >= 1 && stars <= 5)) throw new HttpError(400, 'Nota de 1 a 5');
  const item = await env.DB.prepare('SELECT author_id FROM store_items WHERE id = ?').bind(id).first();
  if (!item) throw new HttpError(404, 'Item não encontrado');
  if (item.author_id === user.id) throw new HttpError(403, 'Não dá para avaliar o que você publicou');
  const old = await env.DB.prepare('SELECT stars FROM store_ratings WHERE item_id = ? AND user_id = ?').bind(id, user.id).first();
  await env.DB.batch([
    env.DB.prepare(`INSERT INTO store_ratings (item_id, user_id, stars) VALUES (?, ?, ?)
      ON CONFLICT(item_id, user_id) DO UPDATE SET stars = excluded.stars`).bind(id, user.id, stars),
    env.DB.prepare('UPDATE store_items SET rating_sum = rating_sum + ? - ?, rating_count = rating_count + ? WHERE id = ?')
      .bind(stars, old?.stars ?? 0, old ? 0 : 1, id),
  ]);
  return json({ ok: true });
}

/* ---------------- helpers ---------------- */

async function readJson(request) {
  const length = Number(request.headers.get('Content-Length') ?? 0);
  if (length > MAX_BODY) throw new HttpError(413, 'Conversa grande demais para sincronizar');
  const text = await request.text();
  if (text.length > MAX_BODY) throw new HttpError(413, 'Conversa grande demais para sincronizar');
  let body;
  try {
    body = JSON.parse(text || '{}');
  } catch {
    throw new HttpError(400, 'JSON inválido');
  }
  // `null`, numbers, strings and arrays parse fine but every route reads fields from an object.
  if (typeof body !== 'object' || body === null || Array.isArray(body)) throw new HttpError(400, 'JSON inválido');
  return body;
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: { 'Content-Type': 'application/json; charset=utf-8' } });
}

function num(v) {
  const n = Number(v);
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : null;
}

function randomHex(bytes) {
  return toHex(crypto.getRandomValues(new Uint8Array(bytes)));
}

function toHex(buffer) {
  return [...new Uint8Array(buffer)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

async function sha256(text) {
  return toHex(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)));
}

async function hashPassword(password, saltHex) {
  const key = await crypto.subtle.importKey('raw', new TextEncoder().encode(password), 'PBKDF2', false, ['deriveBits']);
  const salt = new Uint8Array(saltHex.match(/../g).map((h) => parseInt(h, 16)));
  const bits = await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: PBKDF2_ITERATIONS }, key, 256);
  return toHex(bits);
}

function timingSafeEqual(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}
