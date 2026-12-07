# Requisitos do Digit

Status: ✅ feito · 🟡 parcial · ⬜ pendente

## Requisitos funcionais

### Conversa e agente
| ID | Requisito | Status |
|---|---|---|
| RF01 | Enviar um pedido em linguagem natural e receber a resposta no chat | ✅ |
| RF02 | O agente executa o pedido em ciclo (modelo → ferramenta → resultado) até concluir ou atingir o limite de passos | ✅ |
| RF03 | Mostrar cada ação do agente (abrir app, tocar, digitar, ler tela…) com entrada e saída expansíveis | ✅ |
| RF04 | Parar o agente a qualquer momento, pelo app ou pela notificação | ✅ |
| RF05 | Pedir aprovação antes de ações sensíveis (terminal, API que altera dados, ligação, bloquear tela), no chat e na notificação | ✅ |
| RF06 | Continuar trabalhando com o app em segundo plano (serviço em primeiro plano com progresso) | ✅ |
| RF07 | Copiar o texto de uma resposta | ✅ |

### Histórico de conversas
| ID | Requisito | Status |
|---|---|---|
| RF10 | Salvar cada conversa no aparelho e mantê-la depois de fechar o app | ✅ |
| RF11 | Lista de conversas numa gaveta lateral, agrupada por data (Hoje, Ontem, 7 dias, 30 dias, Mais antigas) | ✅ |
| RF12 | Criar uma conversa nova | ✅ |
| RF13 | Abrir uma conversa antiga e continuar de onde parou (o modelo recebe o histórico) | ✅ |
| RF14 | Renomear e apagar conversas | ✅ |
| RF15 | Buscar conversas pelo título | ✅ |
| RF16 | Título automático a partir do primeiro pedido | ✅ |
| RF17 | Bloquear troca/exclusão da conversa enquanto o agente trabalha nela | ✅ |

### Controle do celular
| ID | Requisito | Status |
|---|---|---|
| RF20 | Ler a tela de qualquer app (árvore de acessibilidade) e capturar imagem da tela | ✅ |
| RF21 | Tocar, tocar e segurar, digitar, deslizar, rolar, botões do sistema | ✅ |
| RF22 | Listar e abrir apps; abrir links e deep links | ✅ |
| RF23 | Ler e gravar arquivos num workspace privado; shell do Android | ✅ |
| RF24 | Chamar APIs HTTP com tokens guardados (GitHub, Groq, Notion…) sem expor o token ao modelo | ✅ |
| RF25 | Tocar por texto (`find_and_tap`) e esperar um texto aparecer ou sumir (`wait_for_text`) | ✅ |
| RF26 | Lanterna, volume, controle de mídia, área de transferência, alarme, timer, compartilhar, atalhos para páginas das Configurações | ✅ |

### Navegador e web
| ID | Requisito | Status |
|---|---|---|
| RF27 | Navegador interno do agente, invisível, estilo Playwright: abrir, ler elementos numerados, clicar, digitar/enviar, rolar, voltar, rodar JS, capturar imagem | ✅ |
| RF28 | Pesquisar na web sem chave (DuckDuckGo) e ler páginas como texto | ✅ |

### Ferramentas do agente (inspiradas no Pi)
| ID | Requisito | Status |
|---|---|---|
| RF29 | Editar arquivos por trocas exatas (`edit_file`), procurar por nome (`find_files`) e por conteúdo (`grep`) | ✅ |
| RF29a | Lista de passos da tarefa (`todo`), salva na conversa e mostrada acima do campo de texto | ✅ |
| RF29b | Pergunta ao usuário com opções (`ask_user`), respondida no chat, no campo de texto ou pela notificação | ✅ |
| RF29c | Notificações do agente (`notify`) | ✅ |
| RF29d | Memória de longo prazo (`memory_save`/`memory_delete`), visível e apagável em Agente › Memória | ✅ |
| RF29e | Servidores MCP por Streamable HTTP (JSON e SSE), com token opcional e teste de conexão | ✅ |
| RF29f | Ligar e desligar grupos de ferramentas (celular, navegador, web, arquivos, organização, MCP) | ✅ |

### Modelos
| ID | Requisito | Status |
|---|---|---|
| RF30 | Cadastrar vários provedores e escolher o ativo | ✅ |
| RF31 | Suportar APIs compatíveis com OpenAI: OpenAI, DeepSeek, Groq, GitHub Models, OpenRouter, Gemini, Ollama/LM Studio, personalizado | ✅ |
| RF32 | Suportar a API nativa da Anthropic (Claude) | ✅ |
| RF33 | Suportar Cloudflare Workers AI | ✅ |
| RF34 | Testar a conexão ao salvar um provedor | ✅ |
| RF35 | Enviar capturas de tela só para modelos com visão | ✅ |
| RF36 | Buscar a lista de modelos que a chave pode usar, direto do provedor, com filtro | ✅ |
| RF37 | Repetir sozinho em erros temporários do provedor (429, 500, 502, 503, 504) | ✅ |
| RF38 | Limpar a chave colada (espaços, quebras de linha, aspas, `Bearer`, caracteres invisíveis) e mostrar uma prévia da chave salva | ✅ |
| RF38b | Catálogo de 33 provedores e 300+ modelos com busca, endereço, janela de contexto, visão e níveis de raciocínio | ✅ |
| RF38c | Ajuste fino por provedor: protocolo, URL, cabeçalhos, nível e formato do raciocínio, nomes dos níveis, devolver `reasoning_content`, contexto, limite de resposta, papel do sistema, tentativas | ✅ |
| RF38d | Copiar a configuração de um provedor como JSON (sem chave) e importar em outro aparelho | ✅ |
| RF38e | A janela de contexto do modelo limita o orçamento de compactação da conversa | ✅ |
| RF38f | Cada provedor guarda os modelos marcados; uma faixa no chat troca entre eles com um toque | ✅ |
| RF38g | Colar a chave lista os modelos dela automaticamente | ✅ |
| RF38h | A espera pelo primeiro byte é 3× a espera no meio da resposta (modelos de raciocínio e planos gratuitos) | ✅ |

### Conta e sincronização (Cloudflare)
| ID | Requisito | Status |
|---|---|---|
| RF40 | Criar conta e entrar com e-mail e senha num servidor próprio na Cloudflare (Worker + D1) | ✅ |
| RF41 | Sincronizar conversas entre aparelhos: a versão mais nova vence, exclusões se propagam | ✅ |
| RF42 | Sincronizar configurações compartilháveis (provedores sem chave, instruções, tema, limites) | ✅ |
| RF43 | Sincronizar ao abrir o app, ao fim de cada pedido e sob demanda | ✅ |
| RF44 | Sair da conta (invalida a sessão no servidor) | ✅ |
| RF45 | Mostrar estado da sincronização (sincronizando, erro, última vez) | ✅ |

### Configuração e onboarding
| ID | Requisito | Status |
|---|---|---|
| RF50 | Guiar o primeiro uso: conectar modelo e permitir controle da tela | ✅ |
| RF51 | Atalhos para Acessibilidade, notificações e info do app | ✅ |
| RF52 | Tema escuro, claro ou do sistema | ✅ |
| RF53 | Instruções permanentes para o agente e limite de passos | ✅ |

### Mais modelos e conversas longas
| ID | Requisito | Status |
|---|---|---|
| RF39a | Resposta em streaming (texto aparecendo aos poucos), com queda para o modo sem streaming quando o provedor não suporta | ✅ |
| RF39b | Modelo reserva: troca sozinho se o principal travar (sem dados por N segundos), estiver sobrecarregado, em limite de uso, aposentado ou sem rede; nunca troca depois de ter mostrado texto | ✅ |
| RF39c | Compactação: encurta saídas antigas de ferramentas e resume o começo da conversa quando ela passa do orçamento de contexto | ✅ |
| RF39d | Mensagens de erro do provedor com dica de correção | ✅ |

### Entrada e atalhos
| ID | Requisito | Status |
|---|---|---|
| RF60 | Comando por voz (reconhecedor do sistema; botão escondido se o aparelho não tem) | ✅ |
| RF61 | Anexar até 4 imagens ao pedido (reduzidas e enviadas só a modelos com visão; miniaturas no chat) | ✅ |
| RF62 | Tile nas configurações rápidas que abre o chat com o campo focado | ✅ |
| RF62b | Receber texto e imagens pelo "Compartilhar" do Android; só preenche o campo, nunca executa sozinho | ✅ |

### Automação
| ID | Requisito | Status |
|---|---|---|
| RF63 | Tarefas agendadas (uma vez, todo dia, seg a sex, a cada N minutos) que rodam com o app fechado, sobrevivem ao reinício e avisam por notificação; sem supervisão as aprovações são negadas | ✅ |
| RF63b | Criar e apagar tarefas agendadas pelo chat (ferramenta `schedule_task`, com aprovação) | ✅ |
| RF64 | Ambiente Linux embutido (Alpine + PRoot, sem root), com instalação de pacotes e workspace compartilhado | 🟡 implementado; ainda não testado em aparelho real |
| RF65 | Exportar/importar conversas em arquivo | ⬜ |

### Distribuição
| ID | Requisito | Status |
|---|---|---|
| RF70 | APK de release assinado com chave própria, guardada fora do repositório | ✅ |
| RF71 | Backend publicado na Cloudflare, com código de convite para criar contas | ✅ |

## Requisitos não funcionais

| ID | Requisito | Como |
|---|---|---|
| RNF01 | Chaves de API e tokens nunca saem do aparelho | AES-GCM com chave no Android Keystore; não entram no backup nem na sincronização |
| RNF02 | Senhas não ficam guardadas em texto | PBKDF2-SHA256 (100 mil iterações) com sal por usuário; tokens de sessão guardados só como SHA-256 |
| RNF03 | Capturas de tela não são persistidas | Removidas antes de salvar em disco ou enviar à nuvem |
| RNF04 | O conteúdo da tela não comanda o agente | Prompt de sistema trata a tela como dado, não como ordem |
| RNF05 | Nenhum caminho de arquivo escapa do workspace | Caminhos canônicos verificados; ids de conversa validados por regex |
| RNF06 | Android 11+ (API 30), qualquer marca | minSdk 30; o Linux embutido exige ARM64 (único código nativo, o PRoot) |
| RNF07 | Interface fluida em aparelhos médios | Só `transform`/`opacity` animados; respeita "reduzir movimento" |
| RNF08 | Interface em português do Brasil | Todos os textos e o prompt |
| RNF09 | Testes automatizados no núcleo | Loop do agente, clientes de LLM, armazenamento, sincronização, ferramentas novas, cliente MCP, integração com o Worker e testes no aparelho (navegador interno e web) |
