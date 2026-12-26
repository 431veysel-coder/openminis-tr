package com.openminis.app.ciseat

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [T-build-seat] Git panelindeki "derleme modeli" ayarlari.
 *
 * Git panelinin Build sekmesinden yonetilir: hangi model derleme isleriyle
 * ilgilenecek (ModelEntry.uuid), hangi dal izlenecek ve panel acilinca
 * otomatik izleme baslayacak mi. Sohbetin modeli bu ayarlardan bagimsizdir;
 * derleme calisirken sohbet ayni modelle devam edebilir.
 */
object BuildSeatStore {

    private const val PREFS = "minis_build_seat"
    private const val K_MODEL = "modelEntryUuid"
    private const val K_BRANCH = "branch"
    private const val K_AUTO = "autoWatch"
    private const val K_REMOTE = "remote"

    data class Config(
        val modelEntryUuid: String? = null,
        val branch: String? = null,
        val remote: String? = null,
        val autoWatch: Boolean = true,
    )

    @Volatile private var appContext: Context? = null

    private val _config = MutableStateFlow(Config())
    val config: StateFlow<Config> = _config.asStateFlow()

    fun prime(context: Context) {
        val app = context.applicationContext
        appContext = app
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _config.value = Config(
            modelEntryUuid = p.getString(K_MODEL, null)?.takeIf { it.isNotBlank() },
            branch = p.getString(K_BRANCH, null)?.takeIf { it.isNotBlank() },
            remote = p.getString(K_REMOTE, null)?.takeIf { it.isNotBlank() },
            autoWatch = p.getBoolean(K_AUTO, true),
        )
    }

    private fun write(block: (Config) -> Config) {
        val next = block(_config.value)
        _config.value = next
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.apply {
            putString(K_MODEL, next.modelEntryUuid)
            putString(K_BRANCH, next.branch)
            putString(K_REMOTE, next.remote)
            putBoolean(K_AUTO, next.autoWatch)
            apply()
        }
    }

    fun setModelEntryUuid(uuid: String?) = write { it.copy(modelEntryUuid = uuid?.takeIf { v -> v.isNotBlank() }) }
    fun setBranch(branch: String?) = write { it.copy(branch = branch?.takeIf { v -> v.isNotBlank() }) }
    fun setRemote(remote: String?) = write { it.copy(remote = remote?.takeIf { v -> v.isNotBlank() }) }
    fun setAutoWatch(enabled: Boolean) = write { it.copy(autoWatch = enabled) }
}
