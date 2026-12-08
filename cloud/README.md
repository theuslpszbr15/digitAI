# digit-sync (Cloudflare)

Backend opcional do Digit: contas com e-mail e senha e sincronização de conversas e configurações entre aparelhos. Roda num Cloudflare Worker com banco D1, e cabe no plano gratuito.

Chaves de API e tokens de integração **nunca** são enviados para cá.

## Publicar na sua conta

```powershell
cd cloud
npm install
npx wrangler login                     # abre o navegador para entrar na Cloudflare
npx wrangler d1 create digit-sync      # copie o database_id que aparecer
# cole o id em wrangler.toml (database_id)
npm run migrate:remote
npm run deploy                         # mostra a URL, ex.: https://digit-sync.<seu-usuario>.workers.dev
npx wrangler secret put SIGNUP_CODE    # OBRIGATÓRIO: o código que quem for criar conta precisa digitar
```

**O cadastro é fechado por padrão.** Sem `SIGNUP_CODE`, o Worker responde 403 a todo pedido de nova conta (quem já tem conta continua entrando). Para um servidor aberto de propósito, defina a variável `ALLOW_OPEN_SIGNUP=true` no Worker; não faça isso num endereço público. `npm run dev` liga essa variável só para testes locais; `npm run dev:closed` reproduz o comportamento publicado (`npm run test:closed` confere).

Para não deixar o seu `database_id` no repositório, copie `wrangler.toml` para `wrangler.local.toml` (já ignorado pelo git), cole o id nele e use `-c wrangler.local.toml` nos comandos `wrangler`.

No app: **Configurações › Conta**, cole a URL, escolha *Criar conta*, informe o código de convite e entre.

## O que fica no servidor, e como apagar

Guardado no D1 da **sua** conta Cloudflare: e-mail, senha (só o hash PBKDF2), tokens de sessão (só o SHA-256), **conversas** e as configurações compartilhadas (provedores sem chave, instruções, servidores MCP). Como o agente lê a tela, as conversas podem conter texto de apps, mensagens e dados pessoais. Chaves de API e tokens de integração não são enviados. Cabeçalhos HTTP personalizados e URLs de MCP **são** sincronizados: não coloque segredos neles.

- **Desinstalar o app não apaga nada no servidor**; só os dados do celular (chaves, conversas locais, configurações) somem.
- **Apagar a conta e tudo dela:** no app, *Configurações › Conta › Apagar minha conta na nuvem*; ou, com o seu token de login, `curl -X DELETE https://<seu-worker>/v1/me -H "Authorization: Bearer <token>"`.
- **Apagar tudo do Worker:** `npx wrangler d1 delete digit-sync` e `npx wrangler delete` (e `npx wrangler secret delete SIGNUP_CODE`). Isso encerra o serviço para todos os aparelhos.
- Sessões expiram em 90 dias.

## Rodar local

```powershell
npm run migrate:local
npm run dev        # http://127.0.0.1:8787
npm test           # teste de ponta a ponta contra o servidor local
```

Para usar o servidor local no celular via USB: `adb reverse tcp:8787 tcp:8787` e, no app, use `http://127.0.0.1:8787`.

## API

| Método | Rota | O que faz |
|---|---|---|
| POST | `/v1/auth/register` | `{email, password, inviteCode}` → `{token}`. Exige `inviteCode` igual ao `SIGNUP_CODE`; sem `SIGNUP_CODE` no Worker, responde 403 |
| POST | `/v1/auth/login` | `{email, password}` → `{token}` |
| POST | `/v1/auth/logout` | Invalida o token |
| DELETE | `/v1/me` | Apaga a conta e todos os dados dela (conversas, configurações, sessões) |
| GET | `/v1/conversations` | Lista `{id, title, updatedAt, deleted}` |
| GET/PUT/DELETE | `/v1/conversations/:id` | Lê, grava (só se `updatedAt` for mais novo) ou apaga (deixa uma marca para outros aparelhos) |
| GET/PUT | `/v1/settings` | Configurações compartilhadas |
| GET | `/health` | Verificação |

Autenticação: `Authorization: Bearer <token>`. Sessões valem 90 dias.
