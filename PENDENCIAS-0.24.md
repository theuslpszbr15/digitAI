# Digit 0.24.0: trabalho em andamento

Estado salvo em 15/12/2026, às 11h40, no meio da versão 0.24.0, para terminar em casa.

- O app público ([theuslpszbr15/digitAI](https://github.com/theuslpszbr15/digitAI)) está na **0.23.0** (commit `493741a`).
- Este repositório privado tem todo o histórico e mais um commit "WIP 0.24.0" com o que foi feito depois.
- Guia de compilar, testar e publicar: repositório privado `theuslpszbr15/digitAI-handoff`, arquivo `docs/COMO-TRABALHAR.md`.

## Feito neste commit (ainda não publicado)

**Cara nova** (telas em [docs/wip-telas](docs/wip-telas))
- Preto quente e laranja `#FF5B1F`, com texto escuro nas teclas laranja. Sem verde e sem serifa.
- Títulos em Bricolage Grotesque; o resto continua em Geist.
- Início com título grande e cartões. O botão de voz laranja grande vira enviar ou parar.
- Tarefa com ✓ nos passos feitos e o ponto laranja no passo atual.
- Aprovação com a tecla "Permitir".
- Configurações em grupos (Inteligência, Agente, Automação, Conexões, Celular), com um ícone próprio por item.
- O passo "add" agora aparece como "lista criada".

**Ícone e cores**
- Ícone novo do app: dedo creme apertando o ponto laranja.
- Ícone monocromático (Android 13) e ícone de notificação.
- Novas cores no widget, na bolha, no modo carro, na tradução e na página Tela no PC.

**Voz**
- A lógica da Conversa por voz foi para uma classe pura (`voice/VoiceConversation.kt`), com testes.
- Aprovação por voz mais segura:
  - a Voz contínua só aceita "sim", "pode", "confirmo", "pode enviar" e "autorizo";
  - em apps de banco, compras e e-mail, só pelo toque;
  - respostas atrasadas do reconhecedor são descartadas.

**IA no celular**
- O modelo local sai da memória ao trocar de modelo, ou quando o Android pede memória.

**Versão**
- Já está em 0.24.0 (versionCode 43).
- O CHANGELOG tem a seção 0.24.0, mas falta o "### Novo" da cara nova.

## O que falta, em ordem

1. **Conferir o build.** Nesta versão final já passaram `npx tsc --noEmit` (interface), a compilação do Kotlin e os testes de voz (15/12, 11h40). O último agente foi interrompido antes do resto; ainda falta rodar:
   - `cd web; npm ci; npm run smoke`
   - `gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease` (todos os testes, lint e o APK de release)
   - Arquivos que ele mexeu e eu não revisei: `ime/DigitKeyboardService.kt`, `ui/MainActivity.kt`, `app/src/test/.../agent/ReachTest.kt`, `web/scripts/smoke.mjs`, `web/index.html`, `web/src/theme.ts`.
2. **Revisar as telas.**
   - Na tela de tarefa sobra um espaço grande entre a sua mensagem e o cartão.
   - Conferir o tema claro.
3. **Cor da bolha.** Quem já tinha a cor verde antiga (`#3FB950`) salva precisa migrar para `#FF5B1F`. Conferir se isso foi feito em `SettingsRepository`; se não, fazer, com teste.
4. **Testar no emulador e no celular:**
   - o ícone na tela inicial;
   - a gaveta (Chats e Automações) e as Configurações;
   - o menu `/` e uma tarefa com modelo;
   - a aprovação, com Permitir e com Agora não;
   - uma rotina;
   - o Ok Digit com a Conversa por voz, no celular real, com o pacote de voz offline em português.
5. **Documentação.** Escrever o "### Novo" da 0.24.0 no CHANGELOG (cara nova e ícone) e uma seção "Novidades da 0.24" no README.
6. **Publicar.**
   - Commit e push para `theuslpszbr15/digitAI`.
   - Release v0.24.0 com `digit-0.24.0.apk` e `DigitPC.zip` (sempre os dois).
   - Conferir que o SHA-256 do APK no GitHub é igual ao do arquivo local.

## A chave de assinatura está guardada aqui, como segredo

A chave que assina o app foi salva nos **segredos criptografados** deste repositório (Settings › Secrets and variables › Actions): `DIGIT_KEYSTORE_B64`, `DIGIT_KEYSTORE_PROPERTIES` e `DIGIT_CLOUD_INVITE`. Ela não está em nenhum arquivo do código, e o GitHub não mostra o valor de volta.

- **Gerar o APK assinado:** Actions › **APK assinado** › Run workflow (ou envie uma tag `v0.24.0`). Baixe o artefato `digit-apk`: ele tem o `digit-X.Y.Z.apk` e o `DigitPC.zip` para a release do digitAI. Essa automação ainda não foi testada; se falhar, veja o log da execução.
- **Ter a chave em mãos** (para compilar em casa): Actions › **Recuperar a chave** › Run workflow. Baixe o artefato `chave-digit` (some em 1 dia) e siga o LEIA-ME que vem dentro.

Como era na máquina antiga:

A pasta `C:\Users\ZZVWMW\.digit\` deste PC tem três arquivos:
- `digit-release.jks` e `keystore.properties`: a chave que assina o app;
- `cloud-invite.txt`: o código de convite da nuvem.

Se puder, guarde também uma cópia dessa pasta num pendrive ou gerenciador de senhas.

Sem essa chave, uma versão nova não instala por cima da atual, porque o certificado é outro (o atual é `c7047171…7a81`), e o atualizador do app para de funcionar.

## Em casa

```
git clone https://github.com/theuslpszbr15/digitAI-wip.git
cd digitAI-wip
git remote add publico https://github.com/theuslpszbr15/digitAI.git
```

- Precisa de JDK 17 ou mais e do Android SDK.
- Coloque a pasta `.digit` na sua pasta de usuário: é onde o build procura a chave.
- Quando terminar: `git push publico main`, e depois a release.