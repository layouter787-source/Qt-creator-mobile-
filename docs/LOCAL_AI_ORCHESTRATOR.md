# Orquestrador local de IA — AMATCH STUDIO CODE

## Objetivo

O amatch terá o seu próprio orquestrador. Não depende de 9Router, OpenRouter Auto, NoviRouter, Novita, serviços de routing externos ou de uma chave adicional de API.

O utilizador ativa o botão **Auto** quando quiser. Sem esse botão, mantém o controlo manual.

## Dois ambientes, uma política local

### Chat da IDE — provedores API já configurados

O orquestrador usa as configurações existentes em Definições:
- endereço e protocolo do provedor;
- chave de API já guardada e cifrada pelo Android Keystore;
- modelo definido para esse provedor.

Pode comparar várias configurações de modelo. Para testar modelos diferentes do mesmo serviço, o utilizador pode guardar configurações separadas com modelos diferentes e as respetivas credenciais já existentes.

O orquestrador não cria uma chave, não abre uma conta de router e não envia a conversa a um serviço intermediário. A chamada é feita diretamente ao provedor escolhido.

### Terminal — agentes CLI já instalados e autenticados

O orquestrador usa apenas os agentes externos detetados no ambiente e cuja autenticação foi confirmada pelo próprio CLI:
- Codex;
- Claude Code;
- Antigravity.

A escolha automática considera o perfil da tarefa e a prioridade local. Não converte um CLI num modelo API nem partilha credenciais de um fornecedor com outro.

## Classificação local

O classificador identifica o perfil do pedido:
- CODE_CHANGE: implementar, corrigir, compilar ou modificar código;
- ARCHITECTURE: desenho técnico, auditoria ou refatoração estrutural;
- RESEARCH: investigação, documentação e comparação;
- GENERAL: pedidos gerais.

A classificação usa o texto do pedido e o contexto do workspace. É uma heurística local, sem chamadas de rede.

## Seleção de modelos API

A primeira versão compara os modelos já configurados em cada entrada de provedor. Usa sinais reconhecíveis no identificador do modelo (por exemplo, família, variante de raciocínio, variante de programação ou variante leve), aplica uma pontuação relativa ao perfil e usa a configuração ativa como desempate.

Limites importantes:
- o nome do modelo não é um benchmark;
- não se inventam modelos nem IDs;
- não se afirma conhecer preço, latência, contexto ou qualidade que o provedor não declarou;
- não se descobre automaticamente todo o catálogo remoto nesta primeira versão;
- se os modelos não forem reconhecíveis, a escolha é conservadora e a configuração ativa pode prevalecer.

A UI mostra o provedor/modelo selecionado e o perfil de tarefa.

## Seleção de CLIs

O Terminal só escolhe entre CLIs cujo executável foi encontrado e cujo comando oficial de estado confirmou a autenticação. A verificação atual usa `codex login status`, `claude auth status` e `agy login --status`. O amatch não lê nem apresenta a saída que possa conter dados de conta.

A política local dá prioridade diferente a Codex, Claude Code e Antigravity conforme o perfil e tenta o próximo agente autenticado quando o preferido termina com um erro classificado como recuperável.

Encontrar um executável não prova compatibilidade com Android. Os CLIs podem depender de runtimes, bibliotecas nativas, ABI e armazenamento de credenciais específicos do sistema. A integração Android deve tratar cada CLI como experimental até a respetiva instalação, execução, autenticação, permissões e retomada de sessão serem validadas num dispositivo real. Não se deve presumir que a pasta privada do Termux é acessível ao amatch.

A seleção é uma regra de encaminhamento, não uma promessa de ranking universal de qualidade. O utilizador continua a poder selecionar o agente manualmente.

## Continuidade e failover

O registo neutro do amatch mantém:
- pedido original;
- perfil e rota selecionada;
- agente/provedor e sessão;
- eventos relevantes;
- resumo e último resultado;
- ficheiros alterados e próximos passos, quando reportados.

Ao mudar de fornecedor, envia-se um checkpoint operacional e o novo agente deve inspecionar os ficheiros e o Git. A memória privada e o histórico interno do fornecedor não são clonados.

Se um provedor API falhar, a próxima evolução deve tentar o próximo candidato compatível, respeitando erros definitivos, limites e aprovação do utilizador. A implementação inicial seleciona uma rota e deixa o erro visível; failover API automático multi-candidato ainda não é critério de conclusão.

## Privacidade e custos

- O modo Auto não cria contas nem subscrições.
- O modo Auto não elimina custos do provedor: a utilização continua a ser faturada segundo a conta/API que o utilizador já configurou.
- Apenas os provedores explicitamente guardados podem ser candidatos.
- Nenhuma chave é copiada de um provedor para outro.
- O registo de continuidade não contém chaves, tokens, passwords, cookies ou keystores.
- O utilizador pode desativar Auto e escolher manualmente.

## Estado de implementação

Implementado nesta fase:
- classificador local de tarefa;
- seleção entre modelos API já guardados;
- seleção entre CLIs presentes e autenticados;
- botões Auto separados no Chat e na TUI;
- apresentação da rota selecionada;
- continuidade operacional já integrada com o Chat API e a TUI.

Ainda por evoluir:
- preferências persistentes do utilizador para prioridades/modelos;
- catálogo de capacidades/benchmarks atualizado com fontes verificadas;
- preços e limites reais por provedor;
- fallback automático em cadeia para vários modelos API;
- aprovação e observabilidade unificadas;
- testes automatizados com provedores falsos e CLIs simulados.

A regra fundamental é: **orquestração local primeiro, fornecedores existentes do utilizador, nenhuma dependência obrigatória de um router externo.**
