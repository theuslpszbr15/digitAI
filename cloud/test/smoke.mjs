// End-to-end check against a running worker: `npm run dev` in one terminal, then `npm test`.
// BASE defaults to the local dev server.
import assert from 'node:assert/strict';

const BASE = process.env.BASE ?? 'http://127.0.0.1:8787';
const email = `teste+${Date.now()}@digit.dev`;

async function api(method, path, body, token) {
  const res = await fetch(BASE + path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  return { status: res.status, body: text ? JSON.parse(text) : null };
}

const health = await api('GET', '/health');
assert.equal(health.status, 200);

// `npm run dev:closed` + `npm run test:closed`: a Worker without SIGNUP_CODE must refuse every sign-up.
if (process.argv.includes('--closed')) {
  const closed = await api('POST', '/v1/auth/register', { email, password: 'senha-forte-123' });
  assert.equal(closed.status, 403);
  console.log('digit-sync: cadastro fechado sem SIGNUP_CODE, como esperado');
  process.exit(0);
}

assert.equal((await api('POST', '/v1/auth/register', { email, password: 'curta' })).status, 400);
const reg = await api('POST', '/v1/auth/register', { email, password: 'senha-forte-123' });
assert.equal(reg.status, 201);
assert.equal((await api('POST', '/v1/auth/register', { email, password: 'senha-forte-123' })).status, 409);
assert.equal((await api('POST', '/v1/auth/login', { email, password: 'errada-1234' })).status, 401);
const { token } = (await api('POST', '/v1/auth/login', { email: email.toUpperCase(), password: 'senha-forte-123' })).body;
assert.ok(token);
assert.equal((await api('GET', '/v1/conversations')).status, 401);

const data = { id: 'c1', title: 'Abrir YouTube', items: [{ type: 'user', id: 1, text: 'abra o youtube' }] };
assert.equal((await api('PUT', '/v1/conversations/c1', { title: 'Abrir YouTube', updatedAt: 2000, data }, token)).body.applied, true);
// An older write must not overwrite the newer copy.
assert.equal((await api('PUT', '/v1/conversations/c1', { title: 'velho', updatedAt: 1000, data }, token)).body.applied, false);
const got = await api('GET', '/v1/conversations/c1', null, token);
assert.equal(got.body.title, 'Abrir YouTube');
assert.deepEqual(got.body.data, data);

assert.equal((await api('DELETE', '/v1/conversations/c1', null, token)).status, 204);
const list = (await api('GET', '/v1/conversations', null, token)).body.items;
assert.equal(list[0].deleted, true);
assert.equal((await api('GET', '/v1/conversations/c1', null, token)).status, 404);

assert.equal((await api('GET', '/v1/settings', null, token)).status, 404);
await api('PUT', '/v1/settings', { data: { theme: 'claro' }, updatedAt: 5 }, token);
assert.equal((await api('GET', '/v1/settings', null, token)).body.data.theme, 'claro');

assert.equal((await api('GET', '/v1/conversations/..%2Fx', null, token)).status, 400);
// Malformed input is the caller's fault (400), never an internal error (500).
assert.equal((await api('GET', '/v1/conversations/%E0%A4%A', null, token)).status, 400);
for (const raw of ['null', '42', '"x"', '[]', '{bad']) {
  assert.equal((await fetch(BASE + '/v1/auth/login', { method: 'POST', body: raw })).status, 400, `login com corpo ${raw}`);
  assert.equal((await fetch(BASE + '/v1/settings', { method: 'PUT', body: raw, headers: { Authorization: `Bearer ${token}` } })).status, 400, `settings com corpo ${raw}`);
}

// Loja: anyone can browse; publishing needs an account and never accepts CPF, cards or passwords.
const skill = { kind: 'skill', name: `Alight ${Date.now()}`, description: 'Editar projetos no Alight Motion', apps: ['Alight Motion'], asks: ['load_skill'], body: { text: '# Passos\nAbra Projetos.' } };
assert.equal((await api('POST', '/v1/store', skill)).status, 401);
assert.equal((await api('POST', '/v1/store', { ...skill, body: { text: 'minha senha: 1234' } }, token)).status, 422);
assert.equal((await api('POST', '/v1/store', { kind: 'shortcut', name: 'x', description: 'y', body: { steps: [{ tool: 'shell', args: {} }] } }, token)).status, 400);
const cpfShortcut = { kind: 'shortcut', name: 'Cadastro', description: 'preenche', body: { steps: [{ tool: 'type_text', args: { text: '529.982.247-25' } }] } };
assert.equal((await api('POST', '/v1/store', cpfShortcut, token)).status, 422);
const published = await api('POST', '/v1/store', skill, token);
assert.equal(published.status, 201);
const listed = (await api('GET', '/v1/store?kind=skill&q=alight')).body.items;
assert.ok(listed.some((i) => i.id === published.body.id));
const item = (await api('GET', `/v1/store/${published.body.id}`)).body;
assert.equal(item.body.text, '# Passos\nAbra Projetos.');
assert.equal((await api('POST', `/v1/store/${published.body.id}/rate`, { stars: 5 }, token)).status, 403); // own item
const rater = `rater+${Date.now()}@digit.dev`;
const raterToken = (await api('POST', '/v1/auth/register', { email: rater, password: 'senha-forte-123' })).body.token;
assert.equal((await api('POST', `/v1/store/${published.body.id}/rate`, { stars: 4 }, raterToken)).status, 200);
assert.equal((await api('POST', `/v1/store/${published.body.id}/rate`, { stars: 2 }, raterToken)).status, 200); // changes the vote
const rated = (await api('GET', '/v1/store?kind=skill&q=alight')).body.items.find((i) => i.id === published.body.id);
assert.equal(rated.rating, 2);
assert.equal(rated.ratings, 1);
assert.equal((await api('DELETE', `/v1/store/${published.body.id}`, null, raterToken)).status, 404); // not the author
assert.equal((await api('DELETE', `/v1/store/${published.body.id}`, null, token)).status, 204);
await api('DELETE', '/v1/me', null, raterToken);
assert.equal((await api('POST', '/v1/auth/logout', null, token)).status, 204);
assert.equal((await api('GET', '/v1/me', null, token)).status, 401);

// Erasing the account removes the user and everything stored for it.
const again = (await api('POST', '/v1/auth/login', { email, password: 'senha-forte-123' })).body.token;
assert.equal((await api('DELETE', '/v1/me', null, again)).status, 204);
assert.equal((await api('GET', '/v1/me', null, again)).status, 401);
assert.equal((await api('POST', '/v1/auth/login', { email, password: 'senha-forte-123' })).status, 401);

console.log('digit-sync: todos os testes passaram');
