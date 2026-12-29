package de.feuerwehr.einsatzapp.data

import android.content.Context

/** Merkt je Einsatz, welche Rückmeldungen auf diesem Tablet schon gesehen wurden. */
object RueckmeldungSeenStore {
    private const val PREFS = "rueckmeldung_seen"

    fun lastSeenId(context: Context, alarmId: Long): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(key(alarmId), 0L)

    fun markSeen(context: Context, alarmId: Long, lastId: Long) {
        if (alarmId <= 0L || lastId <= 0L) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = prefs.getLong(key(alarmId), 0L)
        if (lastId > current) {
            prefs.edit().putLong(key(alarmId), lastId).apply()
        }
    }

    fun unseenCount(
        context: Context,
        alarmId: Long,
        messages: List<RueckmeldungDto>,
        currentUserId: Long,
    ): Int {
        val lastSeen = lastSeenId(context, alarmId)
        return messages.count { row ->
            row.id > lastSeen && (row.userId == null || row.userId != currentUserId)
        }
    }

    fun latestId(messages: List<RueckmeldungDto>): Long =
        messages.maxOfOrNull { it.id } ?: 0L

    private fun key(alarmId: Long): String = "alarm_$alarmId"
}
