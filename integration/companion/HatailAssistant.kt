package io.homeassistant.companion.android.hatail

// El destino lo fija la interfaz. El modelo solo propone un alias de sensor.
internal data class AssistantQuestion(val home: Home, val text: String)

internal sealed interface AssistantPlan {
    data class ReadSensor(val alias: String) : AssistantPlan
    data object Clarify : AssistantPlan
}

internal interface AssistantRouter {
    suspend fun plan(question: AssistantQuestion, allowedAliases: Set<String>): AssistantPlan
}

internal sealed interface AssistantResult {
    data class Reading(
        val home: Home,
        val alias: String,
        val value: String,
        val unit: String?,
        val readAtMillis: Long,
    ) : AssistantResult

    enum class Problem : AssistantResult {
        CLARIFY, DENIED, VPN, WRONG_SERVER, SESSION, UNREACHABLE, UNAVAILABLE, ROUTER,
    }
}

internal interface AssistantSensors {
    fun allowedAliases(home: Home): Set<String>

    // Revalidar alias, vínculo, sesión y VPN antes de leer. No activar otro panel.
    suspend fun read(home: Home, alias: String): AssistantResult
}

internal class HatailAssistant(private val router: AssistantRouter, private val sensors: AssistantSensors) {
    suspend fun ask(question: AssistantQuestion): AssistantResult {
        val aliases = sensors.allowedAliases(question.home).toSet()
        if (aliases.isEmpty()) return AssistantResult.Problem.DENIED
        val plan = router.plan(question, aliases)
        if (plan !is AssistantPlan.ReadSensor) return AssistantResult.Problem.CLARIFY
        if (plan.alias !in aliases) return AssistantResult.Problem.DENIED
        val result = sensors.read(question.home, plan.alias)
        if (result is AssistantResult.Reading && (result.home != question.home || result.alias != plan.alias)) {
            return AssistantResult.Problem.WRONG_SERVER
        }
        return result
    }
}
