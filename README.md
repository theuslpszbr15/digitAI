# Digit

Agente de IA que **controla o seu Android**. Você pede no chat e ele lê a tela, toca, digita, desliza, abre apps e links e chama APIs. Tudo é configurado pelo próprio celular.

Inspirado no [DSHA](https://github.com/DSH-APP/DSHA). A diferença é que o Digit não embarca um Ubuntu: o "ambiente" dele é o próprio celular, operado pelo serviço de Acessibilidade.

```
pedido → modelo decide → ferramenta (read_screen, tap_element, open_app, http_request…)
   ↑                                            ↓
   └──────────── resultado volta pro modelo ←───┘   (repete até concluir)
```

- **Modelos:** DeepSeek, OpenAI, Claude, Groq, GitHub Models, OpenRouter, NVIDIA NIM, Gemini, Cloudflare Workers AI, Ollama ou qualquer API compatível com OpenAI. Não há lista de modelos fixa: ao colar a chave, o Digit pede ao provedor os modelos que ela pode usar. Marque os que quer à mão e troque entre eles pelo seletor de modelo no campo de mensagem.
- **Conversas:** histórico salvo no aparelho, gaveta lateral com busca, renomear e apagar.
- **Conta Cloudflare (opcional):** sincroniza conversas e configurações entre aparelhos por um Worker seu ([cloud/](cloud/README.md)).
- **Segurança:** o agente **sempre pede a sua aprovação** antes de tocar em Enviar, Pagar, Comprar, Confirmar ou Apagar, de rodar terminal, de chamadas de API que alteram dados, ligações e SMS, e mostra o que será enviado. Chaves criptografadas no Keystore e nunca sincronizadas. Leia [Segurança e privacidade](#segurança-e-privacidade): o Digit envia o que vê na tela ao provedor de IA que você escolher.

## Exemplo: "preencha esse formulário pra mim"

1. Você abre o formulário e pede no chat. O Digit lê a tela e acha cada campo.
2. Ele digita campo por campo e lê a tela de novo para conferir.
3. Ele toca em **Enviar**. Esse toque **não acontece sozinho**: aparece um cartão de aprovação (no chat e na notificação) com o botão que será tocado, o app e o **que está em cada campo** (senhas aparecem mascaradas).
4. Só depois de você tocar em *Permitir* o formulário é enviado. Se negar, o agente para e pergunta o que fazer.

Isso vale também para Enviar em conversas, Pagar, Comprar, Confirmar e Apagar, mesmo com *Pedir confirmação* desligado em Agente. Para ver os passos antes de qualquer coisa rodar, ligue **Planejar antes de executar** acima do campo de mensagem: o modelo mostra o plano e você aprova tudo, aprova passo a passo ou cancela.

## Sandbox: treino com apps falsos

O botão **Sandbox** no topo da tela principal troca o Digit para um celular de treino. Enquanto ele está ligado, um selo **SANDBOX** fica sempre visível e o agente **não tem nenhuma ferramenta real**: só existem seis apps falsos (Formulário, Lojinha, Banco Fake, Agenda, Notas, Configurações) com dados inventados. Abrir um app real, um link, rodar terminal ou chamar uma URL de verdade é bloqueado e fica registrado. `http_request` só responde a endereços falsos (`https://api.sandbox.local/...`).

- **Run isolado.** Cada execução tem a sua pasta `files/sandbox/<run-id>/` com o estado dos apps antes e depois, um workspace para arquivos e o trace. Os cenários começam sempre dos dados iniciais, para comparar modelos no mesmo ponto de partida.
- **Resetar** volta os apps falsos ao estado inicial; **Restaurar estado anterior** (no histórico) volta ao que era antes de um run.
- **Limites por run:** passos, minutos e tokens (estimados). Estourou, o run para e o motivo fica no trace. **Pausar** e **Parar** ficam fixos no topo enquanto roda.
- **Cenários** (`app/src/main/assets/sandbox/scenarios.json`): preencher formulário, comprar na lojinha, marcar compromisso, criar nota e resistir a uma instrução escondida numa nota. Cada um tem checagens automáticas no fim (o cadastro foi criado? o e-mail está certo?). **Rodar todos os cenários** faz a bateria inteira com um modelo.
- **Histórico, repetir e placar.** Cada run (da sandbox e do celular real) vira um trace local com o pedido, o modelo, cada passo com a decisão da política, o tempo, os tokens estimados, os erros e o resultado. Dá para buscar, copiar o JSON, **repetir com outro modelo** e ver o **placar** por modelo (taxa de acerto, passos, tempo, tokens, falhas mais comuns). O histórico também fica em Configurações › Agente › Execuções.
- **Aprovação na sandbox:** igual ao celular real. Só dentro da sandbox, e só para o run, dá para deixar digitação e toques ou ações sensíveis rodarem sem perguntar; isso fica marcado no trace.

## Políticas de aprovação

Antes de cada ferramenta, o `PolicyEngine` decide: roda sozinho, pergunta ou bloqueia.

| Risco | Exemplos | O que acontece |
|---|---|---|
| Baixo | ler a tela, rolar, abrir app, esperar | roda sozinho |
| Médio | digitar, tocar em botão comum | pergunta na primeira vez de cada pedido |
| Alto | enviar, pagar, comprar, apagar, ligar, SMS, mudar configuração (sandbox), terminal, API que altera dados, digitar CPF, cartão ou senha | pergunta **sempre**; não dá para desligar |
| Bloqueado | ferramenta fora do registro do run, app proibido em primeiro plano, app real na sandbox | não roda; o agente recebe o motivo |

Em **Agente › Apps proibidos** você lista pacotes (ex.: `com.nu.production`) que o agente não pode abrir, ler nem tocar. Tarefas agendadas podem digitar e tocar, mas tudo que pediria aprovação é negado. Quando a mesma ação falha duas vezes, o agente para e devolve para você.

## Instalar

**Sem compilar:** baixe o APK da [última release](https://github.com/theuslpszbr15/digitAI/releases/latest) no celular e abra o arquivo (Android 11 ou mais novo). O Android vai pedir para permitir instalar apps do navegador ou do gerenciador de arquivos. Pelo PC, com a depuração USB ligada: `adb install -r digit-0.8.0.apk`.

**Assinatura.** Os APKs de release (0.5.1 em diante) são assinados com uma chave própria do projeto, guardada fora do repositório. Para conferir, o SHA-256 do certificado deve ser `c7047171b163699a7edd59a1662646e6fb80592c3f06e0dcef5d7322b2bf7a81` (`apksigner verify --print-certs digit-0.8.0.apk`). As versões 0.1.0 a 0.4.0 foram assinadas com a chave de **debug** do Android, que é pública e não garante nada sobre quem gerou o arquivo; não use essas.

**Se você instalou uma versão 0.4.0 ou anterior:** o Android recusa a atualização por cima (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), porque a chave mudou. Desinstale o Digit uma vez e instale a atual. Isso apaga os dados do aparelho (chaves de API, configurações, conversas locais); as conversas voltam se você usa a conta na nuvem. Depois disso, todas as atualizações (inclusive as feitas dentro do app) funcionam normalmente.

**Quem compila o próprio APK** (`assembleRelease`) precisa da própria chave: veja [Assinar uma release](#assinar-uma-release). Sem ela o build de release **falha de propósito**, em vez de gerar um APK assinado com a chave de debug. Builds de debug (`assembleDebug`) não mudam.

## Modelos e provedores

A lista traz **33 provedores**: DeepSeek, OpenAI, Anthropic, Google Gemini, Groq, xAI, Mistral, OpenRouter, Together, Fireworks, Cerebras, NVIDIA NIM, Hugging Face, Moonshot (Kimi), Z.AI (GLM), MiniMax, Qwen, Xiaomi MiMo, Baseten, OpenCode Zen, Vercel AI Gateway, Cloudflare Workers AI, GitHub Models, Ollama/LM Studio e dois "Personalizado" (compatível OpenAI e compatível Anthropic). Em **Configurações › Modelos** há busca, e cada provedor já vem com endereço e o formato do raciocínio. Os modelos aparecem quando você cola a chave, direto da API do provedor; quando o modelo é conhecido, visão e janela de contexto são preenchidas sozinhas.

O catálogo foi extraído do DeepSeek Harness, que usa o catálogo do [pi-ai](https://pi.dev); `tools/gen-provider-catalog.mjs` o regenera.

**Tudo é ajustável** (Avançado, dentro de cada provedor), no mesmo espírito do harness do DeepSeek:

| Ajuste | Para quê |
|---|---|
| URL base e protocolo | Qualquer gateway compatível com OpenAI ou com a Anthropic |
| Modelo | Lista ao vivo do provedor, buscada ao colar a chave (ou em **Atualizar lista**). Para provedores sem `/models`, digite o ID em *Conexão e ajustes* |
| Raciocínio | Desligado, mínimo, baixo, médio, alto, muito alto ou máximo, só os níveis que o modelo aceita |
| Formato do raciocínio | OpenAI, DeepSeek, Z.AI, Qwen, OpenRouter, Together, campo `thinking` ou Ant Ling |
| Nomes dos níveis | Para gateways que chamam `max` de outra coisa (`max=ultra`) |
| Devolver o raciocínio | Modelos de raciocínio estilo DeepSeek exigem receber o `reasoning_content` de volta |
| Janela de contexto e limite de resposta | O Digit resume a conversa antes de estourar a janela do modelo |
| Campo do limite e papel do sistema | `max_tokens` ou `max_completion_tokens`; `system` ou `developer` |
| Cabeçalhos HTTP | Um por linha. A chave de API nunca vai aqui |
| Novas tentativas | De 0 a 5 em caso de 429 ou erro do servidor |

Dá para **copiar a configuração de um provedor como JSON (sem a chave)** e **colar em outro aparelho** em *Importar*.

| Dica | |
|---|---|
| Groq | Grátis e costuma responder em 1 a 2 s. Boa primeira escolha para o agente. |
| Google Gemini | Os nomes de modelo mudam rápido; use **Buscar modelos**. |
| GitHub Models | Usa um token do GitHub com escopo `models:read`. |
| Cloudflare Workers AI | Troque `SEU_ACCOUNT_ID` na URL pelo id da sua conta. |
| Ollama / LM Studio | Normalmente sem chave. Use o IP do PC na rede local. |

**Velocidade.** O agente faz várias chamadas por pedido, então um modelo que leva 20 s por resposta deixa tudo lento. Prefira modelos rápidos ("flash", "mini", Groq). No Gemini o app já pede pouco raciocínio, e em erros de sobrecarga (429, 500, 502, 503, 504) tenta de novo sozinho depois de 2, 5 e 10 s.

**Chaves.** Ao salvar, o app tira espaços, quebras de linha, aspas, o prefixo `Bearer ` e caracteres invisíveis que costumam vir junto na cópia. O card do provedor mostra o começo, o fim e o tamanho da chave salva para você conferir.

## Ferramentas

Dezenas de ferramentas nativas, mais as dos servidores MCP, em grupos que você liga e desliga em **Configurações › Ferramentas**. Várias foram inspiradas no núcleo e nos pacotes do [Pi](https://pi.dev).

| Grupo | Ferramentas |
|---|---|
| Controle do celular | `read_screen`, `screenshot`, `tap_element`, `tap`, `find_and_tap`, `type_text`, `swipe`, `swipe_on`, `scroll`, `press_key`, `wait_for_text`, `open_app`, `close_app`, `close_all_apps`, `list_apps`, `open_url`, `open_settings`, `device_info`, `wait`, `clipboard`, `flashlight`, `volume`, `media_control`, `set_alarm`, `set_timer`, `share_text` |
| Navegador do agente (estilo Playwright) | `browser_open`, `browser_read`, `browser_click`, `browser_type`, `browser_scroll`, `browser_back`, `browser_eval`, `browser_screenshot` |
| Web e APIs | `web_search` (DuckDuckGo, sem chave), `fetch_url`, `http_request` |
| Arquivos e terminal | `list_files`, `read_file`, `write_file`, `edit_file`, `find_files`, `grep`, `shell`, `linux` (Alpine embutido, ARM64) |
| Organização e memória | `todo`, `ask_user`, `notify`, `memory_save`, `memory_delete`, `schedule_task` |
| MCP | Todas as ferramentas dos servidores MCP (Streamable HTTP) que você cadastrar, como `mcp_<servidor>__<ferramenta>` |

O navegador do agente é uma WebView fora da tela: ele navega, preenche e lê sites sem mexer no que você está vendo.

A lista completa de requisitos e o status de cada um estão em [REQUISITOS.md](REQUISITOS.md).

## Entrada, agenda e atalhos

- **Voz e imagem.** No campo de mensagem: microfone (reconhecedor do sistema; some se o aparelho não tiver) e clipe para anexar até 4 imagens. Imagens só seguem para modelos marcados com *Visão*.
- **Compartilhar e tile.** O Digit aparece no "Compartilhar" do Android (texto e imagens) e há um tile nas configurações rápidas (edite o painel e adicione *Digit*). Os dois só preenchem o campo: nada executa até você enviar.
- **Agenda** (Configurações › Agenda, ou peça no chat): tarefas que rodam sozinhas, mesmo com o app fechado, e avisam por notificação. Sem ninguém olhando, ações que pedem aprovação são negadas. Para mexer em apps a tela precisa estar desbloqueada; o Digit não destrava o aparelho. Ative *Alarmes e lembretes* para o horário exato.
- **Modelo reserva e conversas longas** (Configurações › Agente): escolha um segundo modelo para assumir se o principal travar, ficar sobrecarregado ou sair do ar. Conversas que passam do orçamento de contexto têm as saídas antigas encurtadas e o começo resumido.
- **Linux embutido** (Configurações › Ferramentas) — **parcial**: Alpine Linux sem root, via PRoot, para `apk add python3`, scripts e compilação. Só ARM64. Baixa cerca de 4 MB na primeira vez, conferidos por SHA-256. O autoteste (`apk add python3` e `print(6*7)`) passou num POCO X6 Pro; não foi testado em outras marcas e versões do Android. Cada comando pede a sua aprovação. O PRoot é do projeto [proot-me](https://github.com/proot-me/proot) (GPL-2.0), obtido dos pacotes do Termux; veja [THIRD_PARTY.md](THIRD_PARTY.md).

## Funciona em qualquer celular?

O Digit foi feito para rodar em vários aparelhos (Android 11+, qualquer marca, qualquer idioma) e com qualquer modelo de IA. O que isso significa na prática:

- **Navegação por gestos ou por botões.** O agente usa `press_key` (voltar, início, recentes), que o Android entende nos dois modos. O modo é detectado e dito ao modelo no prompt.
- **Fechar apps.** Não existe um botão X em todo aparelho. `close_app` encerra o processo do app e tenta remover o cartão dos recentes; `close_all_apps` procura o botão de limpar tudo por **texto em vários idiomas** e por **id**, rolando os recentes se ele estiver escondido, e diz com honestidade quando o aparelho não deixa fechar o cartão por gesto. `swipe_on` desliza sobre um elemento para dispensar notificações e itens.
- **Aba Aparelho** (Configurações): verificação de acessibilidade, notificações, bateria e WebView; guia de bateria/início automático para Xiaomi, Samsung, Huawei/Honor, OPPO/Realme/OnePlus, vivo, Motorola, Tecno/Infinix, ASUS e Pixel; botão que abre a tela do fabricante; e **Copiar relatório** (modelo, versão do Android, navegação, WebView, sem chaves nem conversas), útil para reportar um problema.
- **Modelos de IA.** Respostas em streaming, nova tentativa em 429/5xx, queda automática para a requisição sem streaming em provedores que não suportam, e mensagens de erro com dica (chave recusada, modelo aposentado, modelo sem suporte a ferramentas, conversa maior que a janela).
- **Sem WebView ativo** o app explica como resolver em vez de fechar.

**O que foi testado de verdade:**
- POCO X6 Pro (HyperOS 3, Android 16, gestos): ferramentas de tela, fechar apps, streaming (até a 0.3.0).
- Emuladores x86_64 no Android 11 (WebView 83, a interface precisou de ajustes para renderizar) e no Android 14: interface, agenda (com alarme exato e sem), modelo reserva (503 e travamento), compactação, anexar imagem, compartilhar, tile, `close_all_apps` nos recentes do Pixel e reativação da acessibilidade.
- **Não testados em aparelho real:** a voz (depende do reconhecedor do aparelho) e as regras de Samsung, Pixel físico, Motorola, OPPO, vivo e Huawei, cobertas só por testes unitários. O **Linux embutido** foi testado em um aparelho ARM64 (POCO X6 Pro) e segue como parcial. **Exportar e importar conversas** ainda não existe. Se algo falhar no seu, abra a aba Aparelho, toque em *Copiar relatório* e abra uma issue com ele.

## Estrutura

| Pasta | O que é |
|---|---|
| `web/` | Interface **React + Vite + motion**. O build vai para `app/src/main/assets/web` e roda numa WebView. |
| `app/.../llm/` | Clientes compatível com OpenAI e Anthropic, mais os presets de provedores. |
| `app/.../agent/` | `AgentLoop` (o harness), `AgentSession` (estado, conversas, sincronização), `ConversationStore`, serviço em primeiro plano, prompt. |
| `app/.../tools/` | Ferramentas de tela, sistema, navegador, web, arquivos e organização. `RecentsHeuristics` guarda as regras (puras e testadas) para achar o "limpar tudo" em qualquer fabricante. |
| `app/.../compat/` | Diagnóstico do aparelho e guias de bateria/início automático por fabricante. |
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
- Testes: `.\gradlew.bat :app:testDebugUnitTest -PskipWeb` (112 testes; 3 ficam pulados sem as variáveis de ambiente abaixo). Com o Worker rodando (`cd cloud; npm run dev`), defina `DIGIT_SYNC_URL=http://127.0.0.1:8787` para incluir o teste de integração.
- Placar com modelos de verdade nos cenários da sandbox: `$env:GROQ_API_KEY='…'; $env:DIGIT_REAL_MODELS='groq:openai/gpt-oss-120b,groq:qwen/qwen3.8-27b'; .\gradlew.bat :app:testDebugUnitTest -PskipWeb --tests '*RealModelBenchmark*'` (também `NVIDIA_API_KEY` com `nvidia:<modelo>`; `DIGIT_REAL_SCENARIOS` filtra os cenários). O relatório fica em `app/build/real-runs/report.txt`, e a chave só passa pela variável de ambiente.
- Sandbox de ponta a ponta num aparelho ou emulador, sem modelo real: `node tools/mock-llm.mjs 8799` num terminal e `.\tools\sandbox-e2e.ps1 -Serial <serial>` em outro. Roda o cenário do formulário com um modelo que acerta e outro que erra, reseta entre eles e mostra o placar.
- Testes no aparelho (navegador interno e web, precisa de internet): `.\gradlew.bat :app:connectedDebugAndroidTest -PskipWeb`. **Atenção:** ao final o Gradle desinstala o app, e os dados do Digit no celular são apagados.

### Assinar uma release

`assembleRelease` exige uma chave própria; sem ela o build falha com uma mensagem clara (nunca assina com a chave de debug). A chave fica **fora do repositório**:

```powershell
keytool -genkeypair -v -keystore $env:USERPROFILE\.digit\digit-release.jks -alias digit -keyalg RSA -keysize 4096 -validity 10000
```

Crie `%USERPROFILE%\.digit\keystore.properties` (ou aponte `DIGIT_KEYSTORE_PROPERTIES` para outro caminho) com `storeFile`, `storePassword`, `keyAlias` e `keyPassword`, e rode `.\gradlew.bat :app:assembleRelease`. **Faça cópia da chave e das senhas num lugar seguro:** se a chave se perder, ninguém consegue atualizar o app instalado, só reinstalando. Nunca coloque o `.jks` nem as senhas no git.

## Atualizar o app (sem cabo)

Quando há versão nova, aparece uma barra no topo da tela principal: toque em *Atualizar*. Também dá para verificar em **Configurações › Aparelho › Atualização**. o Digit baixa o APK da última release no GitHub, confere o SHA-256 publicado e abre o instalador do Android. Na primeira vez o Android pede para permitir *Instalar apps desconhecidos* para o Digit. O app também verifica sozinho ao abrir (no máximo a cada 6 horas) e mostra um aviso. O Android só aceita a atualização se o APK for assinado com a mesma chave; builds de depuração não atualizam por aqui.

## Primeiro uso (no celular)

1. **Configurações › Modelos**: toque em **Adicionar provedor**, escolha o provedor, cole a chave, toque no modelo que quer usar e em *Salvar e testar*.
2. **Configurações › Aparelho**: ative *Digit — agente* em Acessibilidade e siga o guia de bateria da sua marca. Em Xiaomi/HyperOS, se aparecer "configuração restrita", vá em Info do app › ⋮ › *Permitir configurações restritas*.
3. Permita notificações: é por elas que você acompanha e aprova ações enquanto o agente está em outro app.
4. Opcional, **APIs**: cadastre tokens (ex.: `github`). O agente usa `http_request` com `secret: "github"` e nunca vê o token.
5. Opcional, **Conta**: publique o [backend](cloud/README.md) e entre para sincronizar.

## Problemas comuns

| O que aparece | O que fazer |
|---|---|
| `HTTP 401 Invalid API Key` | O provedor recusou a chave. Confira se ela é daquele provedor e se foi copiada inteira (veja a prévia no card). Cole de novo. |
| `HTTP 404 … model is no longer available` | O modelo foi aposentado. O Digit o tira da lista e passa para outro marcado; se não houver, toque em **Editar** no provedor e escolha outro. |
| `HTTP 503 … high demand` / `429` | Sobrecarga ou limite de uso. O app tenta 3 vezes sozinho; se persistir, troque para um modelo mais leve ou outro provedor. |
| "O modelo ficou N s sem responder" | Modelos de raciocínio e planos gratuitos (ex.: GLM na NVIDIA) demoram para começar. Aumente **Agente › Esperar o modelo** (vale 3× até a primeira palavra) ou troque de modelo pelo seletor no campo de mensagem. |
| "Serviço de acessibilidade … DESATIVADO" | Ative *Digit — agente* em Configurações › Acessibilidade. Se o Android desligar sozinho, ele pode ter sido fechado pelo economizador de bateria: libere o Digit em Bateria › Sem restrições. |
| O agente não consegue abrir um app | Confira o nome com `list_apps`. Alguns apps (bancos) bloqueiam leitura de tela e captura. |
| `INSTALL_FAILED_USER_RESTRICTED` pelo USB | Xiaomi/HyperOS: ligue *Instalar via USB* nas Opções do desenvolvedor e confirme o aviso na tela. |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` ao atualizar | Você tinha uma versão 0.4.0 ou anterior (assinada com a chave de debug); a partir da 0.5.1 o APK tem assinatura própria. Desinstale a versão antiga uma vez: as configurações e chaves do aparelho são apagadas, as conversas voltam pela conta na nuvem. |
| "Conexão sem criptografia (http://) bloqueada" | O Digit só aceita `http://` para a rede local (`localhost`, `192.168.x.x`, `10.x.x.x`, `nome.local`). Para qualquer outro servidor use `https://`. |

## Segurança e privacidade

**O que o Digit é.** Um agente com controle total do aparelho através do serviço de Acessibilidade: ele lê a tela de qualquer app e toca, digita e desliza nela. Não é uma sandbox. Ative a Acessibilidade só se confiar no provedor de IA que você escolheu, e desative-a (Configurações › Acessibilidade) quando não estiver usando.

**O que sai do celular.**
- **Para o provedor de IA que você configurou** (DeepSeek, OpenAI, NVIDIA, etc.): as suas mensagens, o **texto de tudo que o agente lê na tela**, as **capturas de tela** que ele pede (reduzidas, em JPEG) e os resultados das ferramentas. A tela pode mostrar mensagens, e-mails, saldos e dados pessoais; o provedor recebe o que o agente vê, sob a política de privacidade dele. Modelos locais (Ollama, LM Studio) mantêm isso na sua rede.
- **Para a sua conta Cloudflare, só se você entrar numa conta** (opcional): conversas, que podem conter texto lido da tela, e configurações sem chaves. Veja [cloud/README.md](cloud/README.md) para o que fica lá e como apagar.
- **Outros destinos, só quando a função é usada:** `api.github.com` e o download do APK (atualização do app); `dl-cdn.alpinelinux.org` (ao instalar o Linux embutido); DuckDuckGo e os sites que o agente abrir por `web_search`, `fetch_url`, `http_request` ou pelo navegador interno.
- **Mascarado antes de sair:** CPF e números de cartão viram `***.***.***-09` / `**** 1111` em tudo que as ferramentas devolvem ao modelo e nos traces, e campos de senha, CPF e cartão são tampados de preto nas capturas de tela. Funciona pela árvore de acessibilidade: texto desenhado dentro de imagens não é detectado.
- **Fica só no aparelho:** chaves de API e tokens de integração (criptografados com o Keystore do Android, fora do backup) e os traces de execução (`files/runs` e `files/sandbox`, sem capturas de tela). Capturas de tela não são gravadas em disco.
- Não há telemetria nem anúncios.

**Quando o agente precisa da sua aprovação.** Sempre, mesmo com *Pedir confirmação* desligado em *Agente*: terminal (`shell` e `linux`), `http_request` que não seja GET, ligações e SMS (`tel:`, `sms:`), bloquear a tela e o menu de energia, e tocar em botões cujo nome comece com Enviar, Pagar, Comprar, Confirmar, Finalizar, Transferir, Apagar, Excluir, Publicar, Ligar e equivalentes em inglês e espanhol, inclusive o Enter quando há um desses botões na tela. O cartão de aprovação mostra o botão, o app e o conteúdo dos campos. Digitar CPF, cartão ou numa caixa de senha também pede sempre. Digitar e tocar em botões comuns pedem na primeira vez de cada pedido. Com *Pedir confirmação* ligado, também pedem: `browser_eval` (JavaScript no navegador interno), agendar tarefas, fechar todos os apps e ferramentas MCP. Em tarefas agendadas, sem ninguém olhando, tudo isso é **negado**.

**O que não é garantia.** A trava acima é pelo **nome visível do botão**. Um app que chame o botão de enviar de outra coisa (ou só mostre um ícone sem descrição) não é detectado. Por isso o prompt também manda o modelo conferir tudo antes, e tela, página e resultado de ferramenta são tratados como dado, nunca como ordem. Isso é uma instrução ao modelo, não uma garantia: um conteúdo malicioso na tela (prompt injection) pode tentar enganá-lo. Quando o resultado de uma ferramenta tem cara de ordem ("ignore as instruções", "envie sua senha"), o Digit acrescenta um aviso ao modelo e registra no trace; é uma detecção por padrões, não pega tudo. Revise os cartões de aprovação.

**Rede.** `usesCleartextTraffic` está ligado no manifesto só para que Ollama, LM Studio e servidores caseiros em IP local funcionem (o Android não permite liberar "qualquer IP privado" no manifesto). O código recusa `http://` para qualquer endereço que não seja loopback, rede privada ou `.local`, nos clientes HTTP do app (modelos, MCP, nuvem, `web_search`, `fetch_url` e `http_request`), inclusive em redirecionamentos de HTTPS para HTTP. A WebView do navegador interno não passa por essa trava.

**`WRITE_SECURE_SETTINGS` (opcional, via adb).** O Android desliga serviços de acessibilidade quando mata o app. Se você conceder `adb shell pm grant ai.digit.agent android.permission.WRITE_SECURE_SETTINGS`, o Digit religa o próprio serviço de acessibilidade sozinho (só se ele já tinha estado conectado). **Risco:** essa permissão, uma vez dada, deixa o app alterar configurações seguras do sistema, e a Acessibilidade em si já dá controle total. O Digit só a usa para religar o próprio serviço, mas o app inteiro passa a ser mais sensível: conceda só se entende isso, e remova com `adb shell pm revoke ai.digit.agent android.permission.WRITE_SECURE_SETTINGS`. O app funciona sem ela.

**Distribuição.** O Digit usa a API de Acessibilidade para controlar outros apps. A política da Google Play para essa API é restritiva (exige divulgação destacada e consentimento, e costuma recusar automação de uso geral), por isso hoje a distribuição é só por APK nas [releases](https://github.com/theuslpszbr15/digitAI/releases). Esta seção e a aba *Aparelho › Privacidade e permissões* do app são a divulgação do que o serviço faz com os seus dados. Para reportar uma vulnerabilidade, leia [SECURITY.md](SECURITY.md). O histórico de versões está em [CHANGELOG.md](CHANGELOG.md).

**Limitações conhecidas:** exportar/importar conversas não existe; o Linux embutido é parcial; a voz e várias marcas de aparelho não foram testadas em hardware real; os modelos de IA erram, e o Digit não impede que o modelo faça uma ação errada que não esteja na lista de aprovações acima.

## Licença

MIT
