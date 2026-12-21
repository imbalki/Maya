package app.maya

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import app.maya.lite.LitePhone
import java.util.Locale

/**
 * AG-1, phone test 9: the light helper's contacts and number formats. Contacts are read only for a call or a text
 * the model asked for by name; the first time, Android asks the user to allow it (as the calendar tools do).
 */
class LitePhoneImpl(private val c: Context) : LitePhone {
    override fun contacts(name: String): List<Pair<String, String>> {
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            val r = try {
                PhoneToolActivity.run(c, PhoneToolActivity.CONTACTS_PERMISSION, null, 120)
            } catch (e: InterruptedException) {
                null
            }
            if (r != true) return emptyList()
        }
        val out = mutableListOf<Pair<String, String>>()
        try {
            c.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", arrayOf("%" + name.trim() + "%"),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC",
            )?.use { cur ->
                while (cur.moveToNext() && out.size < 10) {
                    val n = cur.getString(0) ?: continue
                    val num = cur.getString(1) ?: continue
                    if (out.none { it.first == n }) out += n to num
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }

    override fun international(number: String): String? {
        if (number.startsWith("+")) return number
        val tm = c.getSystemService(TelephonyManager::class.java)
        val iso = listOfNotNull(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
            .firstOrNull { it.isNotBlank() }?.uppercase(Locale.ROOT) ?: return null
        return try {
            PhoneNumberUtils.formatNumberToE164(number, iso)
        } catch (e: Exception) {
            null
        }
    }
}
