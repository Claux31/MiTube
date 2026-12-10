<p align="center">
  <img src="docs/logo.png" width="96" alt="Logo de RepMe">
</p>

<h1 align="center">RepMe</h1>

<p align="center">
  Cliente no oficial para ver videos y escuchar música en el teléfono Android.
</p>

> RepMe es un proyecto independiente. **No tiene relación con Google ni con YouTube.**

## Qué es

RepMe es un fork de [SmartTube](https://github.com/yuliskov/SmartTube) adaptado al teléfono Android. [SmartTube](https://github.com/yuliskov/SmartTube) nació para televisores; aquí la interfaz es táctil y pensada para una mano. El código de la app está en el módulo `smarttubemobile`.

**RepMe se enfoca sobre todo en la música:** escuchar, repetir y armar lo que suena. El resto de la app (videos, Shorts, suscripciones) se sigue actualizando, pero las novedades principales van a ir por el lado de la música.

## Capturas

<p align="center">
  <img src="docs/capturas/06-musica-inicio.png" width="240" alt="Inicio de Música">
  <img src="docs/capturas/01-musica.png" width="240" alt="Búsqueda en Música">
  <img src="docs/capturas/02-reproductor-musica.png" width="240" alt="Reproductor de música">
</p>
<p align="center">
  <img src="docs/capturas/03-inicio.png" width="240" alt="Inicio">
  <img src="docs/capturas/04-barra-lateral.png" width="240" alt="Menú lateral">
  <img src="docs/capturas/05-reproductor-video.png" width="240" alt="Reproductor de video">
</p>

## Funciones principales

- Pantalla principal con búsqueda (sugerencias e historial), pestaña **Tú** y menú lateral con Suscripciones e Historial.
- Modo **Música** en la barra inferior, con mini reproductor y pestaña «Siguientes».
- Reproductor que sube y baja dentro de la pantalla principal, con subtítulos, calidad, velocidad y pista de audio.
- Reproducción en segundo plano, con controles en la notificación y en la pantalla de bloqueo.
- Shorts y chat en vivo.
- Inicio de sesión pensado para el móvil y varias cuentas.
- Pantalla de **Ajustes**: tema claro, oscuro o del sistema; calidad de video y audio; reproducción automática; doble toque para avanzar; estilo de subtítulos; idioma y región; pausar o borrar historiales.
- Tirar hacia abajo para actualizar.
- Actualizador propio y verificado (ver más abajo).

## Cómo instalar

1. Entra a [Releases](https://github.com/prototipodigitaldev/RepMe/releases) y abre la versión más reciente (hoy, 0.1.9).
2. Descarga **un solo** APK, según tu teléfono:
   - `RepMe-ststable-arm64-v8a-release.apk`: para casi todos los teléfonos actuales (procesador de 64 bits). Si no sabes cuál elegir, prueba este primero.
   - `RepMe-ststable-armeabi-v7a-release.apk`: para teléfonos más viejos o de 32 bits.
3. Abre el archivo descargado. Android te pedirá permitir instalar apps de ese origen (por ejemplo, de tu navegador o de «Archivos»): activa el permiso solo para ese caso.
4. Confirma la instalación.

Si el teléfono dice que no puede instalar el APK, prueba con el otro.

## Cómo funciona el actualizador

La app busca versiones nuevas sola. Tú decides si instalas.

- **Qué consulta:** solo la última release de este repositorio en GitHub, y el archivo `update.json` que trae.
- **Cuándo:** como mucho cada 12 horas, al abrir la app. También puedes pulsar «Buscar actualizaciones» en Ajustes.
- **Qué exige para ofrecerte la versión:** que sea mayor que la instalada, que VirusTotal la marque limpia (0 maliciosos y 0 sospechosos) y que haya un APK para el procesador de tu teléfono con su sha256.
- **Dominios permitidos:** solo `https` hacia `github.com`, `api.github.com`, `objects.githubusercontent.com` y `release-assets.githubusercontent.com`. Cada redirección se revisa; si alguna sale de esa lista, se corta (máximo 5).
- **Al tocar «Actualizar»:** descarga el APK y comprueba su sha256 contra `update.json`. Luego verifica que sea la app RepMe, que su versión sea mayor y que esté firmada con el certificado fijado en la app (SHA-256 `07ce3d20…dfdf4e8`). Solo después se lo pasa al instalador de Android, que te pide confirmar.
- Si algo falla o no cuadra, no se instala nada.

## VirusTotal

El script `scripts/publicar-release.ps1` sube cada APK a [VirusTotal](https://www.virustotal.com) antes de publicar. Si algún motor lo marca como malicioso o sospechoso, la release no se publica. Cuando sale limpia, las notas de la release traen el resultado y un enlace por cada APK.

Para comprobarlo tú mismo:

- Calcula el sha256 del APK descargado (en Windows: `Get-FileHash archivo.apk -Algorithm SHA256`).
- Pégalo en el buscador de virustotal.com, o abre `https://www.virustotal.com/gui/file/<sha256>`. También puedes subir el APK desde la pestaña «File».
- El sha256 debe coincidir con el de `update.json`, que va adjunto en la release.

## Privacidad

RepMe no tiene servidores propios y el desarrollador no recibe datos tuyos. Qué se guarda en el teléfono, a qué servicios se conecta la app y para qué sirve cada permiso está en la [política de privacidad](PRIVACY.md).

## Licencia

[MIT](LICENSE). Copyright (c) 2020-present yuliskov.

## Créditos

- [SmartTube](https://github.com/yuliskov/SmartTube), de yuliskov y sus colaboradores: la base de todo este proyecto.
- [ExoPlayer](https://github.com/google/ExoPlayer) para la reproducción, [Glide](https://github.com/bumptech/glide) para las miniaturas, [RxJava](https://github.com/ReactiveX/RxJava) y las bibliotecas AndroidX.

## Apoyá el proyecto

RepMe es gratis y de codigo abierto. Si te sirve y querés ayudar a que siga creciendo, podés aportar al desarrollo con una donación:

- [Ko-fi](https://ko-fi.com/prototipoimperfecto)
- [Cafecito](https://cafecito.app/clauxito)
