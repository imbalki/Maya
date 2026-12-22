package app.maya.approvals

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract

/**
 * AP-6, phone test 13: the phone's contacts for the approval rules ([ContactBook]): a name cut short made whole, a
 * contact's numbers, and the other names saved under a number. Reads only while the user allows contacts; never asks.
 */
class PhoneContactBook(context: Context) : ContactBook {
    private val c = context.applicationContext

    override fun ready(): Boolean =
        c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    override fun byName(query: String): List<Pair<String, String>> {
        val q = query.trim()
        if (q.isEmpty() || !ready()) return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        try {
            c.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", arrayOf("%$q%"), null,
            )?.use { cur ->
                while (cur.moveToNext() && out.size < 40) {
                    val n = cur.getString(0) ?: continue
                    val num = cur.getString(1) ?: continue
                    out += n to num
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }

    override fun byNumber(number: String): List<String> = namesFor(c, number)

    companion object {
        /** Every contact name saved under [number] (Android's own number lookup), first as Android orders them. */
        @JvmStatic
        fun namesFor(c: Context, number: String): List<String> {
            if (number.isBlank() || c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
            val out = mutableListOf<String>()
            try {
                c.contentResolver.query(
                    Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
                )?.use { cur ->
                    while (cur.moveToNext() && out.size < 10) {
                        val n = cur.getString(0)?.trim()
                        if (!n.isNullOrEmpty() && n !in out) out += n
                    }
                }
            } catch (e: Exception) {
                return emptyList()
            }
            return out
        }
    }
}
