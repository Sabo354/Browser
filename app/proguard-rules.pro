# Lesbare Absturzberichte, der Code ist ohnehin offen
-dontobfuscate
# Die Rust-Bausteine von Mozilla greifen über JNA auf Klassen und Felder zu
-keep class com.sun.jna.** { *; }
-keep class * extends com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class mozilla.appservices.** { *; }
-dontwarn java.awt.**
-dontwarn java.beans.**
