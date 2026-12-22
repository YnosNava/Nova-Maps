-dontobfuscate
# Les modèles voiture traversent la frontière du processus et sont reconstruits par réflexion.
-keep class androidx.car.app.** { *; }
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**
