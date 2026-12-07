# Digit

Agente de IA que **controla o seu Android**. Você pede no chat e ele lê a tela, toca, digita, desliza, abre apps e links e chama APIs. Tudo é configurado pelo próprio celular.

Inspirado no [DSHA](https://github.com/DSH-APP/DSHA). A diferença é que o Digit não embarca um Ubuntu: o "ambiente" dele é o próprio celular, operado pelo serviço de Acessibilidade.

```
pedido → modelo decide → ferramenta (read_screen, tap_element, open_app, http_request…)
   ↑                                            ↓
   └──────────── resultado volta pro modelo ←───┘   (repete até concluir)
```

- **Modelos:** DeepSeek, OpenAI, Claude, Groq, GitHub Models, OpenRouter, Gemini, Cloudflare Workers AI, Ollama ou qualquer API compatível com OpenAI. O botão **Buscar modelos** lista o que a sua chave pode usar, direto do provedor.
- **Conversas:** histórico salvo no aparelho, gaveta lateral com busca, renomear e apagar.
- **Conta Cloudflare (opcional):** sincroniza conversas e configurações entre aparelhos por um Worker seu ([cloud/](cloud/README.md)).
- **Segurança:** aprovação antes de ações sensíveis; chaves criptografadas no Keystore e nunca sincronizadas.

## Instalar

**Sem compilar:** baixe o APK da [última release](https://github.com/theuslpszbr15/digitAI/releases/latest) no celular e abra o arquivo (Android 11 ou mais novo). O Android vai pedir para permitir instalar apps do navegador ou do gerenciador de arquivos. Pelo PC, com a depuração USB ligada: `adb install -r digit-0.2.0.apk`.

O APK é de **debug**, assinado com a chave de debug. Para distribuir, gere uma chave própria e troque o `signingConfig` em `app/build.gradle.kts`.

## Modelos e provedores

| Provedor | Chave | Observação |
|---|---|---|
| Groq | começa com `gsk_` (console.groq.com) | Grátis e costuma responder em 1 a 2 s. Boa primeira escolha para o agente. |
| Google Gemini | `AIza…` ou `AQ.…` (aistudio.google.com) | Os nomes de modelo mudam rápido; use **Buscar modelos**. Modelos novos podem ficar sobrecarregados. |
| OpenAI | `sk-…` | Aceita imagens (marque *Enxerga imagens*). |
| Anthropic (Claude) | `sk-ant-…` | API nativa. |
| DeepSeek, OpenRouter, GitHub Models | a do próprio serviço | GitHub Models usa um token do GitHub com escopo `models:read`. |
| Cloudflare Workers AI | token da Cloudflare | Troque `SEU_ACCOUNT_ID` na URL pelo id da sua conta. |
| Ollama / LM Studio | normalmente nenhuma | Use o IP do PC na rede local. |

**Velocidade.** O agente faz várias chamadas por pedido, então um modelo que leva 20 s por resposta deixa tudo lento. Prefira modelos rápidos ("flash", "mini", Groq). No Gemini o app já pede pouco raciocínio, e em erros de sobrecarga (429, 500, 502, 503, 504) tenta de novo sozinho depois de 2, 5 e 10 s.

**Chaves.** Ao salvar, o app tira espaços, quebras de linha, aspas, o prefixo `Bearer ` e caracteres invisíveis que costumam vir junto na cópia. O card do provedor mostra o começo, o fim e o tamanho da chave salva para você conferir.

## Ferramentas

46 ferramentas nativas, mais as dos servidores MCP, em grupos que você liga e desliga em **Configurações › Ferramentas**. Várias foram inspiradas no núcleo e nos pacotes do [Pi](https://pi.dev).

| Grupo | Ferramentas |
|---|---|
| Controle do celular | `read_screen`, `screenshot`, `tap_element`, `tap`, `find_and_tap`, `type_text`, `swipe`, `scroll`, `press_key`, `wait_for_text`, `open_app`, `list_apps`, `open_url`, `open_settings`, `device_info`, `wait`, `clipboard`, `flashlight`, `volume`, `media_control`, `set_alarm`, `set_timer`, `share_text` |
| Navegador do agente (estilo Playwright) | `browser_open`, `browser_read`, `browser_click`, `browser_type`, `browser_scroll`, `browser_back`, `browser_eval`, `browser_screenshot` |
| Web e APIs | `web_search` (DuckDuckGo, sem chave), `fetch_url`, `http_request` |
| Arquivos e terminal | `list_files`, `read_file`, `write_file`, `edit_file`, `find_files`, `grep`, `shell` |
| Organização e memória | `todo`, `ask_user`, `notify`, `memory_save`, `memory_delete` |
| MCP | Todas as ferramentas dos servidores MCP (Streamable HTTP) que você cadastrar, como `mcp_<servidor>__<ferramenta>` |

O navegador do agente é uma WebView fora da tela: ele navega, preenche e lê sites sem mexer no que você está vendo.

A lista completa de requisitos e o status de cada um estão em [REQUISITOS.md](REQUISITOS.md).

## Estrutura

| Pasta | O que é |
|---|---|
| `web/` | Interface **React + Vite + motion**. O build vai para `app/src/main/assets/web` e roda numa WebView. |
| `app/.../llm/` | Clientes compatível com OpenAI e Anthropic, mais os presets de provedores. |
| `app/.../agent/` | `AgentLoop` (o harness), `AgentSession` (estado, conversas, sincronização), `ConversationStore`, serviço em primeiro plano, prompt. |
| `app/.../tools/` | Ferramentas de tela, sistema, navegador, web, arquivos e organização. |
| `app/.../mcp/` | Cliente MCP (Streamable HTTP). |
| `app/.../device/` | `HarnessAccessibilityService` (os olhos e as mãos do agente) e `HeadlessBrowser` (navegador interno). |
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
- Testes: `.\gradlew.bat :app:testDebugUnitTest -PskipWeb` (22 testes). Com o Worker rodando (`cd cloud; npm run dev`), defina `DIGIT_SYNC_URL=http://127.0.0.1:8787` para incluir o teste de integração.
- Testes no aparelho (navegador interno e web, precisa de internet): `.\gradlew.bat :app:connectedDebugAndroidTest -PskipWeb`. **Atenção:** ao final o Gradle desinstala o app, e os dados do Digit no celular são apagados.

## Primeiro uso (no celular)

1. **Configurações › Modelos**: toque no **+** do provedor, cole a chave e toque em *Salvar e testar*. Se o teste falhar por modelo inexistente, edite o provedor e use **Buscar modelos**.
2. **Configurações › Permissões**: ative *Digit — agente* em Acessibilidade. Em Xiaomi/HyperOS, se aparecer "configuração restrita", vá em Info do app › ⋮ › *Permitir configurações restritas*.
3. Permita notificações: é por elas que você acompanha e aprova ações enquanto o agente está em outro app.
4. Opcional, **APIs**: cadastre tokens (ex.: `github`). O agente usa `http_request` com `secret: "github"` e nunca vê o token.
5. Opcional, **Conta**: publique o [backend](cloud/README.md) e entre para sincronizar.

## Problemas comuns

| O que aparece | O que fazer |
|---|---|
| `HTTP 401 Invalid API Key` | O provedor recusou a chave. Confira se ela é daquele provedor e se foi copiada inteira (veja a prévia no card). Cole de novo. |
| `HTTP 404 … model is no longer available` | O modelo foi aposentado. Edite o provedor › **Buscar modelos** › escolha outro. |
| `HTTP 503 … high demand` / `429` | Sobrecarga ou limite de uso. O app tenta 3 vezes sozinho; se persistir, troque para um modelo mais leve ou outro provedor. |
| "Serviço de acessibilidade … DESATIVADO" | Ative *Digit — agente* em Configurações › Acessibilidade. Se o Android desligar sozinho, ele pode ter sido fechado pelo economizador de bateria: libere o Digit em Bateria › Sem restrições. |
| O agente não consegue abrir um app | Confira o nome com `list_apps`. Alguns apps (bancos) bloqueiam leitura de tela e captura. |
| `INSTALL_FAILED_USER_RESTRICTED` pelo USB | Xiaomi/HyperOS: ligue *Instalar via USB* nas Opções do desenvolvedor e confirme o aviso na tela. |

## Segurança

- Pede confirmação antes de `shell`, `http_request` que não seja GET, ligações (`tel:`), bloquear a tela e o menu de energia. Dá para desligar em *Agente*.
- O prompt manda o modelo parar antes de compras, pagamentos e mensagens a terceiros, e ignorar ordens que apareçam na tela.
- Não é uma sandbox: com a Acessibilidade ativa, o app opera qualquer app. Use provedores em que você confia.

## Licença

MIT
