// Relay check against `npm run dev` (port 8787): a phone and a browser of the same account meet in the relay, the
// browser sees nothing before the phone approves, frames and state reach only approved viewers, and the phone receives
// taps and requests. Run: node test/relay.mjs
const base = process.env.DIGIT_SYNC_URL ?? 'http://127.0.0.1:8787';
const wsBase = base.replace(/^http/, 'ws');
const email = `relay-${Date.now()}@example.com`;
const password = 'senha-forte-123';
let token = null;

const post = async (path, body, token) => {
  const r = await fetch(base + path, { method: 'POST', headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: JSON.stringify(body) });
  return { status: r.status, json: await r.json().catch(() => null) };
};
const fail = async (m) => {
  console.error('FALHOU: ' + m);
  // Leave nothing behind on a real server.
  if (typeof token !== 'undefined' && token) await fetch(base + '/v1/me', { method: 'DELETE', headers: { Authorization: `Bearer ${token}` } }).catch(() => {});
  process.exit(1);
};
const ok = async (c, m) => { if (!c) await fail(m); console.log('ok  ' + m); };

function socket(url, opts) {
  const ws = new WebSocket(url, opts);
  ws.binaryType = 'arraybuffer';
  const inbox = [];
  const waiters = [];
  ws.onmessage = (e) => {
    const m = typeof e.data === 'string' ? JSON.parse(e.data) : { binary: e.data.byteLength };
    const w = waiters.findIndex((x) => x.match(m));
    if (w >= 0) waiters.splice(w, 1)[0].resolve(m); else inbox.push(m);
  };
  const next = (match = () => true, ms = 4000) => {
    const i = inbox.findIndex(match);
    if (i >= 0) return Promise.resolve(inbox.splice(i, 1)[0]);
    return new Promise((resolve, reject) => { waiters.push({ match, resolve }); setTimeout(() => reject(new Error('tempo esgotado')), ms); });
  };
  const opened = new Promise((resolve, reject) => { ws.onopen = resolve; ws.onerror = () => reject(new Error('não abriu')); ws.onclose = (e) => reject(new Error('fechou ' + e.code)); });
  return { ws, next, opened, inbox };
}

const reg = await post('/v1/auth/register', { email, password, inviteCode: process.env.DIGIT_INVITE ?? '' });
ok(reg.status === 200 || reg.status === 201, 'conta criada');
token = reg.json.token;

const bad = socket(`${wsBase}/v1/relay/viewer`, ['digit', 'token-falso']);
ok(await bad.opened.then(() => false, () => true), 'navegador com token falso é recusado');

const early = socket(`${wsBase}/v1/relay/viewer`, ['digit', token]);
await early.opened;
ok((await early.next()).t === 'offline', 'sem celular conectado, o navegador recebe "offline"');
early.ws.close();

const phone = socket(`${wsBase}/v1/relay/phone`, { headers: { Authorization: `Bearer ${token}` } });
await phone.opened;
ok(true, 'celular conectou');

const viewer = socket(`${wsBase}/v1/relay/viewer`, ['digit', token]);
await viewer.opened;
ok((await viewer.next((m) => m.t === 'waiting')).t === 'waiting', 'navegador espera o Permitir');
const hello = await phone.next((m) => m.t === 'hello');
ok(!!hello.id, 'celular recebe o pedido de um navegador');

viewer.ws.send(JSON.stringify({ t: 'input', input: { type: 'tap', x: 0.5, y: 0.5 } }));
phone.ws.send(new Uint8Array([1, 2, 3]));
await new Promise((r) => setTimeout(r, 400));
ok(!phone.inbox.some((m) => m.t === 'input'), 'toque de navegador não aprovado não chega ao celular');
ok(!viewer.inbox.some((m) => m.binary), 'navegador não aprovado não recebe a tela');

phone.ws.send(JSON.stringify({ t: 'decide', id: hello.id, allow: true }));
ok((await viewer.next((m) => m.t === 'approved')).t === 'approved', 'Permitir libera o navegador');
ok((await phone.next((m) => m.t === 'viewers' && m.n === 1)).n === 1, 'celular sabe que 1 navegador está vendo');

phone.ws.send(new Uint8Array(5000));
ok((await viewer.next((m) => m.binary)).binary === 5000, 'quadro da tela chega ao navegador');
phone.ws.send(JSON.stringify({ t: 'state', running: true, items: [] }));
ok((await viewer.next((m) => m.t === 'state')).running === true, 'estado do agente chega ao navegador');

viewer.ws.send(JSON.stringify({ t: 'input', input: { type: 'key', key: 'home' } }));
const input = await phone.next((m) => m.t === 'input');
ok(input.input.key === 'home' && input.from === hello.id, 'toque do navegador aprovado chega ao celular');
viewer.ws.send(JSON.stringify({ t: 'ask', text: 'abre o spotify' }));
ok((await phone.next((m) => m.t === 'ask')).text === 'abre o spotify', 'pedido digitado no navegador chega ao celular');
viewer.ws.send(JSON.stringify({ t: 'decide', id: hello.id, allow: true }));
await new Promise((r) => setTimeout(r, 300));
ok(!phone.inbox.some((m) => m.t === 'decide'), 'navegador não consegue se aprovar sozinho');

const second = socket(`${wsBase}/v1/relay/viewer`, ['digit', token]);
await second.opened;
const hello2 = await phone.next((m) => m.t === 'hello');
phone.ws.send(JSON.stringify({ t: 'decide', id: hello2.id, allow: false }));
ok((await second.next((m) => m.t === 'denied')).t === 'denied', 'Negar fecha o segundo navegador');

viewer.ws.close();
ok((await phone.next((m) => m.t === 'bye', 15000)).id === hello.id, 'celular fica sabendo quando o navegador sai');

await fetch(base + '/v1/me', { method: 'DELETE', headers: { Authorization: `Bearer ${token}` } });
phone.ws.close();
console.log('Relay ok');
process.exit(0);
