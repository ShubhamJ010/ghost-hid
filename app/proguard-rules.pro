# These are compile-time annotations referenced by the AndroidX security
# dependency. They are not needed at runtime in the release APK.
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.CheckReturnValue
-dontwarn com.google.errorprone.annotations.Immutable
-dontwarn com.google.errorprone.annotations.RestrictedApi
-dontwarn javax.annotation.Nullable
-dontwarn javax.annotation.concurrent.GuardedBy

# Manifest components and kotlinx.serialization models used over ADB/Binder IPC.
-keep class com.sj010.ghid.MainActivity { *; }
-keep class com.sj010.ghid.service.HidService { *; }
-keep class com.sj010.ghid.service.HidCommandReceiver { *; }
-keep class com.sj010.ghid.domain.model.** { *; }
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
