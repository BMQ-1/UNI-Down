package com.unidown.app.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.unidown.app.R

object LauncherIconHelper {
    val iconAliases = listOf(
        "UniDownIcon1" to R.mipmap.ic_icon1,
        "UniDownIcon2" to R.mipmap.ic_icon2_new,
        "UniDownIcon3" to R.mipmap.ic_icon3,
        "UniDownIcon4" to R.mipmap.ic_icon4,
        "UniDownIcon5" to R.mipmap.ic_icon5,
        "UniDownIcon6" to R.mipmap.ic_icon6,
        "UniDownIcon7" to R.mipmap.ic_icon7,
        "UniDownIcon8" to R.mipmap.ic_icon8
    )

    fun resolveMipmapRes(alias: String): Int {
        if (alias == "UniDownIcon1") return R.drawable.ic_unidown_badge
        return iconAliases.firstOrNull { it.first == alias }?.second ?: R.drawable.ic_unidown_badge
    }

    fun syncOnStartup(context: Context, savedAlias: String) {
        val validAlias = if (iconAliases.any { it.first == savedAlias }) savedAlias else "UniDownIcon1"
        applyLauncherIcon(context, validAlias, forceOnlyIfMismatch = true)
    }

    fun applyLauncherIcon(context: Context, selectedAlias: String, forceOnlyIfMismatch: Boolean = false) {
        runCatching {
            val pm = context.packageManager
            val pkg = context.packageName
            iconAliases.forEach { (alias, _) ->
                val cn = ComponentName(pkg, "com.unidown.app.$alias")
                val desired = if (alias == selectedAlias) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
                if (forceOnlyIfMismatch) {
                    val current = pm.getComponentEnabledSetting(cn)
                    val isDefaultEnabled = alias == "UniDownIcon1" && current == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                    if (current == desired || (desired == PackageManager.COMPONENT_ENABLED_STATE_ENABLED && isDefaultEnabled)) {
                        return@forEach
                    }
                }
                pm.setComponentEnabledSetting(cn, desired, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
