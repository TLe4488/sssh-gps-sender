package com.sssh.gps

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.os.*
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*
import com.google.android.gms.tasks.CancellationTokenSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

class LocationService : Service() {

    companion object {
        const val SUPABASE_URL = "https://evfogukkbtqycguwuahr.supabase.co"
        const val DEFAULT_ANON_KEY = ""
        const val CHANNEL_ID = "sssh_gps_channel"
        const val NOTIF_ID = 1001
        const val ACTION_STATUS_UPDATE = "com.sssh.gps.STATUS_UPDATE"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var elapsedSec = 9999
    private var intervalSec = 900
    private var isTicking = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isTicking) return
            executor.execute {
                runSyncCycle()
            }
            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Đang chạy ngầm bảo vệ thiết bị"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isTicking) {
            isTicking = true
            elapsedSec = 9999
            handler.post(tickRunnable)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isTicking = false
        handler.removeCallbacks(tickRunnable)
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun getAnonKey(): String {
        val prefs = getSharedPreferences("sssh_prefs", Context.MODE_PRIVATE)
        val saved = prefs.getString("anon_key", "") ?: ""
        return saved.ifEmpty { DEFAULT_ANON_KEY }
    }

    private fun runSyncCycle() {
        val anonKey = getAnonKey()
        if (anonKey.isEmpty()) {
            broadcastStatus("Chưa nhập Supabase Key!")
            return
        }

        try {
            val getUrl = URL("$SUPABASE_URL/rest/v1/kid_config?id=eq.1&select=interval_sec,force_ping")
            val conn = (getUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("apikey", anonKey)
                setRequestProperty("Authorization", "Bearer $anonKey")
            }

            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONArray(body)
                if (arr.length() > 0) {
                    val obj = arr.getJSONObject(0)
                    intervalSec = obj.optInt("interval_sec", 900)
                    val forcePing = obj.optBoolean("force_ping", false)

                    elapsedSec += 30
                    if (elapsedSec >= intervalSec || forcePing) {
                        elapsedSec = 0
                        fetchAndPushLocation(anonKey, forcePing)
                    } else {
                        val remain = intervalSec - elapsedSec
                        broadcastStatus("Đang chạy • Lần gửi tới sau ${remain}s (Chu kỳ ${intervalSec}s)")
                    }
                }
            } else {
                broadcastStatus("Lỗi đọc cấu hình: HTTP ${conn.responseCode}")
            }
            conn.disconnect()
        } catch (e: Exception) {
            broadcastStatus("Mất kết nối mạng: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun fetchAndPushLocation(anonKey: String, wasForcePing: Boolean) {
        val cts = CancellationTokenSource()
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
            .addOnSuccessListener { location ->
                if (location != null) {
                    executor.execute {
                        sendRpcLocation(
                            anonKey = anonKey,
                            lat = location.latitude,
                            lng = location.longitude,
                            accuracy = location.accuracy.toDouble(),
                            speed = location.speed.toDouble(),
                            wasForcePing = wasForcePing
                        )
                    }
                } else {
                    fusedLocationClient.lastLocation.addOnSuccessListener { lastLoc ->
                        if (lastLoc != null) {
                            executor.execute {
                                sendRpcLocation(
                                    anonKey = anonKey,
                                    lat = lastLoc.latitude,
                                    lng = lastLoc.longitude,
                                    accuracy = lastLoc.accuracy.toDouble(),
                                    speed = lastLoc.speed.toDouble(),
                                    wasForcePing = wasForcePing
                                )
                            }
                        } else {
                            broadcastStatus("Không khóa được tín hiệu GPS")
                        }
                    }
                }
            }
    }

    private fun getBatteryLevel(): Int {
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }

    private fun sendRpcLocation(
        anonKey: String,
        lat: Double,
        lng: Double,
        accuracy: Double,
        speed: Double,
        wasForcePing: Boolean
    ) {
        try {
            val battery = getBatteryLevel()
            val payload = JSONObject().apply {
                put("p_lat", lat)
                put("p_lng", lng)
                put("p_accuracy", accuracy)
                put("p_speed", speed)
                put("p_battery", battery)
            }

            val postUrl = URL("$SUPABASE_URL/rest/v1/rpc/log_kid_location")
            val postConn = (postUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("apikey", anonKey)
                setRequestProperty("Authorization", "Bearer $anonKey")
                setRequestProperty("Content-Type", "application/json")
            }
            OutputStreamWriter(postConn.outputStream).use { it.write(payload.toString()) }
            val postCode = postConn.responseCode
            postConn.disconnect()

            if (wasForcePing) {
                val patchUrl = URL("$SUPABASE_URL/rest/v1/kid_config?id=eq.1")
                val patchConn = (patchUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "PATCH"
                    doOutput = true
                    setRequestProperty("apikey", anonKey)
                    setRequestProperty("Authorization", "Bearer $anonKey")
                    setRequestProperty("Content-Type", "application/json")
                }
                OutputStreamWriter(patchConn.outputStream).use {
                    it.write("""{"force_ping":false}""")
                }
                patchConn.responseCode
                patchConn.disconnect()
            }

            val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            if (postCode in 200..299) {
                val msg = "Đã gửi lúc $timeStr • Pin $battery% (Chu kỳ ${intervalSec}s)"
                broadcastStatus(msg)
                updateNotification(msg)
            } else {
                broadcastStatus("Lỗi gửi GPS: HTTP $postCode")
            }
        } catch (e: Exception) {
            broadcastStatus("Lỗi mạng khi gửi: ${e.message}")
        }
    }

    private fun broadcastStatus(msg: String) {
        getSharedPreferences("sssh_prefs", Context.MODE_PRIVATE)
            .edit().putString("last_status", msg).apply()
        val intent = Intent(ACTION_STATUS_UPDATE).apply {
            putExtra("status", msg)
            setPackage(packageName)
        }
        sendBroadcast(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Dịch vụ đồng bộ vị trí",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SSSH-GPS")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(text))
    }
}
