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
assert.equal((await api('POST', '/v1/auth/logout', null, token)).status, 204);
assert.equal((await api('GET', '/v1/me', null, token)).status, 401);

// Erasing the account removes the user and everything stored for it.
const again = (await api('POST', '/v1/auth/login', { email, password: 'senha-forte-123' })).body.token;
assert.equal((await api('DELETE', '/v1/me', null, again)).status, 204);
assert.equal((await api('GET', '/v1/me', null, again)).status, 401);
assert.equal((await api('POST', '/v1/auth/login', { email, password: 'senha-forte-123' })).status, 401);

console.log('digit-sync: todos os testes passaram');
