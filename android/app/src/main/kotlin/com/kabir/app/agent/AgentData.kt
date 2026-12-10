package com.kabir.app.agent

import android.content.Context

/** Small per-feature settings. Nothing here is sensitive. */
class AgentPrefs(context: Context) {
    private val p = context.getSharedPreferences("agent", Context.MODE_PRIVATE)
    var place: String get() = p.getString("place", "") ?: ""; set(v) { p.edit().putString("place", v.trim().take(80)).apply() }
    var useCalendar: Boolean get() = p.getBoolean("calendar", false); set(v) { p.edit().putBoolean("calendar", v).apply() }
    var speakBriefing: Boolean get() = p.getBoolean("speak", false); set(v) { p.edit().putBoolean("speak", v).apply() }
}
