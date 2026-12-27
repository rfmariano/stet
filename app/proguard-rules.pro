# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class it.rfmariano.stet.model.**$$serializer { *; }
-keep,includedescriptorclasses class it.rfmariano.stet.navigation.**$$serializer { *; }
-keepclassmembers class it.rfmariano.stet.model.** {
    *** Companion;
}
-keepclassmembers class it.rfmariano.stet.navigation.** {
    *** Companion;
}

# OkHttp / Coil optional platform hooks
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
