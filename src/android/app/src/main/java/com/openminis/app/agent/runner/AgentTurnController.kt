package com.openminis.app.agent.runner

import java.security.MessageDigest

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
     * @param signature araç imzası (örn. "shell_execute")
     * @param contextPressure bağlam sıkıştırma sinyali
     * @param argsHash argümanların hash'i (tekrarlı çağrıda parametre değişimini yakalamak için)
     * @return CONTINUE → çağrıyı yap; COMPACT → önce bağlamı sıkıştır; STOP → tur bitti.
     */
    fun onToolCall(signature: String, contextPressure: Boolean, argsHash: String = ""): Action {
        if (steps >= maxSteps) return Action.STOP
        val fullSig = if (argsHash.isNotBlank()) "$signature#$argsHash" else signature
        if (fullSig.isNotBlank()) {
            recent.addLast(fullSig)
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

    companion object {
        /** Args string'inden deterministik kısa hash üretir (MD5 ilk 8 hex). */
        fun argsHash(argsJson: String): String {
            return try {
                val md = MessageDigest.getInstance("MD5")
                md.digest(argsJson.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                    .substring(0, 8)
            } catch (_: Exception) {
                argsJson.hashCode().toString()
            }
        }
    }
}
