package es.tecnogesfausti.hatail.core

import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

/** Wire field names are deliberately left to the HA queue adapter. */
data class St904ManualCommand(
    val requestId: String,
    val commandKey: String,
    val text: String,
    val createdAt: Instant,
    val expiresAt: Instant,
    val sensitiveConfirmed: Boolean,
) {
    fun smsId(serverId: Int, tracker: String): String = UUID.nameUUIDFromBytes(
        "st904-manual|$serverId|$requestId|$tracker".toByteArray(Charsets.UTF_8),
    ).toString()

    /** Detect reuse of an ID for a different command without putting its credentials in logs. */
    fun fingerprint(): String = MessageDigest.getInstance("SHA-256")
        .digest("$commandKey\n$text\n$createdAt\n$expiresAt".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun validate(now: Instant): St904ManualCommand {
        require(requestId.matches(Regex("[A-Za-z0-9_.:-]{1,128}"))) { "invalid_request_id" }
        require(createdAt <= now.plusSeconds(60) && createdAt >= Instant.EPOCH) { "invalid_creation_time" }
        require(expiresAt > createdAt && expiresAt > now) { "expired" }
        require(text.isNotBlank() && text.length <= 160 && text.all { it in ' '..'~' }) { "invalid_sms_text" }
        require('{' !in text && '}' !in text && text == text.trim()) { "incomplete_template" }
        val fixed = mapOf(
            "POS_SMS" to "6690000", "VOICE_MONITOR_66" to "66", "ADMIN_CANCEL_D101" to "D101#",
            "SPEED_CANCEL" to "1220000 0", "SHAKE_CANCEL" to "1800000",
            "MODE_WORK" to "WORK0000", "MODE_MOVE" to "MOVE0000", "MODE_STANDBY" to "STANDBY0000",
            "RCONF" to "RCONF", "MODE_GPRS" to "7100000", "MODE_SMS" to "7000000",
            "RESET" to "RESET", "CHECK_SIM" to "CHECK", "FACTORY" to "FACTORY",
        )
        val matches = when (commandKey) {
            "ADMIN_SET_1" -> text.matches(Regex("\\+?[0-9]{5,20}0000 1"))
            "SPEED_SET" -> text.matches(Regex("1220000 [0-9]{3}")) && text.takeLast(3).toInt() > 0
            "SHAKE_SET" -> text.matches(Regex("1810000T[0-9]{1,3}")) && text.substringAfter('T').toInt() > 0
            "APN_SET" -> text.matches(Regex("8030000 [A-Za-z0-9_.-]{1,100}"))
            "APN_USER_PASS" -> text.matches(Regex("8030000 [A-Za-z0-9_.-]{1,100} [!-~]{1,64} [!-~]{1,64}"))
            "SERVER_SET" -> validServerCommand(text)
            "TIMEZONE" -> text.matches(Regex("8960000 [EW](0[0-9]|1[0-4])"))
            else -> fixed[commandKey] == text
        }
        require(matches) { "command_does_not_match_catalog" }
        if (commandKey in setOf("ADMIN_SET_1", "ADMIN_CANCEL_D101", "APN_SET", "APN_USER_PASS", "SERVER_SET", "FACTORY")) {
            require(sensitiveConfirmed) { "sensitive_confirmation_required" }
        }
        return this
    }

    private fun validServerCommand(text: String): Boolean {
        val parts = text.split(' ')
        if (parts.size != 3 || parts[0] != "8040000" || parts[2].toIntOrNull() !in 1..65535) return false
        val host = parts[1]
        if (host.matches(Regex("[0-9.]+"))) {
            val octets = host.split('.')
            return octets.size == 4 && octets.all {
                it.matches(Regex("0|[1-9][0-9]{0,2}")) && it.toInt() in 0..255
            }
        }
        return host.length <= 253 && host.split('.').all {
            it.matches(Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"))
        }
    }
}
