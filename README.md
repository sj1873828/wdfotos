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

## Cifrado WDF1 y WDF2 (streaming de vídeo en Telegram)

Desde 0.7.0 conviven dos formatos, con la misma contraseña de
ajustes y la misma clave PBKDF2-HMAC-SHA256 de 120.000 iteraciones
(AES-256):

- **WDF1** (histórico, idéntico a pho): cabecera `WDF1` + sal de 16
  bytes + nonce de 12 bytes + AES-256-GCM de todo el archivo como un
  solo bloque, AAD `wdFotos-telegram-v1`. Sigue siendo el formato de
  las imágenes nuevas de Telegram, de las previews de Telegram, de
  WebDAV y de la copia `.wdfotos`, que no cambian.
- **WDF2** (nuevo, solo vídeos nuevos cifrados de Telegram; formato
  común exacto con ytdltel): cabecera de 44 bytes = magic ASCII
  `WDF2` (4) + sal (16) + `noncePrefix` (8 aleatorios) +
  `chunkSize` u32 BE (= 1048576) + `plainSize` u64 BE + 4 bytes de
  reserva a cero al final (los campos suman 40; la reserva completa
  los 44 y va dentro de la cabecera que firma la AAD). El bloque
  `i` (desde 0) cifra hasta `chunkSize` bytes en claro con nonce de
  12 bytes = `noncePrefix || u32BE(i)` y AAD = ASCII
  `wdFotos-telegram-v2 || cabecera44 || u64BE(i) ||
  u32BE(longitud en claro del bloque)`; el resultado es
  AES-GCM(bloque) + tag de 16 bytes. El bloque `i` empieza en el
  desplazamiento cifrado `44 + i * (1048576 + 16)` y el último mide
  según `plainSize`. Al leer, si el tamaño cifrado total no cuadra
  con `plainSize` en 32..39 se prueba en 36..43, por si la otra app
  colocó ahí la reserva; la AAD usa la cabecera entera en ambos
  casos.

Decisión: vídeo nuevo cifrado de Telegram en WDF2; imagen nueva,
preview, WebDAV y copia `.wdfotos` en WDF1. La lectura y la
descarga completa aceptan WDF1 y WDF2 (compartir, cifrar la
selección, swipe y vídeos antiguos no se rompen). El índice marca
`format` (`WDF2`/`WDF1`) y `streaming` en campos nuevos y
opcionales del JSON, que pho y ytdltel pueden ignorar; si una
entrada antigua o reconstruida no los trae, el formato se detecta
por la cabecera al abrir (solo se piden 44 bytes) y queda anotado.

Reproducir un vídeo WDF2 no descarga el archivo entero: un servidor
HTTP local mínimo, solo en `127.0.0.1` con puerto efímero y token
aleatorio en la ruta, sirve rangos al reproductor y pide a TDLib
con `downloadFile(offset, limit)` solo el rango cifrado de cada
bloque de 1 MiB necesario, descifrándolo bajo demanda con una caché
de 6 bloques. El seek pide el bloque de destino y sigue desde ahí.
El servidor se cierra al salir del visor o al cambiar de página, y
compartir descarga el archivo entero descifrado (la URI local de
streaming no sale de la app).

Límites honestos: TDLib guarda en su archivo local los rangos que
descarga, así que reproducir deja en el dispositivo los bloques
pedidos, como cualquier caché; lo que se evita es descargar el
archivo entero y esperar a tenerlo para empezar. Las descargas de
rangos se serializan (TDLib lleva una descarga por archivo), así
que un seek mientras llega un bloque espera a ese bloque. Un vídeo
antiguo WDF1 se sigue descargando entero antes de reproducir, como
hasta ahora.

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
- 0.7.9: en el visor, la cabecera con Rotar, información,
  compartir y tres puntos queda pegada a la parte superior de la
  pantalla, sin hueco extra y respetando la zona segura de la
  barra de notificaciones.
- 0.7.8: el editor se ve como el de wdgallery-android (uGeek,
  GPL-3.0; reimplementación propia sin copiar su código, con
  atribución): barra superior con Guardar como (✓), Compartir y
  menú, lienzo y barras en negro, acciones primarias abajo solo con
  iconos (Filtros, Transformar, Dibujar) con el acento en la activa,
  filtros con miniatura de la propia foto (Original, Blanco y negro,
  Sepia, Cálido, Frío, Vintage, Contraste, Invertir) y fila de
  iconos de transformar (girar, voltear H/V, centrar, aplicar).
  En el visor, nombre, fecha/hora, nube, contador y tamaño van a
  pie de página en horizontal abajo; la cabecera lleva solo iconos
  y la información extra se muestra en fila horizontal desplazable
  sobre el pie, no en vertical.
- 0.7.7: Rotar, Editar y Redimensionar ya abren la imagen de forma
  robusta en Local y Nube: el origen se copia una sola vez a caché
  propia, se decodifica desde archivo con muestreo e ImageDecoder de
  respaldo (HEIC/AVIF/WebP según Android), reintentos a menor tamaño
  si falta memoria y orientación EXIF aplicada; el editor carga a
  2048 px y rotar a 4096 px en vez de cargar la foto entera.
  Información muestra la ventana Propiedades estilo wdgallery
  (archivo, tamaño, tipo, resolución, nube/fecha y EXIF completo:
  cámara, objetivo, exposición, apertura, ISO, focal, GPS y altitud
  si están) desde selección, menús y visor. Nueva opción Eliminar
  el EXIF en selección, menús, visor y dentro de Propiedades: crea
  copia limpia en `Pictures/wdFotos` sin EXIF/GPS/comentarios, sin
  recomprimir JPEG/PNG/WebP cuando la orientación lo permite y sin
  tocar el original.
- 0.7.6: Editar y Redimensionar corregidos en selección (Local y
  Nube) y en el visor de imagen: menú de tres puntos verticales
  arriba a la derecha con Editar y Redimensionar, e iconos arriba
  para rotar a la derecha, a la izquierda y 180 grados, guardando
  copia nueva en Pictures/wdFotos sin pisar el original.
- 0.7.5: editor de imágenes y tres acciones nuevas de selección.
  Al seleccionar una imagen (hoja de acciones en Inicio, Local, Nube
  Telegram/WebDAV y álbumes, y también en el menú de pulsación larga)
  aparecen «Editar», «Copiar», «Mostrar en el mapa» y
  «Redimensionar»; en Nube primero se descarga y descifra con
  progreso, y con vídeos o varias imágenes seleccionadas la app lo
  avisa en vez de fallar. El editor es pantalla completa con el tema
  y el acento de wdFotos y D-pad básico en Android TV, con las
  acciones primarias Filtros, Recortar/Girar y Dibujar: filtros
  Original, Blanco y negro, Sepia e Invertir, ajustes de brillo,
  contraste y saturación con vista previa, recorte Libre/1:1/4:3/16:9
  con marco arrastrable (esquinas y mover) o centrado, girar 90°,
  voltear horizontal/vertical, dibujar con colores y grosor,
  deshacer trazo, limpiar y deshacer cambios. Guardar crea una copia
  nueva en `Pictures/wdFotos` sin pisar el original, muestra resumen
  con los cambios aplicados y ofrece subir la copia a la nube
  seleccionada o a Telegram. «Copiar» pone la imagen en el
  portapapeles para pegarla en otra aplicación. «Mostrar en el mapa»
  lee las coordenadas GPS del EXIF (pidiendo el permiso de ubicación
  de las fotos en local, porque Android las oculta sin él) y abre la
  aplicación de mapas con `geo:`; si la imagen no lleva GPS, lo dice
  claramente. «Redimensionar» permite ancho, alto y porcentaje
  sincronizados (con proporción opcional y atajos 25/50/75/100/200 %)
  y guarda una copia nueva en `Pictures/wdFotos` sin tocar el
  original, con resumen y opción de subirla. Las copias editadas y
  redimensionadas se vuelven a codificar (JPEG calidad 92 o PNG si el
  origen era PNG) y no conservan el EXIF de ubicación del original.

  Inspiración y licencia del editor: la disposición del editor
  (acciones primarias Filtros, Recortar/Girar y Dibujar abajo y
  guardar como copia) está inspirada en el editor de
  wdgallery-android, de uGeek, publicado bajo licencia GPL-3.0. No
  se ha copiado código ni recursos de ese proyecto ni se han añadido
  librerías de edición: el editor de wdFotos es una reimplementación
  propia con Views/Canvas de Android, con el tema, el acento y el
  modo TV de wdFotos.
- 0.7.4: compresión de imágenes desde selección/multiselección
  (Local, Inicio, álbumes, Nube Telegram/WebDAV y Sincronizar) con
  opción «Comprimir» en la hoja de acciones. Ajustes → Compresión
  de imágenes explica cómo comprime y permite elegir Original sin
  comprimir, Alta (lado mayor 2560 px, JPEG calidad 90), Media
  (1920 px, calidad 85) o Personalizada (lado mayor, calidad y
  formato JPEG/WebP). Crea copias nuevas en `Pictures/wdFotos` sin
  borrar ni cambiar originales, respeta la orientación EXIF, no
  guarda copias que no salgan más pequeñas, muestra progreso y
  resumen antes/después por archivo y total, y omite vídeos con
  aviso en el resumen. Interruptor opcional «Comprimir también al
  subir» para Telegram/WebDAV: crea la copia comprimida y sube esa,
  dejando el original local intacto.
- 0.7.3: vídeo de Telegram que el índice trataba como imagen
  (sin MIME ni extensión, p. ej. reconstruido) ya se detecta por
  cabecera WDF2 y por magic bytes tras descifrar, se corrige el
  índice y se reproduce; imagen sigue abriendo. Menú de Nube con
  «Rescanear nube» bajo «Swipe para borrar»: reconstruye/relísta,
  crea previews de imágenes y archivos ligeros con progreso y no
  descarga vídeos grandes enteros para su preview. Streaming WDF2
  por bloques de 1 MiB con seek adelante/atrás. Ajustes con
  Acerca de accesible sobre la píldora, modo Android TV funcional
  (leanback, D-pad/foco, layout grande), tema claro/oscuro/sistema
  y color de acento persistentes.
- 0.7.2: firma temporal de la APK, como antes. Se deshizo el paso
  de firma estable: Actions firma cada compilación con la clave debug
  temporal de su servidor, sin secretos de firma. Al cambiar la firma
  entre compilaciones, Android puede no dejar instalar una versión
  encima de otra como actualización y puede pedir desinstalar antes
  (exportando la copia `.wdfotos` e importándola después).
- 0.7.1: revisión profunda de abrir en Nube → Telegram. El mensaje
  se resuelve probando los candidatos de chat e id (cuenta, bot
  <<20, índice de pho o reconstruido) y el índice se corrige con la
  identidad confirmada por TDLib. La descarga completa solo vale si
  el tamaño cuadra; copia parcial o caducada se borra y se descarga
  de nuevo, con progreso visible. Si el streaming WDF2 no arranca o
  falla al reproducir, se descarga entero y se reproduce igual. El
  descifrado que falla dice si es contraseña o archivo dañado y deja
  diagnóstico (formato, tamaños, chat y mensaje) en Ajustes →
  Telegram, sin rutas internas. Cabecera del visor con información
  y compartir como iconos planos, sin fondo de botón.
- 0.7.0: streaming cifrado WDF2 solo en Telegram. Los vídeos
  nuevos cifrados se suben por bloques de 1 MiB (formato común con
  ytdltel, especificado arriba) y se reproducen sin descargar el
  archivo entero, con seek, mediante un servidor local
  `127.0.0.1` con token que pide a TDLib solo los rangos cifrados
  necesarios. Imágenes y previews siguen en WDF1; WebDAV y la
  copia `.wdfotos` intactos en WDF1. Lectura y descarga completa
  de WDF1 y WDF2; índice con `format`/`streaming` opcionales y
  detección por cabecera al abrir.
- 0.6.2: en Telegram, si se abre una imagen o vídeo que no tenía
  preview, al descargarse y descifrarse se crea su preview (fotograma
  en el caso del vídeo) y queda guardada en la app, unida a chat y
  mensaje en el índice, para que la rejilla de Nube la muestre al
  volver; la réplica WebDAV se dispara si está configurada. En todas
  las pestañas (Inicio, Local, Nube y Sincronizar) el menú de tres
  puntos verticales añade Todo / Solo imágenes / Solo vídeos, con la
  opción elegida marcada y guardada por pestaña, aplicada a rejillas,
  mosaico, secciones, calendario y swipe.
