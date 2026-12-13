# StickyAI 1.5.0 — compañero digital

Proyecto Android nativo en Kotlin. Sticky tiene una habitación dentro de la app, necesidades simuladas, personalidad configurable, memoria local, conversación opcional con IA, voz del teléfono y una mascota flotante opcional.

## Qué incluye

### Mascota y comportamiento
- Stickman animado con estados, movimiento, reacciones y necesidades simuladas.
- Modo autónomo configurable: puede caminar, descansar, pensar y hacer comentarios ocasionales.
- Personalidad ajustable: energía, curiosidad, charla y frecuencia con la que inicia conversaciones.
- Interacciones de casa: descansar, jugar y charlar modifican sus necesidades y registran recuerdos.
- Nombre propio y aprendizaje local de algunos gustos que el usuario expresa.

### Casa
- Habitación dibujada por código: ventana, piso, cama, alfombra, escritorio, cuaderno, taza, repisa y libros.
- Ambiente según la hora local y cuatro estilos de pared.
- Inventario persistente para colocar o guardar planta, cuadro y lámpara.
- Estrellitas, regalo diario y recompensas limitadas por actividad.
- Pantalla principal desplazable para que los controles no queden fuera de la pantalla en teléfonos chicos.

### Conversación y voz
- Respuestas locales básicas sin configurar servicios externos.
- Conexión opcional a API compatible con OpenAI o a Anthropic.
- Memoria local de nombre, preferencias, episodios y últimos mensajes.
- Voz del sistema y reconocimiento de voz en español de Argentina cuando el servicio de voz del teléfono lo ofrece.
- El micrófono se activa desde el botón de escucha y muestra un indicador mientras está activo.

### Mascota flotante
- Ventana flotante opcional para llevar el Stickman sobre otras aplicaciones.
- Se puede mover, ocultar temporalmente o cerrar desde sus controles/notificación.
- La superposición dibuja únicamente la mascota: no lee ni controla el contenido de otras aplicaciones.
- En Android 14 o superior, el tipo de servicio en primer plano se actualiza para declarar micrófono solo durante la escucha activa.

### Análisis puntual de pantalla
- Se inicia desde el botón «Analizar mi pantalla».
- Android muestra su diálogo oficial de permiso; si el usuario acepta, se toma una sola captura y se envía al proveedor de IA configurado.
- No mantiene grabación ni vigilancia continua y no guarda la imagen como archivo.
- Requiere un modelo que admita imágenes, conexión a internet y una API key válida. Puede generar costos del proveedor.
- Antes de aceptar, cerrá contenido privado. No compartas pantallas con contraseñas, datos bancarios o conversaciones privadas.

## Requisitos

- Android 8.0 (API 26) o superior.
- Para compilar: JDK 17, Android SDK Platform 34 y Gradle 8.7.
- El proyecto usa Android Gradle Plugin 8.5.2 y Kotlin 1.9.24.

## Obtener un APK sin instalar herramientas en el teléfono

El repositorio incluye el workflow `.github/workflows/build.yml`, que compila un APK de depuración y lo publica como artefacto descargable.

1. Extraé el ZIP del proyecto.
2. Subí el contenido de la carpeta `StickyAI` a un repositorio nuevo de GitHub. Conservá también la carpeta oculta `.github/workflows` y su archivo `build.yml`.
3. Abrí la pestaña **Actions** del repositorio.
4. Elegí **Build StickyAI APK** y tocá **Run workflow**. También se ejecuta al subir cambios a `main` o `master`.
5. Cuando termine correctamente, abrí la ejecución y descargá el artefacto **StickyAI-1.5.0-debug**.
6. Descomprimí el artefacto y abrí `app-debug.apk` en el teléfono. Android puede pedir permiso para instalar aplicaciones desde esa fuente.

Este es un APK **debug**, instalable para probar. No es una versión firmada para publicar en Google Play. Para distribuir una versión release hace falta configurar una clave de firma propia y protegerla como secreto del entorno de compilación.

## Compilar con Android Studio

Abrí la carpeta `StickyAI` como proyecto existente en Android Studio, instalá Android SDK Platform 34 y usá JDK 17 con Gradle 8.7. Ejecutá la tarea `:app:assembleDebug`. El APK queda en `app/build/outputs/apk/debug/app-debug.apk`.

## Privacidad y datos

- No hay cuentas propias, publicidad ni analítica integrada.
- La API key se almacena con Android Keystore/EncryptedSharedPreferences cuando el dispositivo permite inicializar el cifrado. Si el cifrado no está disponible, la app avisa y no debe asumirse que la clave quedó guardada.
- Recuerdos y conversaciones se guardan en el almacenamiento privado local de la app. No están cifrados por esta implementación; se pueden borrar desde **Ajustes → Memoria → Reiniciar memoria**.
- La captura de pantalla se envía al proveedor/modelo configurado solo después del permiso puntual de Android. El proveedor externo procesa esa imagen según sus propias condiciones.
- La app no incorpora un servidor propio.

## Estado de verificación

El código fuente y el workflow están preparados para intentar la compilación automática. Este entorno de edición no dispone de Android SDK, Gradle instalado ni acceso de red a los repositorios de dependencias; por eso no puedo afirmar que el APK se haya compilado o probado en un teléfono. La primera ejecución de **Actions** debe considerarse la verificación real. Si aparece un error, guardá el registro de compilación para corregirlo.

## Archivos principales

- `PetCore.kt`: necesidades, comportamiento, memoria conversacional y personalidad.
- `AiClient.kt`: conexión de chat y análisis de imágenes.
- `ScreenCaptureService.kt`: captura puntual con MediaProjection.
- `OverlayService.kt`: mascota flotante y notificación.
- `VoiceIO.kt`: voz y reconocimiento.
- `Memory.kt`: memoria local.
- `MainActivity.kt`: casa, controles y conversación.
- `RoomState.kt` / `RoomBackdrop.kt`: decoración, progreso y habitación.
