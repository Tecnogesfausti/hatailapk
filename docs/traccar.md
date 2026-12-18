# Seguimiento Traccar

El icono de ubicación de la cabecera abre la configuración. Permite editar URL privada de Traccar, identificador, intervalo solicitado, distancia mínima y precisión máxima. Guardar antes de activar; detener antes de cambiar de destino o identificador. La sugerencia de puerto 5055 debe comprobarse contra el complemento instalado.

El módulo nativo implementa el protocolo HTTP OsmAnd de Traccar: https://www.traccar.org/osmand/. No incorpora otro fork ni Firebase. Usa LocationManager y un servicio foreground independiente del panel Casa/Sol. Requiere ubicación precisa, permiso en segundo plano y notificaciones; inicialmente está desactivado.

Comprueba identidad y tailnet Tailscale y liga sockets y DNS a la red VPN. No sigue redirecciones. Configuración cifrada, coordenadas privadas en una base separada excluida de copias; no se registran posiciones ni identificadores en logs. Conserva una única posición pendiente, sustituida por la más reciente y descartada después de dos minutos. Detener borra la posición pendiente. No reproduce rutas antiguas tras una desconexión.

Android puede restringir el servicio; tras reiniciar o forzar cierre se debe abrir HATailAPK para reanudar. El intervalo solicitado no garantiza una frecuencia exacta. Revisar consumo y permisos de batería. Un envío HTTP aceptado no demuestra que las automatizaciones HA funcionen.

Antes de sustituir definitivamente el cliente anterior, comprobar en Traccar el dispositivo y la hora de posición, cambiar Casa/Sol, apagar pantalla, perder y recuperar VPN y reiniciar el móvil. Evitar dos clientes activos con el mismo identificador.

## Frecuencia adaptativa

Tras cinco minutos sin movimiento significativo se pausa el GPS continuo. En reposo se solicitan posiciones de red cada dos minutos y se limita el envío a uno cada quince minutos; cada quince minutos se abre una ventana GPS de noventa segundos. Los envíos siempre necesitan una posición fresca, nunca se vuelve a fechar una posición antigua.

El desplazamiento debe superar la incertidumbre combinada de las posiciones y al menos 50 m, o tener una velocidad fiable de 1,5 m/s. Al detectarlo vuelve el intervalo configurado. Se usa el sensor de movimiento significativo cuando está disponible y autorizado; de lo contrario la recuperación depende de las posiciones de red y comprobaciones GPS. Android puede retrasarlas. La noche sigue el mismo criterio de reposo, sin suspender un viaje nocturno por horario. Comprobar consumo y latencia real de llegada antes de dar el ahorro por medido.
