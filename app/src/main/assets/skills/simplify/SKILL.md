---
name: simplify
description: Simplificar código que já funciona, sem mudar o que faz: repetição, camadas a mais, ficheiros grandes. Usar quando pedirem para limpar, refatorar ou melhorar código.
---

# Simplificar

1. Garante primeiro que há forma de provar que nada mudou: testes, ou uma compilação e um caso à mão.
2. Procura, por esta ordem:
   - Código que ninguém chama. Confirma com uma procura antes de apagar.
   - Algo que já existe no projeto ou na biblioteca padrão e foi escrito outra vez.
   - A mesma lógica em três sítios. Duas vezes pode ser coincidência.
   - Parâmetros, interfaces e opções com um só uso.
   - Condições aninhadas que um `return` antecipado resolve.
   - Trabalho repetido dentro de ciclos ou de recomposições.
3. Uma mudança de cada vez, com compilação ou testes a seguir.
4. Não troques clareza por menos linhas, nem mudes nomes públicos, formatos guardados ou mensagens sem o dizer.
5. No fim, diz o que saiu, o que ficou e como confirmaste que o comportamento é o mesmo. Erros que encontres pelo caminho relatam-se à parte.
