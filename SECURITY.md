# Política de segurança

O Digit é um agente de IA que controla o Android pelo serviço de Acessibilidade: ele lê a tela de qualquer app e toca, digita e desliza nela. Por isso a segurança dele importa mais do que a de um app comum, e relatos de falhas são bem-vindos.

## Versões com correções

Só a **última release** recebe correções. Versões 0.4.0 e anteriores foram assinadas com a chave de debug do Android (pública) e não devem ser usadas.

## Como relatar uma vulnerabilidade

**Não abra uma issue pública com detalhes de uma falha.** Use o relato privado do GitHub: na página do repositório, **Security › Report a vulnerability** ([github.com/theuslpszbr15/digitAI/security/advisories/new](https://github.com/theuslpszbr15/digitAI/security/advisories/new)).

Inclua a versão do Digit, o modelo do aparelho e do Android, os passos para reproduzir e o impacto que você enxerga. Não inclua chaves de API reais nem dados pessoais de terceiros.

O projeto é mantido por uma pessoa, sem equipe de plantão: não há prazo garantido de resposta. A intenção é confirmar o recebimento, corrigir o que for confirmado numa nova release e dar crédito a quem relatou, se a pessoa quiser.

## O que o Digit faz com os seus dados

Resumo (o texto completo está em [README › Segurança e privacidade](README.md#segurança-e-privacidade)):

- **Vai para o provedor de IA que você configurou:** suas mensagens, o texto de tudo que o agente lê na tela, capturas de tela (reduzidas) e resultados de ferramentas.
- **Vai para a sua conta Cloudflare, só se você entrar numa conta (opcional):** conversas e configurações sem chaves. Veja [cloud/README.md](cloud/README.md) para apagar.
- **Fica só no aparelho:** chaves de API e tokens de integração, criptografados com o Keystore do Android e fora do backup.
- Não há telemetria nem anúncios.

## Proteções que existem no código

| Proteção | Onde |
|---|---|
| Aprovação do usuário, **obrigatória mesmo com a confirmação desligada**, para terminal, `http_request` que não seja GET, ligações e SMS, bloquear a tela e tocar em botões Enviar, Pagar, Comprar, Confirmar, Apagar e afins. O cartão mostra o botão, o app e o conteúdo dos campos (senhas mascaradas). Em tarefas agendadas, essas ações são negadas | `Tool.mustApprove`, `AgentLoop`, `SensitiveActions` |
| `PolicyEngine` antes de cada ferramenta: baixo risco roda sozinho, médio (digitar, tocar) pergunta na primeira vez do pedido, alto sempre; ferramenta fora do registro do pedido e app proibido em primeiro plano são bloqueados | `agent/PolicyEngine`, `AgentLoop` |
| CPF e cartão mascarados no que vai ao modelo e nos traces; senha, CPF e cartão tampados nas capturas; digitar esses dados sempre pede aprovação | `tools/SensitiveData`, `HarnessAccessibilityService.maskSensitive` |
| Resultado de ferramenta com cara de ordem é sinalizado ao modelo e registrado no trace | `tools/InjectionGuard` |
| `http://` só para loopback, rede privada e `.local`; o resto exige HTTPS, inclusive em redirecionamentos, em todos os clientes HTTP (modelos, web, workspace, MCP, nuvem, atualizador e Linux embutido) | `net/CleartextGuard` |
| JavaScript no navegador interno (`browser_eval`) é risco alto: pede aprovação sempre, mesmo com *Pedir confirmação* desligado | `tools/BrowserTools` |
| Chaves de API criptografadas (AES-GCM, chave no Android Keystore), `allowBackup=false` | `SecureStore`, manifesto |
| Atualização dentro do app só baixa de `github.com`, confere o SHA-256 publicado e depende da mesma assinatura do APK instalado (garantida pelo Android) | `update/Updater` |
| Worker de sincronização: cadastro fechado por padrão (`SIGNUP_CODE`), senha com PBKDF2-SHA256, sessões guardadas só como SHA-256, rota para apagar a conta | `cloud/src/index.js` |

## Limitações conhecidas

Leia isto antes de confiar no Digit com algo importante.

- **Injeção de prompt.** Texto numa tela, página ou resposta de API pode tentar dar ordens ao modelo. O prompt manda ignorá-las, mas isso é uma instrução, não uma garantia. A defesa real é a aprovação do usuário nas ações da tabela acima. Depois que você permite digitar e tocar uma vez num pedido, os próximos toques comuns daquele pedido rodam sozinhos; ler a tela, abrir apps e gravar arquivos no workspace nunca pedem. O aviso de injeção é por padrões de texto e não pega tudo.
- **A trava de botões é pelo nome visível.** Um botão de envio com outro nome, ou só um ícone sem descrição de acessibilidade, não é detectado. Tocar por coordenada (`tap`) é avaliado pelo que está sob o ponto, com a mesma limitação. A tecla Enter só é tratada como envio quando há na tela um botão com nome sensível.
- **Mascaramento.** É feito pela árvore de acessibilidade: dado sensível desenhado dentro de uma imagem não é tampado. Só CPF formatado ou válido e cartões que passam no Luhn são reconhecidos.
- **Traces.** Ficam em `files/runs` dentro do app, sem capturas de tela e com CPF e cartão mascarados, mas com o texto dos pedidos e o que as ferramentas devolveram. Apagar o app apaga os traces.
- **O provedor de IA vê a tela.** Mensagens, e-mails e dados bancários abertos no momento podem ir para ele. Use um modelo local (Ollama, LM Studio) se isso não é aceitável, e não peça ao agente tarefas em apps com dados que você não quer compartilhar.
- **Acessibilidade = controle total.** Um bug ou um modelo mal comportado pode agir em qualquer app que você tenha aberto e desbloqueado.
- **`WRITE_SECURE_SETTINGS` (opcional, via adb).** Permite ao Digit religar o próprio serviço de acessibilidade. O app só o usa para isso, mas a permissão amplia o estrago de qualquer falha futura. Revogue com `adb shell pm revoke ai.digit.agent android.permission.WRITE_SECURE_SETTINGS`. Detalhes no README.
- **Rede.** O manifesto mantém `usesCleartextTraffic=true` apenas para servidores locais (o Android não permite liberar "qualquer IP privado" no manifesto); a restrição é feita no código e **não cobre a WebView** do navegador interno.
- **Sincronização.** Cabeçalhos HTTP personalizados de provedores e URLs de servidores MCP vão para a nuvem junto com as configurações. Não coloque segredos neles. As conversas sincronizadas podem conter texto lido da tela.
- **Shell e Linux embutido.** Cada comando exige aprovação, mas o que você aprova roda com as permissões do app. O Linux embutido (Alpine via PRoot) é parcial e não é um isolamento de segurança.
- **Chave de assinatura.** Fica fora do repositório. Se for perdida, não há como atualizar os aparelhos já instalados; se for vazada, qualquer um poderia publicar um APK que o Android aceita como atualização. Releases são conferíveis pelo certificado:

  ```
  SHA-256 do certificado de release: c7047171b163699a7edd59a1662646e6fb80592c3f06e0dcef5d7322b2bf7a81
  ```

  (`apksigner verify --print-certs digit-X.Y.Z.apk`)

## Fora do escopo

- Ataques que exigem um aparelho com root, desbloqueado e nas mãos do atacante.
- Falhas nos provedores de IA, no Android, no Cloudflare ou em apps de terceiros controlados pelo agente.
- Resultados errados de um modelo de IA que não passem por uma das proteções acima (o Digit pode errar; confira os cartões de aprovação).
