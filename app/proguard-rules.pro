# TDLib: el código nativo (libtdjni) busca las clases TdApi y sus
# campos por nombre vía JNI, así que no se pueden renombrar ni podar.
# El AAR ya trae esta regla; se repite aquí para que quede explícita.
-keep class org.drinkless.tdlib.** { *; }
-dontwarn org.drinkless.tdlib.**
