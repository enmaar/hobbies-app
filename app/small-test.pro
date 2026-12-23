# Smaller Hobbies Test APK for phone downloads (-Phobbies.smallTest=true, owner 2026-12-23).
# Keeps ALL of the app's own code untouched; only unused library code is removed. No renaming, no optimising.
-keep class com.hobbies.** { *; }
-keepclassmembers class * implements java.io.Serializable { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,Exceptions,SourceFile,LineNumberTable,RuntimeVisible*,AnnotationDefault
-dontobfuscate
-dontoptimize
-dontwarn **
-ignorewarnings
