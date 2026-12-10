package com.kabir.core

data class PhoneNumber(val number: String, val label: String)
data class Contact(val id: String, val name: String, val numbers: List<PhoneNumber>)

/** Local-only contact matching. Best tier wins: exact, whole word, prefix, substring, then sound. */
object ContactMatcher {
    private val RELATIONS = listOf(
        listOf("brother", "bhai", "bhaiya", "भाई", "भैया"),
        listOf("sister", "behen", "didi", "बहन", "दीदी"),
        listOf("father", "dad", "papa", "abbu", "पापा", "पिताजी"),
        listOf("mother", "mom", "mum", "mummy", "ammi", "maa", "माँ", "मम्मी", "अम्मी"),
        listOf("wife", "biwi", "पत्नी"),
        listOf("husband", "पति"),
    )

    fun match(query: String, contacts: List<Contact>): List<Contact> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val direct = ranked(q, contacts)
        if (direct.isNotEmpty()) return direct
        val relatives = RELATIONS.firstOrNull { q in it }.orEmpty()
            .flatMap { ranked(it, contacts) }.distinctBy { it.id }
        if (relatives.isNotEmpty()) return relatives
        return soundsLike(q, contacts)
    }

    private fun ranked(q: String, contacts: List<Contact>): List<Contact> {
        val scored = contacts.mapNotNull { c ->
            val n = normalize(c.name)
            val words = n.split(" ")
            val score = when {
                n == q -> 4
                q in words -> 3
                n.startsWith(q) || words.any { it.startsWith(q) } -> 2
                q.length >= 3 && n.contains(q) -> 1
                else -> 0
            }
            if (score > 0) score to c else null
        }
        val best = scored.maxOfOrNull { it.first } ?: return emptyList()
        return scored.filter { it.first == best }.map { it.second }.sortedBy { it.name.lowercase() }
    }

    /** Loose match for Ahmed/Ahmad or a Hindi-script name against an English contact. */
    private fun soundsLike(q: String, contacts: List<Contact>): List<Contact> {
        val keys = q.split(" ").map(::soundKey)
        if (keys.any { it.length < 2 }) return emptyList()
        return contacts.filter { c ->
            val words = normalize(c.name).split(" ").map(::soundKey)
            keys.all { it in words }
        }.sortedBy { it.name.lowercase() }
    }

    private val DEVANAGARI = mapOf(
        'क' to "k", 'ख' to "k", 'ग' to "g", 'घ' to "g", 'च' to "ch", 'छ' to "ch", 'ज' to "j", 'झ' to "j",
        'ट' to "t", 'ठ' to "t", 'ड' to "d", 'ढ' to "d", 'ण' to "n", 'त' to "t", 'थ' to "t", 'द' to "d", 'ध' to "d",
        'न' to "n", 'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "b", 'म' to "m", 'य' to "y", 'र' to "r", 'ल' to "l",
        'व' to "v", 'श' to "s", 'ष' to "s", 'स' to "s", 'ह' to "h", 'ं' to "n",
        'अ' to "a", 'आ' to "a", 'इ' to "i", 'ई' to "i", 'उ' to "u", 'ऊ' to "u", 'ए' to "e", 'ऐ' to "e", 'ओ' to "o", 'औ' to "o",
    )

    /** Consonant skeleton (leading vowel kept as 'a'). */
    fun soundKey(word: String): String {
        val latin = if (word.any { it in '\u0900'..'\u097F' }) word.map { DEVANAGARI[it].orEmpty() }.joinToString("")
        else word.lowercase()
        if (latin.isEmpty()) return ""
        val s = latin.replace("ph", "f").replace(Regex("(?<=[bdgkt])h"), "")
            .replace('w', 'v').replace('q', 'k').replace('z', 'j')
        val lead = if (s.first() in "aeiou") "a" else ""
        val body = s.filter { it !in "aeiou" && !(it == 'y' && s.last() != 'y') }
        return (lead + body).replace(Regex("(.)\\1+"), "$1")
    }

    fun normalize(s: String): String =
        s.lowercase().replace(Regex("""[^\p{L}\p{M}\p{N}]+"""), " ").trim()
}

/** Splits "Rahul mobile number" into the name and the wanted number type. */
data class NameQuery(val name: String, val label: String?) {
    companion object {
        private val LABELS = mapOf("mobile" to "mobile", "home" to "home", "ghar" to "home", "work" to "work", "office" to "work")
        private val NOISE = setOf("number", "phone", "contact", "ka", "ke", "wala", "wale", "पर", "का", "नंबर")

        fun parse(spoken: String): NameQuery {
            val words = ContactMatcher.normalize(spoken).split(" ")
            // A name that is only such a word (a contact saved as "Home") is left alone.
            val kept = words.filter { it !in NOISE && it !in LABELS }
            if (kept.isEmpty()) return NameQuery(spoken.trim(), null)
            return NameQuery(kept.joinToString(" "), words.firstNotNullOfOrNull { LABELS[it] })
        }
    }
}

object Phones {
    private val EMERGENCY = setOf("100", "101", "102", "108", "112", "911", "999", "000", "110", "119", "1091", "1098")

    fun digits(n: String) = n.filter { it.isDigit() }

    fun isEmergency(n: String) = digits(n) in EMERGENCY

    /** Returns the international digits wa.me expects, or null if the number cannot be used. */
    fun forWhatsApp(number: String, defaultCountryCode: String): String? {
        val trimmed = number.trim()
        var d = digits(trimmed)
        val cc = digits(defaultCountryCode)
        d = when {
            trimmed.startsWith("+") -> d
            d.startsWith("00") -> d.drop(2)
            else -> {
                val local = d.trimStart('0')
                when {
                    local.length == 10 && cc.isNotEmpty() -> cc + local
                    local.length > 10 -> local
                    else -> return null
                }
            }
        }
        return d.takeIf { it.length in 8..15 }
    }
}
