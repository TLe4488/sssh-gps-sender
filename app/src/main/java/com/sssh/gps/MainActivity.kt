package com.sssh.gps

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var keyInput: EditText
    private lateinit var toggleBtn: Button

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val msg = intent?.getStringExtra("status") ?: return
            statusText.text = msg
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("sssh_prefs", Context.MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090D16"))
            setPadding(56, 80, 56, 56)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "SSSH-GPS SENDER"
            textSize = 22f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
            setPadding(0, 0, 0, 12)
        }

        val subtitle = TextView(this).apply {
            text = "Ứng dụng chạy ngầm đồng bộ vị trí gia đình"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 48)
        }

        statusText = TextView(this).apply {
            text = prefs.getString("last_status", "Chưa kích hoạt dịch vụ")
            textSize = 14f
            setTextColor(Color.parseColor("#34D399"))
            setPadding(36, 36, 36, 36)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = 28f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 36 }
        }

        keyInput = EditText(this).apply {
            hint = "Dán Supabase Anon Key (eyJ...)"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT
            setText(prefs.getString("anon_key", LocationService.DEFAULT_ANON_KEY))
            setPadding(36, 32, 36, 32)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                setStroke(2, Color.parseColor("#334155"))
                cornerRadius = 24f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 36 }
        }

        toggleBtn = Button(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
            setPadding(0, 36, 0, 36)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 24 }
        }

        val batteryBtn = Button(this).apply {
            text = "Tắt tối ưu hóa pin (Khuyên dùng 24/7)"
            textSize = 13f
            setTextColor(Color.parseColor("#93C5FD"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = 24f
            }
            setPadding(0, 28, 0, 28)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { requestIgnoreBatteryOptimization() }
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(statusText)
        root.addView(keyInput)
        root.addView(toggleBtn)
        root.addView(batteryBtn)
        setContentView(root)

        updateToggleButtonUI(prefs.getBoolean("is_running", false))

        toggleBtn.setOnClickListener {
            val currentRunning = prefs.getBoolean("is_running", false)
            if (!currentRunning) {
                val key = keyInput.text.toString().trim()
                if (key.isEmpty()) {
                    Toast.makeText(this, "Vui lòng nhập Supabase Anon Key", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                prefs.edit()
                    .putString("anon_key", key)
                    .putBoolean("is_running", true)
                    .apply()
                requestPermissionsAndStart()
            } else {
                prefs.edit().putBoolean("is_running", false).apply()
                stopService(Intent(this, LocationService::class.java))
                updateToggleButtonUI(false)
                statusText.text = "Đã tạm dừng dịch vụ"
            }
        }

        if (prefs.getBoolean("is_running", false) &&
            (prefs.getString("anon_key", LocationService.DEFAULT_ANON_KEY) ?: "").isNotEmpty()
        ) {
            requestPermissionsAndStart()
        }
    }

    private fun updateToggleButtonUI(running: Boolean) {
        if (running) {
            toggleBtn.text = "ĐANG CHẠY NGẦM (Bấm để dừng)"
            toggleBtn.background = GradientDrawable().apply {
                setColor(Color.parseColor("#DC2626"))
                cornerRadius = 28f
            }
        } else {
            toggleBtn.text = "BẮT ĐẦU THEO DÕI VỊ TRÍ"
            toggleBtn.background = GradientDrawable().apply {
                setColor(Color.parseColor("#2563EB"))
                cornerRadius = 28f
            }
        }
    }

    private fun requestPermissionsAndStart() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, "Vui lòng chọn 'Luôn cho phép' (Immer zulassen) ở màn hình tiếp theo", Toast.LENGTH_LONG).show()
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                102
            )
            return
        }

        ContextCompat.startForegroundService(this, Intent(this, LocationService::class.java))
        updateToggleButtonUI(true)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 || requestCode == 102) {
            requestPermissionsAndStart()
        }
    }

    private fun requestIgnoreBatteryOptimization() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } else {
            Toast.makeText(this, "Đã tắt tối ưu hóa pin cho SSSH-GPS ✓", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(LocationService.ACTION_STATUS_UPDATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statusReceiver, filter)
        }
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(statusReceiver)
    }
}
