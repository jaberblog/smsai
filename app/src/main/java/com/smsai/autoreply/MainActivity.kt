package com.smsai.autoreply

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var db: Db

    private lateinit var swEnabled: SwitchMaterial
    private lateinit var swKeepAlive: SwitchMaterial
    private lateinit var etBaseUrl: EditText
    private lateinit var etApiKey: EditText
    private lateinit var etModel: EditText
    private lateinit var etMaxTokens: EditText
    private lateinit var etMemory: EditText
    private lateinit var etSystemPrompt: EditText
    private lateinit var etNewNumber: EditText
    private lateinit var tvPerm: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var llContacts: LinearLayout
    private lateinit var btnFetchModels: Button
    private lateinit var btnTest: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = Prefs(this)
        db = Db.get(this)

        swEnabled = findViewById(R.id.swEnabled)
        swKeepAlive = findViewById(R.id.swKeepAlive)
        etBaseUrl = findViewById(R.id.etBaseUrl)
        etApiKey = findViewById(R.id.etApiKey)
        etModel = findViewById(R.id.etModel)
        etMaxTokens = findViewById(R.id.etMaxTokens)
        etMemory = findViewById(R.id.etMemory)
        etSystemPrompt = findViewById(R.id.etSystemPrompt)
        etNewNumber = findViewById(R.id.etNewNumber)
        tvPerm = findViewById(R.id.tvPerm)
        tvEmpty = findViewById(R.id.tvEmpty)
        llContacts = findViewById(R.id.llContacts)
        btnFetchModels = findViewById(R.id.btnFetchModels)
        btnTest = findViewById(R.id.btnTest)

        loadPrefs()

        swEnabled.setOnCheckedChangeListener { _, checked ->
            prefs.enabled = checked
            KeepAlive.apply(this)
        }
        swKeepAlive.setOnCheckedChangeListener { _, checked ->
            prefs.keepAlive = checked
            KeepAlive.apply(this)
        }

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            if (saveFields()) toast("ذخیره شد ✅")
        }
        btnFetchModels.setOnClickListener { fetchModels() }
        btnTest.setOnClickListener { testApi() }
        findViewById<Button>(R.id.btnPerms).setOnClickListener { requestPerms() }
        findViewById<Button>(R.id.btnBattery).setOnClickListener { askBatteryWhitelist() }
        findViewById<Button>(R.id.btnAppInfo).setOnClickListener { openAppInfo() }
        findViewById<Button>(R.id.btnAddNumber).setOnClickListener { addNumberManually() }
        findViewById<Button>(R.id.btnLogs).setOnClickListener { showLogs() }

        if (!hasPerm(Manifest.permission.RECEIVE_SMS) || !hasPerm(Manifest.permission.SEND_SMS)) {
            requestPerms()
        }
        KeepAlive.apply(this)
    }

    override fun onResume() {
        super.onResume()
        updatePermStatus()
        refreshContacts()
    }

    // ---------------- settings ----------------
    private fun loadPrefs() {
        swEnabled.isChecked = prefs.enabled
        swKeepAlive.isChecked = prefs.keepAlive
        etBaseUrl.setText(prefs.baseUrl)
        etApiKey.setText(prefs.apiKey)
        etModel.setText(prefs.model)
        etMaxTokens.setText(prefs.maxTokens.toString())
        etMemory.setText(prefs.memoryCount.toString())
        etSystemPrompt.setText(prefs.systemPrompt)
    }

    private fun saveFields(): Boolean {
        val maxTokens = etMaxTokens.text.toString().trim().toIntOrNull()
        val memory = etMemory.text.toString().trim().toIntOrNull()
        if (maxTokens == null || maxTokens < 1) {
            toast("مقدار max_tokens نامعتبر است")
            return false
        }
        if (memory == null || memory < 2 || memory > 200) {
            toast("حافظه باید عددی بین 2 تا 200 باشد")
            return false
        }
        prefs.baseUrl = etBaseUrl.text.toString().trim()
        prefs.apiKey = etApiKey.text.toString().trim()
        prefs.model = etModel.text.toString().trim()
        prefs.maxTokens = maxTokens
        prefs.memoryCount = memory
        prefs.systemPrompt = etSystemPrompt.text.toString().trim()
        return true
    }

    private fun currentConfig(): ApiConfig? {
        val maxTokens = etMaxTokens.text.toString().trim().toIntOrNull() ?: 1024
        val cfg = ApiConfig(
            etBaseUrl.text.toString().trim(),
            etApiKey.text.toString().trim(),
            etModel.text.toString().trim(),
            maxTokens
        )
        if (cfg.baseUrl.isBlank() || cfg.apiKey.isBlank()) {
            toast("آدرس API و API Key را وارد کنید")
            return null
        }
        return cfg
    }

    // ---------------- API actions ----------------
    private fun fetchModels() {
        val cfg = currentConfig() ?: return
        btnFetchModels.isEnabled = false
        lifecycleScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { AiClient.listModels(cfg) } }
            btnFetchModels.isEnabled = true
            result.onSuccess { models ->
                if (models.isEmpty()) {
                    toast("مدلی پیدا نشد")
                } else {
                    val arr = models.toTypedArray()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("انتخاب مدل (${arr.size})")
                        .setItems(arr) { _, i -> etModel.setText(arr[i]) }
                        .setNegativeButton("بستن", null)
                        .show()
                }
            }.onFailure { e ->
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("خطا در دریافت مدل‌ها")
                    .setMessage(e.message ?: e.toString())
                    .setPositiveButton("باشه", null)
                    .show()
            }
        }
    }

    private fun testApi() {
        if (!saveFields()) return
        val cfg = currentConfig() ?: return
        btnTest.isEnabled = false
        toast("در حال تست…")
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    AiClient.chat(cfg, listOf("user" to "سلام! فقط بنویس: اتصال موفق بود"))
                }
            }
            btnTest.isEnabled = true
            val ok = result.isSuccess
            AlertDialog.Builder(this@MainActivity)
                .setTitle(if (ok) "✅ اتصال موفق" else "❌ خطا")
                .setMessage(result.getOrNull() ?: (result.exceptionOrNull()?.message ?: "خطای نامشخص"))
                .setPositiveButton("باشه", null)
                .show()
        }
    }

    // ---------------- permissions / background ----------------
    private fun hasPerm(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun updatePermStatus() {
        val r = hasPerm(Manifest.permission.RECEIVE_SMS)
        val s = hasPerm(Manifest.permission.SEND_SMS)
        tvPerm.text = "دریافت پیامک: ${if (r) "✅" else "❌"}    ارسال پیامک: ${if (s) "✅" else "❌"}"
    }

    private fun requestPerms() {
        val list = mutableListOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS)
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        ActivityCompat.requestPermissions(this, list.toTypedArray(), 100)
    }

    private fun askBatteryWhitelist() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                toast("بهینه‌سازی باتری از قبل برای این برنامه خاموش است ✅")
            } else {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        } catch (e: Exception) {
            toast("باز نشد: ${e.message}")
        }
    }

    private fun openAppInfo() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        )
    }

    // ---------------- contacts ----------------
    private fun addNumberManually() {
        val raw = etNewNumber.text.toString().trim()
        if (raw.isEmpty()) {
            toast("شماره را وارد کنید")
            return
        }
        db.addContact(Db.normalize(raw), raw)
        etNewNumber.setText("")
        refreshContacts()
    }

    private fun refreshContacts() {
        llContacts.removeAllViews()
        val list = db.listContacts()
        tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE

        for (c in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tv = TextView(this).apply {
                text = c.display
                textSize = 16f
                textDirection = View.TEXT_DIRECTION_LTR
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val bClear = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
                text = "پاک‌کردن حافظه"
                setOnClickListener {
                    db.clearHistory(c.key)
                    toast("حافظه پاک شد")
                }
            }
            val bDel = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
                text = "حذف"
                setOnClickListener {
                    db.removeContact(c.key)
                    refreshContacts()
                }
            }
            row.addView(tv)
            row.addView(bClear)
            row.addView(bDel)
            llContacts.addView(row)
        }
    }

    // ---------------- logs ----------------
    private fun showLogs() {
        val text = db.recentLogs(80).joinToString("\n\n").ifBlank { "گزارشی ثبت نشده است." }
        AlertDialog.Builder(this)
            .setTitle("گزارش")
            .setMessage(text)
            .setPositiveButton("بستن", null)
            .setNeutralButton("پاک کردن") { _, _ -> db.clearLogs() }
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
