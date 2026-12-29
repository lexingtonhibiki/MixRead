# MixRead v2 Release ProGuard / R8 rules

-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,InnerClasses
-keepattributes Signature
-dontusemixedcaseclassnames
-flattenpackagehierarchy

# Strip verbose/debug logs only; MUST preserve Log.i for ReaderFirstFrame telemetry
# (gated by Log.isLoggable("ReaderFirstFrame", Log.INFO)) plus Log.w/e diagnostics.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Kotlinx Serialization (lexicon, backup snapshots, BookSource 33-col codec, prefs/models)
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.mixread.**$$serializer { *; }
-if @kotlinx.serialization.Serializable class io.mixread.**
-keepclassmembers class <1> {
    *** Companion;
}
-if @kotlinx.serialization.Serializable class io.mixread.**
-keepclassmembers class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class io.mixread.** {
    static *** serializer(...);
}
-keepclasseswithmembers class <1> {
    static *** serializer(...);
}
-keep @kotlinx.serialization.Serializable class io.mixread.core.** { *; }
-keep @kotlinx.serialization.Serializable class io.mixread.source.model.** { *; }
-keep @kotlinx.serialization.Serializable class io.mixread.app.data.** { *; }

# Book-source JS interop: JsExtensions & AnalyzeRule / HTTP response contracts
-keep class io.mixread.source.rule.JsExtensions { *; }
-keep class * extends io.mixread.source.rule.JsExtensions { *; }
-keep class * implements io.mixread.source.rule.JsExtensions { *; }
-keep class io.mixread.source.http.StrResponse { *; }
-keep class io.mixread.source.model.BookSource** { *; }

# Hutool crypto (book-source JS invokes Packages.cn.hutool.* reflectively)
-keep class cn.hutool.crypto.** { *; }
-keep class cn.hutool.core.codec.** { *; }
-keep class cn.hutool.core.util.** { *; }
-dontwarn cn.hutool.**

# Rhino JS engine (MPL-2.0 org.mozilla:rhino wrapped by io.mixread.source.rule.RhinoSandbox)
-dontwarn org.mozilla.javascript.**

# Networking & rule-parser libraries
-keep class okhttp3.* { *; }
-keep class okio.* { *; }
-keep class com.jayway.jsonpath.** { *; }
-keep class org.jsoup.** { *; }
-keep,allowobfuscation class * implements org.seimicrawler.xpath.core.AxisSelector { *; }
-keep,allowobfuscation class * implements org.seimicrawler.xpath.core.NodeTest { *; }
-keep,allowobfuscation class * implements org.seimicrawler.xpath.core.Function { *; }

# DocumentFile SAF reflective constructor
-keep class androidx.documentfile.provider.TreeDocumentFile {
    <init>(...);
}

# Room minimal 8-table database & entities
-keep @androidx.room.Entity class * { *; }
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class io.mixread.app.data.db.** { *; }

# Throwable names for readable crash diagnostics
-keepnames class * extends java.lang.Throwable
-keepclassmembernames,allowobfuscation class * extends java.lang.Throwable { *; }

# Silence unused desktop/optional references in third-party jars
-dontwarn org.jspecify.annotations.NullMarked
-dontwarn javax.naming.**
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn java.lang.management.**
-dontwarn org.slf4j.**
-dontwarn org.xmlpull.**
-dontwarn okio.**
-dontwarn kotlin.reflect.**
-dontwarn com.google.errorprone.annotations.**

# JsonPath optional SPI JSON providers (default runtime uses json-smart)
-dontwarn com.fasterxml.jackson.**
-dontwarn com.google.gson.**
-dontwarn jakarta.json.**
-dontwarn org.apache.tapestry5.json.**
-dontwarn org.codehaus.jettison.json.**
-dontwarn tools.jackson.**
