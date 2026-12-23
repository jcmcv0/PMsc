# PMsc

Reproductor y descargador de música para Android, con widget y soporte para Android Auto.
Kotlin + Jetpack Compose (Material 3) + Media3 + Room. Uso personal: el APK se instala a mano y no es apto para Play Store
(usa "Acceso a todos los archivos" y obtiene el audio de YouTube).

## Compilar

Abrir la carpeta en Android Studio, o:

```
gradlew assembleDebug
```

Se genera un APK por arquitectura en `app/build/outputs/apk/debug/`. En teléfonos actuales (por ejemplo, Galaxy S24 Ultra)
usa `app-arm64-v8a-debug.apk`. yt-dlp, Python y ffmpeg van dentro del APK, por eso pesa unos 75 MB.
`app-universal-debug.apk` incluye todas las arquitecturas (~217 MB).

Versiones: AGP 9.5.3, Kotlin 2.5.0, Gradle 9.6.0, compileSdk 37.2, minSdk 26 (Android 8.0).
Los archivos fuente están en UTF-8 (fijado en `.editorconfig`).

## De dónde sale cada cosa

| Función | Fuente |
|---|---|
| Búsqueda, páginas de artista, discografía, discos | API pública de Deezer (sin cuenta ni clave) |
| Playlists de Spotify | 1) Web API oficial si hay Client ID/Secret en Configuración; 2) si no, la página web de Spotify en un WebView oculto (lista completa); 3) último recurso: página "embed" (máx. ~100 canciones, con aviso) |
| Discos y canciones de Spotify | Web API (con credenciales) o página "embed" |
| Enlaces de YouTube / YouTube Music | yt-dlp |
| Audio (en línea y descargas) | YouTube Music vía yt-dlp |
| Letras sincronizadas | lrclib.net |

El audio de origen es de ~128-160 kbps (Opus/AAC). Convertir a MP3 320 no mejora la calidad real.
Algunos discos solo están en YouTube Music Premium y algunos videos tienen restricción de edad; sin cuenta no se pueden obtener.

## Funciones

### Inicio (buscador)
- Busca por canción, artista o disco, con filtros Todo / Canciones / Artistas / Álbumes.
  En "Todo" los resultados se muestran por secciones.
- Si se pega un enlace de Spotify o YouTube (o se comparte desde otra app), se abre la pantalla de descarga.
- Página de artista: lanzamiento más reciente arriba, populares, discografía y sencillos/EP desplegables.
- Todo se puede reproducir en línea sin descargar.

### Pantalla de descarga
- Lista de canciones con selección (todas por defecto), botones Todo / Nada y pestañas
  Todas / Procesadas / No procesadas.
- Formato (MP3, M4A, Opus, FLAC, Original sin recodificar) y bitrate.
- Recuadro con barra de progreso: archivos terminados, en curso, en cola y con error.
- Ícono rojo en canciones fallidas: abre el motivo en español (Premium, restricción de edad, país,
  video eliminado, bloqueo temporal, conexión, permisos) con botón Cerrar.
- Listas de YouTube subidas por usuarios: el artista se toma del título del video ("Artista - Canción"),
  no del canal. Botón "Corregir artista / disco" para escribirlo a mano o "Buscar disco oficial"
  (copia nombres, orden, portada, fecha e ISRC desde el catálogo).
- Orden oficial en discos; las playlists conservan su orden.

### Descargas
- Pestaña con una tarjeta por cada disco o playlist enviado a descargar, con progreso en vivo.
- Punto azul en el ícono de la pestaña mientras hay descargas pendientes.
- Cancelar pendientes, reintentar fallidas y limpiar el historial de terminadas.
- Descargas paralelas de 1 a 5, configurables en cualquier momento.
- Red para descargar: Solo Wi-Fi (por defecto), Wi-Fi + datos, Solo datos. Si se pierde la red permitida,
  la descarga se pausa y continúa al volver.
- Al terminar cada canción se guarda su letra (Room + archivo `.lrc`/`.txt` junto al audio).

### Biblioteca
- Solo lo descargado, con pestañas Playlists / Artistas / Álbumes y buscador.
- Reproducir desde la biblioteca abre el reproductor.
- Discos y playlists: Reproducir, Reproducir en aleatorio y Exportar JSON.

### Menú ⋮ (canciones, discos y playlists)
- Agregar a playlist: muestra las playlists donde ya está ligada la canción; marcar/desmarcar y
  confirmar agrega o quita. Permite crear playlists nuevas. Si la canción no está descargada,
  se liga y se pone en cola de descarga.
- Quitar de esta playlist, borrar descarga, borrar descargas de un disco, eliminar playlist.
- Ver enlace de origen del disco o playlist, con botones Copiar y Abrir.
- Nota: las playlists de Spotify/YouTube vuelven a su contenido original si se abre de nuevo su enlace.

### Reproductor
- Portada grande (se encoge en pausa), fondo con la portada desenfocada y el color dominante.
- Título con desplazamiento automático y artista debajo. Tocar el nombre abre el disco:
  en la Biblioteca si está descargado, o la pantalla de descarga si no.
- Barra de avance arrastrable con tiempo transcurrido y total.
- Play/pausa, anterior/siguiente, aleatorio y repetición (sin repetir → repetir todo → repetir una).
- Aleatorio: genera un orden nuevo cada vez que se activa y en cada vuelta con "repetir todo".
  Al desactivarlo se sigue el orden original del disco o playlist.
- Fila de reproducción y letra sincronizada con la línea actual resaltada.
  La letra se busca primero en el archivo local, luego en Room y al final en internet.

### Widget
- Pantalla principal (4×1, redimensionable): portada de fondo, título con desplazamiento, artista
  y botones anterior / play-pausa / siguiente. Tocarlo abre el reproductor.

### Configuración
- Tema Sistema (por defecto) / Claro / Oscuro.
- Descargas paralelas, red para descargar, carpeta de descargas (por defecto `Music/PMsc`).
- Motor de descarga: versión de yt-dlp y botón para actualizarlo (canal estable o nightly).
- Credenciales opcionales de Spotify.
- Exportar la base de datos (.sqlite).

### Navegación y diseño
- Material 3 con colores del fondo de pantalla (Android 12+), esquinas redondeadas y mini reproductor flotante.
- Transiciones: fundido entre pestañas, deslizamiento al entrar a detalles, reproductor que sube desde abajo,
  cambios de canción animados y listas que se reacomodan con animación.
- En Inicio, atrás pide confirmación ("Presiona atrás otra vez para salir"). La música sigue en segundo plano.

## Estructura

```
app/src/main/java/com/pmsc/music/
  PMscApp.kt              Contenedor de dependencias
  MainActivity.kt         Entrada; recibe enlaces compartidos
  data/db/                Room: entidades, DAOs, base de datos
  data/remote/            Deezer, Spotify (API, WebView y embed), LRCLIB
  data/                   Repositorio, carga de enlaces, completado de álbum,
                          limpieza de títulos y corrección de discos de YouTube
  engine/YtDlpEngine      yt-dlp: búsqueda, stream, descarga, actualización
  download/               Cola de descargas (Room) + servicio en primer plano
  playback/               Servicio Media3, árbol de Android Auto, conexión UI, aleatorio
  lyrics/                 Parser LRC + letras locales y en caché
  export/                 JSON de playlists/discos y copia del .sqlite
  widget/                 Widget de reproductor
  util/                   Almacenamiento y política de red
  ui/                     Pantallas Compose, tema y transiciones
```

## Almacenamiento

- Música: `Music/PMsc/<Artista>/<Álbum o sencillo>/NN - Título.ext`, con `cover.jpg` y la letra
  (`NN - Título.lrc` o `.txt`) en la misma carpeta.
- JSON exportados: `<carpeta de descargas>/data/`.
- En Android 11+ hay que conceder "Acceso a todos los archivos" (la app lo pide al descargar).

## Android Auto

Dos pestañas, solo con contenido descargado:
- **Biblioteca:** Playlists, Artistas, Álbumes y Canciones. Al tocar una canción se encola su disco o playlist.
- **Reproductor:** la fila de reproducción actual; la canción en curso lleva "▶".

La pantalla de reproducción incluye aleatorio y repetición. No muestra la letra.

Las apps instaladas fuera de Play Store solo aparecen si se activa "Fuentes desconocidas":
Configuración de Android Auto > tocar "Versión" 10 veces > ⋮ > Configuración para desarrolladores > Fuentes desconocidas.
Después revisar que PMsc esté marcada en "Personalizar launcher".
Para probar sin auto: Desktop Head Unit (SDK Manager > SDK Tools > Android Auto Desktop Head Unit).

## Limitaciones conocidas

- La lectura de Spotify sin credenciales depende de su página web; si la cambian, se usa el respaldo de ~100 canciones.
- Algunas redes (por ejemplo, filtros corporativos) bloquean lrclib.net; el reproductor indica el motivo.
- Android 15+ limita el servicio de descargas a 6 horas por día.
- Al cerrar la app, la cola de descargas pendiente no se reanuda sola.

## Pendientes

- Prueba en Android Auto (Ford Escape 2017).
- Velocidad de descarga: activar la caché de yt-dlp, evitar recodificar, reducir llamadas a yt-dlp.
- Reanudar automáticamente la cola de descargas al abrir la app.
- Detectar canciones ya descargadas que vienen de otra fuente (ISRC, video, artista + título).
- Cambiar automáticamente a otro video cuando uno tiene restricción de edad o no está disponible.
