# Kotlinx Serialization (consumer rules from kotlinx-serialization cover runtime classes;
# keep only app model serializers explicitly).
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keep,includedescriptorclasses class it.rfmariano.stet.model.**$$serializer { *; }
-keep class it.rfmariano.stet.model.RecommendationReasonSpec { *; }

# OkHttp / Coil optional platform hooks
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
