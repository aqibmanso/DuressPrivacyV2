package com.example.duressprivacy

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.telephony.SmsManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * User-controlled, one-shot SOS. No automatic trigger, background tracking,
 * email access, or device erasure is performed by this screen.
 */
class EmergencySosActivity : Activity() {
    private lateinit var store: EmergencySosStore
    private lateinit var nameField: EditText
    private lateinit var phoneField: EditText
    private lateinit var messageField: EditText
    private lateinit var modeLabel: TextView
    private var testMode = true
    private var pendingLiveSend = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        store = EmergencySosStore(this)
        val saved = store.load()
        testMode = saved.testMode

        val scroll = ScrollView(this).apply {
            setBackgroundColor(VaultPalette.bg)
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(24))
        }
        scroll.addView(root)
        root.addView(TextView(this).apply {
            text = "EMERGENCY PROTECTION"
            textSize = 11f
            letterSpacing = 0.14f
            setTextColor(VaultPalette.accent)
        })
        root.addView(TextView(this).apply {
            text = "Emergency SOS"
            textSize = 26f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(VaultPalette.textPrimary)
        }, params(top = 4, bottom = 6))
        root.addView(TextView(this).apply {
            text = "Configure one trusted SMS contact. Your details are encrypted on this device. Nothing is sent until you press the SOS button and confirm."
            textSize = 13f
            setTextColor(VaultPalette.textSecondary)
            setLineSpacing(0f, 1.2f)
        }, params(bottom = 18))

        val card = makeCard(this, paddingDp = 16)
        card.addView(label("TRUSTED CONTACT"))
        nameField = field("Contact name", saved.contactName)
        card.addView(nameField, params(top = 6, bottom = 10))
        phoneField = field("Phone number, include country code", saved.phoneNumber).apply {
            inputType = android.text.InputType.TYPE_CLASS_PHONE
        }
        card.addView(phoneField, params(bottom = 14))
        card.addView(label("EMERGENCY MESSAGE"))
        messageField = field("Message sent with SOS", saved.customMessage, multiline = true)
        card.addView(messageField, params(top = 6, bottom = 14))
        modeLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(VaultPalette.warningText)
            setLineSpacing(0f, 1.2f)
        }
        card.addView(modeLabel, params(bottom = 10))
        card.addView(makeSecondaryButton(this, if (testMode) "Switch to LIVE mode" else "Switch to TEST mode") {
            if (testMode) {
                AlertDialog.Builder(this)
                    .setTitle("Enable live SOS?")
                    .setMessage("Live mode can send a real SMS to your trusted contact. Your mobile carrier may charge for it. Location is included only if Android grants location access.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Enable live mode") { _, _ ->
                        testMode = false
                        updateMode()
                        saveSettings()
                    }.show()
            } else {
                testMode = true
                updateMode()
                saveSettings()
            }
        }, params(bottom = 10))
        card.addView(makeSecondaryButton(this, "Save trusted contact") {
            if (saveSettings()) toast("Encrypted SOS settings saved.")
        })
        root.addView(card, params(bottom = 14))

        val safety = makeCard(this, paddingDp = 14)
        safety.addView(TextView(this).apply {
            text = "SAFETY & PRIVACY"
            textSize = 11f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(VaultPalette.textMuted)
        })
        safety.addView(TextView(this).apply {
            text = "• Test mode never sends messages or requests location.\n• Live mode sends one SMS only after confirmation.\n• Location uses the device's last-known location and may be unavailable or outdated.\n• No continuous tracking, email sending, factory reset, or file deletion is performed here.\n• SMS availability and charges depend on your SIM and carrier."
            textSize = 12f
            setTextColor(VaultPalette.textSecondary)
            setLineSpacing(0f, 1.25f)
        }, params(top = 8))
        root.addView(safety, params(bottom = 14))

        root.addView(makePrimaryButton(this, "Preview / Send SOS") {
            if (!saveSettings()) return@makePrimaryButton
            if (testMode) {
                showTestPreview()
            } else {
                confirmLiveSend()
            }
        }, params(bottom = 10))
        root.addView(makeSecondaryButton(this, "Back to Security Settings") { finish() })
        setContentView(scroll)
        updateMode()
        configureSystemBars(window)
    }

    private fun label(value: String) = TextView(this).apply {
        text = value
        textSize = 11f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        letterSpacing = 0.08f
        setTextColor(VaultPalette.textMuted)
    }

    private fun field(hintText: String, value: String, multiline: Boolean = false) =
        EditText(this).apply {
            hint = hintText
            setText(value)
            textSize = 14f
            setTextColor(VaultPalette.textPrimary)
            setHintTextColor(VaultPalette.textMuted)
            setPadding(dp(13), dp(12), dp(13), dp(12))
            background = roundedDrawable(this@EmergencySosActivity, VaultPalette.inputBg, 11, VaultPalette.borderStrong)
            if (multiline) {
                minLines = 3
                maxLines = 5
                gravity = Gravity.TOP or Gravity.START
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            } else {
                singleLine = true
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
        }

    private fun params(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (top > 0) topMargin = dp(top)
            if (bottom > 0) bottomMargin = dp(bottom)
        }

    private fun updateMode() {
        modeLabel.text = if (testMode) {
            "TEST MODE ON — preview only; no SMS or location access."
        } else {
            "LIVE MODE ON — a confirmed SOS can send a real SMS."
        }
        modeLabel.setTextColor(if (testMode) VaultPalette.successText else VaultPalette.warningText)
    }

    private fun saveSettings(): Boolean {
        val phone = phoneField.text.toString().trim()
        val name = nameField.text.toString().trim()
        val message = messageField.text.toString().trim()
        if (phone.isBlank()) {
            phoneField.error = "Enter a trusted contact number."
            return false
        }
        if (!phone.matches(Regex("^\\+?[0-9][0-9 ()-]{5,19}$"))) {
            phoneField.error = "Enter a valid phone number with country code."
            return false
        }
        if (message.isBlank()) {
            messageField.error = "Enter an emergency message."
            return false
        }
        return runCatching {
            store.save(SosSettings(name, phone, message, testMode))
            true
        }.getOrElse {
            toast("Could not securely save SOS settings.")
            false
        }
    }

    private fun showTestPreview() {
        val message = buildSosMessage(null, test = true)
        AlertDialog.Builder(this)
            .setTitle("TEST — no message will be sent")
            .setMessage("Recipient: ${phoneField.text}\n\n$message\n\nThis is a simulation only.")
            .setPositiveButton("Close", null)
            .show()
    }

    private fun confirmLiveSend() {
        AlertDialog.Builder(this)
            .setTitle("Send emergency SMS?")
            .setMessage("This sends one real SMS to ${phoneField.text}. Your carrier may charge you. Continue only if you intentionally need help.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send SOS") { _, _ ->
                pendingLiveSend = true
                val missing = mutableListOf<String>()
                if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                    missing += Manifest.permission.SEND_SMS
                }
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                    checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    missing += Manifest.permission.ACCESS_FINE_LOCATION
                    missing += Manifest.permission.ACCESS_COARSE_LOCATION
                }
                if (missing.isNotEmpty()) {
                    requestPermissions(missing.distinct().toTypedArray(), REQUEST_SOS_PERMISSIONS)
                } else {
                    sendLiveSos()
                }
            }
            .show()
    }

    @Deprecated("Permission callback retained for API 26+ without AndroidX")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_SOS_PERMISSIONS || !pendingLiveSend) return
        pendingLiveSend = false
        val smsGranted = checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        if (!smsGranted) {
            toast("SMS permission denied. No message was sent.")
            return
        }
        sendLiveSos()
    }

    private fun sendLiveSos() {
        val phone = phoneField.text.toString().trim()
        val location = getLastKnownLocationSafely()
        val message = buildSosMessage(location, test = false)
        try {
            val sms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            } ?: throw IllegalStateException("SMS service unavailable")
            val parts = sms.divideMessage(message)
            if (parts.size > 1) {
                sms.sendMultipartTextMessage(phone, null, parts, null, null)
            } else {
                sms.sendTextMessage(phone, null, message, null, null)
            }
            toast("SOS SMS submitted to Android. Carrier delivery is not guaranteed.")
        } catch (e: Exception) {
            toast("Could not send SOS SMS: ${e.message ?: "SMS service unavailable"}")
        }
    }

    private fun getLastKnownLocationSafely(): Location? {
        val hasFine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null
        return runCatching {
            val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val candidates = manager.getProviders(true).mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }
            candidates.maxByOrNull { it.time }
        }.getOrNull()
    }

    private fun buildSosMessage(location: Location?, test: Boolean): String {
        val battery = runCatching {
            val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
        }.getOrNull()
        val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
            .format(Date())
        return buildString {
            if (test) append("[TEST ONLY — DO NOT RESPOND]\n")
            append(messageField.text.toString().trim())
            append("\nTime: ").append(time)
            append("\nBattery: ").append(battery?.let { "$it%" } ?: "Unavailable")
            if (location != null) {
                append("\nLast known location: https://maps.google.com/?q=")
                append(location.latitude).append(',').append(location.longitude)
                append("\nLocation age: ")
                append(((System.currentTimeMillis() - location.time).coerceAtLeast(0L) / 60000L))
                append(" minute(s)")
            } else {
                append("\nLocation: Unavailable")
            }
        }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onBackPressed() {
        super.onBackPressed()
    }

    companion object {
        private const val REQUEST_SOS_PERMISSIONS = 7401
    }
}
