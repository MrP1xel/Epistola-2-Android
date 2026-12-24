# Le cœur Rust est appelé par JNA, qui retrouve classes et champs par leur nom.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class io.github.mrp1xel.epistola2.core.** { *; }
-dontwarn java.awt.**
# Appelée depuis l'éditeur, en JavaScript.
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
