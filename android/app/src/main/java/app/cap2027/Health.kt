package app.cap2027

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.Period
import java.time.ZoneId
import java.time.ZoneOffset

/** Lit Health Connect (Samsung Health, Google Fit, Mi Fitness, Garmin… y déposent leurs données) et l'envoie à Cap 2027. */
object Health {
    private const val API = "https://cap2027.cap2027-resolution.workers.dev"
    private const val DAYS = 14L

    val PERMISSIONS = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
    )

    fun sdk(c: Context): Int = HealthConnectClient.getSdkStatus(c)

    suspend fun status(c: Context): String = when (sdk(c)) {
        HealthConnectClient.SDK_AVAILABLE -> {
            val granted = HealthConnectClient.getOrCreate(c).permissionController.getGrantedPermissions()
            if (granted.containsAll(PERMISSIONS)) "ok" else if (granted.isNotEmpty()) "some" else "denied"
        }
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "update"
        else -> "install"
    }

    private fun iso(t: Instant, off: ZoneOffset?): String =
        OffsetDateTime.ofInstant(t, off ?: ZoneId.systemDefault().rules.getOffset(t)).toString()

    suspend fun sync(c: Context, id: String): String {
        val hc = HealthConnectClient.getOrCreate(c)
        val granted = hc.permissionController.getGrantedPermissions()
        val zone = ZoneId.systemDefault()
        val firstDay = LocalDate.now(zone).minusDays(DAYS - 1)
        val from = firstDay.atStartOfDay(zone).toInstant()
        val to = Instant.now()
        val body = JSONObject().put("timezone", zone.id).put("app_version", "cap2027-android")

        // Pas : un total par jour, déjà dédoublonné par Health Connect (téléphone + montre ne comptent pas deux fois).
        val steps = JSONArray()
        if (HealthPermission.getReadPermission(StepsRecord::class) in granted) {
            val res = hc.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
                metrics = setOf(StepsRecord.COUNT_TOTAL),
                timeRangeFilter = TimeRangeFilter.between(firstDay.atStartOfDay(), java.time.LocalDateTime.now(zone)),
                timeRangeSlicer = Period.ofDays(1)))
            for (b in res) {
                val n = b.result[StepsRecord.COUNT_TOTAL] ?: continue
                val day = b.startTime.toLocalDate()
                steps.put(JSONObject().put("count", n)
                    .put("start_time", OffsetDateTime.of(b.startTime, zone.rules.getOffset(b.startTime)).toString())
                    .put("metadata", JSONObject().put("id", "agg-$day")))
            }
        }
        body.put("steps", steps)

        // Sommeil : on fusionne les nuits qui se chevauchent (montre + téléphone) et on enlève les moments éveillés.
        val sleep = JSONArray()
        if (HealthPermission.getReadPermission(SleepSessionRecord::class) in granted) {
            val all = readAll(hc, SleepSessionRecord::class, from.minusSeconds(86400), to)
            val byDay = all.groupBy { it.endTime.atZone(it.endZoneOffset ?: zone).toLocalDate() }
            for ((day, list) in byDay) {
                val iv = list.map { it.startTime.epochSecond to it.endTime.epochSecond }.sortedBy { it.first }
                var total = 0L; var cs = -1L; var ce = -1L
                for ((s, e) in iv) { if (s > ce) { if (ce > cs) total += ce - cs; cs = s; ce = e } else if (e > ce) ce = e }
                if (ce > cs) total += ce - cs
                val longest = list.maxBy { it.endTime.epochSecond - it.startTime.epochSecond }
                val awake = longest.stages.filter { it.stage == SleepSessionRecord.STAGE_TYPE_AWAKE || it.stage == SleepSessionRecord.STAGE_TYPE_OUT_OF_BED || it.stage == SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED }
                    .sumOf { it.endTime.epochSecond - it.startTime.epochSecond }
                val sec = (total - awake).coerceAtLeast(0)
                sleep.put(JSONObject().put("session_end_time", iso(longest.endTime, longest.endZoneOffset))
                    .put("duration_seconds", sec).put("metadata", JSONObject().put("id", "night-$day")))
            }
        }
        body.put("sleep", sleep)

        // Séances de sport : on garde une seule séance quand deux applis enregistrent la même.
        val ex = JSONArray()
        if (HealthPermission.getReadPermission(ExerciseSessionRecord::class) in granted) {
            val canDist = HealthPermission.getReadPermission(DistanceRecord::class) in granted
            val kept = mutableListOf<ExerciseSessionRecord>()
            for (r in readAll(hc, ExerciseSessionRecord::class, from, to).sortedByDescending { it.endTime.epochSecond - it.startTime.epochSecond }) {
                val s = r.startTime.epochSecond; val e = r.endTime.epochSecond
                val dup = kept.any { k -> val o = minOf(e, k.endTime.epochSecond) - maxOf(s, k.startTime.epochSecond); o > (e - s) / 2 }
                if (!dup) kept += r
            }
            for (r in kept) {
                val o = JSONObject().put("type", sport(r.exerciseType))
                    .put("start_time", iso(r.startTime, r.startZoneOffset)).put("end_time", iso(r.endTime, r.endZoneOffset))
                    .put("duration_seconds", r.endTime.epochSecond - r.startTime.epochSecond)
                    .put("metadata", JSONObject().put("id", r.metadata.id))
                if (canDist) runCatching {
                    val m = hc.aggregate(AggregateRequest(setOf(DistanceRecord.DISTANCE_TOTAL), TimeRangeFilter.between(r.startTime, r.endTime)))[DistanceRecord.DISTANCE_TOTAL]?.inMeters
                    if (m != null && m > 50) o.put("distance_meters", m)
                }
                ex.put(o)
            }
        }
        body.put("exercise", ex)

        val conn = (URL("$API/h/$id").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15000; readTimeout = 20000
            setRequestProperty("Content-Type", "application/json")
        }
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        conn.disconnect()
        c.getSharedPreferences("cap", 0).edit().putLong("lastSync", System.currentTimeMillis()).apply()
        return JSONObject().put("ok", code == 200).put("steps", steps.length()).put("sleep", sleep.length()).put("ex", ex.length()).toString()
    }

    private suspend fun <T : androidx.health.connect.client.records.Record> readAll(hc: HealthConnectClient, k: kotlin.reflect.KClass<T>, from: Instant, to: Instant): List<T> {
        val out = mutableListOf<T>(); var token: String? = null
        do {
            val r = hc.readRecords(ReadRecordsRequest(k, TimeRangeFilter.between(from, to), pageSize = 1000, pageToken = token))
            out += r.records; token = r.pageToken
        } while (token != null && out.size < 5000)
        return out
    }

    private fun sport(t: Int): String = when (t) {
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "running"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "running_treadmill"
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "walking"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "hiking"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "biking"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "biking_stationary"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> "swimming_pool"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "swimming_open_water"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "strength_training"
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "weightlifting"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "yoga"
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "pilates"
        ExerciseSessionRecord.EXERCISE_TYPE_DANCING -> "dancing"
        ExerciseSessionRecord.EXERCISE_TYPE_SOCCER -> "soccer"
        ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL -> "basketball"
        ExerciseSessionRecord.EXERCISE_TYPE_TENNIS -> "tennis"
        ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "badminton"
        ExerciseSessionRecord.EXERCISE_TYPE_BOXING -> "boxing"
        ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS -> "martial_arts"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING -> "rowing"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "rowing_machine"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "elliptical"
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING -> "stair_climbing"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "high_intensity_interval_training"
        ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS -> "calisthenics"
        ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING -> "stretching"
        ExerciseSessionRecord.EXERCISE_TYPE_SKIING -> "skiing"
        ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING -> "snowboarding"
        ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL -> "volleyball"
        ExerciseSessionRecord.EXERCISE_TYPE_HANDBALL -> "handball"
        ExerciseSessionRecord.EXERCISE_TYPE_RUGBY -> "rugby"
        ExerciseSessionRecord.EXERCISE_TYPE_GOLF -> "golf"
        ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING -> "rock_climbing"
        else -> "other_workout"
    }
}
