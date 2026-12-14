# AMATCH Studio Code — identidade do produto

## Nome
**AMATCH Studio Code**

Nome público do aplicativo e da IDE. Não usar “Qt Creator Mobile” como marca visível.

## Posicionamento
IDE Android multifuncional para criar, editar, compilar, testar e gerir projetos de software diretamente no dispositivo.

O produto integra:
- Editor de código e explorador de projetos.
- Terminal Linux e toolchains instaladas no armazenamento privado.
- Desenvolvimento C, C++, Java e Kotlin.
- QBuild, o motor próprio de build Android.
- Importação de projetos Android Gradle dentro do subconjunto suportado.
- Agentes de IA e automação de tarefas.

## Direção visual atual
A reidentificação mantém a linguagem visual já existente, agora com monograma A:
- Fundo grafite: `#161719` e carvão profundo.
- Destaque lima: `#CDF14A`.
- Verde de ação: `#34D058`.
- Superfícies escuras, contraste alto e ícones simples.
- Evitar gradientes neon, roxo/azul neon e excesso de texto decorativo.

## Identidade técnica e compatibilidade
O nome visível não altera automaticamente os identificadores Android:
- `applicationId`: `com.qtcm` — manter para permitir atualização da instalação existente e preservar os dados privados.
- `namespace` e pacotes Kotlin: manter por enquanto; a migração exige alterar referências, serviços, providers, testes e caminhos privados das toolchains.
- `qtcm.project.yaml` e `qtcm.build.yaml`: formatos internos existentes; não renomear sem migração retrocompatível.
- Novos projetos gerados passam a sugerir o namespace `com.amatch`.

Qualquer futura migração de package ID deve ser um projeto separado, com exportação, migração de dados e plano de atualização. Alterar o applicationId agora criaria uma aplicação Android distinta.

## Regra de comunicação
Apresentar o produto como uma IDE Android de desenvolvimento geral, não como um clone do Qt Creator nem como um editor limitado a C/C++.
