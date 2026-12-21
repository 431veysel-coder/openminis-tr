package com.openminis.app.agent.runner

/**
 * [T-agent-runner-extract] Headless tur denetleyicisi — UI/Compose/Context
 * bilmez. Ajan döngüsünün "bu turda daha devam etmeli miyim?" kararını tek
 * yerde toplar: adım bütçesi, iptal, tekrar eden araç çağrısı ve bağlam
 * sıkıştırma sinyali. ChatViewModel/Başsız koşucu aynı denetleyiciyi kullanır.
 */
class AgentTurnController(
    private val maxSteps: Int = 60,
    private val repeatLimit: Int = 3,
) {
    enum class Action { CONTINUE, COMPACT, STOP }

    var steps: Int = 0
        private set
    private val recent = ArrayDeque<String>()
    private var calls: Int = 0

    /** Yeni tur: sayaçlar sıfırlanır. */
    fun start() {
        steps = 0
        calls = 0
        recent.clear()
    }

    /**
     * Bir araç çağrısı yapılmadan önce çağrılır.
     * @return CONTINUE → çağrıyı yap; COMPACT → önce bağlamı sıkıştır; STOP → tur bitti.
     */
    fun onToolCall(signature: String, contextPressure: Boolean): Action {
        if (steps >= maxSteps) return Action.STOP
        if (signature.isNotBlank()) {
            recent.addLast(signature)
            while (recent.size > repeatLimit) recent.removeFirst()
            if (recent.size == repeatLimit && recent.distinct().size == 1) return Action.STOP
        }
        if (contextPressure) {
            steps++
            return Action.COMPACT
        }
        steps++
        calls++
        return Action.CONTINUE
    }

    /** Kullanıcı iptal etti ya da model "son" dedi. */
    fun onFinish(): Int = steps

    val toolCalls: Int get() = calls
}
