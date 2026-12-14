# Rules for the release build, which is shrunk by R8 (see app/build.gradle.kts).

# JSON models, API client and search code shared with the server: keep them whole,
# so field names sent to and from the server are never renamed.
-keep class com.gari.yahdsell2.shared.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# Ktor updates some fields by name (atomicfu); keep those names.
-keepclassmembers class io.ktor.** { volatile <fields>; }
-keep class io.ktor.client.engine.okhttp.** { *; }
-keep class io.ktor.serialization.kotlinx.** { *; }

# Optional classes that libraries mention but Android doesn't have.
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
-dontwarn io.ktor.util.debug.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
