# Componentes de terceiros

O Digit é MIT. O ambiente Linux embutido inclui binários de terceiros, em `app/src/main/jniLibs/arm64-v8a/`, extraídos sem alteração (exceto onde indicado) dos pacotes do [Termux](https://github.com/termux/termux-packages) para Android ARM64:

| Arquivo | Origem | Licença |
|---|---|---|
| `libproot.so` | [PRoot](https://github.com/proot-me/proot) 5.1.107 (pacote `proot` do Termux) | GPL-2.0-or-later |
| `libproot-loader.so` | loader do mesmo pacote | GPL-2.0-or-later |
| `libtalloc.so` | [talloc](https://talloc.samba.org) 2.5.0 | LGPL-3.0-or-later |
| `libandroid-shmem.so` | [libandroid-shmem](https://github.com/termux/libandroid-shmem) 0.7 | BSD-3-Clause |

Alteração em `libproot.so`: o nome da dependência `libtalloc.so.2` foi trocado por `libtalloc.so` (mesmo tamanho, apenas o texto na tabela de strings dinâmicas), porque o Android só empacota bibliotecas nativas com nome `lib*.so`. O comportamento é o mesmo.

O código-fonte dessas versões está nos repositórios acima. Quem quiser, pode substituir os arquivos por builds próprios.

O sistema de arquivos do Linux (Alpine 3.25.0, [alpinelinux.org](https://alpinelinux.org)) não vem no APK: é baixado de `dl-cdn.alpinelinux.org` e verificado por SHA-256.

## Interface

Pacotes npm usados pela interface em React (`web/`): [motion](https://motion.dev) (MIT), [thinking-orbs](https://libraries.dev) e [border-beam](https://libraries.dev/beam.html) (MIT, [Libraries.dev](https://libraries.dev)). O brilho do campo de mensagem usa o `border-beam` em escala de cinza e só liga em WebViews que suportam `CSS.registerProperty`.

Padrões de animação reescritos para o Digit a partir de ideias de [Transitions.dev](https://transitions.dev) (troca de texto com desfoque, abas deslizantes, caixa de seleção que se desenha, interruptor com salto duplo) e [MicroKit](https://microkit.co) (abas com pílula deslizante, botão de segurar para apagar). Nenhum código foi copiado: as implementações são próprias.
