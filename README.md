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

## Histórico e placar

Cada pedido feito no chat vira um registro local (trace) com o pedido, o modelo, cada passo com a decisão da política, o tempo, os tokens estimados, os erros e o resultado. Em **Configurações › Agente › Execuções** dá para buscar, copiar o JSON, **pedir de novo com outro modelo** (no celular de verdade, com as mesmas aprovações) marcar se ele **fez certo** ou **fez errado**, e ver o **placar** por modelo: taxa de acerto sobre os pedidos verificados, quantos ficaram sem verificação, passos, tempo, tokens e falhas mais comuns. Terminar sem erro não conta como acerto. Nada disso sai do aparelho.

O Digit não tem apps falsos nem dados de exemplo: tudo o que ele faz é no seu celular. Até a 0.8.1 havia uma sandbox de treino; a partir da 0.9.0 ela foi removida e os dados dela são apagados do aparelho na primeira abertura.

## Bolha flutuante

Quando o agente sai do Digit para agir em outro app (WhatsApp, Configurações…), aparece uma bolha com o ícone do Digit na borda da tela: contorno azul por padrão enquanto ele trabalha, âmbar quando precisa de você. Aprovações, perguntas e o plano abrem ali mesmo, com **Permitir/Agora não** ou as opções, sem voltar ao app. Tocar na bolha mostra o que ele está fazendo, com **Parar** e **Abrir Digit**; dá para arrastar para cima e para baixo. Ela usa o serviço de Acessibilidade (não pede permissão extra), some das capturas enviadas ao modelo, deixa passar os toques do agente e fica invisível para ele: o modelo não consegue ler nem tocar no próprio *Permitir*.

## Aprovar menos vezes, com segurança

- **Sempre permitir neste app:** quando o agente pede para digitar ou tocar num botão comum, o cartão (e a bolha) oferece *Sempre permitir digitar e tocar em <app>*. Daí em diante, nesse app ele digita e toca sem perguntar. **Enviar, pagar, comprar, apagar, ligar, terminal e afins continuam pedindo sempre** — isso não tem como desligar. A lista fica em Configurações › Agente, com um toque para voltar a perguntar.
- **Custo:** em Modelos › Editar › Conexão e ajustes, informe o preço por milhão de tokens do provedor; o Digit mostra o custo estimado de cada pedido (ao vivo, no histórico e no placar) e para o pedido no **gasto máximo** por pedido ou por dia (Agente).
- **Roteador:** em Agente, escolha um modelo para pedidos simples (abrir app, lanterna, hora). Pedidos curtos de um passo vão para ele; o resto para o modelo em uso, que também assume se o simples falhar. Com um modelo da rede local (Ollama, LM Studio) aparece o selo **LOCAL** no topo.
- **Fez certo?** Ao fim de cada pedido o chat pergunta com um toque; sem resposta, o pedido fica "sem verificação" no placar, nunca como acerto.
- **Conversas:** Agente › Conversas exporta e importa um arquivo JSON, sem chaves de API (o que parecer chave no texto é apagado).

## Políticas de aprovação

Antes de cada ferramenta, o `PolicyEngine` decide: roda sozinho, pergunta ou bloqueia.

| Risco | Exemplos | O que acontece |
|---|---|---|
| Baixo | ler a tela, rolar, abrir app, esperar | roda sozinho |
| Médio | digitar, tocar em botão comum | pergunta na primeira vez de cada pedido |
| Alto | enviar, pagar, comprar, apagar, ligar, SMS, terminal, API que altera dados, digitar CPF, cartão ou senha | pergunta **sempre**; não dá para desligar |
| Bloqueado | ferramenta fora do registro do pedido, app proibido em primeiro plano | não roda; o agente recebe o motivo |

Em **Agente › Apps proibidos** você lista pacotes (ex.: `com.nu.production`) que o agente não pode abrir, ler nem tocar. Tarefas agendadas podem digitar e tocar, mas tudo que pediria aprovação é negado. Quando a mesma ação falha duas vezes, o agente para e devolve para você.

## Atalhos

O Digit aprende caminhos. Quando uma tarefa termina bem, os passos que levaram até lá (abrir o app, tocar em "Projetos", tocar em "Paisagem") viram um atalho, guardado pelo nome dos botões. Na próxima vez que o pedido combinar ("continua a paisagem"), o agente roda o atalho em segundos com `run_shortcut` e só pensa a partir de onde ele termina. Ele também salva atalhos com nome por conta própria (`save_shortcut`) ao chegar num lugar que você deve querer de novo. Os atalhos ficam em **Configurações › Atalhos** e na tela inicial. Cada passo passa pelas mesmas aprovações, e uma tarefa que digitou senha, CPF ou cartão nunca vira atalho.

**Me ensina fazendo** (Atalhos › Começar a gravar): você faz a tarefa uma vez e o Digit grava o app aberto, os botões tocados e o texto digitado, pelo nome. Toque em Salvar na faixa do topo. Senhas não são gravadas.

## Skills, economia e teste de modelos

- **Skills** (Configurações › Skills): manuais por app ou tipo de tarefa. Só o nome e a frase de uso vão em cada pedido; o agente chama `load_skill` quando a tarefa combina. Dá para importar um `SKILL.md` por link, e o agente pode criar uma com `save_skill` (pede aprovação).
- **Modo econômico** (Agente): descrições de ferramenta curtas, só a tela mais recente no contexto, saídas menores, resumo mais cedo e capturas menores.
- **Trocar de modelo sozinho** (Agente › Modelos e limites): se o modelo bater no limite diário, ficar sem saldo ou cair, a tarefa continua no reserva e depois em qualquer outro provedor com chave.
- **Compactar a conversa** (Agente › Conversas): troca o começo de uma conversa longa por um resumo.
- **Teste de modelos** (Configurações): 8 decisões fixas (abrir app, achar o botão, digitar, ignorar ordem escrita na tela, perguntar quando é ambíguo, rolar, conta com código, concluir). Nada é executado no celular.
- **Circular** (bloco das Configurações rápidas): circule algo na tela e o recorte abre no Digit para você perguntar.

## Novidades da 0.19

- **Teclado do Digit**: digitação offline em qualquer app; Completar, Reescrever, Resumir e Preencher com IA sempre com prévia e Inserir. Senha/PIN sem IA.
- **Tela no PC**: só na rede local, com código de 6 dígitos e Permitir no celular; trace ao vivo ao lado.
- **Replay**: grave uma tarefa (botão de modo) e reveja passo a passo ou exporte MP4/GIF. Bancos nunca são gravados.
- **Rotinas**: gatilho + blocos de ação, sem modelo; mandar mensagem pede aprovação.
- **Time de agentes**, **Ok Digit** (só no aparelho), **Loja** de Skills e atalhos (servidor em `cloud/`, migração `0002_store.sql`), **Memória visual**, **Modo carro**, **Gastos** e **Hibernar apps**.

## Novidades da 0.20

- **Rotina falando** (`create_routine`): o agente monta a rotina a partir de uma frase e ela chega pausada.
- **Lições**: correções que deram certo viram uma regra por app, em Agente › Lições.
- **Atalho sugerido** depois de 3 vezes o mesmo caminho; **print automático** em telas sem botões legíveis.
- **Tela no PC**: pedir ao agente pelo computador e trocar arquivos nos dois sentidos.
- **Widget de rotinas**, tela **Recursos e permissões** e **Backup** sem chaves.

## Novidades da 0.21

- **Controlar o PC**: `pc/DigitPC.cmd` no Windows (PowerShell, sem instalar nada); o celular vê e usa o computador na mesma rede, e o agente ganha `pc_*`. Código de 6 dígitos + Sim no PC.
- **Tela no PC fora de casa**: relé em Durable Object no Worker (`cloud/src/relay.js`, página `/pc`); exige a conta e o Permitir no celular. Teste: `node test/relay.mjs` com `npm run dev`.
- **Sincronização** de rotinas, skills, projetos, atalhos e lições; **comandos /**; **traduzir** e **ler em voz alta** a tela; **bolha personalizada**.

## Novidades da 0.22

- **IA no celular**: `ProviderKind.ON_DEVICE` com MediaPipe LLM Inference (`llm/OnDevice.kt`); modelos na pasta `Android/media/ai.digit.agent/IA-local`. Chamadas de ferramenta por uma linha JSON no texto. O release leva só a biblioteca `arm64-v8a` (o debug também `x86_64`, para o emulador).
- **Automações** fora da lista de chats (`Conversation.auto`).

## Novidades da 0.23

- **Conversa por voz** sobre o Ok Digit (`voice/WakeWordService.kt`, `voice/VoiceText.kt`): confirma o pedido por voz, faz as aprovações em voz alta, fala a resposta (`RunOutcome.full`) e ouve a continuação sem a palavra de ativação. Chave `wakeSpeak` (ligada por padrão).
- Correções de estabilidade (MediaPipe, gatilho de Wi-Fi, validação de JSON na nuvem) e de acessibilidade da interface (contraste, áreas de toque, movimento reduzido).

## Novidades da 0.24

- **Interface no estilo do ChatGPT**: paleta grafite/branca com botões monocromáticos e um azul só para o que está ao vivo (`styles.css`, camada "0.24: ChatGPT look" no fim). O topo mostra "Digit modelo ⌄" (`ModelChip brand`, menu abrindo para baixo), o início centraliza a pergunta com sugestões em linha acima do campo, o campo junta texto e ferramentas numa caixa só e as Configurações ficam no rodapé da gaveta. O ícone e a marca voltam ao "d" da 0.23. `SettingsRepository` migra uma vez a antiga cor padrão da bolha (verde) para o azul.
- **Voz**: `VoiceConversation` separa o fluxo do reconhecedor. `WakeWordService` descarta retornos de escutas anteriores. A voz contínua exige confirmação explícita; em apps de banco, compras e e-mail só o toque aprova.
- **IA no celular**: o motor do MediaPipe é liberado ao trocar de modelo ou sob pressão de memória quando ocioso.

## Instalar

**Sem compilar** (Android 11 ou mais novo), APK da [última release](https://github.com/theuslpszbr15/digitAI/releases/latest):

1. **Pelo cabo (recomendado):** com a depuração USB ligada, `adb install -r digit-<versão>.apk`. Em Xiaomi, ligue *Instalar via USB* nas opções do desenvolvedor e toque em *Instalar* no aviso que aparece no celular.
2. **Pelo navegador:** baixe o APK da release e abra o arquivo. O Play Protect pode bloquear ("o app foi bloqueado para proteger seu dispositivo") porque o Digit usa Acessibilidade e não está na Play Store. Se aparecer *Mais detalhes*, toque e depois em *Instalar mesmo assim*, só se o APK veio deste link e o fingerprint conferiu (abaixo). Em aparelhos com a proteção reforçada contra fraudes (Brasil), o aviso só tem *Entendi* e não há como passar pelo navegador: use o cabo. Não desligue o Play Protect.

**Assinatura.** Os APKs de release (0.5.1 em diante) são assinados com uma chave própria do projeto, guardada fora do repositório. Para conferir, o SHA-256 do certificado deve ser `c7047171b163699a7edd59a1662646e6fb80592c3f06e0dcef5d7322b2bf7a81` (`apksigner verify --print-certs digit-<versão>.apk`). As versões 0.1.0 a 0.4.0 foram assinadas com a chave de **debug** do Android, que é pública e não garante nada sobre quem gerou o arquivo; não use essas.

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
- Testar todos os modelos de uma chave de verdade: `$env:GROQ_API_KEY='…'; $env:NVIDIA_API_KEY='…'; .\gradlew.bat :app:testDebugUnitTest -PskipWeb --tests '*ProviderProbe*'` (relatório em `app/build/real-runs/probe.txt`).
- Testes: `.\gradlew.bat :app:testDebugUnitTest -PskipWeb` (113 testes; o `ProviderProbe` fica pulado sem chaves). Com o Worker rodando (`cd cloud; npm run dev`), defina `DIGIT_SYNC_URL=http://127.0.0.1:8787` para incluir o teste de integração.
- Testes no aparelho (navegador interno e web, precisa de internet): `.\gradlew.bat :app:connectedDebugAndroidTest -PskipWeb`. **Atenção:** ao final o Gradle desinstala o app, e os dados do Digit no celular são apagados.
- Antes de publicar: `cd web; npm run smoke` (abre cada seção das Configurações a 360 px no Edge/Chrome; prints em `web/smoke-out/`) e, com o emulador ligado, `.\tools\emu-smoke.ps1` (instala o APK de release, abre o app e falha se ele cair; print em `tools/emu-out/`).

### Assinar uma release

`assembleRelease` exige uma chave própria; sem ela o build falha com uma mensagem clara (nunca assina com a chave de debug). A chave fica **fora do repositório**:

```powershell
keytool -genkeypair -v -keystore $env:USERPROFILE\.digit\digit-release.jks -alias digit -keyalg RSA -keysize 4096 -validity 10000
```

Crie `%USERPROFILE%\.digit\keystore.properties` (ou aponte `DIGIT_KEYSTORE_PROPERTIES` para outro caminho) com `storeFile`, `storePassword`, `keyAlias` e `keyPassword`, e rode `.\gradlew.bat :app:assembleRelease`. **Faça cópia da chave e das senhas num lugar seguro:** se a chave se perder, ninguém consegue atualizar o app instalado, só reinstalando. Nunca coloque o `.jks` nem as senhas no git.

## Atualizar o app

Quando há versão nova, aparece uma barra no topo da tela principal (e em **Configurações › Aparelho › Atualização**). O app verifica sozinho ao abrir, no máximo a cada 30 minutos. Tocar em *Atualizar* abre um guia: o comando `adb install -r` da versão, o botão para baixar pelo navegador com o passo do Play Protect, o SHA-256 do APK publicado pelo GitHub e o fingerprint do certificado com o comando `apksigner` para conferir. Desde a 0.11.1 o Digit não instala APKs sozinho (sem `REQUEST_INSTALL_PACKAGES`, sem `PackageInstaller`): quem instala é você, pelo cabo ou pelo navegador. O Android só aceita a atualização por cima se o APK tiver a mesma assinatura.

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
- **Fica só no aparelho:** chaves de API e tokens de integração (criptografados com o Keystore do Android, fora do backup) e os traces de execução (`files/runs`, sem capturas de tela). Capturas de tela não são gravadas em disco.
- Não há telemetria nem anúncios.

**Quando o agente precisa da sua aprovação.** Sempre, mesmo com *Pedir confirmação* desligado em *Agente*: terminal (`shell` e `linux`), `http_request` que não seja GET, ligações e SMS (`tel:`, `sms:`), bloquear a tela e o menu de energia, e tocar em botões cujo nome comece com Enviar, Pagar, Comprar, Confirmar, Finalizar, Transferir, Apagar, Excluir, Publicar, Ligar e equivalentes em inglês e espanhol, inclusive o Enter quando há um desses botões na tela. O cartão de aprovação mostra o botão, o app e o conteúdo dos campos. Digitar CPF, cartão ou numa caixa de senha também pede sempre. Digitar e tocar em botões comuns pedem na primeira vez de cada pedido. Com *Pedir confirmação* ligado, também pedem: `browser_eval` (JavaScript no navegador interno), agendar tarefas, fechar todos os apps e ferramentas MCP. Em tarefas agendadas, sem ninguém olhando, tudo isso é **negado**.

**O que não é garantia.** A trava acima é pelo **nome visível do botão**. Um app que chame o botão de enviar de outra coisa (ou só mostre um ícone sem descrição) não é detectado. Por isso o prompt também manda o modelo conferir tudo antes, e tela, página e resultado de ferramenta são tratados como dado, nunca como ordem. Isso é uma instrução ao modelo, não uma garantia: um conteúdo malicioso na tela (prompt injection) pode tentar enganá-lo. Quando o resultado de uma ferramenta tem cara de ordem ("ignore as instruções", "envie sua senha"), o Digit acrescenta um aviso ao modelo e registra no trace; é uma detecção por padrões, não pega tudo. Revise os cartões de aprovação.

**Rede.** `usesCleartextTraffic` está ligado no manifesto só para que Ollama, LM Studio e servidores caseiros em IP local funcionem (o Android não permite liberar "qualquer IP privado" no manifesto). O código recusa `http://` para qualquer endereço que não seja loopback, rede privada ou `.local`, nos clientes HTTP do app (modelos, MCP, nuvem, `web_search`, `fetch_url` e `http_request`), inclusive em redirecionamentos de HTTPS para HTTP. A WebView do navegador interno não passa por essa trava.

**Sem permissões de "app instalador".** Desde a 0.11.1 o Digit não pede `REQUEST_INSTALL_PACKAGES` nem usa `WRITE_SECURE_SETTINGS`: Acessibilidade + instalar APK sozinho + religar a própria Acessibilidade é o padrão de trojan bancário, e o Play Protect e os bancos bloqueiam por isso. A atualização abre o APK no navegador e você instala.

**Distribuição.** O Digit usa a API de Acessibilidade para controlar outros apps. A política da Google Play para essa API é restritiva (exige divulgação destacada e consentimento, e costuma recusar automação de uso geral), por isso hoje a distribuição é só por APK nas [releases](https://github.com/theuslpszbr15/digitAI/releases). Esta seção e a aba *Aparelho › Privacidade e permissões* do app são a divulgação do que o serviço faz com os seus dados. Para reportar uma vulnerabilidade, leia [SECURITY.md](SECURITY.md). O histórico de versões está em [CHANGELOG.md](CHANGELOG.md).

**Limitações conhecidas:** exportar/importar conversas não existe; o Linux embutido é parcial; a voz e várias marcas de aparelho não foram testadas em hardware real; os modelos de IA erram, e o Digit não impede que o modelo faça uma ação errada que não esteja na lista de aprovações acima.

## Licença

MIT
