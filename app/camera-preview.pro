# Shrink unreachable code while keeping the diagnostic beta readable. The default
# non-optimizing Android rules also avoid rewriting code around vendor callbacks.
-dontobfuscate
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# FunSDK 5.1.6 ships without consumer rules. Retain all vendor classes and members
# used by native callbacks, reflective configuration, event dispatch and playback.
-keep class com.lib.** { *; }
-keep class com.manager.** { *; }
-keep class com.xm.** { *; }
-keep class com.xmgl.** { *; }
-keep class com.xmcloud.** { *; }
-keep class com.constant.** { *; }
-keep class com.basic.** { *; }
-keep class com.utils.** { *; }
-keep class com.video.** { *; }
-keep class com.vatics.** { *; }
-keep class com.inuker.** { *; }
-keep class com.example.** { *; }

# The CPU interpreter has native and reflective entry points.
-keep class org.tensorflow.lite.** { *; }

# The AAR includes a sample Activity with no layout or manifest entry.
# Only that demo refers to the absent resource. Keep the fisheye engine.
-dontwarn com.example.libfisheye.R$layout

# OkHttp 4.9.2 checks for optional third-party TLS providers on desktop JVMs.
# Our Android app uses the platform provider, as in beta 26.
-dontwarn org.bouncycastle.jsse.BCSSLParameters
-dontwarn org.bouncycastle.jsse.BCSSLSocket
-dontwarn org.bouncycastle.jsse.provider.BouncyCastleJsseProvider
-dontwarn org.conscrypt.Conscrypt$Version
-dontwarn org.conscrypt.Conscrypt
-dontwarn org.conscrypt.ConscryptHostnameVerifier
-dontwarn org.openjsse.javax.net.ssl.SSLParameters
-dontwarn org.openjsse.javax.net.ssl.SSLSocket
-dontwarn org.openjsse.net.ssl.OpenJSSE
