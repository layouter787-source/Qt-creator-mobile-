# O código fica com os nomes originais: os relatórios de falhas continuam legíveis e nada que dependa
# de nomes (JNI, enums guardados, bibliotecas) se parte. O ganho vem de retirar o que não é usado.
-dontobfuscate
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

# Lidas e criadas a partir de C++.
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
-keep class com.k2fsa.sherpa.onnx.** { *; }

# O PDFBox procura classes pelo nome.
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.gemalto.jp2.**

# Usam nomes ou anotações em execução: assinatura de APK (ASN.1), certificados e YAML.
-keep class com.android.apksig.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.bouncycastle.pqc.jcajce.provider.** { *; }
-keep class org.yaml.snakeyaml.** { *; }

# Formatos opcionais e classes de Java de secretária que não existem no Android e a app não chama.
-dontwarn com.github.luben.zstd.**
-dontwarn java.beans.**
-dontwarn javax.naming.**
