package uz.jarvis.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract.CommonDataKinds
import uz.jarvis.core.AppRef
import uz.jarvis.core.Contact
import uz.jarvis.core.Names
import uz.jarvis.core.Phone
import uz.jarvis.core.Refused
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Bitta so'rov uchun yaratiladi. Oynalar darhol ochilmaydi: boshqa ilova ochilganda Jarvis qulflanadi,
 * shuning uchun ular [silent] va [window] da yig'ilib, suhbat saqlangach ishga tushadi.
 */
class AndroidPhone(private val context: Context, private val host: Host) : Phone {
    /** Ikkalasi ham ishchi oqimda javobni kutadi. */
    interface Host {
        fun contactsAllowed(): Boolean

        /** Tanlangan qator raqami yoki -1. */
        fun choose(title: String, options: List<String>): Int
    }

    val silent = ArrayList<Intent>()
    var window: Intent? = null
        private set

    override fun alarm(hour: Int, minute: Int, label: String, days: List<DayOfWeek>) {
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        // java.util.Calendar: yakshanba = 1, dushanba = 2 ...
        if (days.isNotEmpty()) i.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days.map { it.value % 7 + 1 }))
        silent += i
    }

    override fun timer(seconds: Int, label: String) {
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        silent += i
    }

    override fun event(title: String, start: LocalDateTime, minutes: Int, place: String, notes: String) {
        val from = start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        show(
            Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, from)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, from + minutes * 60_000L)
                .putExtra(CalendarContract.Events.TITLE, title)
                .putExtra(CalendarContract.Events.EVENT_LOCATION, place)
                .putExtra(CalendarContract.Events.DESCRIPTION, notes),
        )
    }

    override fun contact(name: String): Contact {
        if (!host.contactsAllowed()) throw Refused("kontaktlarga ruxsat berilmadi. Foydalanuvchi raqamni aytsa ham bo'ladi.")
        val all = ArrayList<Contact>()
        context.contentResolver.query(
            CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(CommonDataKinds.Phone.DISPLAY_NAME, CommonDataKinds.Phone.NUMBER), null, null, null,
        )?.use { c ->
            while (c.moveToNext() && all.size < 20_000) {
                val n = c.getString(0)
                val p = c.getString(1)
                if (n != null && p != null) all += Contact(n, p)
            }
        }
        val found = Names.match(name, all) { it.name }.distinctBy { it.name to it.number.filter(Char::isDigit).takeLast(9) }
        return pick("Kimga?", found, "bunday kontakt topilmadi. Boshqa ism yoki raqam so'ra.") { "${it.name}\n${it.number}" }
    }

    override fun dial(number: String) = show(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))

    override fun sms(number: String, text: String) =
        show(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).putExtra("sms_body", text))

    override fun app(name: String): AppRef {
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .map { AppRef(it.loadLabel(pm).toString(), ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString()) }
        return pick("Qaysi ilova?", Names.match(name, apps) { it.label }, "bunday ilova topilmadi.") { it.label }
    }

    override fun open(app: AppRef) {
        val c = ComponentName.unflattenFromString(app.id) ?: throw Refused("ilova ochilmadi.")
        show(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(c))
    }

    override fun map(query: String) = show(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query))))

    override fun torch(on: Boolean) {
        val m = context.getSystemService(CameraManager::class.java)
        val id = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: throw Refused("telefonda chiroq yo'q.")
        m.setTorchMode(id, on)
    }

    override fun volume(percent: Int) {
        val m = context.getSystemService(AudioManager::class.java)
        val max = m.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        m.setStreamVolume(AudioManager.STREAM_MUSIC, (max * percent + 50) / 100, AudioManager.FLAG_SHOW_UI)
    }

    override fun battery(): String {
        val m = context.getSystemService(BatteryManager::class.java)
        return "${m.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%, " + if (m.isCharging) "quvvatlanmoqda" else "quvvatlanmayapti"
    }

    private fun show(i: Intent) {
        if (window != null) throw Refused("bir so'rovda bitta oyna ochiladi.")
        window = i
    }

    private fun <T> pick(title: String, found: List<T>, none: String, text: (T) -> String): T = when {
        found.isEmpty() -> throw Refused(none)
        found.size == 1 -> found[0]
        found.size > 30 -> throw Refused("juda ko'p moslik bor, aniqroq nom so'ra.")
        else -> found.getOrNull(host.choose(title, found.map(text))) ?: throw Refused("foydalanuvchi tanlamadi.")
    }
}
