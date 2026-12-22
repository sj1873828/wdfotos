# wdFotos (Kotlin)

Conversión a Kotlin de wdFotos, la galería de Ángel con almacenamiento cifrado
en Telegram y sincronización WebDAV. La aplicación Flutter actual
(`sj1873828/pho`, versión 1.0.9) sigue siendo la app funcional y la
referencia de comportamiento mientras esta versión crece por fases; no se
toca.

Autor: Ángel

## Plan de fases

1. **Galería local con MediaStore** (0.1.0 esqueleto; 0.2.0 paridad visual):
   las cuatro pestañas de la app Flutter (Inicio, Local, Nube, Sincronizar)
   con su barra inferior flotante en píldora, tema oscuro turquesa, logo
   wdFotos, Inicio por secciones (Recuerdos, Ancladas, Álbumes, Hoy, Esta
   semana, Reciente) con modos secciones/cuadrícula/mosaico/calendario,
   Local y Nube con sus menús de tres puntos, Sincronizar con sus botones
   y acciones flotantes, y Ajustes. Nube, Telegram y WebDAV se ven como en
   pho pero todavía no funcionan: llegan en las fases 2 y 3, y la app lo
   dice al tocarlos en vez de fingir.
2. **Telegram con TDLib nativo** (0.3.0): inicio de sesión con la cuenta
   propia (teléfono, código y 2FA; api_id/api_hash/teléfono solo en el
   almacén seguro del teléfono, cifrados con clave del Android Keystore),
   selector de destino con los 50 últimos primero y «Ver todos» debajo,
   subida cifrada WDF1 con nombres opacos `.bin` sin texto en el pie
   (preview pequeña primero, original después, id definitivo y chat real
   en el índice), bot como respaldo hasta 50 MB, índice local JSON con los
   mismos campos que pho unido a chat y mensaje, previews en almacenamiento
   privado, Nube → Telegram con diagnóstico (entradas, previews en el
   dispositivo y último error), descarga con descifrado al tocar una
   entrada y reconstrucción del índice desde el historial del chat.
3. **WebDAV y cifrado compatible** (0.5.0): nubes de almacenamiento primero
   en Ajustes de almacenamiento y en Nube; la nube seleccionada se ve en
   Nube y es el destino de subida. Cliente WebDAV propio sin librerías
   (PROPFIND/GET/PUT/MKCOL/DELETE, Basic auth, TLS opcional como en pho),
   listado recursivo de la raíz, subida en la ruta de pho
   `AAAA/MM/DD/AAAAMMDDHHMMSS_nombre` con `.aes` si va cifrado en formato
   `WDF1` idéntico al de la app Flutter (cabecera `WDF1`, sal de 16 bytes,
   nonce de 12 bytes, AES-256-GCM, clave PBKDF2-HMAC-SHA256 con 120.000
   iteraciones y AAD `wdFotos-telegram-v1`), previews internas de WebDAV,
   descarga con descifrado al tocar y visor a pantalla completa. Réplica
   del índice y las previews de Telegram en WebDAV
   (`wdfotos-telegram.json` + `telegram_previews/`), automática al abrir,
   tras subir y tras reconstruir, y manual desde Ajustes. Las contraseñas
   de las nubes viven solo en el almacén seguro (`storage_pw_<id>`).
4. **Revisión deslizando**: swipe para borrar en Inicio, Local, Nube, álbumes
   y carpeta local, sin borrar nada hasta la confirmación final.
5. **Selección y sincronización** (0.6.0): multiselección en Inicio, Local,
   Nube (Telegram y WebDAV), álbumes, calendario y Sincronizar, con hoja
   inferior de acciones (Compartir, Cifrar, Eliminar, Subir a la nube
   seleccionada y Subir a Telegram); en Nube, Eliminar borra de Telegram
   (original, preview e índice) o de WebDAV según la nube, y desde Local o
   WebDAV también se puede eliminar además de Telegram. Swipe de revisión
   también sobre la nube WebDAV seleccionada. Visor deslizable entre fotos
   y vídeos con contador, flechas e información completa, descargando de
   la nube bajo demanda. Sincronización automática real con JobScheduler
   del sistema (sin librerías): intervalo, solo Wi-Fi y solo cargando,
   persistente tras reiniciar y con última pasada visible en Ajustes.

## Tamaño mínimo

La APK debe ocupar muy poco. Decisiones desde el esqueleto:

- Sin Compose y sin AndroidX: solo el framework de Android y Kotlin. La
  interfaz se construye con vistas del sistema, sin librerías de iconos,
  imágenes ni navegación.
- Sin dependencias de terceros salvo TDLib (fase 2), que justifica su
  tamaño: es el cliente oficial de Telegram. Se usa el AAR precompilado
  `io.github.tdlib-android:core:0.1.6` (versión fijada, sha256 del AAR
  `07457bd11b30a084af6ebda954a5d1dfb954dad8f24e9b3cf23e9a31ab57333a`),
  solo `arm64-v8a` por abiFilters y con la librería nativa comprimida en
  la APK (`useLegacyPackaging`), que se extrae al instalar. La alternativa
  de pho (libtdjson de handy_tdlib_next) pesa 29 MB solo en arm64 frente a
  los 20,7 MB de libtdjni, así que esta es la vía más pequeña. Aun así la
  APK crece de unos 71 KB a varios MB: es el precio de llevar Telegram
  dentro, y sigue muy por debajo de los 72 MB de la app Flutter.
- Release minificada con R8 en modo completo y recorte de recursos.
- Solo arquitectura `arm64-v8a` y recursos en español e inglés.
- Icono vectorial adaptativo, sin PNG empaquetados y sin fuentes propias.
- `allowBackup=false`, sin telemetría, sin analítica y sin informes de
  fallos. La app solo se conecta a lo que Ángel seleccione o abra.

Tamaño de la APK 0.1.0: 36.062 bytes (unos 35 KB); 0.2.0: 72.994 bytes
(unos 71 KB). La 0.3.0 incorpora TDLib y su tamaño real se anota en la
nota de aplicaciones tras compilar. Como referencia, la app Flutter
actual ocupa unos 72 MB.

## Compilación

GitHub Actions genera la APK release en cada cambio en `main` y la publica
como descarga pública `apk-latest`. En local: JDK 17 y
`bash gradlew assembleRelease` (Gradle 9.3.1).

## Versiones

- 0.1.0: esqueleto Kotlin con galería local MediaStore, miniaturas, filtros
  y visor básico. Fase 1 del plan.
- 0.2.0: paridad visual con pho 1.0.9. Cuatro pestañas con barra flotante,
  Inicio por secciones y modos de vista, Local/Nube/Sincronizar y Ajustes
  con el aspecto de la app Flutter; anclar y álbumes locales funcionan;
  Nube/Telegram/WebDAV aún sin función (fases 2 y 3).
- 0.3.0: fase 2, Telegram con TDLib nativo. Login de cuenta propia,
  destino (50 últimos / Ver todos), subida cifrada opaca sin texto, bot
  de respaldo, índice y previews como en pho, Nube → Telegram con
  diagnóstico, descarga descifrada y reconstrucción desde el historial.
- 0.4.0: insets edge-to-edge (cabecera bajo la cortinilla y píldora bajo
  los botones de Android corregidos), cabecera como pho (flor + wdFotos
  en negrita, icono galería y tres puntos) y atrás solo flecha. Swipe
  para borrar/guardar como pho en Inicio, Local, Nube, álbumes y
  Sincronizar → Carpeta local: izquierda marca borrar, derecha guarda,
  nada se borra hasta la confirmación final (local vía MediaStore con
  confirmación del sistema; Telegram borra original y preview).
  Copia completa `.wdfotos` compatible total con pho: importar y
  exportar ajustes, nubes y sus contraseñas, credenciales Telegram,
  histórico y sesión TDLib, cifrada con contraseña (WDF1).
- 0.5.0: fase 3 WebDAV completo y dos correcciones pedidas por Ángel.
  En Nube, tocar una imagen o vídeo (Telegram o WebDAV) lo descarga, lo
  descifra si hace falta y lo abre a pantalla completa: imagen con zoom
  de dedos, arrastre y doble toque; vídeo reproduciendo a pantalla
  completa; cabecera con flecha sola que se oculta al tocar. Modo
  calendario como pho en Inicio, Local y Nube: meses con todas las
  celdas de día, miniatura y contador en los días con fotos, y tocar un
  día muestra sus fotos. Nubes primero en Ajustes de almacenamiento y
  en Nube, seleccionada como destino de subida; añadir/editar/probar/
  borrar nubes WebDAV; Sincronizar sube las nuevas a la nube
  seleccionada y muestra las que faltan; réplica del índice y previews
  de Telegram automática y manual.
- 0.6.0: modo selección completo y multiselección en Local, Nube,
  Inicio, álbumes, calendario y Sincronizar (pulsación larga → Seleccionar,
  tocar alterna, hoja inferior con Compartir/Cifrar/Eliminar/Subir/Subir a
  Telegram, seleccionar todo y cerrar; atrás limpia la selección). Borrar
  en multiselección elimina también de Telegram: en Nube Telegram borra
  original, preview e índice; desde Local y WebDAV la opción «Eliminar
  también de Telegram» borra además lo subido que coincide. Swipe de
  revisión también sobre la nube WebDAV seleccionada. Visor deslizable
  entre fotos y vídeos (deslizar o flechas, contador, información completa
  con ⓘ, descarga de nube bajo demanda). Sincronización automática real
  en segundo plano con JobScheduler: activable, intervalo de 1 h a 1
  semana, solo Wi-Fi, solo cargando, última sincronización y resultado.
- 0.6.1: tocar una imagen o vídeo de Telegram en Nube lo descarga,
  lo descifra y lo abre a pantalla completa. Corregida la ruta local
  caducada de TDLib que se enseñaba abajo y no abría la imagen: se
  comprueba que el archivo descargado existe, se borra la copia local
  caducada y se vuelve a descargar, el visor decodifica el archivo
  local directamente y los errores ya no muestran rutas internas.
- 0.6.2: en Telegram, si se abre una imagen o vídeo que no tenía
  preview, al descargarse y descifrarse se crea su preview (fotograma
  en el caso del vídeo) y queda guardada en la app, unida a chat y
  mensaje en el índice, para que la rejilla de Nube la muestre al
  volver; la réplica WebDAV se dispara si está configurada. En todas
  las pestañas (Inicio, Local, Nube y Sincronizar) el menú de tres
  puntos verticales añade Todo / Solo imágenes / Solo vídeos, con la
  opción elegida marcada y guardada por pestaña, aplicada a rejillas,
  mosaico, secciones, calendario y swipe.
