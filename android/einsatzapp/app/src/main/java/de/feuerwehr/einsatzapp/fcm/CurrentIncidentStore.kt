package de.feuerwehr.einsatzapp.fcm

import android.content.Context

/** Merkt den gerade geöffneten Einsatz, damit ein Folgealarm nicht automatisch wechselt. */
object CurrentIncidentStore {
    private const val PREFS = "current_incident"
    private const val KEY_ALARM_ID = "alarm_id"

    fun save(context: Context, alarmId: Long) {
        if (alarmId <= 0L || alarmId == 999_001L) {
            clear(context)
            return
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_ALARM_ID, alarmId)
            .apply()
    }

    fun peek(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_ALARM_ID, 0L)

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ALARM_ID)
            .apply()
    }
}
