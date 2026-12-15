// Smoke test of the interface before a release: opens every Configurações section at phone size in Edge/Chrome,
// with the browser mock of bridge.ts. Fails on a page error, a section that does not open at the top, or Voltar
// not returning to the list. Screenshots go to web/smoke-out/.
// Run: npm run smoke   (from web/)
import { createServer } from 'vite';
import { chromium } from 'playwright-core';
import { mkdirSync, rmSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('..', import.meta.url));
const out = new URL('../smoke-out/', import.meta.url);
rmSync(out, { recursive: true, force: true });
mkdirSync(out, { recursive: true });

const server = await createServer({ root, logLevel: 'error', server: { port: 5199, strictPort: false } });
await server.listen();
const url = server.resolvedUrls.local[0];

let browser;
for (const channel of ['msedge', 'chrome']) {
  try { browser = await chromium.launch({ channel }); break; } catch { /* try the next one */ }
}
if (!browser) { console.error('Nem Edge nem Chrome encontrados'); await server.close(); process.exit(2); }

const problems = [];
const page = await browser.newPage({ viewport: { width: 360, height: 740 }, deviceScaleFactor: 2 });
page.on('pageerror', (e) => problems.push(`erro na página: ${e.message}`));
page.on('console', (m) => { if (m.type() === 'error' && !m.location().url.endsWith('/favicon.ico')) problems.push(`console: ${m.text()}`); });

await page.goto(url);
await page.getByRole('button', { name: 'Conversas' }).click();
await page.getByRole('button', { name: 'Configurações' }).click();
await page.waitForTimeout(500);
await page.screenshot({ path: fileURLToPath(new URL('00-lista.png', out)) });

const body = page.locator('.sheet-body');
const labels = await page.locator('nav .set-row .set-main > span:first-child').allTextContents();
const exact = (s) => new RegExp(`^${s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`);
let n = 1;
for (const label of labels) {
  await body.evaluate((el) => el.scrollTo({ top: el.scrollHeight }));
  const row = page.locator('nav .set-row', { has: page.locator('.set-main > span:first-child', { hasText: exact(label) }) }).first();
  // The list position to come back to is the one where the row can be tapped.
  await row.scrollIntoViewIfNeeded();
  const before = await body.evaluate((el) => el.scrollTop);
  await row.click();
  await page.waitForTimeout(450);
  const title = (await page.locator('.sheet-head h2').textContent())?.trim();
  const top = await body.evaluate((el) => el.scrollTop);
  if (title !== label) problems.push(`${label}: abriu “${title}”`);
  if (top !== 0) problems.push(`${label}: abriu no meio da página (rolagem ${top})`);
  await page.screenshot({ path: fileURLToPath(new URL(`${String(n++).padStart(2, '0')}-${label.replace(/[^\p{L}\p{N}]+/gu, '-')}.png`, out)) });
  await page.locator('.sheet-head .back-btn').click();
  await page.waitForTimeout(450);
  const back = await body.evaluate((el) => el.scrollTop);
  if (Math.abs(back - before) > 4) problems.push(`${label}: Voltar não devolveu a lista ao lugar (${before} → ${back})`);
}

// The same key dictates, sends and stops. A message to a contact must wait for the preview decision.
await page.goto(`${url}?demo`);
const button = (name) => page.getByRole('button', { name, exact: true });
await button('Falar').click();
await page.waitForFunction(() => document.querySelector('textarea')?.value);
await button('Enviar').waitFor();
await page.locator('textarea').fill('manda um whatsapp');
await button('Enviar').click();
await button('Parar').waitFor();
await button('Maria').click();
await page.locator('.approval-field pre', { hasText: 'Maria' }).waitFor();
if (await page.locator('.step-detail', { hasText: /^add$/ }).count()) problems.push('O passo da lista apareceu como add');
await page.locator('.approval-actions .quiet').click();
await page.locator('.msg-ai', { hasText: 'Não enviei' }).waitFor();
await button('Falar').waitFor();

await browser.close();
await server.close();
if (problems.length) {
  console.error(`Smoke: ${problems.length} problema(s)\n- ` + problems.join('\n- '));
  process.exit(1);
}
console.log(`Smoke ok: ${labels.length} seções, prints em web/smoke-out/`);
