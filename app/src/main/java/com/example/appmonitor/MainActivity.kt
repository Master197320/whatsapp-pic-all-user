package com.example.appmonitor

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class MainActivity : AppCompatActivity() {
    private lateinit var setupLayout: LinearLayout
    private lateinit var webView: WebView
    private lateinit var permissionLayout: LinearLayout
    private lateinit var expiredLayout: LinearLayout
    private lateinit var expiredTextView: TextView
    private lateinit var switchAccessibility: Switch
    private lateinit var switchBattery: Switch

    private val handler = Handler(Looper.getMainLooper())
    private var isMonitoring = false

    private val setupUnlockPassword = "Saliman@@$$12"
    private val expectedCertSha256 = "5DC991074B311AB93732EA67BD03CF07DB681007039E4A3178E5DB05EE10DA26"

    private fun prefs() = getSharedPreferences("app_monitor_prefs", Context.MODE_PRIVATE)

    private fun hasSavedServerLink(): Boolean {
        val savedB64 = prefs().getString("saved_cfg_base64", "") ?: ""
        return savedB64.isNotBlank()
    }

    private fun normalizeToBase64(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return Base64.encodeToString(trimmed.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
        return try {
            val decoded = String(Base64.decode(trimmed, Base64.DEFAULT), Charsets.UTF_8).trim()
            if (decoded.startsWith("http://", ignoreCase = true) || decoded.startsWith("https://", ignoreCase = true)) {
                Base64.encodeToString(decoded.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun saveBase64Permanently(b64Value: String) {
        prefs().edit()
            .putString("saved_cfg_base64", b64Value.trim())
            .putBoolean("permanent_setup_done", true)
            .apply()
    }

    private fun resolveConfigUrl(): String? {
        val savedB64 = prefs().getString("saved_cfg_base64", "") ?: ""
        if (savedB64.isBlank()) return null
        return try {
            val decoded = String(Base64.decode(savedB64, Base64.DEFAULT), Charsets.UTF_8).trim()
            if (decoded.isNotBlank()) decoded else null
        } catch (_: Exception) {
            null
        }
    }

    private fun currentCertSha256(): String? {
        return try {
            val bytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNATURES
                )
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (bytes == null) return null
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            digest.joinToString("") { "%02X".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun isAppTampered(): Boolean {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable || packageName != "com.example.appmonitor") {
            return true
        }
        if (expectedCertSha256.isNotBlank()) {
            val actual = currentCertSha256()
            if (actual == null || !actual.equals(expectedCertSha256.trim(), ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    private val checkTaskRunnable = object : Runnable {
        override fun run() {
            if (isMonitoring) {
                if (isAnotherAppLaunched()) {
                    finishAndRemoveTask()
                } else {
                    handler.postDelayed(this, 1000)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        buildSetupScreen()

        expiredLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(60, 120, 60, 120)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }

        expiredTextView = TextView(this).apply {
            text = "ستاسو پلان ختم شوی دی"
            textSize = 20f
            gravity = Gravity.CENTER
        }
        expiredLayout.addView(expiredTextView)

        permissionLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(50, 100, 50, 50)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }

        val titleTextView = TextView(this).apply {
            text = "Required Permissions"
            textSize = 22f
            setPadding(0, 0, 0, 40)
            gravity = Gravity.CENTER
        }
        permissionLayout.addView(titleTextView)

        val rowAccessibility = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 20, 0, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val textAccessibility = TextView(this).apply {
            text = "Accessibility Permission"
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        }

        switchAccessibility = Switch(this).apply {
            isClickable = false
        }

        rowAccessibility.addView(textAccessibility)
        rowAccessibility.addView(switchAccessibility)
        permissionLayout.addView(rowAccessibility)

        val rowBattery = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 20, 0, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                requestBatteryOptimizationExemption()
            }
        }

        val textBattery = TextView(this).apply {
            text = "Battery Optimization Exemption"
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        }

        switchBattery = Switch(this).apply {
            isClickable = false
        }

        rowBattery.addView(textBattery)
        rowBattery.addView(switchBattery)
        permissionLayout.addView(rowBattery)

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            webViewClient = WebViewClient()
            settings.javaScriptEnabled = true
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        }

        setupDownloadListener()

        rootLayout.addView(setupLayout)
        rootLayout.addView(expiredLayout)
        rootLayout.addView(permissionLayout)
        rootLayout.addView(webView)
        setContentView(rootLayout)

        if (isAppTampered()) {
            finishAffinity()
            return
        }

        checkAndLoadApp()
    }

    private fun buildSetupScreen() {
        setupLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(55, 90, 55, 90)
            setBackgroundColor(Color.parseColor("#F3F4F6"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(45, 50, 45, 50)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = 28f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val heading = TextView(this).apply {
            text = "لومړنی تنظیم"
            textSize = 20f
            setTextColor(Color.parseColor("#111827"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 28)
        }

        val passwordInput = EditText(this).apply {
            hint = "پاسورډ ولیکئ"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(28, 24, 28, 24)
            setTextColor(Color.parseColor("#111827"))
            setHintTextColor(Color.parseColor("#6B7280"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F9FAFB"))
                setStroke(2, Color.parseColor("#D1D5DB"))
                cornerRadius = 16f
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = 22
            layoutParams = lp
        }

        val verifyBtn = Button(this).apply {
            text = "تایید"
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2563EB"))
                cornerRadius = 16f
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = 28
            layoutParams = lp
        }

        val urlSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val urlInput = EditText(this).apply {
            hint = "د سرور لینک یا Base64 ولیکئ"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
            setPadding(28, 24, 28, 24)
            setTextColor(Color.parseColor("#111827"))
            setHintTextColor(Color.parseColor("#6B7280"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F9FAFB"))
                setStroke(2, Color.parseColor("#D1D5DB"))
                cornerRadius = 16f
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = 22
            layoutParams = lp
        }

        val saveBtn = Button(this).apply {
            text = "Save"
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#16A34A"))
                cornerRadius = 16f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val statusText = TextView(this).apply {
            text = ""
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#DC2626"))
            setPadding(0, 20, 0, 0)
        }

        verifyBtn.setOnClickListener {
            val enteredPass = passwordInput.text.toString().trim()
            if (enteredPass == setupUnlockPassword) {
                statusText.text = ""
                passwordInput.isEnabled = false
                verifyBtn.isEnabled = false
                urlSection.visibility = View.VISIBLE
            } else {
                statusText.setTextColor(Color.parseColor("#DC2626"))
                statusText.text = "پاسورډ ناسم دی"
            }
        }

        saveBtn.setOnClickListener {
            val rawUrlOrB64 = urlInput.text.toString().trim()
            val b64 = normalizeToBase64(rawUrlOrB64)
            if (b64 == null) {
                statusText.setTextColor(Color.parseColor("#DC2626"))
                statusText.text = "مهرباني وکړئ سم سرور لینک یا Base64 ولیکئ"
                return@setOnClickListener
            }

            saveBase64Permanently(b64)
            setupLayout.visibility = View.GONE
            checkAndLoadApp()
        }

        urlSection.addView(urlInput)
        urlSection.addView(saveBtn)

        card.addView(heading)
        card.addView(passwordInput)
        card.addView(verifyBtn)
        card.addView(urlSection)
        card.addView(statusText)

        setupLayout.addView(card)
    }

    private fun setupDownloadListener() {
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                if (url.startsWith("blob:")) {
                    return@setDownloadListener
                }

                val request = DownloadManager.Request(Uri.parse(url))
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrBlank()) {
                    request.addRequestHeader("Cookie", cookies)
                }
                if (!userAgent.isNullOrBlank()) {
                    request.addRequestHeader("User-Agent", userAgent)
                }

                val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                val isVideo = (mimeType?.startsWith("video/", ignoreCase = true) == true) ||
                    fileName.endsWith(".mp4", ignoreCase = true) ||
                    fileName.endsWith(".mkv", ignoreCase = true) ||
                    fileName.endsWith(".webm", ignoreCase = true)

                val targetDir = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_DOWNLOADS
                request.setDestinationInExternalPublicDir(targetDir, "AppMonitor/$fileName")
                request.setMimeType(mimeType)
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                request.allowScanningByMediaScanner()

                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isAppTampered()) {
            finishAffinity()
            return
        }
        checkAndLoadApp()
        if (hasSavedServerLink()) {
            isMonitoring = true
            handler.post(checkTaskRunnable)
        }
    }

    override fun onPause() {
        super.onPause()
        isMonitoring = false
        handler.removeCallbacks(checkTaskRunnable)
    }

    private fun showPlanExpired(message: String?) {
        webView.stopLoading()
        webView.visibility = View.GONE
        permissionLayout.visibility = View.GONE
        setupLayout.visibility = View.GONE
        expiredTextView.text = if (!message.isNullOrBlank()) message else "ستاسو پلان ختم شوی دی"
        expiredLayout.visibility = View.VISIBLE
    }

    private fun checkAndLoadApp() {
        if (!hasSavedServerLink()) {
            webView.stopLoading()
            webView.visibility = View.GONE
            permissionLayout.visibility = View.GONE
            expiredLayout.visibility = View.GONE
            setupLayout.visibility = View.VISIBLE
            return
        }

        setupLayout.visibility = View.GONE

        val isAccessibilityGranted = isAccessibilityServiceEnabled()
        val isBatteryGranted = isBatteryOptimizationIgnored()

        switchAccessibility.isChecked = isAccessibilityGranted
        switchBattery.isChecked = isBatteryGranted

        if (!isAccessibilityGranted || !isBatteryGranted) {
            expiredLayout.visibility = View.GONE
            webView.visibility = View.GONE
            permissionLayout.visibility = View.VISIBLE
        } else {
            expiredLayout.visibility = View.GONE
            permissionLayout.visibility = View.GONE
            webView.visibility = View.VISIBLE
            loadConfigFromServer()
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expectedService = "$packageName/${MonitorAccessibilityService::class.java.name}"
        val expectedServiceSimple = "$packageName/.MonitorAccessibilityService"
        return enabledServices.contains(expectedService) || enabledServices.contains(expectedServiceSimple)
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            return pm.isIgnoringBatteryOptimizations(packageName)
        }
        return true
    }

    private fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            }
        }
    }

    private fun isAnotherAppLaunched(): Boolean {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        @Suppress("DEPRECATION")
        val tasks = activityManager.getRunningTasks(1)
        if (tasks.isNotEmpty()) {
            val topActivity = tasks[0].topActivity
            val currentPackage = topActivity?.packageName
            if (currentPackage != null && currentPackage != packageName && currentPackage != "com.android.systemui") {
                return true
            }
        }
        return false
    }

    private fun loadConfigFromServer() {
        Thread {
            try {
                val configUrl = resolveConfigUrl()
                if (configUrl.isNullOrBlank()) {
                    runOnUiThread {
                        checkAndLoadApp()
                    }
                    return@Thread
                }

                val url = URL(configUrl)
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 10000
                conn.readTimeout = 10000

                val responseString = conn.inputStream.bufferedReader().use { it.readText() }
                val jsonObject = JSONObject(responseString)

                val isExpired = jsonObject.optBoolean("expired", false)
                val isActive = jsonObject.optBoolean("active", true)
                val stopSending = jsonObject.optBoolean("stop_sending", false)
                val expiryMessage = jsonObject.optString("expiry_message", "ستاسو پلان ختم شوی دی")

                if (isExpired || !isActive || stopSending) {
                    runOnUiThread {
                        showPlanExpired(expiryMessage)
                    }
                    return@Thread
                }

                val webUrl = jsonObject.optString("urlweb", "https://www.google.com")
                runOnUiThread {
                    expiredLayout.visibility = View.GONE
                    webView.visibility = View.VISIBLE
                    webView.loadUrl(webUrl)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                runOnUiThread {
                    showPlanExpired("له سرور سره اړیکه ونیول شوه")
                }
            }
        }.start()
    }
}
