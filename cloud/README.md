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
npx wrangler secret put SIGNUP_CODE    # recomendado: só quem souber o código cria conta
```

Para não deixar o seu `database_id` no repositório, copie `wrangler.toml` para `wrangler.local.toml` (já ignorado pelo git), cole o id nele e use `-c wrangler.local.toml` nos comandos `wrangler`.

No app: **Configurações › Conta**, cole a URL, escolha *Criar conta*, informe o código de convite (se você definiu `SIGNUP_CODE`) e entre. Sem `SIGNUP_CODE`, qualquer pessoa com a URL pode criar conta no seu Worker.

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
| POST | `/v1/auth/register` | `{email, password, inviteCode?}` → `{token}` (o código é exigido quando `SIGNUP_CODE` está definido) |
| POST | `/v1/auth/login` | `{email, password}` → `{token}` |
| POST | `/v1/auth/logout` | Invalida o token |
| GET | `/v1/conversations` | Lista `{id, title, updatedAt, deleted}` |
| GET/PUT/DELETE | `/v1/conversations/:id` | Lê, grava (só se `updatedAt` for mais novo) ou apaga (deixa uma marca para outros aparelhos) |
| GET/PUT | `/v1/settings` | Configurações compartilhadas |
| GET | `/health` | Verificação |

Autenticação: `Authorization: Bearer <token>`. Sessões valem 90 dias.
