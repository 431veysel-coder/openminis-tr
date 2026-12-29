package com.openminis.app.ui.settings

import android.content.Context
import androidx.annotation.StringRes
import com.openminis.app.R
import com.openminis.app.screenuse.LiveScreenSession
import com.openminis.app.screenuse.ScreenUsePrefs
import com.openminis.app.screenuse.live.LiveInterventionPrefs

/**
 * [T-feature-hub] "Minis X Ultra Özellikler" merkezi.
 *
 * Uygulamaya eklenen özelliklerin TEK listede toplandığı kayıt defteri: her
 * satır gerçek bir tercih anahtarına (veya ekran rotasına) bağlıdır — gölge
 * durum tutulmaz, böylece bu ekran ile asıl ayar ekranı birbirinden kopmaz.
 */
enum class FeatureCategory(@StringRes val labelRes: Int) {
    VISION(R.string.feature_hub_cat_vision),
    APPEARANCE(R.string.feature_hub_cat_appearance),
    WORKFLOW(R.string.feature_hub_cat_workflow),
    AGENT(R.string.feature_hub_cat_agent),
}

/**
 * @param key kalıcı anahtar adı (tercih dosyasındaki gerçek ad)
 * @param switchable false ise satırda anahtar yerine "aç ›" kısayolu olur
 * @param isOn doğruysa açık
 * @param setOn gerçek tercih dosyasına yazar
 * @param route ilgili ekran rotası (varsa satırdaki ok oraya gider)
 */
data class Feature(
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int,
    val category: FeatureCategory,
    val key: String,
    val switchable: Boolean,
    val isOn: (Context) -> Boolean,
    val setOn: (Context, Boolean) -> Unit,
    val route: String? = null,
    /** [T-feature-hub] "Varsayılana sıfırla" hedefi; prefBool varsayılanıyla aynı. */
    val defaultOn: Boolean = false,
)

object FeatureRegistry {

    private fun appPrefs(context: Context) = getAppearancePrefs(context)

    private fun prefBool(key: String, default: Boolean): Pair<(Context) -> Boolean, (Context, Boolean) -> Unit> =
        Pair(
            { ctx -> appPrefs(ctx).getBoolean(key, default) },
            { ctx, on -> appPrefs(ctx).edit().putBoolean(key, on).apply() },
        )

    private val dynamic = prefBool(KEY_DYNAMIC_COLOR, false)
    private val subBar = prefBool(KEY_SHOW_SUBAGENT_BAR, true)
    private val floatBar = prefBool(KEY_SHOW_FLOATING_TOOL_BAR, true)
    private val foldProc = prefBool(KEY_FOLD_AI_PROCESS, false)
    private val micBtn = prefBool(KEY_SHOW_MIC_BUTTON, true)

    val ALL: List<Feature> = listOf(
        // ---- Görünüm ----
        Feature(
            id = "theme_style",
            titleRes = R.string.feature_hub_theme_title,
            descRes = R.string.feature_hub_theme_desc,
            category = FeatureCategory.APPEARANCE,
            key = KEY_THEME_STYLE,
            switchable = false,
            isOn = { ctx -> getThemeStyle(ctx) != com.openminis.app.ui.theme.ThemeCatalog.DEFAULT_ID },
            setOn = { _, _ -> },
            route = "appearance",
        ),
        Feature(
            id = "dynamic_color",
            titleRes = R.string.feature_hub_dynamic_color_title,
            descRes = R.string.feature_hub_dynamic_color_desc,
            category = FeatureCategory.APPEARANCE,
            key = KEY_DYNAMIC_COLOR,
            switchable = true,
            isOn = dynamic.first,
            setOn = dynamic.second,
        ),
        Feature(
            id = "subagent_bar",
            titleRes = R.string.feature_hub_subagent_bar_title,
            descRes = R.string.feature_hub_subagent_bar_desc,
            category = FeatureCategory.APPEARANCE,
            key = KEY_SHOW_SUBAGENT_BAR,
            switchable = true,
            defaultOn = true,
            isOn = subBar.first,
            setOn = subBar.second,
        ),
        Feature(
            id = "floating_toolbar",
            titleRes = R.string.feature_hub_floating_toolbar_title,
            descRes = R.string.feature_hub_floating_toolbar_desc,
            category = FeatureCategory.APPEARANCE,
            key = KEY_SHOW_FLOATING_TOOL_BAR,
            switchable = true,
            defaultOn = true,
            isOn = floatBar.first,
            setOn = floatBar.second,
        ),
        Feature(
            id = "fold_ai_process",
            titleRes = R.string.feature_hub_fold_process_title,
            descRes = R.string.feature_hub_fold_process_desc,
            category = FeatureCategory.APPEARANCE,
            key = KEY_FOLD_AI_PROCESS,
            switchable = true,
            isOn = foldProc.first,
            setOn = foldProc.second,
        ),

        // ---- Görme / ekran ----
        Feature(
            id = "live_screen",
            titleRes = R.string.feature_hub_live_screen_title,
            descRes = R.string.feature_hub_live_screen_desc,
            category = FeatureCategory.VISION,
            key = "live_screen_prefs/user_enabled",
            switchable = true,
            isOn = { ctx -> LiveScreenSession.userEnabled(ctx) && LiveScreenSession.isActive() },
            setOn = { ctx, on -> LiveScreenSession.setUserEnabled(ctx, on) },
            route = "background",
        ),
        Feature(
            id = "live_intervention",
            titleRes = R.string.feature_hub_live_intervention_title,
            descRes = R.string.feature_hub_live_intervention_desc,
            category = FeatureCategory.VISION,
            key = "live_intervention_prefs/enabled",
            switchable = true,
            isOn = { ctx -> LiveInterventionPrefs.enabled(ctx) },
            setOn = { ctx, on -> LiveInterventionPrefs.setEnabled(ctx, on) },
            route = "background",
        ),
        Feature(
            id = "pause_on_screen_off",
            titleRes = R.string.feature_hub_pause_off_title,
            descRes = R.string.feature_hub_pause_off_desc,
            category = FeatureCategory.VISION,
            key = "screen_use_prefs/pause_on_screen_off",
            switchable = true,
            isOn = { ctx -> ScreenUsePrefs.pauseOnScreenOff(ctx) },
            setOn = { ctx, on -> ScreenUsePrefs.setPauseOnScreenOff(ctx, on) },
            route = "background",
        ),

        // ---- İş akışı ----
        Feature(
            id = "fleet",
            titleRes = R.string.feature_hub_fleet_title,
            descRes = R.string.feature_hub_fleet_desc,
            category = FeatureCategory.WORKFLOW,
            key = "route/fleet",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "fleet",
        ),
        Feature(
            id = "git_panel",
            titleRes = R.string.feature_hub_git_title,
            descRes = R.string.feature_hub_git_desc,
            category = FeatureCategory.WORKFLOW,
            key = "route/git_panel",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            // git_panel rotası sessionId ister: doğrudan açılmaz, sohbetten açılır.
            route = null,
        ),
        Feature(
            id = "font_size",
            titleRes = R.string.feature_hub_font_title,
            descRes = R.string.feature_hub_font_desc,
            category = FeatureCategory.APPEARANCE,
            key = "appearance/font_size",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "appearance",
        ),
        Feature(
            id = "app_icon",
            titleRes = R.string.feature_hub_icon_title,
            descRes = R.string.feature_hub_icon_desc,
            category = FeatureCategory.APPEARANCE,
            key = "appearance/app_icon",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "appearance",
        ),
        Feature(
            id = "mic_button",
            titleRes = R.string.feature_hub_mic_button_title,
            descRes = R.string.feature_hub_mic_button_desc,
            category = FeatureCategory.WORKFLOW,
            key = KEY_SHOW_MIC_BUTTON,
            switchable = true,
            defaultOn = true,
            isOn = micBtn.first,
            setOn = micBtn.second,
        ),

        Feature(
            id = "mini_apps",
            titleRes = R.string.feature_hub_miniapp_title,
            descRes = R.string.feature_hub_miniapp_desc,
            category = FeatureCategory.WORKFLOW,
            key = "route/mini_apps",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "mini_apps",
        ),
        // [T-miniapp-platform] MiniApp yöneticisi + mağaza kısayolları.
        Feature(
            id = "miniapp_manager",
            titleRes = R.string.feature_hub_miniapp_manager_title,
            descRes = R.string.feature_hub_miniapp_manager_desc,
            category = FeatureCategory.WORKFLOW,
            key = "route/miniapp_manager",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "miniapp_manager",
        ),
        Feature(
            id = "miniapp_store",
            titleRes = R.string.feature_hub_miniapp_store_title,
            descRes = R.string.feature_hub_miniapp_store_desc,
            category = FeatureCategory.WORKFLOW,
            key = "route/miniapp_store",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "miniapp_store",
        ),
        // [T-miniapp-platform] Uygulamalarım merkezi + Üretim + Masaüstü.
        Feature(
            id = "miniapp_hub",
            titleRes = R.string.feature_hub_miniapp_hub_title,
            descRes = R.string.feature_hub_miniapp_hub_desc,
            category = FeatureCategory.WORKFLOW,
            key = "route/miniapp_hub",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "miniapp_hub",
        ),
        Feature(
            id = "miniapp_production",
            titleRes = R.string.feature_hub_miniapp_production_title,
            descRes = R.string.feature_hub_miniapp_production_desc,
            category = FeatureCategory.WORKFLOW,
            key = "route/miniapp_production",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "miniapp_production",
        ),
        Feature(
            id = "desktop",
            titleRes = R.string.feature_hub_desktop_title,
            descRes = R.string.feature_hub_desktop_desc,
            category = FeatureCategory.WORKFLOW,
            key = "route/desktop",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "desktop",
        ),
        // [T-tmux-lanes-screen] Terminal lane'leri ekranına kısayol.
        Feature(
            id = "terminal_lanes",
            titleRes = R.string.feature_hub_lanes_title,
            descRes = R.string.feature_hub_lanes_desc,
            category = FeatureCategory.WORKFLOW,
            key = "route/terminal_lanes",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "terminal_lanes",
        ),
        Feature(
            id = "design_mode",
            titleRes = R.string.feature_hub_design_mode_title,
            descRes = R.string.feature_hub_design_mode_desc,
            category = FeatureCategory.APPEARANCE,
            key = "route/design_mode",
            switchable = false,
            isOn = { true },
            setOn = { _, _ -> },
            route = "design_mode",
        ),

        // ---- Ajan ----
        Feature(
            id = "evolution",
            titleRes = R.string.feature_hub_evolution_title,
            descRes = R.string.feature_hub_evolution_desc,
            category = FeatureCategory.AGENT,
            key = "evolution/prefs/enabled",
            switchable = true,
            isOn = { ctx ->
                (ctx.applicationContext as? com.openminis.app.MinisApp)?.evolutionEngine?.prefs?.isEnabled == true
            },
            setOn = { ctx, on ->
                runCatching {
                    (ctx.applicationContext as? com.openminis.app.MinisApp)?.evolutionEngine?.prefs?.isEnabled = on
                }
            },
            route = "evolution",
        ),
    )

    fun byCategory(cat: FeatureCategory): List<Feature> = ALL.filter { it.category == cat }
}
