/**
 * Tela no PC pela internet: one relay per account. The phone keeps a WebSocket open while "Fora de casa" is on; a
 * browser that logged in with the same account connects as a viewer and sees nothing until the phone says Permitir.
 * Frames (binary) and the run state go phone → approved viewers; taps, keys and requests go viewer → phone.
 */
export class Relay {
  constructor(state) {
    this.state = state;
  }

  async fetch(request) {
    const role = request.headers.get('X-Digit-Role');
    if (request.headers.get('Upgrade') !== 'websocket') return new Response('WebSocket esperado', { status: 426 });
    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    if (role === 'phone') {
      // A new phone connection replaces the old one (the app reconnects after Wi-Fi changes).
      for (const ws of this.state.getWebSockets('phone')) try { ws.close(4000, 'substituído'); } catch { /* gone */ }
      this.state.acceptWebSocket(server, ['phone']);
      server.serializeAttachment({ role: 'phone' });
      // Viewers waiting from before the phone came back are announced again.
      for (const v of this.state.getWebSockets('viewer')) {
        const a = v.deserializeAttachment();
        this.send(server, { t: 'hello', id: a.id, ip: a.ip, agent: a.agent, approved: !!a.approved });
      }
      this.viewerCount();
    } else {
      const id = crypto.randomUUID().slice(0, 8);
      const ip = request.headers.get('CF-Connecting-IP') ?? '';
      const agent = (request.headers.get('User-Agent') ?? '').slice(0, 120);
      this.state.acceptWebSocket(server, ['viewer', `v:${id}`]);
      server.serializeAttachment({ role: 'viewer', id, ip, agent, approved: false });
      const phone = this.phone();
      if (phone) {
        this.send(server, { t: 'waiting' });
        this.send(phone, { t: 'hello', id, ip, agent });
      } else this.send(server, { t: 'offline' });
    }
    const headers = role === 'phone' ? {} : { 'Sec-WebSocket-Protocol': 'digit' };
    return new Response(null, { status: 101, webSocket: client, headers });
  }

  phone() { return this.state.getWebSockets('phone')[0]; }
  approved(except) { return this.state.getWebSockets('viewer').filter((v) => v !== except && v.deserializeAttachment().approved); }
  send(ws, obj) { try { ws.send(JSON.stringify(obj)); } catch { /* closed */ } }
  viewerCount(except) { const p = this.phone(); if (p) this.send(p, { t: 'viewers', n: this.approved(except).length }); }

  async webSocketMessage(ws, message) {
    const me = ws.deserializeAttachment();
    if (me.role === 'phone') {
      // Binary = a JPEG frame; text = state or a decision about a viewer.
      if (typeof message !== 'string') { for (const v of this.approved()) try { v.send(message); } catch { /* closed */ } return; }
      let m; try { m = JSON.parse(message); } catch { return; }
      if (m.t === 'decide') {
        const v = this.state.getWebSockets(`v:${m.id}`)[0];
        if (!v) return;
        if (m.allow) {
          v.serializeAttachment({ ...v.deserializeAttachment(), approved: true });
          this.send(v, { t: 'approved' });
        } else { this.send(v, { t: 'denied' }); try { v.close(4003, 'negado'); } catch { /* closed */ } }
        this.viewerCount();
      } else if (m.t === 'state' || m.t === 'result') {
        for (const v of this.approved()) this.send(v, m);
      } else if (m.t === 'stopall') {
        for (const v of this.state.getWebSockets('viewer')) try { v.close(4001, 'o celular parou de espelhar'); } catch { /* closed */ }
      }
      return;
    }
    // From a viewer: only approved ones reach the phone, and only these message kinds.
    if (!me.approved || typeof message !== 'string' || message.length > 8000) return;
    let m; try { m = JSON.parse(message); } catch { return; }
    if (!['input', 'ask'].includes(m.t)) return;
    const phone = this.phone();
    if (phone) this.send(phone, { ...m, from: me.id });
    else this.send(ws, { t: 'offline' });
  }

  async webSocketClose(ws, code, reason) {
    // Finish the close handshake on this side too (production waits for it before the socket is gone).
    try { ws.close(code === 1005 ? 1000 : code, reason); } catch { /* already closed */ }
    const me = ws.deserializeAttachment();
    if (me.role === 'phone') { for (const v of this.state.getWebSockets('viewer')) this.send(v, { t: 'offline' }); return; }
    const phone = this.phone();
    if (phone) this.send(phone, { t: 'bye', id: me.id });
    this.viewerCount(ws);
  }

  async webSocketError(ws) { return this.webSocketClose(ws, 1011, 'erro'); }
}
