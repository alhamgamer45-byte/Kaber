package com.kabir.app.data

import com.kabir.core.MemoryBook
import com.kabir.core.MemoryCategory
import com.kabir.core.MemoryItem
import com.kabir.core.MemoryPort
import com.kabir.core.Outcome
import com.kabir.core.Proposal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.*

/**
 * Encrypted on-device memory (Memory 2.0). Local only; there is no cloud sync.
 * The rules (what is refused, what is relevant) live in the unit-tested core class MemoryBook.
 */
class MemoryRepository(private val store: SecureStore, private val isEnabled: () -> Boolean) : MemoryPort {
    val book = MemoryBook(store.get(KEY) ?: migrate()) { store.put(KEY, it); _items.value = book.all() }
    private val _items = MutableStateFlow(book.all())
    val items: StateFlow<List<MemoryItem>> = _items

    override val enabled get() = isEnabled()

    // Aliases were saved on purpose, so they work even when general memory is off.
    override fun nickname(name: String): String? = book.nickname(name)

    /** Called after the user confirmed "Remember this?". */
    override fun save(key: String, value: String): Outcome {
        val alias = key.removePrefix("nickname:").takeIf { it != key }
        val r = if (alias != null) book.add(MemoryCategory.ALIAS, alias, value, true) else book.add(MemoryCategory.infer("$key $value"), key, value, true)
        return when (r) {
            is Proposal.Added -> Outcome.success("I'll remember that.")
            is Proposal.Refused -> Outcome.failure(r.reason)
        }
    }

    override fun tasks(): List<String> = book.all().filter { it.approved && it.category == MemoryCategory.PROJECT }.map { "${it.title}: ${it.content}" }

    /** Memories relevant to this query only. */
    fun relevant(query: String): List<String> = book.relevant(query)

    fun add(category: MemoryCategory, title: String, content: String): String? =
        (book.add(category, title, content, true) as? Proposal.Refused)?.reason
    fun update(id: String, title: String, content: String, category: MemoryCategory): String? =
        (book.update(id, title, content, category) as? Proposal.Refused)?.reason
    fun setAlias(alias: String, contactName: String) { add(MemoryCategory.ALIAS, alias, contactName) }
    fun approve(id: String) { book.approve(id) }
    fun delete(id: String) { book.delete(id) }
    fun clear() { book.clearAll() }
    fun export(): String = book.export()

    /** One-time move from the old key/value format. */
    private fun migrate(): String {
        val old = runCatching { Json.parseToJsonElement(store.get("memories") ?: "{}").jsonObject }.getOrDefault(JsonObject(emptyMap()))
        val fresh = MemoryBook()
        old.forEach { (k, v) ->
            val value = v.jsonPrimitive.content
            if (k.startsWith("nickname:")) fresh.add(MemoryCategory.ALIAS, k.removePrefix("nickname:"), value, true) else fresh.add(MemoryCategory.NOTE, k, value, true)
        }
        return fresh.json()
    }

    private companion object { const val KEY = "memory2" }
}
