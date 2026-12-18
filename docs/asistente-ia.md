# Asistente IA de HATailAPK · Relevo para el modelo 6.0

Base 6e735de. Trabajar desde la copia hapk que contiene config/ble.local.txt privado.
Leer upgrade.txt como propuesta original. Este documento recoge las decisiones posteriores.
El modelo 6.0 continuará el desarrollo. El modelo del chat se elegirá en OpenRouter.

## Primer recorrido

Con Sol abierto, pulsar «Asistente IA» y preguntar «¿Qué temperatura hace en el salón?».
Mostrar Sol en todo momento. OpenRouter propone leer el alias temperatura_salon.
La APK lo resuelve en la lista autorizada de Sol, consulta el sensor por Companion
y presenta localmente el valor, la unidad, la vivienda y la hora de consulta.
Si falta el alias, pedir aclaración o configuración. Nunca inventar la lectura.
Al cerrar, conservar el panel y el chat durante la sesión.

## Qué hay y qué falta

El esqueleto en integration/companion/HatailAssistant.kt define la pregunta,
la selección de herramienta, la validación del alias y los resultados.
El primer corte funcional está en HatailAssistantScreen.kt. Abre desde «IA»,
lee una entidad sensor.* del hogar activo mediante Companion y envía la
pregunta y esa lectura a OpenRouter. La clave se cifra con Android Keystore y
puede guardarse o borrarse desde la pantalla. Faltan ajustes persistentes del modelo,
selección de herramientas por el modelo y comparación entre viviendas.

1. Añadir la acción a HatailGate.kt mediante HatailHomeSwitcher.actions.
   Coordinar el cierre y Atrás con versiones, historial, Traccar y SMS.
   Mantener el estado en un ViewModel. Cancelar solicitudes al cambiar de hogar
   y descartar respuestas tardías por identificador de solicitud.
2. Implementar AssistantSensors primero. Revisar la versión fijada de Companion
   y localizar la lectura de estado por server.id. Reutilizar la sesión registrada.
   HatailHomeAssistantRepository.verify activa el servidor, por lo que hay que
   separar la comprobación de identidad de la activación del panel. Validar
   ID, URL privada, registro y tailnet antes de consultar. Mantener una lista
   local por hogar con alias y entidad sensor.* elegida por el usuario.
3. Reutilizar la VPN compartida descrita en home-switching.md. Revisar
   TraccarVpn.network() en HatailTraccarTransport.kt y HatailSt904Sync.kt.
   Comprobar la ruta real de Companion. Para clientes HTTP propios ligar DNS
   y sockets a la Network verificada, sin redirecciones ni salida alternativa.
   Si cae el túnel, interrumpir la consulta. Conservar ambas escuchas de avisos.
4. Implementar AssistantRouter con un cliente HTTPS independiente. Guardar la
   clave cifrada con Android Keystore. Verificar modelos, herramientas y precios
   de upgrade.txt antes de fijar valores. Mostrar qué sale del móvil antes del uso.
   Enviar solo pregunta, hogar y alias permitidos. Admitir una llamada read_sensor
   con un único alias. Rechazar otros argumentos, URLs y órdenes. La primera
   versión muestra el resultado localmente, sin enviar la lectura al proveedor.
5. Traducir errores de red y proveedor a mensajes en español con reintento.
   Añadir un resultado de error de planificación al conectar OpenRouter.
   Propagar la cancelación. No registrar claves, preguntas ni datos privados.

## Criterios para dar por terminado el primer hito

- Leer un sensor real en cada hogar y contrastar el valor con su panel.
- Probar alias ajeno, VPN caída, sesión caducada, servidor incorrecto,
  HA inaccesible, sensor sin datos y cambio de hogar durante una petición.
- Comprobar que siguen funcionando Atrás, notificaciones, historial de 48 h,
  versiones, BLE, Traccar adaptativo y SMS del ST-904L.

## Ampliaciones

Después añadir Ambas con resultados y errores independientes, históricos y
memoria editable en Room. Para otros equipos accesibles por Tailscale, crear
adaptadores por servicio con destinos y permisos locales. Empezar por consultas
de Traccar y estado del ST-904L. La VPN proporciona conectividad y cada equipo
mantiene su propia autenticación. Evaluar MCP si falta una capacidad en Companion.

Reservar escrituras para una fase posterior con confirmación de hogar, equipo
y cambio, seguida de verificación. Ante un tiempo de espera consultar el estado
antes de repetir. No habilitar envío de SMS ni control de equipos desde este hito.
