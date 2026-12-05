// Persona bots: simulated people who use the Digit UI (browser mock) the way real users would,
// with human pacing, typos and touch input. Each step is checked and screenshotted; the run
// ends with a Markdown report of what worked, what broke and what felt off.
//
//   npm run personas                 # all personas
//   npm run personas -- cida rafa    # only some
//   CHROME_PATH=... npm run personas # custom Chrome/Edge executable

import { chromium } from 'playwright-core';
import { createServer } from 'vite';
import { existsSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const outDir = process.env.PERSONA_OUT ?? join(here, 'output');
const only = process.argv.slice(2).map((s) => s.toLowerCase());

/* ---------------- browser discovery ---------------- */

function findChrome() {
  const candidates = [
    process.env.CHROME_PATH,
    'C:/Program Files/Google/Chrome/Application/chrome.exe',
    'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
    'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
    'C:/Program Files/Microsoft/Edge/Application/msedge.exe',
    '/usr/bin/google-chrome',
    '/usr/bin/chromium',
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  ].filter(Boolean);
  const found = candidates.find((p) => existsSync(p));
  if (!found) throw new Error('Chrome/Edge não encontrado. Defina CHROME_PATH.');
  return found;
}

/* ---------------- human behaviour ---------------- */

// Seeded RNG so runs are reproducible but still feel irregular.
function rng(seed) {
  let s = seed >>> 0;
  return () => ((s = (s * 1664525 + 1013904223) >>> 0) / 2 ** 32);
}

class Human {
  constructor(page, persona, report) {
    this.page = page;
    this.p = persona;
    this.report = report;
    this.rand = rng(persona.seed);
    this.shot = 0;
  }

  between(min, max) { return Math.round(min + (max - min) * this.rand()); }

  async think(min = this.p.pace[0], max = this.p.pace[1]) { await this.page.waitForTimeout(this.between(min, max)); }

  say(text) { this.report.thoughts.push(text); console.log(`   💬 ${this.p.name}: “${text}”`); }

  async tap(locator, label) {
    await this.think();
    await locator.waitFor({ state: 'visible', timeout: 8000 });
    await locator.scrollIntoViewIfNeeded();
    const box = await locator.boundingBox();
    if (box && (box.width < 32 || box.height < 32)) {
      this.report.warn(`Alvo pequeno para o dedo: “${label}” (${Math.round(box.width)}×${Math.round(box.height)} px)`);
    }
    await locator.tap();
  }

  /** Types like a person: per-key delay, and sometimes a typo that gets corrected. */
  async type(locator, text) {
    await this.tap(locator, 'campo de texto');
    const [min, max] = this.p.typing;
    for (const ch of text) {
      if (this.p.typos && /[a-z]/i.test(ch) && this.rand() < this.p.typos) {
        await this.page.keyboard.type(String.fromCharCode(ch.charCodeAt(0) + 1), { delay: this.between(min, max) });
        await this.page.waitForTimeout(this.between(150, 400));
        await this.page.keyboard.press('Backspace');
      }
      if (ch === '\n') await this.page.keyboard.press('Shift+Enter');
      else await this.page.keyboard.type(ch, { delay: this.between(min, max) });
    }
  }

  async snap(name) {
    // Let enter/exit animations settle so screenshots show the resting UI.
    await this.page.waitForTimeout(350);
    const file = `${this.p.id}-${String(++this.shot).padStart(2, '0')}-${name}.png`;
    await this.page.screenshot({ path: join(outDir, file) });
    this.report.shots.push(file);
  }
}

/* ---------------- automatic QA eyes ---------------- */

async function inspect(page, report, where) {
  const issues = await page.evaluate(() => {
    const out = [];
    const doc = document.documentElement;
    if (doc.scrollWidth > window.innerWidth + 1) out.push(`A página rola para os lados (${doc.scrollWidth}px > ${window.innerWidth}px)`);
    for (const el of document.querySelectorAll('button, a')) {
      const r = el.getBoundingClientRect();
      const visible = r.width > 0 && r.height > 0 && getComputedStyle(el).visibility !== 'hidden';
      if (!visible) continue;
      if (r.right > window.innerWidth + 1 || r.left < -1) {
        const label = el.getAttribute('aria-label') || el.textContent?.trim().slice(0, 30) || el.className;
        if (!el.closest('.sugs, .tabs, .md-table, .md-code-block, .thumbs, .drawer, .scrim')) out.push(`Botão fora da tela: “${label}”`);
      }
      if (!el.getAttribute('aria-label') && !el.textContent?.trim()) out.push(`Botão sem nome acessível (${el.className || el.tagName})`);
    }
    for (const el of document.querySelectorAll('.bubble, .msg-ai, .row-main > span, .model-name')) {
      if (el.scrollWidth > el.clientWidth + 2 && getComputedStyle(el).textOverflow !== 'ellipsis') out.push(`Texto vazando: “${el.textContent?.slice(0, 30)}”`);
    }
    if (/\?\?|Ã|Â/.test(document.body.innerText)) out.push('Caracteres corrompidos na tela (acentos viraram “?” ou “Ã”)');
    return out;
  });
  for (const i of issues) report.warn(`${where}: ${i}`);
}

/* ---------------- shared flows ---------------- */

async function connectModel(h, preset = 'DeepSeek deepseek-chat', key = 'sk-teste-123') {
  const { page } = h;
  await h.tap(page.getByRole('button', { name: /Conectar um modelo/ }), 'Conectar um modelo');
  await h.tap(page.getByRole('button', { name: preset, exact: true }), preset);
  await h.type(page.getByPlaceholder('Cole a chave aqui'), key);
  await h.tap(page.getByRole('button', { name: 'Salvar e testar chat', exact: true }), 'Salvar e testar chat');
  await page.getByText(/Chat:/).first().waitFor({ timeout: 5000 });
  await h.snap('modelo-salvo');
  await h.tap(page.getByRole('button', { name: 'Fechar', exact: true }), 'Fechar');
}

async function addAnotherModel(h, preset) {
  const { page } = h;
  await h.tap(page.locator('button.model'), 'menu de modelo');
  await h.tap(page.getByRole('menuitem', { name: /Gerenciar modelos/ }), 'Gerenciar modelos');
  await h.tap(page.getByRole('button', { name: preset, exact: true }), preset);
  await h.type(page.getByPlaceholder('Cole a chave aqui'), 'chave-2');
  await h.tap(page.getByRole('button', { name: 'Salvar e testar chat', exact: true }), 'Salvar');
  await h.tap(page.getByRole('button', { name: 'Fechar', exact: true }), 'Fechar');
}

const composer = (page) => page.getByRole('textbox', { name: /Mensagem para o Digit|Responder ao Digit/ });

async function sendMessage(h, text) {
  await h.type(composer(h.page), text);
  await h.tap(h.page.getByRole('button', { name: 'Enviar', exact: true }), 'Enviar');
}

async function waitAnswer(page, count) {
  await page.waitForFunction((n) => {
    const answers = document.querySelectorAll('.msg-ai');
    return answers.length >= n && !document.querySelector('.msg-ai .caret');
  }, count, { timeout: 15000 });
}

/* ---------------- personas ---------------- */

const personas = [
  {
    id: 'cida', name: 'Dona Cida', seed: 62,
    bio: '62 anos, primeira vez usando um assistente de IA. Celular pequeno, lê tudo com calma.',
    viewport: { width: 360, height: 640 }, pace: [700, 1600], typing: [140, 320], typos: 0.06,
    async run(h, step) {
      const { page } = h;
      await step('Abre o app e lê a tela inicial', async () => {
        await h.snap('inicio');
        await page.getByRole('heading', { level: 1 }).waitFor();
        h.say('Boa noite pra você também! Diz que preciso conectar um modelo… o que é isso?');
      });
      await step('Conecta um modelo seguindo o passo a passo', async () => {
        await connectModel(h);
        h.say('Apareceu “Conectado”, então acho que deu certo.');
      });
      await step('Toca numa sugestão pronta em vez de digitar', async () => {
        await h.tap(page.getByRole('button', { name: /Ideias rápidas/ }), 'Ideias rápidas');
        const value = await composer(page).inputValue();
        if (!value.includes('almoço')) throw new Error('A sugestão não preencheu a caixa de texto');
        h.say('Ah, ele escreveu pra mim. Só preciso apertar a setinha.');
        await h.tap(page.getByRole('button', { name: 'Enviar', exact: true }), 'Enviar');
      });
      await step('Espera a resposta e copia', async () => {
        await waitAnswer(page, 1);
        await h.snap('resposta');
        await h.tap(page.getByRole('button', { name: 'Copiar', exact: true }).last(), 'Copiar');
        await page.getByRole('status').filter({ hasText: 'Copiado' }).waitFor({ timeout: 3000 });
        h.say('Copiou! Vou mandar pra minha filha.');
      });
    },
  },
  {
    id: 'lucas', name: 'Lucas', seed: 27,
    bio: '27 anos, programador, digita rápido, quer código e trocar de modelo sem perder tempo.',
    viewport: { width: 412, height: 915 }, pace: [150, 400], typing: [20, 60], typos: 0.02,
    async run(h, step) {
      const { page } = h;
      await step('Conecta o Claude', async () => connectModel(h, 'Anthropic (Claude) claude-sonnet-4-5', 'sk-ant-xyz'));
      await step('Pede código em duas linhas (Shift+Enter)', async () => {
        await sendMessage(h, 'Escreva uma função em python\nque some os pares');
        await waitAnswer(page, 1);
        const code = page.locator('.md-code-block pre');
        await code.waitFor();
        if (!(await code.innerText()).includes('def soma_pares')) throw new Error('Bloco de código não apareceu');
        await h.snap('codigo');
        h.say('Bloco de código com botão de copiar, igual ChatGPT. Show.');
      });
      await step('Copia só o código', async () => {
        await h.tap(page.locator('.md-code-head button'), 'Copiar código');
        await page.locator('.md-code-head').getByText('Copiado').waitFor({ timeout: 2000 });
      });
      await step('Pede para gerar outra resposta', async () => {
        await h.tap(page.getByRole('button', { name: 'Gerar outra resposta' }), 'Gerar outra resposta');
        await waitAnswer(page, 1);
        const n = await page.locator('.msg-ai').count();
        if (n !== 1) throw new Error(`Esperava 1 resposta depois de regenerar, vi ${n}`);
        h.say('Regenerou no lugar, não duplicou. Boa.');
      });
      await step('Adiciona outro modelo e troca pelo menu do topo', async () => {
        await addAnotherModel(h, 'Groq llama-3.3-70b-versatile');
        await h.tap(page.locator('button.model'), 'menu de modelo');
        await h.snap('menu-modelos');
        await h.tap(page.getByRole('menuitemradio', { name: /llama/ }), 'llama');
        await page.locator('.model-name').filter({ hasText: 'llama' }).waitFor({ timeout: 3000 });
        h.say('Trocar de modelo em dois toques. Perfeito.');
      });
    },
  },
  {
    id: 'ana', name: 'Ana', seed: 34,
    bio: '34 anos, designer, gosta de deixar tudo do seu jeito: tema claro e respostas curtas.',
    viewport: { width: 393, height: 852 }, pace: [400, 900], typing: [60, 140], typos: 0.03,
    async run(h, step) {
      const { page } = h;
      await step('Conecta um modelo', async () => connectModel(h));
      await step('Abre as configurações pela gaveta lateral', async () => {
        await h.tap(page.getByRole('button', { name: 'Conversas', exact: true }), 'Conversas');
        await h.tap(page.getByRole('complementary').getByRole('button', { name: 'Configurações', exact: true }), 'Configurações');
        await h.tap(page.getByRole('button', { name: 'Agente', exact: true }), 'Agente');
      });
      await step('Muda para o tema claro', async () => {
        await h.tap(page.getByRole('button', { name: 'Claro', exact: true }), 'Claro');
        await page.waitForFunction(() => document.documentElement.dataset.tema === 'claro');
        h.say('Prefiro claro durante o dia.');
      });
      await step('Escolhe instruções prontas e salva', async () => {
        await h.tap(page.getByRole('button', { name: /Respostas curtas/ }), 'Respostas curtas');
        await h.tap(page.getByRole('button', { name: /Tom informal/ }), 'Tom informal');
        await h.tap(page.getByRole('button', { name: 'Salvar instruções', exact: true }), 'Salvar instruções');
        await page.getByText('Instruções salvas.').waitFor({ timeout: 3000 });
        await h.snap('instrucoes');
      });
      await step('Conversa no tema claro', async () => {
        await h.tap(page.getByRole('button', { name: 'Fechar', exact: true }), 'Fechar');
        await sendMessage(h, 'Compare as opções numa tabela');
        await waitAnswer(page, 1);
        await page.locator('.md-table table').waitFor();
        await h.snap('tabela-claro');
        h.say('A tabela ficou bem legível no claro.');
      });
    },
  },
  {
    id: 'rafa', name: 'Rafa', seed: 19,
    bio: '19 anos, internet ruim no ônibus; erra e corrige mensagens o tempo todo.',
    viewport: { width: 375, height: 812 }, pace: [200, 600], typing: [40, 110], typos: 0.08,
    async run(h, step) {
      const { page } = h;
      await step('Conecta um modelo', async () => connectModel(h));
      await step('A conexão cai no meio', async () => {
        await sendMessage(h, 'erro de rede aqui');
        await page.getByRole('alert').waitFor({ timeout: 5000 });
        await h.snap('erro');
        h.say('Deu erro… tem um botão de tentar de novo, ótimo.');
      });
      await step('Toca em “Tentar de novo”', async () => {
        await h.tap(page.getByRole('button', { name: /Tentar de novo/ }), 'Tentar de novo');
        await waitAnswer(page, 1);
        if (!(await page.locator('.msg-ai').last().innerText()).includes('Agora foi')) throw new Error('A nova tentativa não respondeu');
      });
      await step('Edita a última mensagem', async () => {
        await sendMessage(h, 'Que horas sao em toquio');
        await waitAnswer(page, 2);
        await h.tap(page.getByRole('button', { name: 'Editar mensagem' }), 'Editar');
        const box = composer(page);
        if (!(await box.inputValue()).includes('toquio')) throw new Error('O texto da mensagem não voltou para a caixa');
        await box.fill('');
        await h.type(box, 'Me dê ideias de almoço');
        await h.snap('editando');
        await h.tap(page.getByRole('button', { name: 'Enviar', exact: true }), 'Enviar');
        await page.waitForFunction(() => {
          const answers = [...document.querySelectorAll('.msg-ai')];
          return /almo/i.test(answers.at(-1)?.textContent ?? '') && !document.querySelector('.msg-ai .caret');
        }, null, { timeout: 15000 });
        if (await page.getByText('Que horas sao em toquio').count()) throw new Error('A mensagem antiga continuou na tela');
        if (await page.locator('.composer.editing').count()) throw new Error('A caixa continuou no modo de edição');
        h.say('Corrigi sem bagunçar a conversa.');
      });
    },
  },
  {
    id: 'bia', name: 'Bia', seed: 41,
    bio: '41 anos, organizada: muitas conversas, procura, renomeia e apaga.',
    viewport: { width: 390, height: 844 }, pace: [300, 700], typing: [50, 120], typos: 0.02,
    async run(h, step) {
      const { page } = h;
      await step('Conecta um modelo', async () => connectModel(h));
      await step('Começa uma conversa e depois outra', async () => {
        await sendMessage(h, 'Monte um plano de estudos');
        await waitAnswer(page, 1);
        await h.tap(page.getByRole('button', { name: 'Nova conversa', exact: true }), 'Nova conversa');
        await page.getByRole('heading', { level: 1 }).waitFor();
      });
      await step('Procura uma conversa antiga', async () => {
        await h.tap(page.getByRole('button', { name: 'Conversas', exact: true }), 'Conversas');
        await h.type(page.getByRole('textbox', { name: 'Buscar conversas' }), 'GitHub');
        await h.snap('busca');
        const results = page.locator('.chat-title');
        if ((await results.count()) !== 1) throw new Error('A busca deveria achar exatamente 1 conversa');
        await h.tap(results.first(), 'Conversa encontrada');
        await page.locator('.msg-ai ol').waitFor({ timeout: 3000 });
        h.say('Achei rapidinho e a lista veio formatada.');
      });
      await step('Renomeia e apaga conversas', async () => {
        await h.tap(page.getByRole('button', { name: 'Conversas', exact: true }), 'Conversas');
        await page.getByRole('textbox', { name: 'Buscar conversas' }).fill('');
        await h.tap(page.getByRole('button', { name: 'Opções' }).first(), 'Opções');
        await h.tap(page.getByRole('button', { name: /Renomear/ }), 'Renomear');
        const input = page.locator('.chat-rename input');
        await input.fill('');
        await h.type(input, 'Estudos da semana');
        await page.keyboard.press('Enter');
        await page.locator('.chat-title', { hasText: 'Estudos da semana' }).waitFor({ timeout: 3000 });
        const before = await page.locator('.chat-title').count();
        await h.tap(page.getByRole('button', { name: 'Opções' }).last(), 'Opções');
        await h.tap(page.getByRole('button', { name: /Apagar/ }), 'Apagar');
        await page.waitForFunction((n) => document.querySelectorAll('.chat-title').length === n - 1, before);
        await h.snap('organizado');
      });
      await step('Procura atualização do app e baixa', async () => {
        await page.keyboard.press('Escape');
        await h.tap(page.getByRole('complementary').getByRole('button', { name: 'Configurações', exact: true }), 'Configurações');
        await h.tap(page.getByRole('button', { name: 'Sobre', exact: true }), 'Sobre');
        await h.tap(page.getByRole('button', { name: 'Verificar atualização', exact: true }), 'Verificar atualização');
        await h.tap(page.getByRole('button', { name: /Baixar 0\.4\.0/ }).last(), 'Baixar');
        await page.getByRole('button', { name: 'Instalar', exact: true }).last().waitFor({ timeout: 5000 });
        await h.snap('atualizacao');
        h.say('Dá pra atualizar sem sair do app. Prático.');
      });
    },
  },
  {
    id: 'pedro', name: 'Pedro', seed: 23,
    bio: '23 anos, quer que o Digit mexa no celular por ele: WhatsApp, voz e fotos.',
    viewport: { width: 412, height: 892 }, pace: [250, 600], typing: [40, 100], typos: 0.03,
    async run(h, step) {
      const { page } = h;
      await step('Conecta o Claude (enxerga imagens)', async () => connectModel(h, 'Anthropic (Claude) claude-sonnet-4-5'));
      await step('Libera o controle do celular', async () => {
        await h.tap(page.getByRole('button', { name: /usar o celular/ }), 'Liberar controle');
        await h.tap(page.getByRole('button', { name: 'Abrir', exact: true }), 'Abrir acessibilidade');
        await h.tap(page.getByRole('button', { name: 'Fechar', exact: true }), 'Fechar');
        await page.getByRole('button', { name: /Bateria/ }).waitFor({ timeout: 3000 });
        h.say('Agora apareceram sugestões de coisas no celular.');
      });
      await step('Pede para responder no WhatsApp e escolhe o contato', async () => {
        await sendMessage(h, 'Responda no WhatsApp que chego em 10 min');
        await page.locator('.question').waitFor({ timeout: 8000 });
        await h.snap('pergunta');
        await h.tap(page.getByRole('button', { name: 'Maria', exact: true }), 'Maria');
        await page.getByText(/Maria/).last().waitFor();
        h.say('Ele perguntou pra quem mandar antes de agir. Confio mais assim.');
      });
      await step('Usa o microfone para ditar', async () => {
        await h.tap(page.getByRole('button', { name: 'Nova conversa', exact: true }), 'Nova conversa');
        const stepsGone = await page.waitForFunction(() => !document.querySelector('.steps'), null, { timeout: 2000 }).then(() => true, () => false);
        if (!stepsGone) throw new Error('Os passos da conversa anterior apareceram na conversa nova');
        await h.tap(page.getByRole('button', { name: 'Ditar mensagem' }), 'Microfone');
        await page.waitForFunction(() => (document.querySelector('textarea')?.value ?? '').includes('Tóquio'), null, { timeout: 4000 });
        await h.tap(page.getByRole('button', { name: 'Enviar', exact: true }), 'Enviar');
        await waitAnswer(page, 1);
      });
      await step('Anexa uma foto e envia', async () => {
        await h.tap(page.getByRole('button', { name: 'Anexar imagem' }), 'Anexar');
        await page.locator('.thumb img').waitFor({ timeout: 3000 });
        await h.snap('anexo');
        await h.tap(page.getByRole('button', { name: 'Enviar', exact: true }), 'Enviar');
        await page.locator('.attach-chip').waitFor();
        await waitAnswer(page, 2);
        h.say('Mandei só a foto, sem texto, e ele entendeu.');
      });
    },
  },
  {
    id: 'julia', name: 'Júlia', seed: 30,
    bio: '30 anos, impaciente: manda várias mensagens, cancela no meio e rola a conversa.',
    viewport: { width: 360, height: 780 }, pace: [80, 250], typing: [15, 45], typos: 0.04,
    async run(h, step) {
      const { page } = h;
      await step('Conecta um modelo', async () => connectModel(h));
      await step('Manda e cancela logo em seguida', async () => {
        await sendMessage(h, 'Pesquise notícias de hoje');
        await h.tap(page.getByRole('button', { name: 'Parar', exact: true }), 'Parar');
        await page.getByRole('button', { name: 'Enviar', exact: true }).waitFor({ timeout: 3000 });
        h.say('Mudei de ideia e consegui parar na hora.');
      });
      await step('Enche a conversa de perguntas', async () => {
        for (const q of ['Compare as opções', 'Escreva código python', 'Me dê ideias de almoço', 'Plano de estudos']) {
          await sendMessage(h, q);
          await page.getByRole('button', { name: 'Enviar', exact: true }).waitFor({ timeout: 15000 });
          await waitAnswer(page, 1);
        }
      });
      await step('Rola para cima e volta pelo botão', async () => {
        await page.locator('.log').evaluate((el) => el.scrollTo({ top: 0 }));
        const toBottom = page.getByRole('button', { name: 'Ir para o fim' });
        await toBottom.waitFor({ timeout: 3000 });
        await h.snap('rolou');
        await h.tap(toBottom, 'Ir para o fim');
        await page.waitForFunction(() => {
          const el = document.querySelector('.log');
          return el && el.scrollHeight - el.scrollTop - el.clientHeight < 80;
        }, null, { timeout: 3000 });
        h.say('O botão de voltar pro fim salvou.');
      });
    },
  },
];

/* ---------------- runner ---------------- */

async function main() {
  rmSync(outDir, { recursive: true, force: true });
  mkdirSync(outDir, { recursive: true });

  const server = await createServer({ root: join(here, '..'), logLevel: 'error', server: { port: 0, host: '127.0.0.1' } });
  await server.listen();
  const url = server.resolvedUrls.local[0];
  const browser = await chromium.launch({ executablePath: findChrome(), headless: process.env.HEADED ? false : true });

  const selected = personas.filter((p) => !only.length || only.includes(p.id));
  const results = [];
  console.log(`\n🤖 ${selected.length} pessoas vão testar o Digit em ${url}\n`);

  for (const persona of selected) {
    console.log(`👤 ${persona.name} — ${persona.bio}`);
    const report = { persona, steps: [], warnings: new Set(), thoughts: [], shots: [], errors: [], warn(w) { this.warnings.add(w); } };
    const context = await browser.newContext({
      viewport: persona.viewport, deviceScaleFactor: 2, hasTouch: true, isMobile: true, locale: 'pt-BR',
      colorScheme: 'dark', reducedMotion: 'no-preference',
    });
    const page = await context.newPage();
    page.on('pageerror', (e) => report.errors.push(`Erro de JavaScript: ${e.message}`));
    page.on('console', (m) => { if (m.type() === 'error') report.errors.push(`Console: ${m.text()}`); });
    await page.goto(url);
    const h = new Human(page, persona, report);

    let failed = false;
    const step = async (title, fn) => {
      if (failed) { report.steps.push({ title, status: 'skipped' }); return; }
      const t0 = Date.now();
      try {
        await fn();
        await inspect(page, report, title);
        report.steps.push({ title, status: 'ok', ms: Date.now() - t0 });
        console.log(`   ✅ ${title}`);
      } catch (e) {
        failed = true;
        const file = `${persona.id}-FALHA.png`;
        await page.screenshot({ path: join(outDir, file) }).catch(() => {});
        report.shots.push(file);
        report.steps.push({ title, status: 'failed', ms: Date.now() - t0, error: String(e.message ?? e).split('\n')[0] });
        console.log(`   ❌ ${title}: ${String(e.message ?? e).split('\n')[0]}`);
      }
    };

    await persona.run(h, step);
    await context.close();
    results.push(report);
    console.log('');
  }

  await browser.close();
  await server.close();
  writeReport(results);
  const failures = results.flatMap((r) => r.steps.filter((s) => s.status === 'failed'));
  const errors = results.flatMap((r) => r.errors);
  const warnings = results.reduce((n, r) => n + r.warnings.size, 0);
  console.log(`📋 Relatório: ${join(outDir, 'RELATORIO.md')}`);
  console.log(`Resultado: ${results.length} pessoas · ${failures.length} falha(s) · ${errors.length} erro(s) de JS · ${warnings} aviso(s)`);
  process.exitCode = failures.length || errors.length ? 1 : 0;
}

function writeReport(results) {
  const lines = ['# Teste com pessoas simuladas', '', `Executado em ${new Date().toLocaleString('pt-BR')}.`, ''];
  lines.push('| Pessoa | Passos | Resultado |', '|---|---|---|');
  for (const r of results) {
    const ok = r.steps.filter((s) => s.status === 'ok').length;
    const bad = r.steps.some((s) => s.status === 'failed') || r.errors.length;
    lines.push(`| ${r.persona.name} | ${ok}/${r.steps.length} | ${bad ? '❌ problemas' : r.warnings.size ? '⚠️ avisos' : '✅ tudo certo'} |`);
  }
  for (const r of results) {
    lines.push('', `## ${r.persona.name}`, '', `_${r.persona.bio}_`, '');
    for (const s of r.steps) {
      const icon = s.status === 'ok' ? '✅' : s.status === 'failed' ? '❌' : '⏭️';
      lines.push(`- ${icon} ${s.title}${s.ms ? ` (${(s.ms / 1000).toFixed(1)} s)` : ''}${s.error ? ` — ${s.error}` : ''}`);
    }
    if (r.thoughts.length) lines.push('', '**O que comentou:**', '', ...r.thoughts.map((t) => `> ${t}`));
    if (r.errors.length) lines.push('', '**Erros:**', '', ...[...new Set(r.errors)].map((e) => `- ${e}`));
    if (r.warnings.size) lines.push('', '**Avisos:**', '', ...[...r.warnings].map((w) => `- ${w}`));
    if (r.shots.length) lines.push('', '**Telas:**', '', ...r.shots.map((s) => `- [${s}](./${s})`));
  }
  writeFileSync(join(outDir, 'RELATORIO.md'), lines.join('\n') + '\n', 'utf-8');
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
