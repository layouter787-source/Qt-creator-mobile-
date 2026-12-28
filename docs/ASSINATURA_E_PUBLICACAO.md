# Assinatura e publicação

A IDE dá três ficheiros, no topo do menu do projeto:

| Saída | Ficheiro | Para quê |
|---|---|---|
| APK Debug | `build/<id>-debug.apk` | Testar. Assinado com uma chave de debug criada no aparelho. |
| APK assinado | `build/<id>-release.apk` | Instalar ou distribuir fora da Google Play. |
| AAB assinado | `build/<id>-release.aab` | Enviar para a Google Play. |

Tudo corre no aparelho, dentro do processo da IDE, sem `keytool`, `apksigner` nem `bundletool`.

- **APK**: apksig, esquemas v2 e v3 (e v1 quando o minSdk é inferior a 24). É verificado depois de assinado e o registo diz os esquemas e o SHA-256 do certificado.
- **AAB**: o `aapt2 convert` passa o manifesto e os recursos do APK para protobuf, `AppBundle` arruma os ficheiros no módulo `base` e assina com o esquema JAR (SHA-256). Cada ficheiro é relido e conferido.
- **Processadores**: o C++ do projeto é compilado só para o processador do aparelho. Os processadores a que falte alguma biblioteca ficam fora do AAB, e o registo avisa.
- **Versão**: `version` e `versionCode` em `amatch.project.yaml`. Um `android:versionCode` no manifesto do projeto tem prioridade.
- **Chaves**: RSA de 2048, 3072 ou 4096 bits, em PKCS12. Importa PKCS12, JKS e BKS. Cada projeto lembra-se da sua chave. Exporta-se a chave inteira ou só o certificado `.pem`.

Para conferir um APK real com as ferramentas do SDK, define `AAB_APK`, `AAB_AAPT2` e `AAB_OUT` e corre `:build-engine:test`; o AAB fica em `AAB_OUT`, pronto para `bundletool validate`.
