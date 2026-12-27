package com.openminis.app.fleet

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.ciseat.BuildSeatStore
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.data.repository.requestCredential
import com.openminis.app.logging.AppLogger
import com.openminis.app.provider.ProviderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * [T-fleet-leader-delegation] Ekip lideri delegasyonu — sohbetten BAĞIMSIZ.
 *
 * Sohbetteki model `fleet action=delegate goal=...` çağırınca bu servis
 * hedefi kendi coroutine'inde lider modeline böler (git paneli modeli,
 * [BuildSeatStore.config], yoksa ilk etkin model), planı üye görevlerine
 * çevirir ve kuyruğa ekler. Çağrı anında döner: sohbet kilitlenmez.
 * Görevleri [FleetAutoDriver] yürütür.
 */
object FleetDelegationService {
    private const val TAG = "FleetDelegation"
    private const val TIMEOUT_MS = 90_000L

    data class Result(val ok: Boolean, val message: String, val taskIds: List<String> = emptyList())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _last = MutableStateFlow<Result?>(null)
    val last: StateFlow<Result?> = _last.asStateFlow()

    /** Hemen döner; sonuç [last] akışına yazılır. */
    fun delegateAsync(context: Context, goal: String, originSessionId: String?): Boolean {
        val g = goal.trim()
        if (g.isEmpty()) return false
        val app = context.applicationContext
        scope.launch { _last.value = run(app, g, originSessionId) }
        return true
    }

    private suspend fun run(context: Context, goal: String, originSessionId: String?): Result {
        return runCatching {
            val store = FleetRunner.store(context)
            val state = store.load()
            val members = state.agents.filter { it.status != AgentStatus.PAUSED }
            if (members.isEmpty()) return Result(false, "Ekipte üye yok — önce fleet action=add_agent.")
            val planText = withTimeout(TIMEOUT_MS) { askLeader(context, FleetDelegation.leaderPrompt(goal, members)) }
            val plan = FleetDelegation.parsePlan(planText)
            if (plan.isEmpty()) return Result(false, "Lider planı ayrıştırılamadı: ${planText.take(140)}")
            val (assignments, unknown) = FleetDelegation.toAssignments(plan, members)
            val ids = assignments.mapNotNull { a ->
                store.enqueue(a.agentId, a.prompt, originSessionId = originSessionId)?.id
            }
            runCatching { FleetAutoDriver.kick(context) }
            val note = if (unknown.isEmpty()) "" else " · tanınmayan üye: ${unknown.joinToString()}"
            Result(
                ok = ids.isNotEmpty(),
                message = "Lider planı ${assignments.size} göreve bölündü, ${ids.size} görev kuyruğa girdi$note.",
                taskIds = ids,
            )
        }.getOrElse { t ->
            AppLogger.warning(TAG, "delegate failed: ${t.message}")
            Result(false, "Delegasyon hatası: ${t.message ?: "bilinmeyen"}")
        }
    }

    private suspend fun askLeader(context: Context, prompt: String): String {
        val app = context.applicationContext as? MinisApp
            ?: return "ERROR: uygulama bağlamı yok"
        val repo = app.providerRepositoryOrNull ?: return "ERROR: sağlayıcı deposu hazır değil"
        val cfg = repo.config.value
        val enabled = cfg.instances.filter { it.isEnabled }.associateBy { it.id }
        val wanted = BuildSeatStore.config.value.modelEntryUuid
        val entry = wanted?.let { id -> cfg.modelEntries.firstOrNull { it.uuid == id } }
            ?: cfg.modelEntries.firstOrNull { e -> !e.isHidden && enabled.containsKey(e.providerInstanceId) }
            ?: return "ERROR: model seçili değil"
        val instance = enabled[entry.providerInstanceId] ?: return "ERROR: sağlayıcı etkin değil"
        val key = repo.requestCredential(instance)?.first ?: return "ERROR: sağlayıcı anahtarı yok"
        val provider = ProviderFactory.create(instance, key, entry.baseModel, context)
        val resp = provider.sendMessage(
            messages = listOf(LLMMessage(role = LLMMessage.Role.USER, content = prompt)),
            systemPrompt = "Sen ekip liderisin. Yalnızca geçerli JSON dizisi döndür.",
            maxTokens = 700,
            temperature = 0.2,
            thinkingLevel = ThinkingLevel.OFF,
        )
        return resp.text.trim()
    }
}
