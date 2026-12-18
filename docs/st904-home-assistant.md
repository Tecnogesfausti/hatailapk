# ST-904: órdenes directas desde Home Assistant

Contrato recibido de AppDaemon:

- `input_text.st904_target_ip`: IPv4 pública deseada.
- `input_number.st904_target_port`: puerto destino (por ejemplo `5013.0`).
- `input_text.st904_target_revision`: revisión persistente, nueva para cada cambio.
- `input_boolean.st904_hatail_sync_activa`: permiso de HA para enviar.
- Aviso `command_hatail_st904_sync`, dirigido al registro Companion de HATailAPK.

AppDaemon debe escribir IP y puerto, publicar la revisión al final y entonces notificar. La APK comprueba dos lecturas iguales antes de enviar. El destinatario SMS procede exclusivamente del número configurado en el móvil; el aviso no admite destinatarios ni texto SMS arbitrarios.

La APK solo acepta ese aviso desde el WebSocket autenticado del servidor fijado como Casa. El trabajo consulta las entidades por HTTP con sockets y DNS vinculados a la VPN Tailscale verificada, usando la sesión Companion de Casa, sin redirecciones. Un token caducado deja el trabajo en reintento; Companion debe renovar su sesión. No se crea otro token HA ni se guardan credenciales nuevas.

Se requieren tanto el interruptor HA como la opción «Permitir cambios de IP desde HA» en el teléfono. Ambos están desactivados por defecto en esta entrega. El trabajo inmediato se agrupa, y una comprobación periódica de WorkManager recupera la última revisión si se pierde el aviso. Android puede retrasar los trabajos; no se garantiza un plazo de entrega. No se reproducen las revisiones intermedias.

La reclamación persistente se identifica por Casa + revisión + número ST-904. Una revisión ya reclamada no vuelve a enviar SMS, incluso tras reiniciar. Una caída entre reclamar y obtener la confirmación de Android tiene resultado incierto: se conserva y no se reenvía automáticamente.

La APK comunica el evento HA `hatail_st904_sync` con `source: HATailAPK`, `server_id`, `revision` y `status`:

- `disabled`: uno de los dos permisos de automatización está desactivado; no se envió SMS.
- `dispatched`: solicitud entregada a Android; aún no significa enviado por la red.
- `sent`: Android confirmó el envío; no confirma que el ST-904 aplicara la configuración.
- `failed`: Android informó fallo.
- `claimed` / `uncertain`: resultado pendiente o incierto; no se repite la revisión.
- `unsupported`: el comando no supera las restricciones de la APK.

La confirmación de ejecución por el ST-904 requiere interpretar su SMS de respuesta; aún no se atribuye automáticamente una respuesta a una revisión. El historial muestra los SMS recibidos.

## Validación pendiente

No activar AppDaemon hasta confirmar que `notify.sm_a566b_2` corresponde al registro HA de esta APK. Primero enviar manualmente un único aviso con ambos permisos de automatización apagados y comprobar en HA el evento `disabled` para la revisión actual. Después validar pantalla apagada, reconexión y deduplicación. No activar a la vez el envío antiguo al gateway.

Esta integración elimina la necesidad del gateway para entregar el cambio de IP y enviar el SMS; el gateway sigue siendo usado por la función existente de sincronización del historial hasta decidir su sustitución.

## Prueba física del 7 de noviembre de 2026

Se instaló la APK verificada `70c42b0c3631d3295d4aaacb1960e087399b84b0530952196c34bfb4be938736` en el Samsung SM-A566B conservando datos. Se contrastó el `device_id` de la entidad `notify.sm_a566b_2` del registro de HA con `device_registry_id` del registro Casa almacenado por esta APK: coinciden.

Tras abrir Casa y verificar el túnel `100.64.0.1 (ejemplo)`, se enviaron dos avisos manuales separados `command_hatail_st904_sync` con `input_boolean.st904_hatail_sync_activa=off`. Ambos devolvieron a HA el evento `hatail_st904_sync` con `source=HATailAPK`, `status=disabled`, `server_id=1` y la revisión actual. La segunda prueba se realizó después de estabilizar los trabajos de arranque para distinguir la recepción del aviso de la recuperación inicial. No se habilitó el envío automático ni se solicitó ningún SMS.

Quedan pendientes: prueba con pantalla apagada y cambios de red, recuperación tras reinicio, y envío real de cambio de IP una vez autorizado y habilitado en ambos extremos. La prueba de notificación en modo desactivado no demuestra todavía la recepción y ejecución del comando por el ST-904.
