package io.homeassistant.companion.android.hatail

internal data class SmsCommandPreset(val label: String, val template: String, val description: String, val notes: String)

// Preserved from the restored ST904LFragment command catalog; syntax depends on tracker firmware.
internal val st904Commands = listOf(
    SmsCommandPreset("6690000 - SMS tracking", "6690000", "Solicita posicion por SMS.", "Comando directo al SIM del tracker."),
    SmsCommandPreset("Admin set #1", "{ADMIN_PHONE}0000 1", "Define numero administrador principal.", "Formato exacto: telefono + password + indice."),
    SmsCommandPreset("66 - Voice monitor callback", "66", "El tracker devuelve llamada al admin.", "Solo funciona si ya existe admin configurado."),
    SmsCommandPreset("D101# - admin cancel", "D101#", "Cancela el numero admin.", "La sintaxis puede variar por firmware."),
    SmsCommandPreset("1220000 070 - overspeed set", "1220000 070", "Alarma de velocidad a 70 km/h.", "Usa tres digitos para velocidad."),
    SmsCommandPreset("1220000 0 - overspeed off", "1220000 0", "Desactiva alarma de velocidad.", "Debe responder SET OK!."),
    SmsCommandPreset("1810000T10 - shake alarm set", "1810000T10", "Activa alarma de vibracion.", "Deja el tracker quieto unos minutos."),
    SmsCommandPreset("1800000 - shake alarm off", "1800000", "Desactiva alarma de vibracion.", "Debe responder SET OK!."),
    SmsCommandPreset("WORK0000 - keep working mode", "WORK0000", "Modo trabajo continuo.", "Mayor consumo de bateria."),
    SmsCommandPreset("MOVE0000 - move mode", "MOVE0000", "Modo trabajo por movimiento.", "Buen equilibrio entre respuesta y autonomia."),
    SmsCommandPreset("STANDBY0000 - standby mode", "STANDBY0000", "Modo standby.", "Despierta por SMS o llamada."),
    SmsCommandPreset("RCONF - read config", "RCONF", "Solicita configuracion actual del equipo.", "Util para validar APN, servidor y modo."),
    SmsCommandPreset("7100000 - set GPRS mode", "7100000", "Cambia a modo GPRS.", "Puede requerir reporte adicional."),
    SmsCommandPreset("7000000 - set SMS mode", "7000000", "Cambia a modo SMS.", "Adecuado para uso solo por comandos SMS."),
    SmsCommandPreset("RESET - restart tracker", "RESET", "Reinicia el tracker.", "Puede quedar offline unos segundos."),
    SmsCommandPreset("8030000 - set APN", "8030000 {APN}", "Configura APN.", "Depende del operador de la SIM."),
    SmsCommandPreset("APN user/pass", "8030000 {APN} {APN_USER} {APN_PASS}", "APN con usuario y clave.", "Solo si el operador exige autenticacion."),
    SmsCommandPreset("8040000 - server host/port", "8040000 {HOST} {PORT}", "Configura host y puerto de servidor.", "Usalo para modo plataforma TCP."),
    SmsCommandPreset("8960000 - timezone", "8960000 {TZ}", "Configura zona horaria.", "Ejemplos: E00, E01, W03."),
    SmsCommandPreset("CHECK - SIM/network info", "CHECK", "Consulta estado SIM y red.", "Util para diagnostico sin datos."),
    SmsCommandPreset("FACTORY - reset defaults", "FACTORY", "Reset a valores de fabrica.", "Impacto alto: hay que reconfigurar todo."),
)
