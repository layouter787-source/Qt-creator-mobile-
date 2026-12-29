---
name: code-review
description: Rever código ou uma alteração à procura de erros reais antes de a aceitar. Usar quando pedirem revisão, opinião sobre um diff ou "vê se está bem".
---

# Rever código

Procura o que falha em produção, não o que farias de outra maneira.

1. **Define o alvo**: o diff atual (`git diff`, git_diff), um ficheiro ou um pull request. Lê também quem chama o código alterado.
2. **Percorre-o com estas perguntas**:
   - Que entrada o parte? Vazio, nulo, enorme, repetido, fora de ordem, sem rede.
   - O que mudou para quem já o usava? Assinaturas, valores por omissão, formatos guardados.
   - Quem corre ao mesmo tempo? Threads, coroutines canceladas, ecrã recriado, dois toques seguidos.
   - O que fica aberto? Ficheiros, cursores, listeners, âmbitos.
   - O erro é tratado ou só escondido?
   - O que foi removido fazia falta?
3. **Confirma cada suspeita** no código: segue o valor desde a origem e escreve o caso concreto que falha. Sem caso concreto, é dúvida e apresenta-se como dúvida.
4. **Apresenta** do mais grave para o menos: `ficheiro:linha`, o que acontece e com que entrada, e a correção mais pequena. Estilo só se for pedido.
5. Se não houver problemas, di-lo numa frase e diz o que verificaste.
