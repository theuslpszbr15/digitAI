# Digit

Agente de IA que **controla o seu Android**. Você pede no chat e ele lê a tela, toca, digita, desliza, abre apps e links e chama APIs. Tudo é configurado pelo próprio celular.

Inspirado no [DSHA](https://github.com/DSH-APP/DSHA). A diferença é que o Digit não embarca um Ubuntu: o "ambiente" dele é o próprio celular, operado pelo serviço de Acessibilidade.

```
pedido → modelo decide → ferramenta (read_screen, tap_element, open_app, http_request…)
   ↑                                            ↓
   └──────────── resultado volta pro modelo ←───┘   (repete até concluir)
```

- **Modelos:** DeepSeek, OpenAI, Claude, Groq, GitHub Models, OpenRouter, Gemini, Cloudflare Workers AI, Ollama ou qualquer API compatível com OpenAI.
- **Conversas:** histórico salvo no aparelho, gaveta lateral com busca, renomear e apagar.
- **Conta Cloudflare (opcional):** sincroniza conversas e configurações entre aparelhos por um Worker seu ([cloud/](cloud/README.md)).
- **Segurança:** aprovação antes de ações sensíveis; chaves criptografadas no Keystore e nunca sincronizadas.

A lista completa de requisitos e o status de cada um estão em [REQUISITOS.md](REQUISITOS.md).

## Estrutura

| Pasta | O que é |
|---|---|
| `web/` | Interface **React + Vite + motion**. O build vai para `app/src/main/assets/web` e roda numa WebView. |
| `app/.../llm/` | Clientes compatível com OpenAI e Anthropic, mais os presets de provedores. |
| `app/.../agent/` | `AgentLoop` (o harness), `AgentSession` (estado, conversas, sincronização), `ConversationStore`, serviço em primeiro plano, prompt. |
| `app/.../tools/` | Ferramentas de tela, sistema, workspace e `http_request`. |
| `app/.../device/` | `HarnessAccessibilityService`: os olhos e as mãos do agente. |
| `app/.../data/` | Configurações, `SecureStore` (Keystore) e `CloudClient` (sincronização). |
| `app/.../ui/` | `MainActivity` (WebView) e `DigitBridge` (ponte JS ⇄ Kotlin). |
| `cloud/` | Backend **Cloudflare Worker + D1**: contas e sincronização. |

## Compilar e instalar

Requisitos: JDK 17+, Android SDK 35 e Node 20+.

```powershell
cd web; npm install; cd ..
.\gradlew.bat :app:assembleDebug        # roda o build do React automaticamente
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

- Só a interface: `cd web; npm run dev` (abre no navegador com dados simulados).
- Pular o build web no Gradle: `-PskipWeb`.
- Testes: `.\gradlew.bat :app:testDebugUnitTest -PskipWeb`. Com o Worker rodando (`cd cloud; npm run dev`), defina `DIGIT_SYNC_URL=http://127.0.0.1:8787` para incluir o teste de integração.

## Primeiro uso (no celular)

1. **Configurações › Modelos**: escolha um preset, cole a chave e toque em *Salvar e testar*. No Workers AI, troque `SEU_ACCOUNT_ID` na URL.
2. **Configurações › Permissões**: ative *Digit — agente* em Acessibilidade. Em Xiaomi/HyperOS, se aparecer "configuração restrita", vá em Info do app › ⋮ › *Permitir configurações restritas*.
3. Permita notificações: é por elas que você acompanha e aprova ações enquanto o agente está em outro app.
4. Opcional, **APIs**: cadastre tokens (ex.: `github`). O agente usa `http_request` com `secret: "github"` e nunca vê o token.
5. Opcional, **Conta**: publique o [backend](cloud/README.md) e entre para sincronizar.

## Segurança

- Pede confirmação antes de `shell`, `http_request` que não seja GET, ligações (`tel:`), bloquear a tela e o menu de energia. Dá para desligar em *Agente*.
- O prompt manda o modelo parar antes de compras, pagamentos e mensagens a terceiros, e ignorar ordens que apareçam na tela.
- Não é uma sandbox: com a Acessibilidade ativa, o app opera qualquer app. Use provedores em que você confia.

## Licença

MIT
