package com.kabir.core

import kotlinx.serialization.json.*

enum class MemoryCategory(val label: String) {
    PREFERENCE("Personal preferences"),
    LANGUAGE("Language preferences"),
    COMMAND("Frequently used commands"),
    ALIAS("Contact aliases"),
    PROJECT("Ongoing projects"),
    STUDY_WORK("Study and work preferences"),
    NOTE("Approved notes"),
    CONTEXT("Conversation context");

    companion object {
        fun parse(raw: String): MemoryCategory? {
            val k = raw.trim().lowercase().replace(Regex("[^a-z]"), "")
            // Older versions used TASK and FACT.
            return when (k) { "task", "tasks" -> PROJECT; "fact", "facts" -> NOTE; else -> entries.firstOrNull { it.name.lowercase().replace("_", "") == k } }
        }

        /** Best guess for "remember that ...", used only offline; the AI picks a category itself. */
        fun infer(text: String): MemoryCategory {
            val t = text.lowercase()
            return when {
                Regex("""\b(hindi|english|urdu|language|hinglish|respond in|reply in)\b""").containsMatchIn(t) -> LANGUAGE
                Regex("""\b(study|studying|exam|revision|homework|work hours|office)\b""").containsMatchIn(t) -> STUDY_WORK
                Regex("""\b(project|working on)\b""").containsMatchIn(t) -> PROJECT
                Regex("""\b(prefer|like|concise|short answers|brief|detailed)\b""").containsMatchIn(t) -> PREFERENCE
                else -> NOTE
            }
        }
    }
}

/** approved=false means it was only suggested. Suggestions are never sent to the AI. */
data class MemoryItem(
    val id: String, val category: MemoryCategory, val title: String, val content: String,
    val approved: Boolean, val createdAt: Long, val updatedAt: Long,
)

sealed interface Proposal {
    data class Added(val item: MemoryItem) : Proposal
    data class Refused(val reason: String) : Proposal
}

fun interface MemoryStorage { fun save(json: String) }

/**
 * User-controlled memory: approval, editing, search, relevance-based retrieval, export and deletion.
 * Passwords, OTPs, card, bank and ID numbers are refused.
 */
class MemoryBook(initial: String = "[]", private val storage: MemoryStorage = MemoryStorage { }, private val clock: () -> Long = System::currentTimeMillis) {
    private var items: List<MemoryItem> = decode(initial)
    private var counter = items.maxOfOrNull { it.id.removePrefix("m").toLongOrNull() ?: 0 } ?: 0

    fun all(): List<MemoryItem> = items
    fun pending() = items.filter { !it.approved }

    /** Same category and title replaces the old content, so preferences don't pile up as contradictions. */
    fun add(category: MemoryCategory, title: String, content: String, approved: Boolean): Proposal {
        val t = title.trim().take(60)
        val c = content.trim().take(200)
        if (t.isEmpty() || c.isEmpty()) return Proposal.Refused("A memory needs a title and some content.")
        if (MemoryPolicy.isSensitive(t, c)) return Proposal.Refused("I don't store passwords, OTPs, card, bank or ID numbers.")
        val now = clock()
        val old = items.firstOrNull { it.category == category && it.title.equals(t, true) }
        val item = old?.copy(content = c, approved = approved || old.approved, updatedAt = now) ?: MemoryItem("m${++counter}", category, t, c, approved, now, now)
        items = items.filterNot { it === old } + item
        persist()
        return Proposal.Added(item)
    }

    fun update(id: String, title: String? = null, content: String? = null, category: MemoryCategory? = null): Proposal {
        val old = items.firstOrNull { it.id == id } ?: return Proposal.Refused("That memory no longer exists.")
        val t = (title ?: old.title).trim().take(60)
        val c = (content ?: old.content).trim().take(200)
        if (t.isEmpty() || c.isEmpty()) return Proposal.Refused("A memory needs a title and some content.")
        if (MemoryPolicy.isSensitive(t, c)) return Proposal.Refused("I don't store passwords, OTPs, card, bank or ID numbers.")
        val new = old.copy(title = t, content = c, category = category ?: old.category, updatedAt = clock())
        items = items.map { if (it.id == id) new else it }
        persist()
        return Proposal.Added(new)
    }

    fun approve(id: String) = change { list -> list.map { if (it.id == id) it.copy(approved = true, updatedAt = clock()) else it } }
    fun delete(id: String) = change { list -> list.filterNot { it.id == id } }
    fun clearAll() = change { emptyList() }
    fun clearCategory(category: MemoryCategory) = change { list -> list.filterNot { it.category == category } }

    private fun change(f: (List<MemoryItem>) -> List<MemoryItem>): Boolean {
        val before = items
        items = f(items)
        if (items != before) persist()
        return items != before
    }

    /** Exact title first, then a unique partial match. More than one match returns all so the caller can ask. */
    fun find(text: String): List<MemoryItem> {
        val q = text.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        items.filter { it.title.lowercase() == q }.let { if (it.isNotEmpty()) return it }
        return items.filter { it.title.lowercase().contains(q) || q.contains(it.title.lowercase()) || stems(q).let { t -> t.isNotEmpty() && stems("${it.title} ${it.content}").containsAll(t) } }
    }

    fun search(query: String, category: MemoryCategory? = null): List<MemoryItem> {
        val q = stems(query)
        return items.filter { (category == null || it.category == category) && (q.isEmpty() || stems("${it.title} ${it.content}").any { s -> s in q }) }
    }

    fun nickname(name: String): String? =
        items.firstOrNull { it.approved && it.category == MemoryCategory.ALIAS && it.title.equals(name.trim(), true) }?.content

    /**
     * What may be sent with a question. Language and personal preferences shape every answer, so they always go (max 5).
     * Everything else goes only when it shares meaningful words with the question (max 8 in total).
     */
    fun relevant(query: String, limit: Int = 8): List<String> {
        val q = stems(query)
        val approved = items.filter { it.approved }
        val always = approved.filter { it.category == MemoryCategory.LANGUAGE || it.category == MemoryCategory.PREFERENCE }.sortedByDescending { it.updatedAt }.take(5)
        val matched = approved.filter { it !in always }
            .map { it to stems("${it.title} ${it.content}").count { s -> s in q } }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<MemoryItem, Int>> { it.second }.thenByDescending { it.first.updatedAt })
            .map { it.first }
        return (always + matched).take(limit).map(::line)
    }

    private fun line(i: MemoryItem) =
        if (i.category == MemoryCategory.ALIAS) "Contact nickname: '${i.title}' means ${i.content}" else "[${i.category.label}] ${i.title}: ${i.content}"

    /** Everything the user owns, readable and re-importable. */
    fun export(): String = buildJsonObject {
        put("app", "KABIR")
        put("exportedAt", clock())
        put("memories", Json.parseToJsonElement(encode(items)))
    }.toString()

    fun json(): String = encode(items)
    private fun persist() = storage.save(encode(items))

    private fun encode(list: List<MemoryItem>) = buildJsonArray {
        list.forEach {
            add(buildJsonObject {
                put("id", it.id); put("category", it.category.name); put("title", it.title); put("content", it.content)
                put("approved", it.approved); put("created", it.createdAt); put("updated", it.updatedAt)
            })
        }
    }.toString()

    private fun decode(json: String): List<MemoryItem> = try {
        (Json.parseToJsonElement(json) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun s(vararg k: String) = k.firstNotNullOfOrNull { (o[it] as? JsonPrimitive)?.contentOrNull }
            val category = MemoryCategory.parse(s("category", "kind") ?: return@mapNotNull null) ?: return@mapNotNull null
            val title = s("title", "key") ?: return@mapNotNull null
            val content = s("content", "value") ?: return@mapNotNull null
            if (MemoryPolicy.isSensitive(title, content)) return@mapNotNull null
            val created = s("created", "at")?.toLongOrNull() ?: 0L
            MemoryItem(s("id") ?: return@mapNotNull null, category, title, content, (o["approved"] as? JsonPrimitive)?.booleanOrNull ?: false, created, s("updated")?.toLongOrNull() ?: created)
        }
    } catch (e: Exception) { emptyList() }

    private companion object {
        val STOP = setOf("the", "and", "for", "that", "this", "with", "what", "should", "today", "about", "from", "have", "are", "you", "your", "can", "how", "when", "where", "which", "please", "tell", "show", "give", "need", "want", "like", "will", "would", "kabir", "mera", "meri", "mujhe", "kya", "hai", "aaj", "karo", "batao")
        fun tokens(text: String) = Regex("""[\p{L}\p{N}]+""").findAll(text.lowercase()).map { it.value }.filter { it.length >= 3 && it !in STOP }.toList()
        /** Crude stemming (first 5 letters) so "study" matches "studying" and "prefer" matches "preferences". */
        fun stems(text: String): Set<String> = tokens(text).map { it.take(5) }.toSet()
    }
}
