package com.kabir.core

import kotlinx.serialization.json.*

data class Source(val id: Int, val title: String, val url: String, val date: String?)
data class Report(
    val topic: String,
    val overview: String,
    val findings: List<String>,
    val details: String,
    val statistics: List<String>,
    val viewpoints: List<String>,
    val uncertainties: List<String>,
    val conclusion: String,
    val sources: List<Source>,
) {
    fun toDisplayText(): String = buildString {
        fun section(title: String, body: String) { if (body.isNotBlank()) append("$title\n$body\n\n") }
        fun bullets(items: List<String>) = items.joinToString("\n") { "• $it" }
        section("Research", topic)
        section("Overview", overview)
        section("Key findings", bullets(findings))
        section("Details", details)
        section("Statistics", bullets(statistics))
        section("Viewpoints", bullets(viewpoints))
        section("Uncertain or unverified", bullets(uncertainties))
        section("Conclusion", conclusion)
    }.trim()

    companion object {
        fun fromJson(o: JsonObject): Report {
            fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            fun list(k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val sources = (o["sources"] as? JsonArray)?.mapNotNull { element ->
                val s = element as? JsonObject ?: return@mapNotNull null
                fun f(k: String) = (s[k] as? JsonPrimitive)?.contentOrNull
                val url = f("url") ?: return@mapNotNull null
                // Only web links are ever made clickable.
                if (!url.startsWith("https://") && !url.startsWith("http://")) return@mapNotNull null
                Source(f("id")?.toIntOrNull() ?: 0, f("title") ?: url, url, f("date"))
            }.orEmpty()
            return Report(
                str("topic"), str("overview"), list("findings"), str("details"), list("statistics"),
                list("viewpoints"), list("uncertainties"), str("conclusion"), sources,
            )
        }
    }
}
