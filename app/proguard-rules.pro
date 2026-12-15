# Правила для Android-модулей лежат рядом с ними (consumer-rules.pro в :core:nativebridge и :core:shizuku).
# Ниже — библиотеки JVM-модулей: они грузят классы по имени, R8 этого не видит.

# BouncyCastle: провайдер и алгоритмы находятся через рефлексию (SSH).
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# SSH (sshj) и SMB (smbj, шина событий mbassador ищет обработчики по аннотациям).
-keep class net.schmizz.** { *; }
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-dontwarn net.schmizz.**
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
-dontwarn sun.security.**

# Архивы: необязательные кодеки commons-compress (zstd, brotli, lz4 из aircompressor) не подключены.
-dontwarn org.apache.commons.compress.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn io.airlift.compress.**
-dontwarn org.objectweb.asm.**
-keep class org.tukaani.xz.** { *; }
-dontwarn org.slf4j.**
