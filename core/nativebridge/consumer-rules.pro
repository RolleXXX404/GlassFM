# Имена JNI-функций в lib.rs связаны с именем класса и методов — R8 не должен их трогать.
-keep class app.glassfm.core.nativebridge.NativeBridge {
    native <methods>;
}

# Приёмник данных RAR: ядро вызывает write(byte[], int) по имени.
-keep interface app.glassfm.core.nativebridge.RarSink { *; }
-keepclassmembers class * implements app.glassfm.core.nativebridge.RarSink {
    boolean write(byte[], int);
}
