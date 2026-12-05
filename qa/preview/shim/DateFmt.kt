package android.text.format

import android.content.Context

object DateFormat {
    @JvmStatic fun getTimeFormat(c: Context): java.text.DateFormat = java.text.SimpleDateFormat("HH:mm")
}
