# Órdenes manuales ST-904 desde HA

El panel y la cola SQLite existen en AppDaemon según el agente de HA. El adaptador de la APK está preparado para el contrato propuesto con los ajustes descritos abajo; las rutas aún no existen en HA. No se habilita ni se prueba el envío manual remoto hasta implementar y contrastar ambos extremos.

## Datos que necesita el adaptador

- Servidor HA de origen fijado como Casa, orden identificada de forma estable y separada de las revisiones de IP automática.
- Clave del catálogo y texto SMS completo, fecha de creación y caducidad, confirmación adicional para las órdenes sensibles.
- Consulta autenticada de pendientes; recibido no debe retirar definitivamente la orden antes de conocer su estado posterior.
- Confirmación por ID de recibido, entregado a Android, enviado, fallo, rechazo/caducidad y resultado incierto. Debe aceptar reintentos idempotentes.
- Aviso de notificación propio para órdenes manuales y recuperación de pendientes tras reconexión. El aviso existente `command_hatail_st904_sync` conserva exclusivamente la sincronización de IP/puerto.

## Preparación realizada en APK

`St904ManualCommand` valida las 21 claves del catálogo original. Las plantillas aún contienen la clave de equipo 0000. El texto debe coincidir con la clave seleccionada, tener parámetros completos, no contener saltos de línea y no estar caducado. Administrador (incluida su cancelación), APN, servidor y FACTORY requieren confirmación adicional.

`SmsManualProcessor` registra la recepción por servidor HA e ID de orden, fija el destinatario al número configurado localmente y guarda una huella del comando. Un ID repetido con otro texto o destinatario se rechaza. La llamada a Android conserva la reclamación persistente: una reconexión o caída después de reclamar no reenvía automáticamente el mismo SMS. La caducidad se revisa también inmediatamente antes de enviar.

La base pasa de versión 2 a 3 añadiendo `manual_orders`, sin eliminar historial, pendientes ni estados de envío.

Una respuesta SMS entrante no puede atribuirse siempre de forma cierta a una orden: puede ser una alarma espontánea o una respuesta tardía. No se marcará «ejecutado» o «con respuesta» por proximidad temporal sin un criterio de correlación acordado; Android `sent` solo confirma el envío del SMS.

## Contrato concretado para el adaptador preparado (pendiente de implementar en HA)

La propuesta de HA se usa con estos ajustes necesarios para recuperación y reclamación:

`GET /api/st904/commands?state=active&client_id=<UUID de instalación>`

Autenticación: Bearer de la sesión Companion de Casa. Estas rutas deben existir en el servidor HA autenticado (puerto 8123), no como una ruta AppDaemon sin autenticación o con el Bearer enviado a otro host.

Respuesta: `{"enabled":false,"commands":[...]}`. `enabled` representa el permiso de envío manual de HA; si falta es false. El otro permiso, independiente, está en la APK. La consulta active debe incluir pendientes y órdenes no terminales de ese cliente; marcar received no debe ocultar definitivamente una orden aún no enviada. Lote máximo 100; consultar no modifica los estados.

Cada orden tiene los campos propuestos `id`, `command`, `sms`, `recipient`, `created_at`, `expires_at`, `state`; añade `sensitive_confirmed:true` para administrador, APN, servidor y FACTORY. Las claves son las originales (`RCONF`, `CHECK_SIM`, `POS_SMS`, etc.); la clave de equipo sigue siendo 0000. Las órdenes ya recibidas incluyen `client_id` del propietario.

`POST /api/st904/commands/<id>/ack`

Cuerpo: `{"state":"received","client_id":"<UUID>"}`. La transición received debe reclamar atómicamente una orden pendiente para ese cliente. Repetirla desde el mismo cliente es idempotente; otro cliente recibe 409. Nunca puede confirmar una orden inexistente ni ajena a la cuenta. Todos los estados posteriores requieren ese propietario.

Respuesta de éxito obligatoria: `{"id":"<mismo ID>","state":"<estado guardado>","client_id":"<mismo UUID>"}`. No se acepta un 204 sin cuerpo ni un ID/estado/propietario diferente como confirmación. Errores: 400 formato, 401/403 autenticación o autorización, 404 orden inexistente, 409 propietario o transición conflictivos. Los estados no pueden retroceder por un reintento antiguo.

Estados soportados: received, dispatched (entregado a Android), sent (callback Android), failed, rejected (con reason) y uncertain. Un problema temporal de permiso/SIM deja la orden en received para reintentar antes de caducar. Una orden incierta no se reenvía automáticamente.

Aviso: `command_hatail_st904_queue`, aceptado solo desde el WebSocket de Casa y distinto del aviso de sincronización de IP. Consulta al abrir/conectar y recuperación periódica mediante WorkManager; Android puede retrasar la ejecución. Las consultas y los acuses no envían SMS si ambos permisos no están activados.

El estado response todavía no se emite automáticamente: el protocolo SMS no incluye el ID de la orden y hay alarmas espontáneas. Se debe concretar una asociación explícita o distinguir respuesta candidata de confirmada antes de actualizar ese estado. El historial local sigue mostrando el mensaje recibido sin atribución falsa.

Claves admitidas en `command`: POS_SMS, ADMIN_SET_1, VOICE_MONITOR_66, ADMIN_CANCEL_D101, SPEED_SET, SPEED_CANCEL, SHAKE_SET, SHAKE_CANCEL, MODE_WORK, MODE_MOVE, MODE_STANDBY, RCONF, MODE_GPRS, MODE_SMS, RESET, APN_SET, APN_USER_PASS, SERVER_SET, TIMEZONE, CHECK_SIM, FACTORY. `sms` contiene el texto final ya parametrizado; la APK comprueba que corresponda a su clave.

## Contraste real del endpoint

Se comprobó la implementación de HA con Bearer Companion: GET active devuelve HTTP 200 con enabled=false y commands; sin credencial devuelve 401; un acuse received para un ID aleatorio inexistente devuelve 404. No se reclamó ni modificó ninguna orden real.

Se detectó una incompatibilidad de datos: la orden pendiente `658834eb-972d-46a3-9d3f-1266bd64731d` contiene command="Posición SMS", sms="6690000". El adaptador requiere la clave estable POS_SMS, con el título humano en otro campo opcional. Esa orden no es RCONF. Se mantiene el envío desactivado hasta corregir el mapeo y preparar una única orden RCONF para la prueba.

APK preparada instalada conservando datos: SHA256 `1a489675e6fc6ee844afb896357faa651bb45862a1f94c87e9104d0addc31a81`. No se ha validado todavía un acuse de una orden real, la reclamación concurrente ni el envío remoto físico.

## Prueba de consulta desactivada desde el teléfono

Con la nueva orden `ec351196-9e66-4d5e-9e7d-fd7defb1f24f` (RCONF, SMS RCONF, caducidad 2026-11-07 14:35 UTC), GET active devuelve una única orden y enabled=false. Se verificó el destino notify.sm_a566b_2 contra la identidad Companion de Casa y se envió un aviso command_hatail_st904_queue con el teléfono bloqueado y Tailscale activo.

El aviso produjo un nuevo trabajo HatailManualWorker, distinto del de arranque, que terminó SUCCEEDED (estado WorkManager 2). La base ya está en versión 3. Antes y después del aviso hay 2 reclamaciones SMS históricas y 0 órdenes manuales locales: la consulta no reclamó ninguna orden ni solicitó otro envío. La orden de posición anterior permanece anulada y no está en la consulta.

Falta la autorización y prueba real de envío de esa orden única, los acuses received/dispatched/sent contra HA y la comprobación de que un segundo aviso no repite el SMS. Ambos permisos de envío manual siguen sin activarse en esta prueba.

## Prueba real RCONF del 8 de noviembre

Con la orden `e16e2294-6d51-4879-8e83-f1bb8cb3f745` vigente y la cola habilitada, se envió el aviso de consulta. La APK registró la orden y el resultado Android `sent`, y confirmó ese estado con HA. Una segunda notificación dio lugar a una ejecución terminada correctamente sin crear otra orden local ni otra reclamación para ese ID. La cola activa ya no muestra la orden. Esto confirma el resultado del envío según Android, no la recepción o ejecución por el localizador; queda por comprobar su respuesta. Se observó también un trabajo de recuperación antiguo en espera con varios reintentos, que conviene investigar.

A las 05:34:57 UTC se registró un SMS entrante con configuración APN, dirección/puerto y parámetros del dispositivo, compatible con una respuesta a RCONF. En el momento de la consulta figuraba pendiente de sincronización al servidor; por falta de correlación explícita se trata como respuesta probable, no confirmada por ID.
