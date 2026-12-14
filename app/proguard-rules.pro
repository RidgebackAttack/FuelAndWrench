# Eigener App-Code bleibt vollständig erhalten (Serialisierung, Room, WorkManager, Reflexion) –
# R8 verkleinert vor allem die großen Bibliotheken (Compose, Icons).
# Nur, was per Name/Reflexion erreicht wird; Serialisierung, Room und WorkManager bringen eigene Regeln mit
-keepclassmembers class de.spritbuch.app.** { *** Companion; }
-keepclasseswithmembers class de.spritbuch.app.** { kotlinx.serialization.KSerializer serializer(...); }
-keep class de.spritbuch.app.** extends androidx.work.ListenableWorker { <init>(...); }

# Texterkennung: der native Code greift per JNI über Namen auf Java-Klassen und Felder zu
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }

# Karte (osmdroid) nutzt teils Reflexion
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# Lesbare Stacktraces
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile
