# Aggressive R8 shrinkage & access optimization for minimum DEX / OAT Code PSS
-allowaccessmodification
-repackageclasses ''
-optimizationpasses 5

# Strip redundant Kotlin null-check parameter string literals & branches in release
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkNotNull(java.lang.Object);
    public static void checkNotNull(java.lang.Object, java.lang.String);
    public static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    public static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullParameter(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
}

# Keep kotlinx.serialization generated serializers for API/config/update models only
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class dev.adbbridge.app.data.model.** {
    *** Companion;
}
-keepclasseswithmembers class dev.adbbridge.app.data.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.adbbridge.app.data.model.**$$serializer { *; }
-keepclassmembers class dev.adbbridge.app.data.update.** {
    *** Companion;
}
-keepclasseswithmembers class dev.adbbridge.app.data.update.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.adbbridge.app.data.update.**$$serializer { *; }
-keepclassmembers class dev.adbbridge.app.data.tunnel.** {
    *** Companion;
}
-keepclasseswithmembers class dev.adbbridge.app.data.tunnel.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.adbbridge.app.data.tunnel.**$$serializer { *; }

# Keep libsu Shell implementation entrypoints
-keep class com.topjohnwu.superuser.internal.MainShell { *; }
