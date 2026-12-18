# Avisos de software de terceiros

## Gramáticas e temas do editor

Os arquivos JSON em `app/src/main/assets/grammars` e `app/src/main/assets/themes` são regras autorais deste projeto para o subconjunto documentado do motor. Não foram importados de extensões TextMate nem incluem código de Oniguruma ou de outra biblioteca de editor. Os nomes dos temas identificam paletas aproximadas e não afirmam equivalência oficial pixel a pixel.

## Distribuição do compilador Kotlin CLI

- Projeto/origem: JetBrains Kotlin, release `v2.5.0`.
- Asset: `kotlin-compiler-2.5.0.zip`.
- URL: <https://github.com/JetBrains/kotlin/releases/download/v2.5.0/kotlin-compiler-2.5.0.zip>
- SHA-256 esperado: `eed3e0c994d7588d27f74e80c5623a97118006d78ed2c5bb756af97903815a27`.
- Tamanho publicado: 87,3 MB.
- Licença do Kotlin: Apache License 2.0. A distribuição contém a pasta `license/` com o texto e avisos de componentes de terceiros; preservá-la ao extrair e redistribuir o pacote.

O build descarrega o asset oficial, compara o SHA-256 e só depois o inclui no APK. Este fluxo está no diff atual e aguarda validação da CI. O hash e o tamanho publicados foram consultados na página oficial de releases; consultar a release novamente antes de atualizar a versão.
