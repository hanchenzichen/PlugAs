# Only for tools/build-apk.sh: drops the unused part of the Kotlin library. Nothing is renamed.
-dontobfuscate
-dontoptimize
-dontwarn kotlin.**,org.jetbrains.annotations.**
-dontnote **
-keepattributes *
-keep class !app.plugas.core.scan.**,app.plugas.** { *; }
