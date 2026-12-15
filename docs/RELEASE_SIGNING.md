# Assinatura e distribuição Android

O projeto gera dois artefactos de release:

- **APK:** app/build/outputs/apk/release/app-release.apk
- **AAB:** app/build/outputs/bundle/release/app-release.aab

## 1. Criar ou importar uma chave no próprio aplicativo

Abra **Configurações → Gerenciador de keystore → Criar keystore**. A geração da chave RSA, do certificado X.509 e do ficheiro PKCS12 ocorre dentro do processo Java do aplicativo com Bouncy Castle. O aplicativo não executa o `keytool` nativo nem inicia uma segunda JVM para criar a chave.

Para uma chave existente, use **Importar** e selecione o ficheiro JKS ou PKCS12. Informe a senha do armazenamento, a senha da chave privada quando for diferente e o alias (ou deixe o alias vazio para selecionar a primeira entrada de chave utilizável). A importação valida a chave e cria uma cópia PKCS12 compatível com o assinador do Android, preservando a chave privada e a identidade do certificado.

As chaves geradas/importadas são guardadas na área privada do aplicativo e as senhas são protegidas pelo mecanismo de cifra do aplicativo/Android Keystore. Faça uma cópia de segurança externa do ficheiro e das credenciais; apagar os dados do aplicativo ou perder o dispositivo pode apagar a chave local.

## 2. Criar uma chave de assinatura para distribuição externa

Crie a chave num computador ou ambiente local de confiança. Não a gere dentro do repositório e não envie o ficheiro JKS/keystore para o Git.

~~~sh
keytool -genkeypair -v \
  -keystore amatch-release.jks \
  -alias amatch-release \
  -keyalg RSA -keysize 4096 -validity 10000
~~~

Guarde com segurança o ficheiro **amatch-release.jks**, a palavra-passe do keystore, o alias e a palavra-passe da chave. Faça uma cópia de segurança offline. Perder a chave pode impedir atualizações futuras da aplicação assinadas com a mesma identidade.

## 3. Configurar os GitHub Actions Secrets

No repositório, abra **Settings → Secrets and variables → Actions → New repository secret** e crie:

| Secret | Conteúdo |
|---|---|
| RELEASE_KEYSTORE_BASE64 | Keystore codificado em Base64 |
| RELEASE_STORE_PASSWORD | Palavra-passe do keystore |
| RELEASE_KEY_ALIAS | Alias, por exemplo amatch-release |
| RELEASE_KEY_PASSWORD | Palavra-passe da chave |

Para gerar o valor Base64 sem quebras de linha:

- Linux: **base64 -w 0 amatch-release.jks**
- macOS: **base64 < amatch-release.jks | tr -d '\n'**
- Termux: **base64 -w 0 amatch-release.jks**

Copie o resultado diretamente para o secret **RELEASE_KEYSTORE_BASE64**. Nunca publique o Base64, as palavras-passe ou o keystore em issues, commits ou mensagens.

## 4. Gerar APK e AAB

Depois de configurar os quatro secrets, execute **Actions → Signed Android Release → Run workflow**. Também pode criar e enviar uma tag v*, por exemplo:

~~~sh
git tag v0.0.1
git push origin v0.0.1
~~~

O workflow compila, verifica as assinaturas e publica ambos os ficheiros como artefactos. Quando iniciado por uma tag, também cria uma GitHub Release com os dois ficheiros.

## 5. Compilação local opcional

Defina as propriedades Gradle **RELEASE_STORE_FILE**, **RELEASE_STORE_PASSWORD**, **RELEASE_KEY_ALIAS** e **RELEASE_KEY_PASSWORD** num ambiente local protegido e execute:

~~~sh
gradle :app:assembleRelease :app:bundleRelease
~~~

Não coloque credenciais em gradle.properties versionado.

## 6. Limitação de publicação na Google Play

A geração de um AAB assinado não garante aceitação pela Play Store. O projeto mantém atualmente **targetSdk = 28** porque o modelo de execução dos toolchains depende disso, conforme documentado em docs/EXECUTION_MODEL.md. A publicação na Play exige cumprir o nível de API alvo vigente e as restantes políticas da loja. Não aumente o target SDK sem primeiro redesenhar e testar o isolamento/execução dos toolchains.
