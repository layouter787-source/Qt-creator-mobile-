---
name: security-review
description: Procurar falhas de segurança em código próprio: dados não confiáveis, segredos, permissões, rede, armazenamento. Usar antes de publicar ou quando mexer em login, pagamentos, ficheiros ou componentes exportados.
---

# Rever segurança

Segue os dados de fora para dentro. Uma falha só conta se alguém de fora a conseguir provocar.

1. **Entradas**: Intents, deep links, ContentProvider, ficheiros partilhados, respostas de rede, WebView, argumentos.
2. **Destinos perigosos**: SQL montado com texto, comandos, caminhos de ficheiros (`../`), `loadUrl`, `addJavascriptInterface`, reflexão, desserialização, buffers em C/C++.
3. **Android**: componentes `exported` sem permissão; PendingIntent mutável com intent implícito; `cleartextTraffic`; backups com dados sensíveis; FileProvider com raiz demasiado larga; registos com dados pessoais.
4. **Segredos**: chaves e tokens no código, em recursos ou no histórico do Git. Se encontrares um, diz onde está sem o repetir e recomenda revogá-lo.
5. **Rede**: HTTPS sem exceções, certificados validados, tokens fora de URLs.
6. Para cada achado: quem ataca, como, o que ganha, `ficheiro:linha` e correção. Separa o confirmado do que é só endurecimento.

Para o detalhe usa as skills android-intent-security, android-permissions-security e android-jni-security.
