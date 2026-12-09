<!-- Modelo das notas de release. Copie, troque VERSAO e RESUMO, e publique com
     gh release create vVERSAO digit-VERSAO.apk --title vVERSAO --notes-file <arquivo preenchido> -->
RESUMO

## Instalar

1. **Pelo cabo (recomendado):** com a depuração USB ligada,
   `adb install -r digit-VERSAO.apk`
   (Xiaomi: ligue *Instalar via USB* e toque em *Instalar* no aviso do celular.)
2. **Pelo navegador:** baixe o APK abaixo e abra o arquivo.
   O Play Protect pode bloquear ("o app foi bloqueado para proteger seu dispositivo") porque o Digit usa Acessibilidade e não está na Play Store.
   Toque em "Mais detalhes" → "Instalar mesmo assim", só se o APK veio deste link e o fingerprint conferiu (abaixo).
   Se só aparecer "Entendi" (proteção reforçada contra fraudes), use o cabo. Não desligue o Play Protect.

## Conferir

- SHA-256 do APK: o `digest` mostrado ao lado do arquivo nesta página.
- Certificado: `c7047171b163699a7edd59a1662646e6fb80592c3f06e0dcef5d7322b2bf7a81`
  (`apksigner verify --print-certs digit-VERSAO.apk`)
