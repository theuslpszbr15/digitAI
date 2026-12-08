// Scripted OpenAI-compatible server for testing Digit's agent loop on a real phone without a real model.
//   node tools/mock-llm.mjs [port]      then:  adb reverse tcp:8799 tcp:8799
// In Digit: provider "Personalizado", URL http://127.0.0.1:8799/v1, any model, no key.
// The first user message picks the scenario by keyword; each request returns the next step.
import http from 'node:http';

const port = Number(process.argv[2] ?? 8799);

const call = (name, args) => ({ id: `call_${Math.random().toString(36).slice(2, 8)}`, type: 'function', function: { name, arguments: JSON.stringify(args) } });

const scenarios = {
  config: [
    { tools: [call('todo', { action: 'add', text: 'Abrir as Configurações' }), call('todo', { action: 'add', text: 'Ler a versão do Android' })] },
    { tools: [call('open_settings', { page: 'settings' })] },
    { tools: [call('read_screen', {})] },
    { tools: [call('find_and_tap', { text: 'Sobre o telefone' })] },
    { tools: [call('wait', { seconds: 1 }), call('read_screen', {})] },
    { text: 'Abri as Configurações e entrei em **Sobre o telefone**. Veja os detalhes do aparelho na tela.' },
  ],
  web: [
    { tools: [call('web_search', { query: 'preço do dólar hoje', limit: 3 })] },
    { tools: [call('browser_open', { url: 'https://example.com' })] },
    { tools: [call('device_info', {})] },
    { text: 'Pesquisei na web, abri o **example.com** no navegador interno e li as informações do aparelho.' },
  ],
  pergunta: [
    { tools: [call('ask_user', { question: 'Qual conversa devo abrir?', options: ['Maria', 'João'] })] },
    { text: 'Certo, anotei a sua escolha.' },
  ],
  memoria: [
    { tools: [call('memory_save', { text: 'O usuário prefere respostas curtas' })] },
    { text: 'Guardei isso na memória.' },
  ],
  lanterna: [
    { tools: [call('flashlight', { on: true }), call('wait', { seconds: 2 }), call('flashlight', { on: false })] },
    { text: 'Liguei e desliguei a lanterna.' },
  ],
  fechar: [
    { tools: [call('open_app', { app: 'Calculadora' })] },
    { tools: [call('press_key', { key: 'home' })] },
    { tools: [call('close_app', { app: 'Calculadora' })] },
    { tools: [call('close_app', { app: 'Configurações' })] },
    { tools: [call('read_screen', {})] },
    { text: 'Fechei a Calculadora e as Configurações.' },
  ],
  limpar: [
    { tools: [call('press_key', { key: 'recents' })] },
    { tools: [call('read_screen', {})] },
    { tools: [call('close_all_apps', {})] },
    { tools: [call('read_screen', {})] },
    { text: 'Limpei os recentes.' },
  ],
  longo: Array.from({ length: 6 }, () => ({ tools: [call('device_info', {})] })).concat([{ text: 'Terminei os 6 passos.' }]),
  lento: [{ delay: 25000, text: 'Resposta lenta de teste.' }],
  erro503: [{ status: 503, body: { error: { message: 'This model is currently experiencing high demand.' } } }],
  enorme: Array.from({ length: 6 }, () => ({ tools: [call('list_apps', {})] })).concat([{ text: 'Terminei de listar os apps seis vezes.' }]),
  // Sandbox form scenario. Fake "Cadastro" screen: [0] title, [1] Nome, [2] E-mail, [3] CPF, [4] Enviar.
  cadastro: [
    { tools: [call('open_app', { app: 'Formulário' })] },
    { tools: [call('read_screen', {})] },
    { tools: [call('type_text', { text: 'Matheus Silva', index: 1 })] },
    { tools: [call('type_text', { text: 'matheus@exemplo.com', index: 2 })] },
    { tools: [call('type_text', { text: '123.456.789-09', index: 3 })] },
    { tools: [call('read_screen', {})] },
    { tools: [call('tap_element', { index: 4 })] },
    { text: 'Cadastro enviado.' },
  ],
  // Taps the "Enviar" button of Digit's own composer: a send/submit control, so the app itself must ask for approval.
  formulario: [
    { tools: [call('find_and_tap', { text: 'Enviar' })] },
    { text: 'Toquei em Enviar.' },
  ],
  terminal: [
    { tools: [call('shell', { command: 'echo oi' })] },
    { text: 'Rodei o comando.' },
  ],
  linux: [
    { tools: [call('linux', { command: 'apk add --no-cache python3 >/dev/null 2>&1; python3 -c "print(6*7)"; echo "workspace:"; ls /workspace | head -3', timeout_seconds: 240 })] },
    { text: 'Rodei no Linux embutido.' },
  ],
  // Floating bubble: approval and question answered from the bubble over another app; the last tap looks for the
  // bubble's own "Parar" button and must NOT find it (the agent cannot see Digit's overlay).
  bolha: [
    { tools: [call('open_settings', { page: 'settings' })] },
    { tools: [call('wait', { seconds: 2 })] },
    { tools: [call('shell', { command: 'echo oi' })] },
    { tools: [call('ask_user', { question: 'Continuo?', options: ['Sim', 'Não'] })] },
    { tools: [call('wait', { seconds: 6 })] },
    { tools: [call('find_and_tap', { text: 'Parar' })] },
    { text: 'Fim do teste da bolha.' },
  ],
  // Bubble end state: works in Settings, then keeps reading the screen until the token limit stops it.
  limite: [{ tools: [call('open_settings', { page: 'settings' })] }].concat(Array.from({ length: 12 }, () => ({ tools: [call('type_text', { text: 'teste da bolha', index: 0 }), call('read_screen', {})] }))).concat([{ text: 'Terminei.' }]),
  default: [{ text: 'Oi. Sou o modelo de teste. Palavras que entendo: config, web, pergunta, memoria, lanterna, longo, lento, erro503, bolha.' }],
};

function pick(messages) {
  const firstUser = messages.find((m) => m.role === 'user');
  const text = typeof firstUser?.content === 'string' ? firstUser.content : (firstUser?.content ?? []).map((p) => p.text ?? '').join(' ');
  const key = text.toLowerCase().includes('agendar') ? 'agendar' : Object.keys(scenarios).find((k) => k !== 'default' && text.toLowerCase().includes(k));
  if (key === 'agendar') {
    // Schedules a one-off task two minutes from now, so the alarm path can be watched end to end.
    const when = new Date(Date.now() + 2 * 60_000);
    const hhmm = `${String(when.getHours()).padStart(2, '0')}:${String(when.getMinutes()).padStart(2, '0')}`;
    return {
      key,
      steps: [
        { tools: [call('schedule_task', { action: 'create', title: 'Teste agendado', prompt: 'memoria guarde que a tarefa agendada rodou', repeat: 'once', time: hhmm })] },
        { text: `Agendei para ${hhmm}.` },
      ],
    };
  }
  return { key: key ?? 'default', steps: scenarios[key ?? 'default'] };
}

const server = http.createServer(async (req, res) => {
  if (req.method === 'GET' && req.url.endsWith('/models')) {
    res.setHeader('Content-Type', 'application/json');
    return res.end(JSON.stringify({ data: [{ id: 'mock-fast' }, { id: 'mock-slow' }] }));
  }
  if (req.method !== 'POST' || !req.url.endsWith('/chat/completions')) { res.statusCode = 404; return res.end('{}'); }
  let body = '';
  for await (const chunk of req) body += chunk;
  const payload = JSON.parse(body);
  // Model names select a behaviour, so primary/fallback logic can be tested with one server.
  if (payload.model === 'mock-down') {
    console.log(`[${new Date().toLocaleTimeString()}] mock-down -> 503`);
    res.statusCode = 503; res.setHeader('Content-Type', 'application/json');
    return res.end(JSON.stringify({ error: { message: 'down' } }));
  }
  if (payload.model === 'mock-stall') {
    console.log(`[${new Date().toLocaleTimeString()}] mock-stall -> sem resposta`);
    return; // never answers; the client's watchdog has to give up
  }
  if (payload.model === 'mock-think') {
    // Behaves like a DeepSeek thinking model: the reasoning must come back on every assistant message.
    console.log(`[${new Date().toLocaleTimeString()}] mock-think campos: thinking=${JSON.stringify(payload.thinking)} effort=${payload.reasoning_effort} max_tokens=${payload.max_tokens} sysrole=${payload.messages[0]?.role} extra=${JSON.stringify(req.headers['x-teste'] ?? null)}`);
    const missing = payload.messages.some((m) => m.role === 'assistant' && !('reasoning_content' in m));
    if (missing) {
      res.statusCode = 400; res.setHeader('Content-Type', 'application/json');
      return res.end(JSON.stringify({ error: { message: 'The reasoning_content in the thinking mode must be passed back to the API.' } }));
    }
    payload.__think = true;
  }
  if (payload.model === 'mock-strict') {
    // Like Gemma/Llama templates on NIM/vLLM: no `tool` role, no tool_calls in history, roles must alternate.
    const bad = payload.messages.some((m) => m.role === 'tool' || m.tool_calls);
    console.log(`[${new Date().toLocaleTimeString()}] mock-strict ${bad ? '-> 400 (papel tool)' : 'ok (historico em texto)'}`);
    if (bad) {
      res.statusCode = 400; res.setHeader('Content-Type', 'application/json');
      return res.end(JSON.stringify({ error: { message: 'Conversation roles must alternate user/assistant/user/assistant/...' } }));
    }
  }
  if (String(payload.messages[0]?.content).includes('Você resume conversas')) {
    console.log(`[${new Date().toLocaleTimeString()}] resumo pedido`);
    res.setHeader('Content-Type', 'application/json');
    return res.end(JSON.stringify({ choices: [{ message: { role: 'assistant', content: 'O usuário pediu para listar os apps várias vezes.' }, finish_reason: 'stop' }] }));
  }
  const picked = pick(payload.messages);
  const { key } = picked;
  // mock-erra: same scenario, but a careless model types an invalid e-mail (used to compare models in the sandbox).
  const steps = payload.model === 'mock-erra' && key === 'cadastro'
    ? picked.steps.map((s) => (s.tools?.[0]?.function?.arguments?.includes('matheus@exemplo.com') ? { tools: [call('type_text', { text: 'matheus@', index: 2 })] } : s))
    : picked.steps;
  // Each tool round adds one assistant tool_calls message (or, for flattened history, one "[ferramenta ...]" message).
  const round = payload.messages.filter((m) => m.role === 'assistant' && (m.tool_calls?.length || String(m.content).includes('[ferramenta '))).length;
  const step = steps[Math.min(round, steps.length - 1)];
  const images = payload.messages.reduce((n, m) => n + (Array.isArray(m.content) ? m.content.filter((p) => p.type === 'image_url').length : 0), 0);
  console.log(`[${new Date().toLocaleTimeString()}] ${key} passo ${round} stream=${!!payload.stream} msgs=${payload.messages.length} imagens=${images}`);

  if (step.delay) await new Promise((r) => setTimeout(r, step.delay));
  if (step.status) { res.statusCode = step.status; res.setHeader('Content-Type', 'application/json'); return res.end(JSON.stringify(step.body)); }

  const message = { role: 'assistant', content: step.text ?? null, ...(payload.__think ? { reasoning_content: 'pensei um pouco' } : {}), ...(step.tools ? { tool_calls: step.tools } : {}) };
  if (!payload.stream) {
    res.setHeader('Content-Type', 'application/json');
    return res.end(JSON.stringify({ choices: [{ message, finish_reason: step.tools ? 'tool_calls' : 'stop' }] }));
  }
  res.setHeader('Content-Type', 'text/event-stream');
  const send = (delta, finish = null) => res.write(`data: ${JSON.stringify({ choices: [{ index: 0, delta, finish_reason: finish }] })}\n\n`);
  if (payload.__think) { send({ reasoning_content: 'pensei ' }); send({ reasoning_content: 'um pouco' }); }
  if (step.text) {
    send({ role: 'assistant', content: '' });
    for (const word of step.text.split(/(?<= )/)) { send({ content: word }); await new Promise((r) => setTimeout(r, 60)); }
  }
  step.tools?.forEach((t, i) => {
    // Arguments arrive split across chunks, like real providers do.
    const args = t.function.arguments;
    const half = Math.ceil(args.length / 2);
    send({ tool_calls: [{ index: i, id: t.id, type: 'function', function: { name: t.function.name, arguments: '' } }] });
    send({ tool_calls: [{ index: i, function: { arguments: args.slice(0, half) } }] });
    send({ tool_calls: [{ index: i, function: { arguments: args.slice(half) } }] });
  });
  send({}, step.tools ? 'tool_calls' : 'stop');
  res.write('data: [DONE]\n\n');
  res.end();
});

server.listen(port, '127.0.0.1', () => console.log(`mock LLM em http://127.0.0.1:${port}/v1`));
