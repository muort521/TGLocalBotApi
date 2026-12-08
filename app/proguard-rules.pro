# Keep NanoHTTPD's reflection-free server intact.
-keep class fi.iki.elonen.** { *; }
-dontwarn fi.iki.elonen.**

# TDLib JNI: names are resolved by the native library, so never rename or strip.
-keep class io.github.up9cloud.td.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# NanoHTTPD optionally references Bouncy Castle for TLS; the app does not use it.
-dontwarn org.bouncycastle.**
