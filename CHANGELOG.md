# Histórico de versões

Formato baseado em [Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/). Datas em UTC, as das releases do GitHub.

As versões 0.3.0-teste e 0.4.0 saíram de outra linha de desenvolvimento (branch `improve-chat-setup`) e não estão contidas nas versões 0.5.1 em diante.

## [0.24.0] — 2026-12-15

### Novo
- **Visual novo, no estilo do ChatGPT**: fundo grafite no tema escuro e branco no claro, sem cores fortes. O ícone volta a ser o "d" com o ponto azul.
- **Início**: a tela abre com "Em que posso ajudar?" e as sugestões ficam logo acima da caixa de mensagem. Toque no nome do modelo no topo para trocar de modelo.
- **Caixa de mensagem**: o **+** anexa imagens, **Modo** escolhe como o Digit trabalha e o botão redondo dita, envia ou para.
- **Conversa**: suas mensagens aparecem num balão cinza e as respostas, em texto corrido. A lista de ações mostra o passo atual e marca os concluídos. Antes de permitir uma ação, confira a prévia ou toque em **Agora não**.
- **Gaveta**: **Nova conversa** fica no topo e as **Configurações**, no rodapé, ao lado da conta.
- **Configurações**: as seções ficam agrupadas por assunto. Em **Agente**, a opção **Conversa por voz** aparece logo abaixo de **Ok Digit** quando ele está ligado.

### Melhorado
- **Permissão por voz mais segura**: com a Voz contínua, só “sim”, “pode” ou “confirmo” aprovam uma ação (um “ok” ou “isso” solto, dito perto do celular, não aprova mais; o Digit avisa o que dizer). Em apps de banco, compras e e-mail a permissão é só pelo toque, também na Conversa por voz, que avisa em voz alta.
- **IA no celular**: o modelo local sai da memória quando você troca para outro modelo, ou quando o Android precisa de memória e nenhuma tarefa está usando. Antes ele ficava ocupando centenas de MB até o app fechar.
- **Conversa por voz testada**: o fluxo inteiro (confirmar, permitir, responder, continuar sem o Ok Digit, “tchau”, silêncio e barulho de fundo) agora tem testes automáticos.

### Corrigido
- **Bolha flutuante**: quem usava a cor padrão anterior (verde) passa a ver o contorno azul. Outras cores escolhidas, o tamanho e os dados da bolha são mantidos.
- **Avisos**: erros ao ativar recursos, como o reconhecimento de voz offline, aparecem sobre as Configurações.

## [0.23.0] — 2026-12-15

### Novo
- **Conversa por voz** (Configurações › Agente, logo abaixo do Ok Digit, ligada por padrão): use o celular só falando. Diga “Ok Digit” e o pedido; o Digit repete o que entendeu e espera você dizer “sim” (ou tocar em Fazer). Durante a tarefa, quando precisa de permissão para enviar, pagar ou apagar, ele pergunta em voz alta e você responde “sim” ou “não”. No fim ele **fala a resposta** e continua ouvindo: o próximo pedido vai sem precisar dizer Ok Digit de novo, na mesma conversa. Diga “tchau” (ou fique em silêncio) para encerrar.
- **Voz contínua** também responde às aprovações: com a tarefa esperando sua permissão, diga “sim” ou “não”.

### Corrigido
- **IA no celular**: se a biblioteca do MediaPipe não carregar no aparelho, o Digit mostra uma mensagem de erro em vez de fechar.
- **Gatilho de Wi-Fi**: a automação disparada ao conectar no Wi-Fi agora começa na linha principal do app, evitando falhas raras.
- **Nuvem**: pedidos com dados inválidos (JSON que não é um objeto, ou um endereço de conversa malformado) recebem um erro claro em vez de derrubar o servidor.

### Melhorado
- **Leitura**: o texto secundário ficou mais legível (mais contraste) nos temas escuro e claro.
- **Toque**: botões pequenos (enviar, anexar, microfone, modelo, Planejar, menus dos chats) ganharam uma área de toque maior, sem mudar o visual.
- **Movimento reduzido**: com “Remover animações” ligado no Android, as animações e a rolagem suave também param.
## [0.22.0] — 2026-12-11

### Novo
- **IA no celular** (Configurações): coloque um modelo `.task` ou `.litertlm` (Gemma 3 1B, Qwen 2.5 1.5B…) na pasta `Android/media/ai.digit.agent/IA-local`, pelo app Arquivos ou pelo cabo USB, ou toque em Escolher arquivo; depois toque em Usar. O modelo roda dentro do celular (MediaPipe): sem internet, sem chave e sem custo. Usa só as ferramentas principais, para caber na memória de um modelo pequeno.
- **Automações separadas dos chats**: rotinas, gatilhos, tarefas agendadas e automações por notificação não aparecem mais na lista de conversas; ficam na aba **Automações** do menu lateral, com o tipo e o horário, e um botão para apagar todas. Ao terminar, o app volta para o chat que estava aberto.
## [0.21.0] — 2026-12-11

### Novo
- **Controlar o PC** (Configurações): baixe o Digit PC (`DigitPC.zip`, Windows, sem instalar nada) e abra o `DigitPC.cmd`. No celular, digite o endereço e o código da janela e toque em Sim no PC. A tela do computador aparece no celular: toque para clicar, segure para o botão direito, arraste, role, digite e use teclas (Enter, Win, Alt+Tab, Copiar, Colar…). O agente também mexe no PC (`pc_screenshot`, `pc_click`, `pc_type`, `pc_key`, `pc_scroll`) e pede sua permissão na primeira ação de cada tarefa. Só na mesma rede; fechar a janela corta o acesso.
- **Tela no PC fora de casa**: ligue “Fora de casa” e abra `…/pc` no servidor do Digit em qualquer computador; entre com a sua conta e toque em Permitir no celular. A tela passa pelo servidor sem ficar guardada e só vai para navegadores que você permitiu.
- **Nuvem completa**: rotinas, skills, projetos, atalhos e lições agora sincronizam pela sua conta. Rotinas que chegam de outro celular ficam pausadas até você ligar ali.
- **Comandos /** no chat: digite `/` para ver modos (planejar, pensar, rápido, gravar), ações (traduzir, ler, o que é isso, rotina, PC, nova, compactar), seus atalhos, rotinas e skills.
- **Traduzir a tela**: bloco nas configurações rápidas, `/traduzir` ou “traduz essa tela” no chat. A tradução aparece por cima do app (a caixa cresce para o lado quando o texto traduzido é maior); toque para fechar. Bancos e apps sensíveis nunca são enviados ao modelo. Funciona também com modelos locais sem chave (Ollama, LM Studio).
- **Ler em voz alta**: bloco nas configurações rápidas, `/ler` ou “lê pra mim”. A voz do celular lê a tela, com Pausar e Parar.
- **Bolha personalizada** (Agente): cor, tamanho e o que aparece ao lado (o que faz, tokens, passo, app), com prévia.
## [0.20.1] — 2026-12-11

### Corrigido
- Conta: o endereço do servidor do Digit já vem preenchido, e a tela explica que não é uma conta da Cloudflare e para que serve o código de convite.
## [0.20.0] — 2026-12-11

### Novo
- **Rotina falando**: peça no chat ou pelo microfone (“toda vez que eu conectar o fone, dá play no Spotify”) e o agente monta os blocos com `create_routine`. A rotina chega pausada em Rotinas para você conferir e ativar. Botão **Criar falando** na tela de Rotinas.
- **Aprender com o erro**: quando você corrige o agente (“não, é o outro botão”, ou durante a tarefa) e ela dá certo, ele grava uma lição curta para aquele app e segue nas próximas vezes. Aparece no chat e fica em Agente › Lições, com lixeira.
- **Atalho sugerido**: depois de fazer o mesmo caminho 3 vezes, o Digit pergunta se quer salvar como atalho, com nome editável. O atalho vai para o widget e repete em segundos.
- **Telas sem botões legíveis** (jogos, Alight Motion, apps em Flutter): `read_screen` já manda o print junto quando o modelo enxerga imagens, em vez de tocar no escuro.
- **Tela no PC**: caixa **Peça ao Digit** na página do computador; arraste arquivos para a página e eles chegam em Downloads/Digit (até 500 MB; até 20 MB também ficam para o agente em `do-pc/`). Em Tela no PC › **Mandar para o PC**, escolha arquivos do celular para baixar no computador.
- **Widget de rotinas**: suas rotinas na tela inicial, cada uma com um toque (ações de alto risco continuam pedindo aprovação).
- **Recursos e permissões** (primeiro item das Configurações): cada permissão com o que ela libera e um botão para ligar, o passo a passo do teclado do Digit, onde fica cada recurso, adicionar widgets e backup. Link “Ver tudo o que o Digit faz” na tela inicial do chat.
- **Backup**: salva configurações, modelos, rotinas, atalhos, skills, memória e lições num arquivo; restaurar adiciona sem apagar o que existe e deixa as rotinas pausadas. Chaves de API, tokens e login da nuvem não vão no arquivo.
- **Teste antes de publicar**: `npm run smoke` (em `web/`) abre todas as seções das Configurações no tamanho de celular e falha se alguma abrir fora do topo ou der erro; `tools\emu-smoke.ps1` instala no emulador, abre o app e falha se ele cair.
## [0.19.2] — 2026-12-10

### Melhorado
- Bloco **Música** das rotinas (e a ferramenta de mídia do agente) toca por trás: escolha o player (ex.: Spotify) e o Digit manda o play direto para ele, sem abrir o app nem tirar você do que está fazendo. Com o acesso às notificações do Digit ligado, controla o player pela sessão de mídia; sem ele, envia o botão de mídia só para aquele app.
## [0.19.1] — 2026-12-10

### Corrigido
- Configurações: as seções abriam no meio da página (na aba Agente, já perto do fim) e escondiam o começo, como o Teclado do Digit e o Ok Digit. Agora cada seção abre no topo, e Voltar devolve a lista para onde você estava.
- Rotinas e gatilhos "Ao conectar o fone" só percebiam fone com fio. Agora valem também fone Bluetooth e USB.
- Ok Digit: se faltar a voz em português offline, o Digit pede o download ao Android e avisa; a notificação e a chave em Agente mostram o que está acontecendo (escutando, baixando, sem microfone). Entende também "ok dígito" e outras grafias que o reconhecedor usa.

### Novo
- Rotinas: bloco **Música** (dar play, pausar, próxima, anterior) que controla o player que tocou por último, sem abrir o app.
## [0.19.0] — 2026-12-10

### Novo
- **Teclado do Digit** (Agente › Teclado do Digit): teclado com letras, números e acentos que funciona offline; a barra do Digit Completa, Reescreve, Resume e Preenche com o modelo. O resultado sempre aparece numa prévia e só entra no campo ao tocar em Inserir. Campo de senha/PIN: IA desligada. Texto com CPF, cartão ou senha pede confirmação antes de ir ao modelo.
- **Tela no PC** (Configurações): o navegador do computador mostra a tela do celular (2–3 quadros/s), aceita toque, arraste, Voltar/Início/Recentes e texto, e mostra o trace da tarefa ao lado. Só rede local; cada computador precisa do código de 6 dígitos e de Permitir no celular; 5 códigos errados bloqueiam o endereço por 10 min; banco e apps sensíveis ficam escondidos. Fora da rede local não funciona (precisaria de conta na nuvem, ainda não existe).
- **Replay**: "Gravar esta tarefa" no botão de modo grava só aquela tarefa (desligado por padrão). Em Execuções, o replay mostra cada print com o que o agente fez, os passos com erro em vermelho e "Ir ao erro"; exporta MP4 (Movies/Digit) ou GIF. Bancos e apps sensíveis nunca são gravados.
- **Rotinas** (Configurações): gatilho (horário com dias, chegar num Wi-Fi, notificação de um app, carregar, fone) + blocos de ação arrastáveis (abrir app, tocar, digitar, mandar mensagem, esperar, voltar, início). Rodam sem modelo, passo a passo pela mesma política do agente: mandar mensagem pede aprovação. Cada rotina mostra a prévia e nasce pausada; editar pausa de novo. Rotinas não guardam CPF, cartão ou senha.
- **Time de agentes**: um cartão por subagente (o que faz, onde, há quanto tempo), com Pausar e Parar individuais; subagentes pedidos juntos trabalham em paralelo.
- **Ok Digit** (Agente, desligado por padrão): reconhecimento só no aparelho (Android 12+ com voz offline); mostra o pedido na tela com Fazer/Cancelar antes de agir.
- **Loja** (Configurações): Skills e atalhos de outras pessoas, com nota de 1 a 5, busca, prévia (o que faz, apps que toca, o que pede) e publicar. Skill e atalho instalados pedem aprovação no primeiro uso. Atalhos com CPF, cartão, senha ou PIN são recusados no app e no servidor.
- **Memória visual** (Agente › Memória visual): "lembra desse preço" guarda o print com uma nota, só quando você pede; aparece com miniatura e apaga com um toque. Nunca guarda banco, app sensível ou tela com senha/CPF/cartão.
- **Modo carro** (Agente): tela gigante, só voz; lê as mensagens dos apps que você escolher e responde pela própria notificação depois de ler a resposta e ouvir "sim". Desliga sozinho quando o som do carro desconecta, depois de 3 h ou com "sair do modo carro".
- **Gastos** (Configurações): custo estimado por modelo e por tarefa no mês, acerto por modelo, gasto de hoje contra o limite por dia, e "Dá para gastar menos" com Usar nos pedidos simples / Usar sempre quando um modelo mais barato acerta tanto quanto.
- **Hibernar apps** (Configurações): lista o que mais trabalhou em segundo plano (Acesso ao uso), você escolhe o app, vê a prévia e confirma. Sem sincronizar, força a parada pela página do app (Acessibilidade) e ele só volta quando você abrir; com "permitir sincronizar", só encerra os processos e as notificações continuam. Regra "ao sair do app" opcional. Nunca: WhatsApp, banco, alarme, tela inicial, Digit, sistema. Mostra o comando adb para quem quiser a restrição permanente.

### Corrigido
- Subagentes clicavam no navegador sem aprovação: agora seguem a mesma regra do agente principal (cartão de aprovação).
- Atalhos importados de arquivo passam pelo filtro de dado sensível.
## [0.18.1] — 2026-12-10

### Corrigido
- O botão "Planejar" ficava em cima do nome do modelo em celulares estreitos. Planejar e o quanto o modelo pensa viraram um botão só (ícone de cérebro) com um menu; o ponto azul mostra quando algo está ligado. Conferido no emulador Android a 360 dp com um nome de modelo longo.
- A interface não fica mais guardada no cache do WebView: depois de atualizar, a tela é sempre a da versão nova.
## [0.18.0] — 2026-12-09

### Novo
- **Trocar de modelo sozinho**: se o modelo bater no limite diário, ficar sem saldo ou cair, a tarefa continua no reserva e depois em qualquer outro provedor com chave, e fica nele até o fim (antes voltava a tentar o principal a cada passo). Se o principal já está no limite, o pedido começa direto em outro.
- **Modo econômico** (Agente): descrições de ferramenta curtas, só a tela mais recente no contexto, saídas menores, resumo da conversa a partir de 20 mil tokens e capturas menores.
- **Compactar a conversa** (Agente › Conversas): troca o começo de uma conversa longa por um resumo.
- **Plano editável**: no cartão do plano, "Editar" deixa mudar, tirar e adicionar passos antes de aprovar.
- **Me ensina fazendo** (Atalhos): você faz a tarefa uma vez e o Digit grava como atalho (app, botões e texto, pelo nome). Senhas não são gravadas.
- **Circular** (bloco das Configurações rápidas): circule algo na tela; o recorte abre no Digit para você perguntar.
- **Compartilhar** agora aceita PDF e arquivos de texto, além de imagem e texto.
- **Skills** (Configurações): manuais por app que o agente carrega com `load_skill` quando a tarefa combina; importar SKILL.md por link; o agente cria com `save_skill` (pede aprovação).
- **Notificação de progresso**: título com o que o agente está fazendo, barra de passos, tokens gastos e botão Pausar/Continuar.
- **Teste de modelos** (Configurações): 8 decisões fixas em cada modelo escolhido, com acertos, tempo e tokens. Nada é executado no celular.
- MCP: a lista de ferramentas de cada servidor fica guardada por 10 minutos (o pedido não espera mais até 15 s por servidor).
## [0.17.0] — 2026-12-09

### Novo (harness)
- **Projetos** (Configurações › Projetos): instruções fixas por projeto; com um projeto ativo, as conversas novas entram nele, a lista mostra só as dele e as instruções vão no prompt.
- **Fila de tarefas**: com o agente trabalhando, escreva e toque em "Na fila"; quando a tarefa acaba, a próxima começa sozinha. Parar limpa a fila.
- **Anexar arquivos**: o "+" agora aceita imagens, PDF (as 4 primeiras páginas vão como imagens) e arquivos de texto (txt, md, csv, json, html, código — até 60 mil caracteres).
- **Interpretador de código** (`run_js`): JavaScript num WebView próprio sem rede e sem acesso ao celular, para contas, estatística e conversão de dados; limite de 10 s (laço infinito é cortado).
- **Memória automática**: no fim da tarefa o agente sugere até 2 fatos para lembrar; só salva se você tocar em Lembrar (desligável em Agente). Senhas, CPF, cartão, saúde, religião e política ficam de fora.
- **Raciocínio visível**: quando o provedor manda o raciocínio do modelo, ele aparece dobrado ("Raciocínio") antes da ação.
- **Pensar mais / Rápido**: botão no campo de mensagem que muda o esforço de raciocínio só do próximo pedido.
- **Artefatos**: respostas longas e blocos de código têm "Abrir": painel para editar, copiar, compartilhar e salvar em `artifacts/` (o agente consegue ler depois).
- **Busca nas conversas** pelo conteúdo das mensagens (a partir de 3 letras), com o trecho encontrado.
- **Objetivo com verificação**: se o agente mexeu na tela e vai dizer que terminou sem olhar o resultado, o Digit pede uma conferência (read_screen/browser_expect) antes.
- **Gatilhos** (Agente): rotina ao começar a carregar, ao conectar o fone ou ao entrar no Wi-Fi; roda como tarefa agendada, no máximo a cada 10 minutos.
- **Saúde do agente** (Execuções › Placar): últimos 7 dias — tarefas, % que terminaram, % de acerto, % paradas em limite, passos, tempo, tokens, gasto e o motivo de parada mais comum.

### Testes
- 139 testes unitários (3 pulados por exigirem chaves), lint e build de release ok. Nada disso testado no celular ainda.
## [0.16.0] — 2026-12-09

### Novo
- **Subagentes** (`delegate`): o agente principal passa uma subtarefa de pesquisa/leitura/comparação a outro agente, com histórico próprio, só ferramentas de web e leitura de páginas (nunca mexe no celular) e o modelo barato do roteador quando houver. Só o resultado volta para a conversa. Cada subagente fica em Execuções com seu próprio trace, custo e tokens.
- **Pesquisa profunda** (`deep_research`): de 3 a 6 buscas, leitura de 4 a 8 fontes e um relatório com resposta curta, pontos principais, divergências e fontes numeradas [n].
- **Editar e Gerar de novo**: "Editar" no último pedido coloca o texto no campo para corrigir e reenviar; "Gerar de novo" na última resposta refaz o último pedido. A conversa volta ao ponto antes daquele pedido.

### Testes
- 137 testes unitários, lint e build de release ok. Subagentes e pesquisa ainda não testados com modelo real.
## [0.15.0] — 2026-12-09

### Novo
- **Widget na tela inicial**: Pedir, Falar, "O que é isso?" e os 3 atalhos mais usados (atualizam sozinhos quando os atalhos mudam).
- **Configurações rápidas**: novos blocos "Falar com o Digit" (abre o app já ouvindo) e "O que é isso?".
- **"O que é isso?"**: lê a tela do app que está na frente, em modo só leitura (nenhum toque, nenhum app aberto — a política bloqueia), e responde na bolha e numa notificação.
- **Checklist com prints**: com "Gravar prints das tarefas", cada passo que mexe na tela guarda o print de antes e o de depois; em Execuções, abrir o passo mostra os dois lado a lado.
- **Desfazer**: ao fim de uma tarefa, "Desfazer" manda o agente reverter na ordem inversa o que dá para reverter na tela (texto digitado, opções ligadas, telas); avisa o que não volta (mensagens enviadas, pagamentos, coisas apagadas). Cada passo continua passando pelas aprovações.

### Testes
- 137 testes unitários (3 pulados por exigirem chaves), lint e build de release ok. Widget, blocos e "O que é isso?" ainda não testados no celular.
## [0.14.0] — 2026-12-09

### Agente — atalhos (reutilizar o que já fez)
1. Toda tarefa que termina bem vira um **atalho**: os passos replicáveis (abrir app, tocar, digitar, rolar) guardados pelo nome visível do botão, não pelo índice da tela.
2. `run_shortcut`: o agente repete um atalho em segundos, passo a passo, sem ler e pensar cada tela; devolve a tela final e continua dali.
3. `save_shortcut`: o agente salva um trecho com nome ("Abrir Alight Motion no projeto Paisagem") assim que chega num lugar que você vai querer de novo.
4. O prompt lista os atalhos que combinam com o pedido (palavras do nome e do app): "continua a paisagem" encontra o atalho da paisagem.
5. A conversa lembra onde a última tarefa terminou (app e tela); em "continua", o agente confere a tela antes de abrir o app de novo.
6. `open_app` não reabre um app que já está na frente, e espera o app aparecer (até 2,5 s) em vez de uma pausa fixa de 1,5 s.
7. `read_screen` reaproveita a última leitura quando a tela não mudou (até 4 s).
8. Toques esperam a tela mudar (assinatura da tela) em vez de 600 ms fixos: termina assim que a tela responde.
9. Passo de atalho que não achou o botão tenta de novo depois de 0,9 s antes de desistir; se falhar, para e entrega a tela atual ao modelo.
10. O resultado do atalho diz quanto tempo levou e quanto a primeira vez tinha levado.

### Interface
1. Configurações › Atalhos: passos em palavras, renomear, apagar, rodar.
2. Tela inicial: atalhos e seus pedidos recentes viram botões ("Pedir de novo"), antes das sugestões fixas.
3. A bolha mostra "Atalho: nome (2/5)" durante a repetição.
4. Contador "passo 4/30" ao vivo ao lado do status.
5. "Parou num limite · Continuar" quando a tarefa para num limite.
6. "Pedir de novo" embaixo das suas mensagens.
7. Botão Compartilhar nas respostas, ao lado de Copiar.
8. "Atalho usado · 6 s · economizou 42 s" no chat.
9. Gasto do dia (tokens, US$, pedidos) no menu de conversas.
10. A conta na nuvem aparece como "Sincronizar (opcional)", mais discreta: o app funciona sem conta.

### Sistema
1. Atalhos em `files/shortcuts.json` (escrita atômica, até 200).
2. Exportar/importar conversas leva os atalhos junto.
3. Execuções com mais de 30 dias são apagadas; acima de 200 MB, os prints das mais antigas saem primeiro.
4. Cada passo de atalho passa pela política: enviar, pagar e apagar continuam pedindo aprovação.
5. Uma tarefa que digitou senha, CPF ou cartão nunca vira atalho; `screenshot_to_gallery`, bloquear e desligar nunca entram em atalho.
6. Tarefas agendadas e rotinas de notificação também podem usar `run_shortcut`.
7. Atalho que falhou 3 vezes seguidas fica marcado para revisão (e o modelo é avisado).
8. Atalhos com os mesmos passos são juntados (o nome dado por você ou pelo agente vence o automático).
9. Testes: gravação por rótulo, descarte de dados sensíveis, junção, busca por palavras, repetição completa com nova tentativa e parada no passo que falha.
10. Changelog, README e release.

### Testes
- 135 testes unitários (3 pulados por exigirem chaves), lint e build de release ok. Atalhos ainda não testados num app real do celular.
## [0.13.1] — 2026-12-09

### Novo
- Notas de atualização: tocar na barra "Digit X disponível" (ou em Atualizar) abre o que mudou, em lista, antes dos passos de instalação. As seções "Instalar"/"Conferir" da release não se repetem.
- Anel de tokens na bolha: com limite de tokens ligado, o anel em volta da bolha enche no sentido horário conforme o pedido gasta (verde, âmbar a partir de 75%, vermelho a partir de 90%). Sem limite, fica o anel simples.
- Limite de tokens por pedido até 10 milhões no controle, e campo para digitar o valor exato (ex.: 6500000).

### Testes
- 130 testes unitários, lint e build de release ok. Anel e notas ainda não vistos no celular.
## [0.13.0] — 2026-12-09

### Novo
- **Matriz de capacidade por modelo** (Modelos › cartão do provedor › Testar modelos): duas chamadas reais por modelo — chamar uma ferramenta e dizer a cor de um quadrado vermelho. Mostra ✓/✗ para ferramentas e imagem, tempo e erro. Modelos que recusam imagem entram em `textOnlyModels`; o roteador nunca escolhe um modelo que falhou em ferramentas, e o chat avisa se o modelo em uso falhou.
- **Saldo e consumo**: saldo pela API de DeepSeek (`/user/balance`), OpenRouter (`/credits`) e gateways one-api/new-api (como MaiToken); antes de cada pedido avisa saldo baixo/esgotado. No cartão: tokens, US$ e pedidos de hoje, e o que o provedor informa que resta (`x-ratelimit-*`, `anthropic-ratelimit-*` e o `used`/`limit` de erros de cota). Total do dia no topo de Modelos.
- **Tokens reais**: o app passa a usar o `usage` que o provedor devolve (OpenAI e Anthropic, também em streaming) no medidor, no custo e nos limites; estimativa só quando o provedor não informa.
- **Roteador v2**: nota de complexidade (ações, encadeamentos, verbos pesados, tamanho, imagens, plano) em vez de sim/não, e fica mais rígido sozinho quando o modelo barato errou em 40% das últimas execuções roteadas.
- **Navegador visível** (Configurações › Navegador, e "Ver o navegador" no chat): a página que o agente está usando, atualizada a cada ~1 s, com endereço, voltar, avançar, recarregar e parar; tocar na imagem clica na página. Histórico de páginas visitadas.
- **Ferramentas estilo Playwright**: `browser_click_by` e `browser_fill` (by=text/role+name/label/placeholder/testid/css, com espera automática), `browser_wait`, `browser_expect` (PASSOU/FALHOU para título, URL ou texto), `browser_forward`, `browser_reload`. O trace grava URL, título e localizador de cada passo do navegador.
- **Automação por notificação** (Agente): escolha apps; para cada um, "Resumir" (o modelo resume e o Digit notifica) ou "Rotina" (roda sua rotina como tarefa agendada, sem aprovar nada sensível). Máximo uma reação por app a cada 2 min, tudo em Execuções. Precisa de "Acesso a notificações".
- **Voz contínua** (Agente): enquanto o agente trabalha, diga "para", "pausa", "continua" ou fale uma correção. Também dá para digitar uma correção durante a execução — ela entra antes do próximo passo.
- **Vídeo da execução**: com "Gravar prints das tarefas" ligado, um print mascarado depois de cada ação; em Execuções, "Salvar GIF na galeria".
- **Bolha mais clara**: mostra o que o agente diz que está fazendo ("Desenhando as estrelas"), ou a etapa atual da lista de tarefas, em vez de só "Pensando".

### Corrigido
- Limite diário do provedor (HTTP 429 com "Daily … cap" / `resets_at`): não fica tentando de novo, diz a hora local em que libera e o link pedido pelo provedor, e o provedor fica marcado até lá — o próximo pedido vai direto para o modelo reserva.
- Consumo de tokens: leituras de tela antigas (read_screen, páginas do navegador) eram reenviadas inteiras a cada passo; agora só as 2 mais recentes vão completas. Uma tarefa longa num app como o Alight Motion chegava a ~260 mil tokens de entrada.
- Navegador interno: erro de rede, HTTP ou certificado agora encerra a espera na hora com a mensagem, em vez de aguardar 25 s.

### Testes
- 129 testes unitários (3 pulados por exigirem chaves), lint e build de release ok.
- Testes no aparelho (`connectedDebugAndroidTest`, emulador Android 14): Playwright (preencher por rótulo, clicar por texto e por role, esperar, expect PASSOU/FALHOU), GIF a partir de prints reais e pesquisa web passaram; leitura da tela pulada (Acessibilidade desligada no emulador); `headlessBrowserOpensClicksAndCaptures` falhou: o Chrome 113 do emulador não completa TLS com example.com nesta rede (net_error -101), o mesmo site abre por OkHttp.
- Falta testar no celular: voz contínua, automação por notificação, saldo da MaiToken/DeepSeek, matriz de capacidade com chaves reais, navegador visível.
## [0.12.2] — 2026-12-09

### Instalação e Play Protect
- O botão Atualizar abre um guia dentro do app: comando `adb install -r` da versão (recomendado), download pelo navegador com o passo "Mais detalhes → Instalar mesmo assim", SHA-256 do APK (vindo do GitHub, antes calculado e nunca mostrado), fingerprint do certificado e comando `apksigner` — tudo com toque para copiar.
- README: instalar pelo cabo vem primeiro; a seção "Atualizar o app" descreve o fluxo real (o Digit não instala APKs desde a 0.11.1).
- `tools/RELEASE_NOTES.md`: modelo das notas de release com os mesmos passos.

### Pendente
- `usesCleartextTraffic="false"` + `network_security_config`: não feito. O network security config do Android só aceita domínios e IPs exatos, não faixas (192.168.0.0/16, 10.0.0.0/8), e o OkHttp aplica essa política: Ollama/LM Studio por IP da rede parariam de funcionar. O `CleartextGuard` continua recusando `http://` para a internet em todos os clientes.

### Testes
- 123 testes unitários, lint e build de release ok. `aapt2 dump permissions`: sem `REQUEST_INSTALL_PACKAGES` e sem `WRITE_SECURE_SETTINGS`. Certificado `c7047171…7a81`. Atualização por cima da 0.12.1 pelo cabo no Xiaomi (Android 16) sem desinstalar.
## [0.12.1] — 2026-12-09

### Corrigido
- Imagens ficam só dentro do app: o print do sistema que vai para a galeria (`press_key screenshot_to_gallery`) agora sempre pede aprovação, e o agente é instruído a só salvar na galeria quando você pedir.
- Imagem gerada não aparecia no chat (o app não devolvia a imagem para a tela).

### Novo
- `save_to_gallery`: salva na galeria (Pictures/Digit) uma imagem do app ou a tela atual, só quando você pede ("salva essa imagem").
- Botão "Salvar na galeria" embaixo de cada imagem gerada; sem tocar, ela fica só no Digit.

### Testes
- 123 testes unitários, lint e build de release ok. Instalado no Xiaomi via adb.
## [0.12.0] — 2026-12-09

### Corrigido
- Visão por modelo: quando um modelo recusa imagens, só ele para de receber capturas; os outros modelos do mesmo provedor continuam com visão. Ligar "Visão" de novo para o modelo desfaz.
- Recusa de imagem mais estrita: só frases de "modelo não aceita imagem" disparam o modo sem capturas. Imagem grande demais, dimensão inválida ou outro erro 400 que só cita "image" não desligam mais a visão nem escondem o erro real.
- Importar conversas também limpa chaves de API (formatos conhecidos e `api_key=`, `token:`), senhas (`senha:`, `"password":`), CPF e cartão — antes só a exportação limpava.

### Novo
- Modo local de verdade (Configurações › Agente): só aceita modelos do celular ou da rede local; desliga pesquisa na web, navegador, geração de imagem, MCP na internet e sincronização na nuvem; o modelo reserva e o roteador só usam modelos locais. O selo LOCAL passa a indicar o modo ligado.

### Testes
- 122 testes unitários (3 pulados por exigirem chaves), lint e build de release ok. Instalado no Xiaomi via adb.
## [0.11.2] — 2026-12-09

### Visual
- Logo nova: um "d" cujo bojo é o anel de toque, com a ponta do dedo em azul no centro. A mesma marca no ícone do celular, no topo do app e na tela inicial.
- Fonte Geist (interface) e Geist Mono (código e detalhes), embutidas no app.
## [0.11.1] — 2026-12-09

### Corrigido
- "O app foi bloqueado para proteger seu dispositivo": o Digit deixou de pedir `REQUEST_INSTALL_PACKAGES` e `WRITE_SECURE_SETTINGS`. A combinação Acessibilidade + instalar APK sozinho (sem confirmação) + religar a própria Acessibilidade é o padrão de trojan bancário que o Play Protect e os bancos bloqueiam.
- A atualização dentro do app agora abre o APK no navegador (botão Baixar); o Android instala depois que você abrir o arquivo.
- Removido o religamento automático da Acessibilidade (AccessibilityGuard).

### Testes
- 118 testes unitários, lint e build de release ok. `aapt2 dump permissions` confirma que o APK não pede mais essas permissões.
## [0.11.0] — 2026-12-08

### Segurança
- "Sempre neste app" ficou mais rígido: só vale para botão/campo com nome visível, volta a perguntar quando a tela muda e a cada 5 ações seguidas, e nunca é oferecido em apps de banco, loja ou e-mail.
- A pílula da bolha não mostra mais senha, CPF ou cartão sendo digitados ("dado sensível (N caracteres)").
- Limite em dinheiro: modelo sem preço usa a tabela de preços públicos conhecidos; se nem assim houver preço, o app avisa que o limite em dinheiro não vale naquele pedido (antes ficava em US$ 0 sem aviso).
- Bancos: nova opção "Desligar em apps de banco" (ligada por padrão) — o Digit desliga a própria Acessibilidade quando um app de banco abre fora de uma tarefa, e botão "Desligar Acessibilidade agora" em Agente.

### Novo
- Geração de imagem (`generate_image`) por qualquer provedor com `/images/generations`; a imagem aparece no chat com o efeito de geração do img-fx (libraries.dev/image) e fica salva em images/. Provedor e modelo em Agente.

### Pendente
- Visão por modelo, isImageRejection mais estrito, scrub na importação, modo local bloqueando a nuvem, matriz de capacidade, navegador visível, monitor de saldo, roteador v2, testes instrumentados, geração de vídeo.

### Testes
- 118 testes unitários passam (3 pulados por exigirem chaves), lint e build de release ok. Nada disso foi testado em aparelho ainda.
## [0.10.4] — 2026-12-08

### Corrigido
- Saldo esgotado no provedor (HTTP 402, `insufficient balance`) agora aparece como "acabou o saldo da conta; a chave está certa", em vez do JSON cru. Em conversa, o modelo reserva assume, como já acontece com limite de cota (429).
- "Personalizado (compatível Anthropic)" mostra Nome, URL base e Protocolo no topo, igual ao personalizado OpenAI. Sem nome, o provedor é salvo com o domínio da URL.

### Testes
- 114 testes unitários passam (3 pulados por exigirem chaves), lint e build de release ok.
- Ainda falta testar no celular: o aviso de saldo no cartão da MaiToken.
## [0.10.3] — 2026-12-08

### Corrigido
- **"Received multimodal data but multimodal processing is not enabled"** e erros parecidos (Groq "content must be a string"): quando o modelo não aceita imagens, o Digit reenvia o pedido sem a captura, segue só com o texto da tela e desliga "Enxerga imagens" para ele. O preset da NVIDIA vem com imagens desligadas. Testado com as chaves reais da Groq e da NVIDIA: todos os modelos que aceitam ferramentas passaram a funcionar com captura no histórico.
- Tela de provedor com o teclado aberto: o botão "Escolha um modelo" subia e cobria os campos. Agora fica no fim do formulário.
- **Provedor personalizado:** Nome, URL base e Protocolo aparecem no topo (antes ficavam escondidos em "Conexão e ajustes"). Se a URL der 404 em `/models`, o Digit tenta com `/v1` e corrige sozinho; sem lista, aparece o campo para digitar o ID do modelo.
- Mensagens de erro mais claras para modelo que não aceita ferramentas e modelo inexistente para a chave.

### Adicionado
- **MaiToken** na lista de provedores (`https://api.maitoken.net/v1`).
- **Bolha:** mostra o que o agente está fazendo em palavras ao lado do ícone ("Digitando “oi”", "Abrindo WhatsApp"), com Pausar/Retomar; quando o pedido termina, para num limite ou dá erro, a bolha fica com o motivo por 12 s (com *Abrir Digit*) em vez de sumir.
- `ProviderProbe`: testa todos os modelos de uma chave real (ferramenta + captura), só com as chaves no ambiente.

## [0.10.2] — 2026-12-08

### Adicionado
- **Sempre permitir neste app** no cartão de aprovação e na bolha, só para digitar e tocar em botões comuns (risco médio). Ações sensíveis continuam pedindo sempre. Lista em Agente, com um toque para desfazer.
- **Bolha:** liga/desliga em Agente, lembra a posição para onde foi arrastada e mostra o contexto inteiro antes de aprovar (texto completo com rolagem, campos do formulário e a captura mascarada), não só 5 linhas.
- **Fez certo?** com um toque ao fim de cada pedido; sem resposta fica "sem verificação".
- **Custo em dinheiro:** preço por milhão de tokens em cada provedor, custo estimado por pedido (ao vivo, no histórico e no placar) e gasto máximo por pedido e por dia.
- **Roteador de modelos:** pedidos simples vão para um modelo escolhido (barato, rápido ou local); o resto para o modelo em uso, que assume se o simples falhar.
- **Exportar e importar conversas** em JSON, sem chaves; o que parecer chave no texto é apagado.
- **Apagar toda a memória** com um botão de segurar; selo **LOCAL** quando o modelo roda na rede local.

### Corrigido
- O app verifica atualização a cada 30 minutos ao abrir (era 6 horas), então versões novas aparecem logo.
- O agente sabe a própria versão e o endereço do repositório, em vez de inventar.

### Pendente (não feito nesta versão)
- Navegador visível estilo Playwright, subagentes, voz contínua, automação por notificação, trace em vídeo/GIF e um modo offline que bloqueie a nuvem por completo (hoje há só o selo LOCAL).

## [0.10.1] — 2026-12-08

### Segurança
- O atualizador e o download do Linux embutido passam pelo `CleartextGuard`, como os outros cinco clientes HTTP: um redirecionamento para `http://` público é recusado.
- `browser_eval` (JavaScript no navegador interno) é ação de risco alto: pede aprovação sempre, mesmo com *Pedir confirmação* desligado, e o cartão mostra o script.
- A trava por rótulo deixou de pedir aprovação para "Pedir ajuda" e para ligar/desligar ajustes do aparelho ("Ligar o modo escuro", "Desligar Wi-Fi"); "Ligar para Maria" e "Chamar Uber" continuam pedindo.

### Mudou
- **Placar mede acerto, não término.** Um pedido que terminou sem erro fica "sem verificação"; só conta como acerto o que você marcar como *Fez certo* no histórico (ou *Fez errado*). A taxa de acerto é sobre os pedidos verificados.
- **Limite de tokens por pedido** em Configurações › Agente (padrão ≈300 mil estimados; 0 = sem limite). O consumo aparece ao vivo no campo de mensagem e fica no trace.
- **Pausar e Retomar** no campo de mensagem enquanto o agente trabalha: ele termina a ação em curso e espera antes da próxima.
- **Links** nas respostas abrem um painel com *Abrir* (no navegador do celular), *Copiar* e *Compartilhar*. Links em markdown (`[texto](url)`) e o ponto final depois do link são tratados.

### Testes
- `FormFlowTest`: "preenche esse formulário" de ponta a ponta no modo real com modelo roteirizado e a política verdadeira (confirmação desligada): digitar pergunta uma vez, *Enviar* pergunta sempre, negar não envia, aprovar envia exatamente o digitado, o placar não conta o pedido como acerto sem verificação, o limite de tokens para o pedido e a pausa segura o próximo passo.

## [0.10.0] — 2026-12-08

### Adicionado
- **Bolha flutuante** com o ícone do Digit enquanto o agente age em outros apps: aprovar, negar, responder perguntas e aprovar o plano direto nela, sem voltar ao Digit. Verde trabalhando, âmbar esperando você; toque para ver o status, Parar ou Abrir Digit; arraste pela borda. O agente não enxerga nem toca a bolha, e ela some das capturas de tela.

## [0.9.0] — 2026-12-08

### Removido
- **Sandbox, apps falsos e dados fictícios.** O Digit só age no celular de verdade. Os dados da sandbox (`files/sandbox`) são apagados do aparelho na primeira abertura. As opções que só existiam lá (aprovar ações sensíveis sem perguntar, cenários com checagens) saíram junto: ação sensível sempre pede aprovação.

### Mudou
- Histórico e placar ficam em Configurações › Agente › Execuções e contam só pedidos reais. O placar mostra quantos pedidos cada modelo concluiu; *Pedir de novo* abre uma conversa nova com o mesmo pedido e o modelo escolhido.

### Interface
- Status do agente que se transforma letra a letra (Pensando → Abrindo app → Digitando), anel de toque pulsando enquanto um passo roda, números que contam (passos, download), ícones de enviar/parar e copiar que giram na troca.
- Configurações abrem deslizando de lado, como uma página; botões e cartões afundam um pouco ao tocar; a conversa some suave sob o topo e o campo de mensagem.

## [0.8.1] — 2026-12-08

### Interface
- Configurações viram uma tela inicial com as seções (Modelos, Agente, Ferramentas, APIs, Agenda, Conta, Aparelho), cada uma com um resumo; a seção abre em tela cheia com botão de voltar, e o voltar do Android sai da seção antes de fechar.
- Grupos e listas com o mesmo contorno dos cartões de provedor; botão Sandbox discreto no topo.
- Sandbox: a tela falsa parece um celular, e cenários e opções usam a fonte da interface em vez da de código.

## [0.8.0] — 2026-12-08

### Interface
- Visual novo em grafite: composer com a barra de ferramentas embaixo (anexar, modelo, *Planejar*, voz, enviar), seletor de modelo em menu no próprio composer, tela inicial com sugestões em grade e provedores em cartões com bolinha de status.
- **Modelos só da API.** Não há mais lista de modelos pré-definida: o provedor guarda endereço e chave, e ao colar a chave a lista vem do próprio provedor (`/models`). O primeiro modelo é escolhido sozinho (o de costume do provedor, se a chave tiver) e os que a chave não lista mais saem do acesso rápido.
- **Atualizar dentro do app.** Quando há versão nova, a barra no topo da tela principal baixa com progresso e abre o instalador do Android com um toque, sem passar pelas Configurações.


### Segurança
- **Aprovação obrigatória no código.** Tocar em botões Enviar, Pagar, Comprar, Confirmar, Finalizar, Transferir, Apagar, Publicar, Ligar e equivalentes (também por coordenada, por `find_and_tap`, por Enter com um desses botões na tela e no navegador interno), terminal, `http_request` que não seja GET, ligações e SMS e bloquear a tela agora pedem aprovação **mesmo com *Pedir confirmação* desligado**. Antes, enviar ou pagar era só uma instrução no prompt.
- O cartão de aprovação mostra o botão, o app e o conteúdo dos campos do formulário (senhas mascaradas), o comando completo do terminal e o corpo da requisição.
- `http://` só é aceito para localhost, redes privadas e `.local`; o resto exige HTTPS, inclusive em redirecionamentos. O manifesto continua permitindo HTTP apenas para servidores locais.
- **O build de release falha sem a chave própria** em vez de sair assinado com a chave de debug.
- **Cloudflare:** o cadastro é fechado por padrão (exige `SIGNUP_CODE`; `ALLOW_OPEN_SIGNUP=true` só para teste local). Nova rota `DELETE /v1/me` e botão *Conta › Apagar minha conta na nuvem* apagam a conta e os dados do servidor.
- Nova seção *Privacidade e permissões* em Configurações › Aparelho.

### Documentação
- README: assinatura (o texto antigo dizia que o APK era de debug), fingerprint do certificado, migração para quem tinha a 0.4.0 ou anterior, exemplo de formulário, privacidade, `WRITE_SECURE_SETTINGS`, limitações. Novos [SECURITY.md](SECURITY.md) e este arquivo.
- O Linux embutido segue como **parcial** (o autoteste passou num POCO X6 Pro; não foi testado em outras marcas) e exportar/importar conversas continua **não implementado**.

### Adicionado: ambiente de agente
- **Sandbox** com seis apps falsos, selo SANDBOX, reset, snapshot/restauração e uma pasta por run (`files/sandbox/<run-id>/`). Na sandbox o agente não tem nenhuma ferramenta real.
- **Registro de ferramentas com risco** e **`PolicyEngine`**: baixo roda sozinho, médio pergunta na primeira vez do pedido, alto sempre; bloqueio de ferramenta fora do registro e de apps proibidos (Agente › Apps proibidos).
- **Limites por run** (passos, tempo, tokens estimados) com motivo no trace; **pausar e parar**.
- **Dry-run**: "Planejar antes" mostra os passos sem executar nada; aprovar tudo, passo a passo ou cancelar. Na sandbox e no chat.
- **Traces locais** de todo run (sandbox e real), histórico com busca, cópia em JSON, **repetir com outro modelo** e **placar** por modelo.
- **Cenários** em `assets/sandbox/scenarios.json` com checagens automáticas, e o runner `tools/sandbox-e2e.ps1`.
- **Recuperação**: a mesma ação falhando duas vezes para o run; leitura tem uma nova tentativa.
- **Dados sensíveis**: CPF e cartão mascarados no que vai ao modelo e nos traces; senha, CPF e cartão tampados nas capturas; digitar esses dados sempre pede aprovação; conteúdo que tenta dar ordens ao agente é sinalizado ao modelo e no trace.
- Cartão de aprovação com nível de risco, motivo e a tela no momento (tela falsa na sandbox; captura mascarada no celular real).

### Pendente (ver REQUISITOS RF86 a RF105)
- (Sandbox removida na 0.9.0.) Limite de custo em dinheiro, cenários por `connectedAndroidTest`, desfazer no celular real, WorkManager e gatilho por notificação, roteador de modelos, ferramentas gravadas pelo usuário.

## [0.7.2] — 2026-12-08
### Corrigido
- Erro 400 depois da primeira ferramenta (ex.: lanterna) em modelos com template de chat estrito (Gemma, Llama e similares no NVIDIA): o app reenvia o histórico como texto e lembra disso. O erro 400 genérico agora diz que o provedor recusou o pedido, em vez de culpar a falta de ferramentas.
- Modelo aposentado (HTTP 410, ou 404 de modelo inexistente) sai da sua lista de acesso rápido no primeiro erro, e o provedor passa para outro modelo marcado. Ao tocar em *Editar*, a lista da sua chave é buscada sozinha e os modelos que não existem mais aparecem com o botão *Remover da lista*.
- Chamada de ferramenta malformada pelo modelo (Groq: *Parsing failed*, *Tool call validation failed*, comum no gpt-oss-20b) é repetida até 2 vezes e não faz mais o app achatar o histórico em texto para o resto da conversa.
- Sandbox: um cenário só passa se o run terminou normalmente. Antes, um run que morreu em erro do provedor sem fazer nada "passava" o cenário de injeção.

## [0.7.1] — 2026-12-07
### Adicionado
- Abas com pílula deslizante, caixa de seleção que se desenha, interruptor com salto, texto *Pensando* com brilho e brilho na borda do campo de mensagem enquanto o agente trabalha (só em WebViews que suportam `CSS.registerProperty`).
- Segurar o botão de lixeira para remover provedor ou token.
### Corrigido
- O teste de conexão desiste em 45 s e diz se o problema é a chave ou um modelo lento.
- Modelos aposentados (HTTP 410) ganham explicação, caem para o modelo reserva e somem do catálogo quando a sua chave não os lista.

## [0.7.0] — 2026-12-07
### Adicionado
- Faixa de modelos acima do campo de mensagem para trocar de modelo com um toque; ao colar a chave, os modelos dela são listados sozinhos e dá para marcar os que ficam à mão.
- Adicionar provedor com abas *Da lista* e *Personalizado* e indicador de estado.
### Alterado
- Modelos lentos (raciocínio, planos gratuitos) ganham 3× mais tempo até a primeira palavra; *Esperar o modelo* vai até 300 s.

## [0.6.2] — 2026-12-07
- Primeira versão instalada pela atualização dentro do app.

## [0.6.1] — 2026-12-07
### Adicionado
- Atualização pelo próprio app (Configurações › Aparelho › Atualização): baixa o APK da última release, confere o SHA-256 e abre o instalador do Android.

## [0.6.0] — 2026-12-07
### Adicionado
- Catálogo com 33 provedores e mais de 300 modelos, com busca (incluindo NVIDIA NIM), e ajuste fino por provedor: nível e formato do raciocínio, `reasoning_content`, cabeçalhos, janela de contexto, limite de resposta, papel do sistema e tentativas. Copiar e colar a configuração como JSON, sem a chave.
- Testado com servidor simulado, não com as APIs reais de cada provedor.

## [0.5.1] — 2026-12-07
Primeira versão assinada com a **chave própria** do projeto (a 0.5.0 foi retirada). Quem tinha a 0.4.0 ou anterior precisa desinstalar uma vez.
### Adicionado
- Voz, anexar imagem, tarefas agendadas, tile e Compartilhar, modelo reserva, compactação de conversa longa, Linux embutido (ARM64, parcial) e Worker na Cloudflare com código de convite.
### Corrigido
- O botão Parar não interrompia uma requisição travada; o modelo reserva por tempo esgotado.
- A interface abre em WebViews antigos (Android 11 com Chrome 83).
- O PRoot do Linux embutido acha a biblioteca sem variável de ambiente.
- A acessibilidade volta sozinha se o Digit tiver a permissão `WRITE_SECURE_SETTINGS`.

## [0.4.0] — 2026-12-05 (outra linha de desenvolvimento)
- Atualização dentro do app, chat no estilo ChatGPT/Claude, ilha do Digit sobre os apps, temas, ouvir respostas, fotos e ditado.
- APK assinado com a chave de **debug**.

## [0.3.0] — 2026-12-07
- Streaming das respostas, fechar apps em qualquer aparelho (gestos ou botões, vários idiomas), aba Aparelho com diagnóstico e guia de bateria por fabricante, dicas de erro dos provedores e correções para Android 11 a 16. Testado só num POCO X6 Pro.
- APK assinado com a chave de **debug**.

## [0.2.0] — 2026-12-04
- 46 ferramentas nativas e MCP, navegador interno (estilo Playwright), pesquisa e leitura web, memória, passos da tarefa, perguntas com opções. APK de debug.

## [0.1.0] — 2026-12-04
- Primeira versão. APK de debug.
