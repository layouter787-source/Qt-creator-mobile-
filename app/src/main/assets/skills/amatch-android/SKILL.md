---
name: amatch-android
description: Criar, alterar, compilar, instalar e depurar uma app Android dentro do AMATCH Studio Code. Usar em qualquer trabalho num projeto com amatch.project.yaml.
---

# Trabalhar numa app no AMATCH

1. **Conhece o projeto.** `amatch info` no terminal, ou lê `amatch.project.yaml`: pacote, versão, SDK, linguagens e que ficheiros entram na compilação.
2. **Onde fica cada coisa.** `src/kotlin`, `src/java`, `src/native` (C/C++ e JNI), `res` (recursos). Os ficheiros Gradle existem para abrir o projeto num PC; aqui não são usados.
3. **Altera pouco de cada vez** e segue o estilo dos ficheiros vizinhos.
4. **Compila** com build_project no chat ou `amatch build` no terminal. Lê o primeiro erro: os seguintes costumam ser consequência dele.
5. **Vê a funcionar.** `amatch preview` corre a app dentro da IDE. `amatch install` abre o instalador do Android e o utilizador confirma; `amatch installed` diz se ficou.
6. **Falhou ao abrir?** `amatch logcat` depois da prévia mostra a exceção. Procura `Caused by` mais fundo e a primeira linha do pacote do projeto.

## Erros frequentes
- `UnsatisfiedLinkError`: o nome da função C++ não corresponde a `Java_pacote_Classe_metodo` (`_` no pacote escreve-se `_1`), ou falta `System.loadLibrary`.
- `Unresolved reference: R.x`: o recurso não existe ou o XML tem um erro; corrige primeiro o recurso.
- `ActivityNotFoundException`: a Activity não está no manifesto.
- Trabalho pesado ou rede na thread principal: usa uma coroutine com `Dispatchers.IO`.
- "Assinatura diferente" ao instalar: a versão antiga foi assinada com outra chave e tem de ser desinstalada.

Nunca digas que compila, instala ou funciona sem o resultado que o mostra.
