package de.feuerwehr.einsatzapp.data

import android.content.Context
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import java.util.UUID

data class OfflineMutation(
    val id: String = UUID.randomUUID().toString(),
    val alarmId: Long,
    val unitId: Long,
    val type: String,
    val personId: Long? = null,
    val vehicleId: Long? = null,
    val role: String? = null,
    val enabled: Boolean? = null,
    val text: String? = null,
    val photoId: Long? = null,
    val photoFile: String? = null,
    val photoName: String? = null,
    val photoMime: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

class OfflineIncidentStore(context: Context) {
    private val appContext = context.applicationContext
    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val detailAdapter = moshi.adapter(IncidentDetailResponse::class.java)
    private val alarmsAdapter = moshi.adapter<List<DiveraAlarmSummary>>(
        Types.newParameterizedType(List::class.java, DiveraAlarmSummary::class.java),
    )
    private val queueAdapter = moshi.adapter<List<OfflineMutation>>(
        Types.newParameterizedType(List::class.java, OfflineMutation::class.java),
    )
    private val root = File(appContext.filesDir, "offline-einsatz")
    private val cacheDir = File(root, "cache")
    private val photoDir = File(root, "photos")
    private val queueFile = File(root, "queue.json")
    private val alarmsFile = File(root, "alarms.json")
    private val lock = Any()

    fun saveDetail(alarmId: Long, detail: IncidentDetailResponse) {
        synchronized(lock) {
            cacheDir.mkdirs()
            File(cacheDir, "$alarmId.json").writeText(detailAdapter.toJson(detail))
        }
    }

    fun loadDetail(alarmId: Long): IncidentDetailResponse? {
        synchronized(lock) {
            val file = File(cacheDir, "$alarmId.json")
            if (!file.exists()) {
                return null
            }
            return runCatching { detailAdapter.fromJson(file.readText()) }.getOrNull()
        }
    }

    fun saveAlarms(alarms: List<DiveraAlarmSummary>) {
        synchronized(lock) {
            root.mkdirs()
            alarmsFile.writeText(alarmsAdapter.toJson(alarms))
        }
    }

    fun loadAlarms(): List<DiveraAlarmSummary> {
        synchronized(lock) {
            if (!alarmsFile.exists()) {
                return emptyList()
            }
            return runCatching { alarmsAdapter.fromJson(alarmsFile.readText()).orEmpty() }.getOrDefault(emptyList())
        }
    }

    fun enqueue(mutation: OfflineMutation) {
        synchronized(lock) {
            val next = loadQueueLocked() + mutation
            saveQueueLocked(next)
        }
    }

    fun replaceQueue(mutations: List<OfflineMutation>) {
        synchronized(lock) {
            saveQueueLocked(mutations)
        }
    }

    fun loadQueue(): List<OfflineMutation> = synchronized(lock) { loadQueueLocked() }

    fun pendingFor(alarmId: Long): List<OfflineMutation> = loadQueue().filter { it.alarmId == alarmId }

    fun pendingCount(): Int = loadQueue().size

    fun savePhotoBytes(bytes: ByteArray): String {
        synchronized(lock) {
            photoDir.mkdirs()
            val name = UUID.randomUUID().toString() + ".bin"
            File(photoDir, name).writeBytes(bytes)
            return name
        }
    }

    fun loadPhotoBytes(fileName: String): ByteArray? {
        synchronized(lock) {
            val file = File(photoDir, fileName)
            return if (file.exists()) file.readBytes() else null
        }
    }

    fun deletePhotoFile(fileName: String?) {
        if (fileName.isNullOrBlank()) {
            return
        }
        synchronized(lock) {
            File(photoDir, fileName).delete()
        }
    }

    private fun loadQueueLocked(): List<OfflineMutation> {
        if (!queueFile.exists()) {
            return emptyList()
        }
        return runCatching { queueAdapter.fromJson(queueFile.readText()).orEmpty() }.getOrDefault(emptyList())
    }

    private fun saveQueueLocked(mutations: List<OfflineMutation>) {
        root.mkdirs()
        queueFile.writeText(queueAdapter.toJson(mutations))
    }
}
