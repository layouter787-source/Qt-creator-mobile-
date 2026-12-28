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
| sherpa-onnx 2.0.4 | motor da transcrição de voz | Apache License 2.0 |
| ONNX Runtime | incluído no sherpa-onnx | MIT |
| Apache Commons Compress | leitura de arquivos | Apache License 2.0 |
| PdfBox-Android | leitura de PDF no chat | Apache License 2.0 |
| Google ML Kit Translate | tradução da interface no aparelho | Termos do ML Kit (developers.google.com/ml-kit/terms), não é código aberto |

Os símbolos das linguagens (Kotlin, C++, Java…) são desenhos próprios. As marcas pertencem aos seus donos.

## Descarregado a pedido, na primeira vez que se dita

| Componente | Uso | Licença |
| --- | --- | --- |
| Parakeet TDT 0.6B v3, NVIDIA (exportação ONNX do sherpa-onnx) | transcrição de voz em línguas europeias | CC BY 4.0 (creativecommons.org/licenses/by/4.0). Modelo convertido e quantizado; a NVIDIA não patrocina esta aplicação |
| Nemotron 3.5 ASR Streaming 0.6B, NVIDIA (exportação ONNX do sherpa-onnx) | transcrição nas outras línguas | a indicada pela NVIDIA em huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b |
| Silero VAD | deteção de voz | MIT |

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
