---
name: github-workflow
description: Trabalhar com Git e GitHub: ramos, commits, pull requests, issues e Actions que falham. Usar quando pedirem para guardar, publicar ou acompanhar código.
---

# Git e GitHub

- Antes de tudo: `git status`, ramo atual e `git log -5`. Segue o estilo dos commits que já existem.
- Não faças commit, push nem pull request sem o utilizador pedir. Nunca forces um push no ramo principal.
- Um commit, um assunto. A mensagem diz porquê, no imperativo e curta.
- Antes do commit vê o diff inteiro: sem segredos, sem ficheiros gerados, sem alterações que não são tuas.
- Conflitos: lê os dois lados e o que cada um queria; não escolhas um às cegas. Compila depois.
- Pull request: o que muda, porquê, como foi testado e o que falta.
- Actions falhada: abre o registo do passo que falhou, reproduz em pequeno, corrige a causa. Não desligues o teste.
- No terminal, `gh` já está autenticado se houver conta ligada. No chat, usa github_api.
