# GeckoView uses JNI and reflection heavily.
-keep class org.mozilla.** { *; }
-dontwarn org.mozilla.**
# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses, Signature
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keep,includedescriptorclasses class app.geckobrowser.**$$serializer { *; }
-keepclassmembers class app.geckobrowser.** { *** Companion; kotlinx.serialization.KSerializer serializer(...); }
# BouncyCastle (Argon2id) - keep only what we reflect into
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
