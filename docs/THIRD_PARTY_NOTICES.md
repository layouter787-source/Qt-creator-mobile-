# Avisos de software de terceiros

## Incluído na aplicação

| Componente | Uso | Licença |
| --- | --- | --- |
| Red Hat Display e Red Hat Text | letra da interface | SIL Open Font License 1.1 |
| JetBrains Mono | letra do código e do terminal | SIL Open Font License 1.1 |
| Lucide | ícones de linha da interface | ISC |
| Logótipos dos agentes de IA | identificar cada agente na lista | [lobehub/lobe-icons](https://github.com/lobehub/lobe-icons) (MIT) e repositórios oficiais de cada projeto; as marcas pertencem aos respetivos donos |
| Ícone de lançador do Android Studio (AOSP) | ícone inicial dos projetos criados | Apache License 2.0 |
| AndroidX, Jetpack Compose, Material 3 | interface e bibliotecas dos projetos | Apache License 2.0 |
| kotlinx.coroutines, Kotlin | código e compilador | Apache License 2.0 |
| sherpa-onnx 2.0.4 | motor do ditado sem internet: descarregado à parte; classes Kotlin copiadas para `com.k2fsa.sherpa.onnx` | Apache License 2.0 |
| ONNX Runtime | incluído no sherpa-onnx | MIT |
| Apache Commons Compress | leitura de arquivos | Apache License 2.0 |
| Skills de agente: docx, pdf, pptx, xlsx, frontend-design, mcp-builder, skill-creator, theme-factory | instruções e scripts em `assets/skills` | [anthropics/skills](https://github.com/anthropics/skills) (719bc4d), Apache License 2.0 |
| Skills de agente: Compose, edge-to-edge, Navigation 3, CameraX, segurança, ANR, faturação | instruções em `assets/skills` | [android/skills](https://github.com/android/skills) (c3391a1), Apache License 2.0 |
| Skills de agente: systematic-debugging, test-driven-development, verification-before-completion, writing-plans, executing-plans, requesting/receiving-code-review | instruções em `assets/skills` | [obra/superpowers](https://github.com/obra/superpowers) (522986d), MIT |
| PdfBox-Android | leitura de PDF no chat | Apache License 2.0 |
| Google ML Kit Translate | tradução da interface no aparelho | Termos do ML Kit (developers.google.com/ml-kit/terms), não é código aberto |

Os símbolos das linguagens (Kotlin, C++, Java…) são desenhos próprios. As marcas pertencem aos seus donos.

## Descarregado a pedido, na primeira vez que se dita

| Componente | Uso | Licença |
| --- | --- | --- |
| FastConformer Hybrid Large PC português, NVIDIA (exportação ONNX do sherpa-onnx) | ditado sem internet, descarregado à parte | CC BY 4.0, segundo a página do modelo (huggingface.co/nvidia/stt_pt_fastconformer_hybrid_large_pc) |

## Instalado a pedido, a partir dos repositórios do Termux e do Ubuntu

O Git (GPL-2.0), o OpenJDK (GPL-2.0 com Classpath Exception), o Clang/LLVM (Apache-2.0 com LLVM Exception), o PRoot (GPL-2.0) e os pacotes do Ubuntu
são descarregados para o aparelho e correm como processos separados; não estão ligados ao código da aplicação. Cada pacote mantém o seu ficheiro de licença.

## Distribuição do compilador Kotlin CLI

- Projeto/origem: JetBrains Kotlin, release `v2.5.0`.
- Asset: `kotlin-compiler-2.5.0.zip`.
- URL: <https://github.com/JetBrains/kotlin/releases/download/v2.5.0/kotlin-compiler-2.5.0.zip>
- SHA-256 esperado: `eed3e0c994d7588d27f74e80c5623a97118006d78ed2c5bb756af97903815a27`.
- Tamanho publicado: 87,3 MB.
- Licença do Kotlin: Apache License 2.0. A distribuição contém a pasta `license/` com o texto e avisos de componentes de terceiros; preservá-la ao extrair e redistribuir o pacote.

O build descarrega o asset oficial, compara o SHA-256 e só depois o inclui no APK. Este fluxo está no diff atual e aguarda validação da CI. O hash e o tamanho publicados foram consultados na página oficial de releases; consultar a release novamente antes de atualizar a versão.
