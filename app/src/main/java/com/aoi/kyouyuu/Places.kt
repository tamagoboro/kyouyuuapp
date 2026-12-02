package com.aoi.kyouyuu

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** 自分で登録した場所（この端末だけに保存。家族には場所の名前しか送らない） */
data class Place(val id: String, val emoji: String, val name: String, val lat: Double, val lng: Double, val radius: Int) {
    val label: String get() = emoji + name

    fun toJson(): JSONObject = JSONObject().put("id", id).put("emoji", emoji).put("name", name)
        .put("lat", lat).put("lng", lng).put("radius", radius)

    fun distanceTo(lat2: Double, lng2: Double): Float {
        val r = FloatArray(1)
        Location.distanceBetween(lat, lng, lat2, lng2, r)
        return r[0]
    }

    companion object {
        fun from(o: JSONObject) = Place(
            o.optString("id", UUID.randomUUID().toString()), o.optString("emoji", "📍"), o.optString("name"),
            o.optDouble("lat"), o.optDouble("lng"), o.optInt("radius", 200),
        )
    }
}

object Places {
    const val MOVING = "🚃移動中"
    const val OTHER = "📍その他の場所"
    private const val MOVE_METERS = 400f

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("places", Context.MODE_PRIVATE)

    fun list(c: Context): List<Place> {
        val raw = sp(c).getString("list", "[]") ?: "[]"
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Place::from) }
        } catch (e: Exception) { emptyList() }
    }

    fun save(c: Context, list: List<Place>) {
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        sp(c).edit().putString("list", a.toString()).apply()
    }

    fun autoOn(c: Context): Boolean = sp(c).getBoolean("auto", false)
    fun setAutoOn(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("auto", v).apply()
        if (v) LocationWorker.schedule(c) else LocationWorker.cancel(c)
    }

    fun lastLabel(c: Context): String? = sp(c).getString("last_label", null)
    fun lastCheck(c: Context): Long = sp(c).getLong("last_check", 0L)
    fun lastError(c: Context): String? = sp(c).getString("last_error", null)

    fun hasForeground(c: Context): Boolean =
        granted(c, Manifest.permission.ACCESS_FINE_LOCATION) || granted(c, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasPrecise(c: Context): Boolean = granted(c, Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasBackground(c: Context): Boolean =
        Build.VERSION.SDK_INT < 29 || granted(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    private fun granted(c: Context, p: String) =
        ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    /** 今の場所を1回だけ取る（省電力の精度） */
    @SuppressLint("MissingPermission")
    suspend fun currentLocation(c: Context, precise: Boolean = false): Location? {
        if (!hasForeground(c)) return null
        val client = LocationServices.getFusedLocationProviderClient(c.applicationContext)
        val prio = if (precise && hasPrecise(c)) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        return try {
            val cts = CancellationTokenSource()
            withTimeoutOrNull(30_000) { client.getCurrentLocation(prio, cts.token).await() }
                ?: client.lastLocation.await()
        } catch (e: Exception) {
            null
        }
    }

    fun labelFor(c: Context, loc: Location): String {
        val hit = list(c)
            .map { it to it.distanceTo(loc.latitude, loc.longitude) }
            .filter { (p, d) -> d <= p.radius + minOf(loc.accuracy, 300f) }
            .minByOrNull { it.second }
        if (hit != null) return hit.first.label
        val s = sp(c)
        val pLat = s.getFloat("prev_lat", Float.NaN)
        val pLng = s.getFloat("prev_lng", Float.NaN)
        val pAt = s.getLong("prev_at", 0L)
        if (!pLat.isNaN() && System.currentTimeMillis() - pAt < TimeUnit.HOURS.toMillis(3)) {
            val r = FloatArray(1)
            Location.distanceBetween(pLat.toDouble(), pLng.toDouble(), loc.latitude, loc.longitude, r)
            if (r[0] > MOVE_METERS) return MOVING
        }
        return OTHER
    }

    /** 場所を調べて、変わっていたら家族に「今どこ」を送る。結果の表示を返す */
    suspend fun check(c: Context): String? {
        val app = c.applicationContext
        val s = sp(app)
        if (Prefs.token(app) == null) return null
        val loc = currentLocation(app)
        if (loc == null) {
            s.edit().putString("last_error", "場所を取れませんでした（位置情報がオフかも）").putLong("last_check", System.currentTimeMillis()).apply()
            return null
        }
        val label = labelFor(app, loc)
        s.edit()
            .putFloat("prev_lat", loc.latitude.toFloat()).putFloat("prev_lng", loc.longitude.toFloat())
            .putLong("prev_at", System.currentTimeMillis())
            .putLong("last_check", System.currentTimeMillis())
            .putString("last_label", label).remove("last_error")
            .apply()
        val me = Repo.cachedFeed(app)?.let { f -> f.members.firstOrNull { it.id == f.me } }
        if (me?.status != label) Repo.setStatus(app, label)
        return label
    }
}

/** 1時間に1回、場所を調べる */
class LocationWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!Places.autoOn(applicationContext)) return Result.success()
        Places.check(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "location"
        fun schedule(c: Context) {
            val req = PeriodicWorkRequestBuilder<LocationWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun runNow(c: Context) {
            WorkManager.getInstance(c).enqueue(OneTimeWorkRequestBuilder<LocationWorker>().build())
        }

        fun cancel(c: Context) {
            WorkManager.getInstance(c).cancelUniqueWork(NAME)
        }
    }
}
