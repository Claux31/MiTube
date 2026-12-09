# Política de privacidad de RepMe

**Vigente desde:** 2026-12-09

## Resumen

- RepMe **no tiene servidores propios**. El desarrollador no recibe ningún dato tuyo.
- Tu cuenta, tu historial y tus ajustes se guardan **solo en tu teléfono**.
- La app habla directamente con YouTube/Google para mostrarte videos, con GitHub para buscar actualizaciones y con dos servicios comunitarios (SponsorBlock y Return YouTube Dislike) a los que solo les manda el ID del video.
- No hay analíticas, ni informes de fallos, ni publicidad.

## Qué se guarda en tu teléfono

- **Tu sesión de YouTube** (si inicias sesión): las claves de acceso que entrega Google. Se guardan en un archivo dentro del almacenamiento privado de la app (otras apps no pueden leerlo, pero RepMe no le agrega un cifrado propio) y nunca se envían al desarrollador. Inicias sesión en la página oficial de Google; RepMe no ve tu contraseña.
- **Historial de búsqueda y de reproducción**, suscripciones y listas que la app usa para funcionar.
- **Tus ajustes** (idioma, región, reproducción automática, etc.) y algunas cachés (por ejemplo, avatares de canales).

**Cómo borrarlo:**
- Historial de búsqueda: Ajustes de RepMe, "Borrar historial de búsqueda". También puedes desactivar que se guarde.
- Cerrar sesión: quita la cuenta desde el selector de cuentas de la app.
- Todo: en Android, Ajustes, Aplicaciones, RepMe, Almacenamiento, "Borrar datos". Desinstalar la app también lo elimina.

**Copias de seguridad de Android:** la app permite la copia de seguridad automática de Android (`allowBackup`). Si tienes activada la copia en Google Drive en tu teléfono, Android puede incluir los datos de la app. Eso lo gestiona Google, no RepMe. Puedes desactivarla en los ajustes de Android.

## Servicios a los que se conecta

- **YouTube / Google** (youtube.com, googlevideo.com, i.ytimg.com y servidores de Google): para videos, búsquedas, miniaturas e inicio de sesión. Google puede recibir tu dirección IP y lo que veas, como en cualquier cliente de YouTube. [Política de privacidad de Google](https://policies.google.com/privacy)
- **GitHub** (api.github.com y github.com): para saber si hay una versión nueva y descargarla desde `prototipodigitaldev/RepMe`. No se envían datos de tu cuenta. [Política de privacidad de GitHub](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement)
- **Servicios comunitarios de terceros** heredados de SmartTube. La app les envía **el ID del video** que estás viendo (nunca tu cuenta):
  - [SponsorBlock](https://sponsor.ajay.app) (sponsor.ajay.app): para saltar patrocinios y otros segmentos. **Activado de fábrica.**
  - [Return YouTube Dislike](https://returnyoutubedislike.com) (returnyoutubedislikeapi.com): para mostrar una estimación de los "no me gusta". **Activado de fábrica.**
  - DeArrow (sponsor.ajay.app): títulos y miniaturas alternativos. **Desactivado de fábrica**; solo se usa si lo activas.

  Cada servicio tiene su propia política. Pueden ver tu dirección IP.
- **Código QR para compartir:** si generas un código QR de un video, la dirección del video se envía a api.qrserver.com para dibujar el código.
- RepMe no se conecta a VirusTotal: solo lee el resultado del análisis que viene dentro de la release de GitHub.

## Permisos

- **Internet** y **estado de la red**: para conectarse a los servicios anteriores.
- **Notificaciones**: para el control de reproducción y los avisos de actualización.
- **Servicio en primer plano (reproducción) y mantener activo**: para que el audio siga con la pantalla apagada.
- **Instalar paquetes**: para instalar la actualización de RepMe que tú aceptes. Android te pide confirmar.
- **Multidifusión Wi-Fi**: para el control remoto desde otros dispositivos de tu red local.
- **Almacenamiento, mostrar sobre otras apps y Bluetooth**: los declara el código compartido de SmartTube. RepMe móvil no los usa para recopilar datos y Android no los activa sin tu acción.

## Lo que RepMe no hace

- No usa analíticas ni Firebase/Crashlytics en la versión móvil.
- No muestra publicidad propia ni de terceros.
- No vende ni comparte tus datos; el desarrollador no los recibe.
- No lee tus contactos, ubicación, cámara ni micrófono.

## Niños

RepMe no está dirigida a menores de 13 años ni recoge datos de nadie. El contenido y la edad mínima dependen de YouTube y Google.

## Cambios y contacto

Si esta política cambia, se actualizará la fecha de arriba. Para preguntas, abre un Issue: https://github.com/prototipodigitaldev/RepMe/issues

## Aviso

RepMe es un cliente **no oficial**, sin relación con Google ni YouTube, basado en [SmartTube](https://github.com/yuliskov/SmartTube). YouTube es marca de Google LLC.
