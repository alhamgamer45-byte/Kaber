package com.kabir.app.contacts

import android.content.Context
import android.net.Uri
import android.util.Log
import android.provider.ContactsContract.CommonDataKinds.Phone
import com.kabir.core.Contact
import com.kabir.core.ContactMatcher
import com.kabir.core.PhoneNumber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads and matches contacts on the device. The list is never uploaded. */
class ContactRepository(private val context: Context) {
    suspend fun find(query: String): List<Contact> = withContext(Dispatchers.IO) {
        val contacts = all()
        val matches = ContactMatcher.match(query, contacts)
        // Counts only: no names or numbers ever reach the log.
        Log.i("KabirContacts", "lookup scanned=${contacts.size} matched=${matches.size}")
        matches
    }

    /** Reads the one row the user chose in Android's picker; the picker grants access to it. */
    suspend fun picked(uri: Uri): Contact? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val number = c.getString(1) ?: return@use null
                Contact(uri.toString(), c.getString(0) ?: number, listOf(PhoneNumber(number, "Phone")))
            }
        }.getOrNull()
    }

    private fun all(): List<Contact> {
        val names = LinkedHashMap<String, String>()
        val numbers = HashMap<String, MutableList<PhoneNumber>>()
        context.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.LABEL),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val number = c.getString(2) ?: continue
                val label = Phone.getTypeLabel(context.resources, c.getInt(3), c.getString(4)).toString()
                names[id] = name
                numbers.getOrPut(id) { mutableListOf() }.add(PhoneNumber(number, label))
            }
        }
        return names.map { (id, name) -> Contact(id, name, numbers[id].orEmpty()) }
    }
}
