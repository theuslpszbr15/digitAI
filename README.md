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
- **Chat no estilo ChatGPT/Claude:** respostas com títulos, listas, tabelas e código (com botão de copiar), copiar/compartilhar/ouvir em voz alta/gerar outra resposta, editar a última mensagem, "Tentar de novo" quando o provedor falha, ditado por voz e envio de fotos para modelos que enxergam imagens.
- **Coisas da [Dynamic Island](https://github.com/theuslpszbr15/dynamic-island-windows):** a **Ilha do Digit**, uma pílula no topo da tela por cima dos outros apps enquanto o agente trabalha (azul trabalhando, laranja precisa de você com Permitir/Negar, verde concluído, botão Parar; liga e desliga em *Agente*), e os temas Obsidiana, Grafite, Ardósia, Oceano, Floresta, Café, Ameixa, Cereja e Porcelana.
- **Atualização dentro do app:** ao abrir, o Digit procura versões novas nos [releases](https://github.com/theuslpszbr15/digitAI/releases) e mostra um aviso no topo; em *Configurações › Sobre* dá para verificar, baixar e instalar. Antes de instalar ele confere o sha256 do arquivo, o pacote e a assinatura.
- **Conta Cloudflare (opcional):** sincroniza conversas e configurações entre aparelhos por um Worker seu ([cloud/](cloud/README.md)).
- **Segurança:** aprovação antes de ações sensíveis; chaves criptografadas no Keystore e nunca sincronizadas.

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

Requisitos: JDK 17+, Android SDK 35 com Build Tools 35.0.0 e Node 20+.

```powershell
cd web; npm install; cd ..
.\gradlew.bat :app:assembleDebug        # roda o build do React automaticamente
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

- Só a interface: `cd web; npm run dev` (abre no navegador com dados simulados).
- Teste com pessoas simuladas: `cd web; npm run personas`. Sete perfis (de uma senhora usando IA pela primeira vez a um programador apressado) usam a interface simulada com toque, digitação humana e erros de digitação, e o script gera `web/e2e/output/RELATORIO.md` com capturas. Usa o Chrome ou Edge instalado (`CHROME_PATH` para outro caminho); `npm run personas -- cida rafa` roda só alguns.
- Pular o build web no Gradle: `-PskipWeb`.
- Testes: `.\gradlew.bat :app:testDebugUnitTest -PskipWeb`. Com o Worker rodando (`cd cloud; npm run dev`), defina `DIGIT_SYNC_URL=http://127.0.0.1:8787` para incluir o teste de integração.
- Testes no aparelho (navegador interno e web, precisa de internet): `.\gradlew.bat :app:connectedDebugAndroidTest -PskipWeb`. **Atenção:** ao final o Gradle desinstala o app, e os dados do Digit no celular são apagados.
- Publicar uma versão: suba `versionCode`/`versionName` em `app/build.gradle.kts` e crie um release no GitHub com o APK anexado (tag como `v0.5.0`). O app compara a tag com a versão instalada. Todas as versões precisam ser assinadas com a **mesma chave**, senão o Android recusa a atualização por cima.

## Primeiro uso (no celular)

1. **Configurações › Modelos**: escolha um preset, cole a chave e toque em *Salvar e testar chat*. Use *Usar* para trocar o modelo ativo (ou toque no nome do modelo no topo do chat para trocar rápido). *Testar chat* checa se ele devolve texto; *Testar ações* checa se ele chama uma ferramenta de teste, sem executar nada no celular. Se uma resposta falhar, toque em *Tentar de novo* no chat. No Workers AI, troque `SEU_ACCOUNT_ID` na URL.
2. **Configurações › Permissões**: ative *Digit — agente* em Acessibilidade. Em Xiaomi/HyperOS, se aparecer "configuração restrita", vá em Info do app › ⋮ › *Permitir configurações restritas*.
3. Permita notificações: é por elas que você acompanha e aprova ações enquanto o agente está em outro app.
4. Opcional, **APIs**: cadastre tokens (ex.: `github`). O agente usa `http_request` com `secret: "github"` e nunca vê o token.
5. Opcional, **Conta**: publique o [backend](cloud/README.md) e entre para sincronizar.
6. Opcional, **Configurações › Agente › Instruções do chat**: escreva ou toque nos atalhos (respostas curtas, listas, tom informal…) para definir como o Digit responde nas próximas mensagens. O chat comum não precisa da permissão de Acessibilidade.

## Segurança

- Pede confirmação antes de `shell`, `http_request` que não seja GET, ligações (`tel:`), bloquear a tela e o menu de energia. Dá para desligar em *Agente*.
- O prompt manda o modelo parar antes de compras, pagamentos e mensagens a terceiros, e ignorar ordens que apareçam na tela.
- Não é uma sandbox: com a Acessibilidade ativa, o app opera qualquer app. Use provedores em que você confia.

## Licença

MIT
