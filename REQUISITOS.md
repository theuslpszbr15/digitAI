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

### Modelos
| ID | Requisito | Status |
|---|---|---|
| RF30 | Cadastrar vários provedores e escolher o ativo | ✅ |
| RF31 | Suportar APIs compatíveis com OpenAI: OpenAI, DeepSeek, Groq, GitHub Models, OpenRouter, Gemini, Ollama/LM Studio, personalizado | ✅ |
| RF32 | Suportar a API nativa da Anthropic (Claude) | ✅ |
| RF33 | Suportar Cloudflare Workers AI | ✅ |
| RF34 | Testar a conexão ao salvar um provedor | ✅ |
| RF35 | Enviar capturas de tela só para modelos com visão | ✅ |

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

### Próximos
| ID | Requisito | Status |
|---|---|---|
| RF60 | Comando por voz | ⬜ |
| RF61 | Anexar imagens/arquivos ao pedido | ⬜ |
| RF62 | Resposta em streaming (texto aparecendo aos poucos) | ⬜ |
| RF63 | Tarefas agendadas e gatilhos (ex.: todo dia às 8h) | ⬜ |
| RF64 | Ambiente Linux embutido (proot), como no DSHA | ⬜ |
| RF65 | Exportar/importar conversas em arquivo | ⬜ |

## Requisitos não funcionais

| ID | Requisito | Como |
|---|---|---|
| RNF01 | Chaves de API e tokens nunca saem do aparelho | AES-GCM com chave no Android Keystore; não entram no backup nem na sincronização |
| RNF02 | Senhas não ficam guardadas em texto | PBKDF2-SHA256 (100 mil iterações) com sal por usuário; tokens de sessão guardados só como SHA-256 |
| RNF03 | Capturas de tela não são persistidas | Removidas antes de salvar em disco ou enviar à nuvem |
| RNF04 | O conteúdo da tela não comanda o agente | Prompt de sistema trata a tela como dado, não como ordem |
| RNF05 | Nenhum caminho de arquivo escapa do workspace | Caminhos canônicos verificados; ids de conversa validados por regex |
| RNF06 | Android 11+ (API 30), qualquer arquitetura | minSdk 30, sem código nativo |
| RNF07 | Interface fluida em aparelhos médios | Só `transform`/`opacity` animados; respeita "reduzir movimento" |
| RNF08 | Interface em português do Brasil | Todos os textos e o prompt |
| RNF09 | Testes automatizados no núcleo | Loop do agente, clientes de LLM, armazenamento, plano de sincronização, integração com o Worker e teste de ponta a ponta do Worker |
