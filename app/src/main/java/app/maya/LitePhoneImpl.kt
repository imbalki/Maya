package app.maya

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.os.Bundle
import android.provider.Telephony
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import app.maya.approvals.Answer
import app.maya.lite.AppFinder
import app.maya.approvals.Approvals
import app.maya.approvals.Channels
import app.maya.approvals.Decision
import app.maya.calls.SmsSend
import app.maya.lite.CommsCard
import app.maya.lite.CommsKind
import app.maya.lite.ContactMatch
import app.maya.lite.Direct
import app.maya.lite.Line
import app.maya.lite.LitePhone
import app.maya.lite.Sims
import app.maya.lite.SmsProof
import app.maya.run.RunStop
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
                // AG-1, AP-2: two people with the same name are both kept, so Maya asks which one (never picks)
                while (cur.moveToNext() && out.size < 10) {
                    val n = cur.getString(0) ?: continue
                    val num = cur.getString(1) ?: continue
                    if (out.none { it.first == n && ContactMatch.same(it.second) == ContactMatch.same(num) }) out += n to num
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }

    /** AG-1, AP-6, phone test 12: the contact saved under this number (Android's own lookup), or null. */
    override fun nameFor(number: String): String? {
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            c.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
            )?.use { cur -> if (cur.moveToFirst()) cur.getString(0)?.takeIf { it.isNotBlank() } else null }
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------ AP-1, phone test 12: calls and SMS from Maya

    /**
     * AP-1, AP-2, AP-6: Maya's own card for a call or a text, straight from MayaService (never the confirm tool, whose
     * "trusted app" shortcut must not approve a call or a text). The user's stored Always or Never for the contact
     * decides without a card. An OK also covers the app's own button once (Guard), for when Maya has to tap the
     * Phone, Messages or WhatsApp app instead of calling or texting itself.
     */
    override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
        val svc = MayaService.get() ?: return Direct.UNSUPPORTED
        val policy = Approvals.policy(c)
        // AP-6, phone test 12: the rule for this contact and channel, matched by name or by number (a chat that shows
        // only the number, a name written another way), whatever app of the channel stored it
        val req = when (kind) {
            CommsKind.CALL -> Approvals.call(name, number)
            CommsKind.SMS -> Approvals.sendText(defaultSmsApp() ?: Channels.SMS, name, number)
            CommsKind.WHATSAPP -> Approvals.sendText(WHATSAPP, name, number)
        }
        val label = if (name == null) number else "$name ($number)"
        val card = CommsCard.text(kind, label, text)
        val never = if (kind == CommsKind.CALL) "BLOCKED by Maya: the user chose never to call \u201c$name\u201d. Nothing was called. " +
            "Only they can change it, in Maya's Settings."
        else "BLOCKED by Maya: the user chose never to text \u201c$name\u201d. Nothing was sent. Only they can change it, in Maya's Settings."
        // AP-1, AP-6, phone test 15: a call in a text task never happens; a call's Always counts only when the task
        // itself asks for a call (any other call gets the card)
        // AP-6, phone test 23: and only when the task asks for a call to this very contact
        val taskNow = app.maya.approvals.TaskIntent.task(session)
        // SM-1: with fewer checks on a call is never refused for the task: it gets the card (an Always only counts
        // when the task asks for a call to this contact)
        val callRule = if (kind == CommsKind.CALL) app.maya.approvals.SafetyMode.callRule(taskNow, name, number)
        else app.maya.approvals.TaskIntent.CallRule.RULES
        if (callRule == app.maya.approvals.TaskIntent.CallRule.REFUSE) return Direct(Direct.Status.DENIED,
            app.maya.approvals.TaskIntent.callRefusal(taskNow) ?: app.maya.approvals.TaskIntent.REFUSE_CALL)
        val decision = policy.decide(req).let {
            if (it == Decision.ALLOW && callRule == app.maya.approvals.TaskIntent.CallRule.CARD) Decision.ASK else it
        }
        when (decision) {
            Decision.BLOCK -> return Direct(Direct.Status.DENIED, never)
            Decision.ALLOW -> { // their Always for this contact
                if (kind == CommsKind.CALL) app.maya.approvals.SafetyMode.callApproved()
                asCaller(session) { Guard.approved(card) }
                return Direct(Direct.Status.DONE, "APPROVED by the user's Always for this contact.")
            }
            Decision.ASK -> Unit
        }
        val answer = try {
            asCaller(session) { svc.askConfirm(card, false, (name ?: number).takeIf { policy.offersContactAnswers(req) }) }
        } catch (e: InterruptedException) {
            return Direct(Direct.Status.DENIED, RunStop.STOPPED)
        }
        if (MayaService.ALWAYS_APPROVED == answer) policy.answer(req, Answer.ALWAYS_WITH_CONTACT)
        if (MayaService.NEVER_DENIED == answer) {
            policy.answer(req, Answer.NEVER)
            return Direct(Direct.Status.DENIED, never)
        }
        if (answer.startsWith("CHANGES")) return Direct(Direct.Status.CHANGES, "Not done: the user wants changes first. $answer")
        if (!answer.startsWith("APPROVED")) return Direct(Direct.Status.DENIED, answer)
        if (RunStop.isStopped(session)) return Direct(Direct.Status.DENIED, RunStop.STOPPED)
        if (kind == CommsKind.CALL) app.maya.approvals.SafetyMode.callApproved() // SM-1: the call that follows is theirs
        asCaller(session) { Guard.approved(card) } // covers the app's own Call or Send button once, if Maya taps it
        return Direct(Direct.Status.DONE, answer)
    }

    /** AP-1: a plain card from Maya itself (no "trusted app" shortcut). */
    override fun confirm(session: String, summary: String): Direct {
        val svc = MayaService.get() ?: return Direct.UNSUPPORTED
        val answer = try {
            asCaller(session) { svc.askConfirm(summary, false) }
        } catch (e: InterruptedException) {
            return Direct(Direct.Status.DENIED, RunStop.STOPPED)
        }
        if (answer.startsWith("CHANGES")) return Direct(Direct.Status.CHANGES, answer)
        if (!answer.startsWith("APPROVED")) return Direct(Direct.Status.DENIED, answer)
        asCaller(session) { Guard.approved(summary) }
        return Direct(Direct.Status.DONE, answer)
    }

    /**
     * AP-1, AG-1: Maya may call (CALL_PHONE) or text (SEND_SMS) itself: asked once, explained first; after a no, the
     * app's buttons. With "phone state" allowed too, the SIMs: for calls the phone accounts that can call, for texts
     * the active SIMs, with the phone's default marked (none marked: "Ask every time", so Maya asks).
     */
    override fun line(kind: CommsKind): Line {
        if (MayaService.get() == null) return Line.NONE
        val ready = when (kind) {
            CommsKind.CALL -> permitted(Manifest.permission.CALL_PHONE, PhoneToolActivity.CALL_PERMISSION)
            CommsKind.SMS -> permitted(Manifest.permission.SEND_SMS, PhoneToolActivity.SMS_PERMISSION)
            CommsKind.WHATSAPP -> false
        }
        if (!ready) return Line.NONE
        return Line(true, sims(kind))
    }

    /** The SIMs for [kind] (empty: one SIM, or Maya may not look; Android then uses its default or asks). */
    private fun sims(kind: CommsKind): List<Sims.Sim> {
        val tm = c.getSystemService(TelephonyManager::class.java) ?: return emptyList()
        val defaultId = if (kind == CommsKind.CALL) SubscriptionManager.getDefaultVoiceSubscriptionId()
        else SubscriptionManager.getDefaultSmsSubscriptionId()
        val slots = try {
            tm.activeModemCount
        } catch (e: Exception) {
            1
        }
        if (slots < 2) return emptyList()
        if (c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            // a default is set: Android uses it, no need to look. None set: ask once to see the SIMs
            if (defaultId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) return emptyList()
            if (!permitted(Manifest.permission.READ_PHONE_STATE, PhoneToolActivity.SIMS_PERMISSION)) return emptyList()
        }
        return try {
            val sm = c.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
            val subs = sm.activeSubscriptionInfoList.orEmpty()
            if (kind == CommsKind.CALL) {
                val tc = c.getSystemService(TelecomManager::class.java) ?: return emptyList()
                handles.clear()
                tc.callCapablePhoneAccounts.mapNotNull { h ->
                    val id = try {
                        tm.createForPhoneAccountHandle(h)?.subscriptionId ?: -1
                    } catch (e: Exception) {
                        -1
                    }
                    val info = subs.firstOrNull { it.subscriptionId == id } ?: return@mapNotNull null
                    handles[id.toString()] = h
                    Sims.Sim(id.toString(), Sims.label(info.simSlotIndex, info.displayName?.toString()), id == defaultId)
                }
            } else {
                subs.map { Sims.Sim(it.subscriptionId.toString(), Sims.label(it.simSlotIndex, it.displayName?.toString()), it.subscriptionId == defaultId) }
            }
        } catch (e: SecurityException) {
            emptyList()
        } catch (e: RuntimeException) {
            emptyList()
        }
    }

    /** The phone accounts read with the SIMs (subscription id → its account), for a call from a chosen SIM. */
    private val handles = java.util.concurrent.ConcurrentHashMap<String, PhoneAccountHandle>()

    override fun directCall(session: String, label: String, number: String, sim: String?): Direct {
        // AP-1, phone test 15: never from a text task, whatever was approved
        app.maya.approvals.SafetyMode.callRefusal(app.maya.approvals.TaskIntent.task(session))?.let { return Direct(Direct.Status.DENIED, it) }
        if (c.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) return Direct(Direct.Status.NO_PERMISSION)
        if (RunStop.isStopped(session)) return Direct(Direct.Status.DENIED, RunStop.STOPPED)
        val uri = Uri.fromParts("tel", number, null)
        val handle = sim?.let { handles[it] }
        return try {
            if (handle != null) {
                // AP-1, dual-SIM: from the SIM the phone uses by default or the one the user picked
                c.getSystemService(TelecomManager::class.java)!!.placeCall(uri, Bundle().apply {
                    putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                })
            } else {
                c.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Direct(Direct.Status.DONE)
        } catch (e: SecurityException) {
            Direct(Direct.Status.NO_PERMISSION)
        } catch (e: Exception) {
            Direct(Direct.Status.FAILED, "Maya couldn't start the call: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    /** AG-1, phone test 12: ends the call Maya placed (Android's call control: only with "answer and end calls" allowed). */
    @Suppress("DEPRECATION")
    override fun endCall(session: String): Boolean {
        if (c.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return false
        return try {
            c.getSystemService(TelecomManager::class.java)?.endCall() == true
        } catch (e: Exception) {
            false
        }
    }

    override fun directSms(session: String, name: String?, number: String, text: String, sim: String?): Direct {
        if (c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return Direct(Direct.Status.NO_PERMISSION)
        if (RunStop.isStopped(session)) return Direct(Direct.Status.DENIED, RunStop.STOPPED)
        return SmsSend.send(c, number, text, sim?.toIntOrNull())
    }

    /** Phone test 13: every name saved under the number (two contacts can share one; Maya then prefers the typed one). */
    override fun namesFor(number: String): List<String> = app.maya.approvals.PhoneContactBook.namesFor(c, number)

    /**
     * AP-1, phone test 13: the default SMS app on the conversation with [number], the words filled in, with
     * ACTION_SENDTO aimed at that one app (smsto: alone opened a chooser with WhatsApp in it).
     */
    override fun openSms(number: String, text: String): Boolean? {
        val pkg = defaultSmsApp() ?: return null
        val i = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))
            .putExtra("sms_body", text)
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            c.startActivity(i)
            Thread.sleep(1500) // (the conversation opens; the next read sees it)
            true
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } catch (e: Exception) { // (no such screen in that app: the smsto: link)
            null
        }
    }

    override fun defaultSmsApp(): String? = try {
        Telephony.Sms.getDefaultSmsPackage(c)
    } catch (e: Exception) {
        null
    }

    /**
     * AP-1, phone test 19b: the phone's sent SMS box, read for [text] to [number] since [since]. With READ_SMS, Maya
     * reads it itself; else Maya's shell helper (Background mode), when it is set up and running, reads it; else null
     * (the screen decides). Only the newest few rows, only to check this one message.
     */
    override fun smsSent(number: String?, text: String, since: Long): Boolean? {
        val rows = sentRows(since) ?: return null
        return SmsProof.matches(rows, number, text, since)
    }

    // AP-1, phone test 20: Maya's own "Let Maya send texts directly?" card, shown once, then Android's question
    override fun smsGranted(): Boolean? =
        c.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    override fun smsCardDue(): Boolean =
        !c.getSharedPreferences("maya_direct", Context.MODE_PRIVATE).getBoolean(SMS_CARD, false)

    override fun smsCardShown() {
        c.getSharedPreferences("maya_direct", Context.MODE_PRIVATE).edit().putBoolean(SMS_CARD, true).apply()
    }

    override fun requestSmsAccess(): Boolean {
        if (c.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) return true
        c.getSharedPreferences("maya_direct", Context.MODE_PRIVATE).edit()
            .putBoolean("asked_" + PhoneToolActivity.SMS_PERMISSION, true).apply()
        try {
            PhoneToolActivity.run(c, PhoneToolActivity.SMS_PERMISSION, null, 120)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return c.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
    }

    private fun sentRows(since: Long): List<SmsProof.Row>? {
        if (c.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            return try {
                val out = ArrayList<SmsProof.Row>()
                c.contentResolver.query(
                    Telephony.Sms.Sent.CONTENT_URI,
                    arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                    Telephony.Sms.DATE + " >= ?", arrayOf(since.toString()), Telephony.Sms.DATE + " DESC",
                )?.use { cur ->
                    while (cur.moveToNext() && out.size < 20) out += SmsProof.Row(cur.getString(0), cur.getString(1), cur.getLong(2))
                }
                out
            } catch (e: Exception) {
                null
            }
        }
        return try {
            if (!Background.setUp(c) || !Background.alive(c)) return null
            val r = Background.exec(c, "content query --uri content://sms/sent --projection 'date:hex(address):hex(body)' " +
                "--where 'date >= $since' --sort 'date DESC'", 8)
            if (r[0] != "0") null else SmsProof.parseShell(r[1]).take(20)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * r35: the newest images in the gallery (MediaStore, newest DATE_ADDED first). Android's Photos permission is asked
     * where it isn't given (no card when it is; Android itself stops asking after the user's second no). Null: not
     * allowed, or the gallery couldn't be read.
     */
    override fun galleryImages(limit: Int): List<app.maya.lite.GalleryPick.Image>? {
        val perm = PhoneToolActivity.photosPermission()
        if (c.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            try {
                PhoneToolActivity.run(c, PhoneToolActivity.PHOTOS_PERMISSION, null, 120)
            } catch (e: InterruptedException) {
                return null
            }
            if (c.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) return null
        }
        val base = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val cols = arrayOf(
            android.provider.MediaStore.Images.Media._ID,
            android.provider.MediaStore.Images.Media.DISPLAY_NAME,
            android.provider.MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            android.provider.MediaStore.Images.Media.RELATIVE_PATH,
            android.provider.MediaStore.Images.Media.DATE_ADDED,
            android.provider.MediaStore.Images.Media.MIME_TYPE,
            android.provider.MediaStore.Images.Media.SIZE,
        )
        return try {
            val out = mutableListOf<app.maya.lite.GalleryPick.Image>()
            c.contentResolver.query(base, cols, null, null, android.provider.MediaStore.Images.Media.DATE_ADDED + " DESC")?.use { cur ->
                while (cur.moveToNext() && out.size < limit) {
                    val id = cur.getLong(0)
                    out += app.maya.lite.GalleryPick.Image(
                        id = id,
                        name = cur.getString(1).orEmpty(),
                        bucket = cur.getString(2).orEmpty(),
                        path = cur.getString(3).orEmpty(),
                        dateAdded = cur.getLong(4),
                        mime = cur.getString(5).orEmpty(),
                        uri = android.content.ContentUris.withAppendedId(base, id).toString(),
                        size = if (cur.isNull(6)) 1 else cur.getLong(6),
                    )
                }
            } ?: return null
            out
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Has the user given this permission? The first time, Maya explains why and Android asks (PhoneToolActivity);
     * after a no, Maya doesn't ask again by itself (the user can allow it in Android's settings) and taps the app.
     */
    private fun permitted(perm: String, job: String): Boolean {
        if (c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return true
        val sp = c.getSharedPreferences("maya_direct", Context.MODE_PRIVATE)
        if (sp.getBoolean("asked_$job", false)) return false
        sp.edit().putBoolean("asked_$job", true).apply()
        val r = try {
            PhoneToolActivity.run(c, job, null, 120)
        } catch (e: InterruptedException) {
            null
        }
        return r == true && c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }

    /** Runs [f] as the chat's own tool call would (the card then belongs to that chat, and its Stop takes it down). */
    private fun <T> asCaller(session: String, f: () -> T): T {
        McpServer.CALLER_CHAT.set(session)
        McpServer.CALLER_KEY.set(session)
        try {
            return f()
        } finally {
            McpServer.CALLER_CHAT.remove()
            McpServer.CALLER_KEY.remove()
        }
    }

    /** AG-9, AP-1, phone test 11: the user's Install answer covers the Play Store's Install button once (Guard). */
    override fun preApprove(session: String, summary: String) {
        asCaller(session) { Guard.approved(summary) }
    }

    /** AP-1, phone test 15: the user's OK for a picture covers WhatsApp's picture Send taps (Guard); "" ends it. */
    override fun preApprovePicture(session: String, pkg: String) {
        asCaller(session) { Guard.approvedPicture(pkg.ifBlank { null }) }
    }

    /** AG-9: the app is on the phone now (its known package, or the one launchable app its name means). */
    override fun installed(app: String): Boolean? {
        val k = AppFinder.known(app)
        for (p in listOfNotNull(k?.pkg) + (k?.also ?: emptyList())) {
            try {
                c.packageManager.getPackageInfo(p, 0)
                return true
            } catch (e: PackageManager.NameNotFoundException) {
            }
        }
        return AppFinder.resolve(app, apps(c)) is AppFinder.Match.One
    }

    // PC-2, phone test 12: apps that read blank on the hidden screen on this phone go to the real screen next time
    override fun hiddenScreenFails(app: String): Boolean =
        c.getSharedPreferences(HIDDEN, Context.MODE_PRIVATE).getBoolean(app, false)

    override fun rememberHiddenScreenFails(app: String) {
        c.getSharedPreferences(HIDDEN, Context.MODE_PRIVATE).edit().putBoolean(app, true).apply()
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

    companion object {
        private const val HIDDEN = "maya_hidden_screen_apps"

        /** AP-1, phone test 20: the "Let Maya send texts directly?" card was shown (once). */
        private const val SMS_CARD = "sms_card_shown"

        /** AG-9: the launchable apps on the phone (Android's launcher list), for AppFinder. */
        @JvmStatic
        fun apps(c: Context): List<AppFinder.App> = try {
            val pm = c.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { AppFinder.App(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                .distinctBy { it.pkg }
        } catch (e: Exception) {
            emptyList()
        }
        private const val WHATSAPP = "com.whatsapp"
    }
}
