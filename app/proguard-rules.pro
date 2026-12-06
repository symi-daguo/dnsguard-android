# Go engine (gomobile) keeps its own JNI surface.
-keep class mobile.** { *; }
-keep class go.** { *; }
-dontwarn mobile.**
-dontwarn go.**

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class io.github.dnsguard.data.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.dnsguard.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
