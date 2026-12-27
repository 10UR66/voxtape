package tr.com.onurgorgulu.voxtape

import android.content.Context
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** Arayüz dili. Compose durumu olduğu için değişince ekran kendiliğinden yenilenir. */
object Lang {
    var turkish by mutableStateOf(true)
    val locale: Locale get() = if (turkish) TR else Locale.ENGLISH

    /**
     * İlk açılıştaki dil: Türkiye'de Türkçe, başka her yerde İngilizce.
     * Ülke SIM karttan, yoksa şebekeden, o da yoksa telefonun bölge ayarından alınır. İzin gerektirmez.
     */
    fun detect(c: Context): Boolean {
        val tm = c.getSystemService(TelephonyManager::class.java)
        return isTurkey(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
    }

    fun isTurkey(vararg countries: String?) = countries.firstOrNull { !it.isNullOrBlank() }.equals("tr", ignoreCase = true)
}

fun t(tr: String, en: String): String = if (Lang.turkish) tr else en
