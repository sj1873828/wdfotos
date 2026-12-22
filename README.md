# wdFotos (Kotlin)

Conversión a Kotlin de wdFotos, la galería de Ángel con almacenamiento cifrado
en Telegram y sincronización WebDAV. La aplicación Flutter actual
(`sj1873828/pho`, versión 1.0.9) sigue siendo la app funcional y la
referencia de comportamiento mientras esta versión crece por fases; no se
toca.

Autor: Ángel

## Plan de fases

1. **Galería local con MediaStore** (esta versión, 0.1.0): fotos y vídeos del
   dispositivo, miniaturas con caché, filtros Todos/Fotos/Vídeos y visor
   básico de imagen y vídeo con compartir.
2. **Telegram con TDLib nativo**: inicio de sesión con la cuenta propia
   (teléfono, código y 2FA), selector de destino con los 50 últimos primero,
   subida cifrada con nombres opacos `.bin` sin texto en el pie, índice local
   JSON unido a chat y mensaje con miniaturas en almacenamiento privado y
   reconstrucción desde el historial del chat.
3. **WebDAV y cifrado compatible**: réplica del índice y las miniaturas en el
   servidor WebDAV y formato de cifrado `WDF1` idéntico al de la app Flutter
   (cabecera `WDF1`, sal de 16 bytes, nonce de 12 bytes, AES-256-GCM, clave
   PBKDF2-HMAC-SHA256 con 120.000 iteraciones y AAD `wdFotos-telegram-v1`),
   para que ambas aplicaciones lean los mismos archivos.
4. **Revisión deslizando**: swipe para borrar en Inicio, Local, Nube, álbumes
   y carpeta local, sin borrar nada hasta la confirmación final.

## Tamaño mínimo

La APK debe ocupar muy poco. Decisiones desde el esqueleto:

- Sin Compose y sin AndroidX: solo el framework de Android y Kotlin. La
  interfaz se construye con vistas del sistema, sin librerías de iconos,
  imágenes ni navegación.
- Sin dependencias de terceros en esta fase. Cada dependencia futura tendrá
  que justificar su tamaño.
- Release minificada con R8 en modo completo y recorte de recursos.
- Solo arquitectura `arm64-v8a` y recursos en español e inglés.
- Icono vectorial adaptativo, sin PNG empaquetados y sin fuentes propias.
- `allowBackup=false`, sin telemetría, sin analítica y sin informes de
  fallos. La app solo se conecta a lo que Ángel seleccione o abra.

Tamaño de la APK 0.1.0: pendiente de la primera compilación en verde; se
anotará aquí y se vigilará en cada fase. Como referencia, la app Flutter
actual ocupa unos 72 MB.

## Compilación

GitHub Actions genera la APK release en cada cambio en `main` y la publica
como descarga pública `apk-latest`. En local: JDK 17 y
`bash gradlew assembleRelease` (Gradle 9.3.1).

## Versiones

- 0.1.0: esqueleto Kotlin con galería local MediaStore, miniaturas, filtros
  y visor básico. Fase 1 del plan.
