package com.example.duressprivacy

import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import android.widget.MediaController
import android.widget.Toast
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private enum class Screen {
        SETUP,
        LOGIN,
        VAULT,
        SETTINGS,
        CHANGE_PINS,
        DECOY
    }

    private lateinit var vaultStore: VaultStore
    private val dpm by lazy { getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager }
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()

    private var currentScreen: Screen = Screen.LOGIN
    private var isUnlocked: Boolean = false
    private var isPickingFile: Boolean = false
    private var isBusy: Boolean = false
    private var busyMessage: String = "Encrypting files…"
    private var pendingExportItem: VaultItem? = null
    private var activePreviewFile: File? = null

    private var defaultCrashHandler: Thread.UncaughtExceptionHandler? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appCtx = applicationContext
        val crashPrefs = appCtx.getSharedPreferences(CRASH_PREFS_NAME, Context.MODE_PRIVATE)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        defaultCrashHandler = previousHandler
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                crashPrefs.edit()
                    .putString(KEY_LAST_CRASH, buildErrorReport(throwable))
                    .commit()
            }
            previousHandler?.uncaughtException(thread, throwable)
        }

        val savedCrash = crashPrefs.getString(KEY_LAST_CRASH, null)
        if (!savedCrash.isNullOrEmpty()) {
            showErrorReport(savedCrash, allowContinue = true)
            return
        }

        try {
            runCatching { window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            vaultStore = VaultStore(this)

            if (vaultStore.isInitialized()) {
                showLogin()
            } else {
                showSetup()
            }
            window.decorView.post {
                if (!isFinishing && !isDestroyed) {
                    configureSystemBars(window)
                }
            }
        } catch (t: Throwable) {
            showErrorReport(buildErrorReport(t), allowContinue = false)
        }
    }

    private fun buildErrorReport(error: Throwable): String = buildString {
        appendLine("Duress Privacy error report")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("App: 2.1.0 (build 4)")
        appendLine()
        appendLine(android.util.Log.getStackTraceString(error).take(2500))
    }

    private fun showErrorReport(report: String, allowContinue: Boolean) {
        val scroll = ScrollView(this).apply { setBackgroundColor(0xFF0B111A.toInt()) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad * 3, pad, pad * 2)
        }
        box.addView(TextView(this).apply {
            text = "App Error Report"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFFCA5A5.toInt())
        })
        box.addView(TextView(this).apply {
            text = "The previous launch closed unexpectedly. Please screenshot or copy this report so we can fix it."
            textSize = 14f
            setTextColor(0xFFE2E8F0.toInt())
            setPadding(0, 12, 0, 20)
        })
        box.addView(Button(this).apply {
            text = "Copy Error Details"
            isAllCaps = false
            setOnClickListener {
                runCatching {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Duress Privacy Error", report))
                    Toast.makeText(this@MainActivity, "Copied error details.", Toast.LENGTH_SHORT).show()
                }
            }
        })
        if (allowContinue) {
            box.addView(Button(this).apply {
                text = "Dismiss & Try Again"
                isAllCaps = false
                setOnClickListener {
                    getSharedPreferences(CRASH_PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().remove(KEY_LAST_CRASH).commit()
                    recreate()
                }
            })
        }
        box.addView(TextView(this).apply {
            text = report
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFCBD5E1.toInt())
            setTextIsSelectable(true)
            setPadding(0, 20, 0, 0)
        })
        scroll.addView(box)
        setContentView(scroll)
    }

    override fun onStop() {
        super.onStop()
        if (isUnlocked && !isPickingFile && !isChangingConfigurations) {
            clearPreviewCache()
            isUnlocked = false
            if (vaultStore.isInitialized()) {
                showLogin()
            } else {
                showSetup()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        defaultCrashHandler?.let { Thread.setDefaultUncaughtExceptionHandler(it) }
        worker.shutdownNow()
    }

    @Deprecated("Deprecated in Android 13+; retained for API 26+ without AndroidX")
    override fun onBackPressed() {
        when (currentScreen) {
            Screen.CHANGE_PINS -> showSettings()
            Screen.SETTINGS -> showVault()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun runOnUiSafe(block: () -> Unit) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                block()
            }
        }
    }

    private fun hideKeyboard(view: View? = currentFocus) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        val token = view?.windowToken ?: window.decorView.windowToken
        imm.hideSoftInputFromWindow(token, 0)
    }

    private fun makeScrollableRoot(centerVertically: Boolean = false): Pair<ScrollView, LinearLayout> {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(VaultPalette.bg)
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (centerVertically) Gravity.CENTER_VERTICAL else Gravity.TOP
            setBackgroundColor(VaultPalette.bg)
        }
        applySystemInsets(inner, baseHorizontalDp = 20, baseVerticalDp = 20)
        scroll.addView(
            inner,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return scroll to inner
    }

    private fun addCenteredHeader(
        container: LinearLayout,
        iconRes: Int,
        eyebrow: String,
        title: String,
        subtitle: String
    ) {
        container.addView(makeIconCircle(this, iconRes, sizeDp = 64))
        container.addView(TextView(this).apply {
            text = eyebrow
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.14f
            setTextColor(VaultPalette.accent)
            gravity = Gravity.CENTER
        }, matchWrap(topMarginDp = 16, context = this))

        container.addView(TextView(this).apply {
            text = title
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(VaultPalette.textPrimary)
            gravity = Gravity.CENTER
        }, matchWrap(topMarginDp = 4, context = this))

        container.addView(TextView(this).apply {
            text = subtitle
            textSize = 14f
            setTextColor(VaultPalette.textSecondary)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.25f)
        }, matchWrap(topMarginDp = 6, bottomMarginDp = 20, context = this))
    }

    private fun makeInlineError(): TextView = TextView(this).apply {
        textSize = 13f
        setTextColor(VaultPalette.dangerText)
        background = roundedDrawable(this@MainActivity, VaultPalette.dangerBg, radiusDp = 10, strokeColor = VaultPalette.dangerStroke)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        visibility = View.GONE
    }

    private fun makeProgressRow(message: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(10), dp(8), dp(4))
        visibility = View.GONE
        addView(ProgressBar(this@MainActivity).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(VaultPalette.accent)
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply {
            marginEnd = dp(10)
        })
        addView(TextView(this@MainActivity).apply {
            text = message
            textSize = 13f
            setTextColor(VaultPalette.textSecondary)
        })
    }

    private fun showSetup() {
        currentScreen = Screen.SETUP
        isUnlocked = false
        val (scroll, root) = makeScrollableRoot(centerVertically = true)

        addCenteredHeader(
            root,
            R.drawable.ic_shield_lock,
            eyebrow = "DURESS PRIVACY  •  V2.1",
            title = "Create Secure Vault",
            subtitle = "Set two different numeric PINs. Keep your emergency duress PIN private."
        )

        val card = makeCard(this, paddingDp = 18)
        card.addView(makeFieldLabel(this, "NORMAL PIN (6–32 DIGITS)"), matchWrap())
        val normalField = makePinField(this, "Enter normal PIN")
        card.addView(normalField, matchWrap())

        card.addView(makeFieldLabel(this, "CONFIRM NORMAL PIN"), matchWrap(topMarginDp = 6, context = this))
        val confirmField = makePinField(this, "Re-enter normal PIN")
        card.addView(confirmField, matchWrap())

        card.addView(View(this).apply {
            setBackgroundColor(VaultPalette.border)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(16)
            bottomMargin = dp(6)
        })

        card.addView(makeFieldLabel(this, "DURESS PIN (6–32 DIGITS)"), matchWrap())
        val duressField = makePinField(this, "Enter emergency duress PIN", EditorInfo.IME_ACTION_DONE)
        card.addView(duressField, matchWrap())

        card.addView(TextView(this).apply {
            text = "Entering the duress PIN deletes the vault, Keystore key, and app preferences immediately without warning."
            textSize = 12f
            setTextColor(VaultPalette.textMuted)
            setLineSpacing(0f, 1.2f)
        }, matchWrap(topMarginDp = 8, context = this))

        val errorView = makeInlineError()
        card.addView(errorView, matchWrap(topMarginDp = 12, context = this))

        val progressRow = makeProgressRow("Deriving salted PIN hashes…")
        card.addView(progressRow, matchWrap(topMarginDp = 8, context = this))

        lateinit var submitBtn: Button
        val submitAction = {
            if (!isBusy) {
                val n = normalField.text.toString()
                val c = confirmField.text.toString()
                val d = duressField.text.toString()
                val validationError = VaultCrypto.validateSetupPins(n, c, d)
                if (validationError != null) {
                    errorView.text = validationError
                    errorView.visibility = View.VISIBLE
                } else {
                    hideKeyboard()
                    errorView.visibility = View.GONE
                    isBusy = true
                    submitBtn.isEnabled = false
                    normalField.isEnabled = false
                    confirmField.isEnabled = false
                    duressField.isEnabled = false
                    progressRow.visibility = View.VISIBLE

                    val nChars = n.toCharArray()
                    val dChars = d.toCharArray()
                    worker.execute {
                        val saved = runCatching { vaultStore.savePins(nChars, dChars) }
                        runOnUiSafe {
                            isBusy = false
                            if (saved.isSuccess) {
                                normalField.text.clear()
                                confirmField.text.clear()
                                duressField.text.clear()
                                showLogin()
                            } else {
                                submitBtn.isEnabled = true
                                normalField.isEnabled = true
                                confirmField.isEnabled = true
                                duressField.isEnabled = true
                                progressRow.visibility = View.GONE
                                errorView.text = "Could not save PINs. Please try again."
                                errorView.visibility = View.VISIBLE
                            }
                        }
                    }
                }
            }
        }

        submitBtn = makePrimaryButton(this, "Create Secure Vault", submitAction)
        duressField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitAction()
                true
            } else {
                false
            }
        }
        card.addView(submitBtn, matchWrap(topMarginDp = 14, context = this))
        root.addView(card, matchWrap())

        root.addView(TextView(this).apply {
            text = "Full-device wipe is OFF by default. Review Device Owner eligibility in Settings after setup. Zero network permissions are requested."
            textSize = 12f
            setTextColor(VaultPalette.textMuted)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.25f)
        }, matchWrap(topMarginDp = 16, context = this))

        setContentView(scroll)
    }

    private fun showLogin() {
        currentScreen = Screen.LOGIN
        isUnlocked = false

        val (scroll, root) = makeScrollableRoot(centerVertically = true)
        addCenteredHeader(
            root,
            R.drawable.ic_lock,
            eyebrow = "DURESS PRIVACY",
            title = "Secure Lock Screen",
            subtitle = "Enter your PIN to continue."
        )

        val card = makeCard(this, paddingDp = 18)
        val pinDisplay = TextView(this).apply {
            text = "Enter PIN"
            textSize = 20f
            gravity = Gravity.CENTER
            letterSpacing = 0.28f
            setTextColor(VaultPalette.textPrimary)
            setPadding(0, dp(18), 0, dp(18))
            contentDescription = "PIN entry"
        }
        card.addView(pinDisplay, matchWrap())

        val errorView = makeInlineError()
        card.addView(errorView, matchWrap(topMarginDp = 8, context = this))
        val progressRow = makeProgressRow("Verifying PIN…")
        card.addView(progressRow, matchWrap(topMarginDp = 8, context = this))

        val pin = StringBuilder()
        val keypadButtons = mutableListOf<Button>()
        lateinit var unlockBtn: Button

        fun refreshPinDisplay() {
            pinDisplay.text = if (pin.isEmpty()) "Enter PIN" else "• ".repeat(pin.length).trim()
            pinDisplay.contentDescription = "${pin.length} digits entered"
        }

        fun addKeyRow(parent: LinearLayout, labels: List<String>) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            labels.forEach { label ->
                val key = Button(this).apply {
                    text = label
                    isAllCaps = false
                    textSize = 20f
                    setTextColor(VaultPalette.textPrimary)
                    background = roundedDrawable(this@MainActivity, VaultPalette.surface, 14, VaultPalette.border)
                    setOnClickListener {
                        when (label) {
                            "⌫" -> if (pin.isNotEmpty()) pin.deleteCharAt(pin.length - 1)
                            "Clear" -> pin.clear()
                            else -> if (pin.length < VaultCrypto.MAX_PIN_LENGTH && label.length == 1 && label[0].isDigit()) pin.append(label)
                        }
                        refreshPinDisplay()
                        errorView.visibility = View.GONE
                    }
                }
                keypadButtons += key
                row.addView(key, LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            parent.addView(row, matchWrap())
        }

        addKeyRow(card, listOf("1", "2", "3"))
        addKeyRow(card, listOf("4", "5", "6"))
        addKeyRow(card, listOf("7", "8", "9"))
        addKeyRow(card, listOf("Clear", "0", "⌫"))

        val unlockAction = {
            if (!isBusy) {
                val raw = pin.toString()
                if (!VaultCrypto.isValidPinFormat(raw)) {
                    errorView.text = "Enter a PIN of 6–32 digits."
                    errorView.visibility = View.VISIBLE
                } else {
                    errorView.visibility = View.GONE
                    isBusy = true
                    unlockBtn.isEnabled = false
                    keypadButtons.forEach { it.isEnabled = false }
                    progressRow.visibility = View.VISIBLE
                    val chars = raw.toCharArray()
                    pin.clear()
                    refreshPinDisplay()
                    worker.execute {
                        val result = vaultStore.verifyUnlockPin(chars)
                        runOnUiSafe {
                            isBusy = false
                            when (result) {
                                UnlockResult.DURESS -> triggerDuress()
                                UnlockResult.NORMAL -> {
                                    isUnlocked = true
                                    showVault()
                                }
                                UnlockResult.INVALID -> {
                                    unlockBtn.isEnabled = true
                                    keypadButtons.forEach { it.isEnabled = true }
                                    progressRow.visibility = View.GONE
                                    errorView.text = "Incorrect PIN"
                                    errorView.visibility = View.VISIBLE
                                }
                            }
                        }
                    }
                }
            }
        }

        unlockBtn = makePrimaryButton(this, "Unlock", unlockAction)
        card.addView(unlockBtn, matchWrap(topMarginDp = 12, context = this))
        root.addView(card, matchWrap())

        root.addView(TextView(this).apply {
            text = "Your Android system lock remains active. This companion screen protects access to the Duress Privacy vault."
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(VaultPalette.textMuted)
            setPadding(dp(12), dp(14), dp(12), 0)
        }, matchWrap())

        setContentView(scroll)
    }

    private fun showVault() {
        currentScreen = Screen.VAULT
        val (scroll, root) = makeScrollableRoot(centerVertically = false)
        val items = vaultStore.listVaultItems()
        val totalEncrypted = items.sumOf { it.encryptedBytes }
        val summaryText = if (items.isEmpty()) "No encrypted files stored yet" else
            "${items.size} items  •  ${VaultCrypto.formatBytes(totalEncrypted)} encrypted"

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "PRIVATE VAULT"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.14f
            setTextColor(VaultPalette.accent)
        })
        titleCol.addView(TextView(this).apply {
            text = "Media & Files"
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(VaultPalette.textPrimary)
        })
        titleCol.addView(TextView(this).apply {
            text = summaryText
            textSize = 13f
            setTextColor(VaultPalette.textSecondary)
        }, matchWrap(topMarginDp = 2, context = this))
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(makeSecondaryButton(this, "Lock") {
            clearPreviewCache()
            isUnlocked = false
            showLogin()
        })
        root.addView(header, matchWrap(bottomMarginDp = 16, context = this))

        val importBtn = makePrimaryButton(this, "＋  Import Photos, Videos & Files") {
            if (!isBusy) chooseFile()
        }
        importBtn.isEnabled = !isBusy
        root.addView(importBtn, matchWrap(bottomMarginDp = 10, context = this))
        root.addView(makeSecondaryButton(this, "Security Settings") { showSettings() },
            matchWrap(bottomMarginDp = 14, context = this))

        if (isBusy) {
            val busyCard = makeCard(this, paddingDp = 14)
            busyCard.addView(makeProgressRow(busyMessage).apply {
                visibility = View.VISIBLE
                setPadding(0, 0, 0, 0)
            }, matchWrap())
            root.addView(busyCard, matchWrap(bottomMarginDp = 14, context = this))
        }

        val noteCard = makeCard(this, paddingDp = 12).apply {
            background = roundedDrawable(this@MainActivity, VaultPalette.accentTint, radiusDp = 12, strokeColor = VaultPalette.accentStroke)
        }
        noteCard.addView(TextView(this).apply {
            text = "Imported items are encrypted with AES-256-GCM before being stored in app-private storage. Preview decrypts only to a temporary private cache and removes that copy when you close it or lock the vault. Export creates an ordinary unencrypted copy at the destination you choose."
            textSize = 12f
            setTextColor(VaultPalette.textSecondary)
            setLineSpacing(0f, 1.25f)
        })
        root.addView(noteCard, matchWrap(bottomMarginDp = 16, context = this))

        val wipeEnabled = vaultStore.isFullWipeEnabled()
        val isOwner = dpm.isDeviceOwnerApp(packageName)
        val statusLabel = when {
            wipeEnabled && isOwner -> "FULL WIPE ARMED"
            wipeEnabled -> "WIPE ON (NO DEVICE OWNER)"
            else -> "VAULT WIPE ON DURESS"
        }
        val statusBg = if (wipeEnabled && isOwner) VaultPalette.dangerBg else VaultPalette.surface
        val statusStroke = if (wipeEnabled && isOwner) VaultPalette.dangerStroke else VaultPalette.border
        val statusTextColor = if (wipeEnabled && isOwner) VaultPalette.dangerText else VaultPalette.textSecondary
        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metaRow.addView(TextView(this).apply {
            text = "STORED ITEMS"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(VaultPalette.textMuted)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        metaRow.addView(makeBadge(this, statusLabel, statusBg, statusStroke, statusTextColor))
        root.addView(metaRow, matchWrap(bottomMarginDp = 10, context = this))

        if (items.isEmpty()) {
            val emptyCard = makeCard(this, paddingDp = 24).apply { gravity = Gravity.CENTER_HORIZONTAL }
            emptyCard.addView(makeIconCircle(this, R.drawable.ic_file_lock, sizeDp = 52))
            emptyCard.addView(TextView(this).apply {
                text = "Your vault is empty"
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(VaultPalette.textPrimary)
                gravity = Gravity.CENTER
            }, matchWrap(topMarginDp = 14, context = this))
            emptyCard.addView(TextView(this).apply {
                text = "Select one or many photos, videos, PDFs, documents, audio files or other files. Each item is encrypted before it enters the vault."
                textSize = 13f
                setTextColor(VaultPalette.textSecondary)
                gravity = Gravity.CENTER
                setLineSpacing(0f, 1.25f)
            }, matchWrap(topMarginDp = 6, context = this))
            root.addView(emptyCard, matchWrap())
        } else {
            val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
            items.forEach { item ->
                val itemCard = makeCard(this, paddingDp = 14)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(ImageView(this).apply {
                    setImageResource(if (item.mimeType.startsWith("image/")) R.drawable.ic_file_lock else R.drawable.ic_file_lock)
                    imageTintList = ColorStateList.valueOf(VaultPalette.accent)
                    background = roundedDrawable(this@MainActivity, VaultPalette.accentTint, radiusDp = 10, strokeColor = VaultPalette.accentStroke)
                    setPadding(dp(9), dp(9), dp(9), dp(9))
                }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
                val infoCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                infoCol.addView(TextView(this).apply {
                    text = item.name
                    textSize = 15f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(VaultPalette.textPrimary)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                infoCol.addView(TextView(this).apply {
                    text = "${VaultCrypto.formatBytes(item.sizeBytes)}  •  ${dateFormat.format(Date(item.addedAtMillis))}"
                    textSize = 12f
                    setTextColor(VaultPalette.textSecondary)
                }, matchWrap(topMarginDp = 2, context = this))
                infoCol.addView(TextView(this).apply {
                    text = "${item.mimeType}  •  AES-256-GCM"
                    textSize = 10f
                    setTextColor(VaultPalette.successText)
                    maxLines = 2
                }, matchWrap(topMarginDp = 2, context = this))
                row.addView(infoCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                itemCard.addView(row, matchWrap())

                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (item.mimeType.startsWith("image/") || item.mimeType.startsWith("video/")) {
                    actions.addView(makeSecondaryButton(this, "Preview") { previewItem(item) },
                        LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(5) })
                }
                actions.addView(makeSecondaryButton(this, "Export") { beginExport(item) },
                    LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(5) })
                actions.addView(makeDangerButton(this, "Delete", compact = true) { confirmDelete(item) },
                    LinearLayout.LayoutParams(0, dp(44), 1f))
                itemCard.addView(actions, matchWrap(topMarginDp = 12, context = this))
                root.addView(itemCard, matchWrap(bottomMarginDp = 10, context = this))
            }
        }
        setContentView(scroll)
    }

    private fun confirmDelete(item: VaultItem) {
        AlertDialog.Builder(this)
            .setTitle("Delete encrypted file?")
            .setMessage("Permanently remove \"${item.name}\" from your vault?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (vaultStore.deleteItem(item)) {
                    toast("Encrypted file deleted.")
                } else {
                    toast("Could not delete this vault item.")
                }
                showVault()
            }
            .show()
    }

    private fun chooseFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        isPickingFile = true
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, PICK_FILE_REQUEST)
        } catch (_: Exception) {
            isPickingFile = false
            toast("No file picker is available on this device.")
        }
    }

    private fun beginExport(item: VaultItem) {
        if (!isUnlocked || isBusy) return
        pendingExportItem = item
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = item.mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_TITLE, item.name)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        isPickingFile = true
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, EXPORT_FILE_REQUEST)
        } catch (_: Exception) {
            isPickingFile = false
            pendingExportItem = null
            toast("No file save destination is available.")
        }
    }

    private fun clearPreviewCache() {
        activePreviewFile?.let { runCatching { it.delete() } }
        activePreviewFile = null
        runCatching { File(cacheDir, "vault_previews").deleteRecursively() }
    }

    private fun previewItem(item: VaultItem) {
        if (!isUnlocked || isBusy) return
        val previewDir = File(cacheDir, "vault_previews")
        val extension = item.name.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(10)
        val previewFile = File(previewDir, "${item.id}" + if (extension.isNotEmpty()) ".$extension" else ".preview")
        isBusy = true
        busyMessage = "Decrypting private preview…"
        showVault()
        worker.execute {
            val result = runCatching { vaultStore.decryptItemToFile(item, previewFile) }
            runOnUiSafe {
                isBusy = false
                busyMessage = "Encrypting files…"
                if (result.isFailure || !isUnlocked) {
                    previewFile.delete()
                    if (isUnlocked) {
                        toast("Could not preview this file. It may be damaged or unsupported.")
                        showVault()
                    }
                    return@runOnUiSafe
                }
                activePreviewFile = previewFile
                showMediaPreview(item, previewFile)
            }
        }
    }

    private fun showMediaPreview(item: VaultItem, file: File) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
            setBackgroundColor(VaultPalette.bg)
        }
        content.addView(TextView(this).apply {
            text = item.name
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(VaultPalette.textPrimary)
            maxLines = 2
        }, matchWrap(bottomMarginDp = 10, context = this))

        var video: VideoView? = null
        if (item.mimeType.startsWith("image/")) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            if (bitmap == null) {
                file.delete()
                activePreviewFile = null
                toast("This image format cannot be previewed.")
                return
            }
            content.addView(ImageView(this).apply {
                setImageBitmap(bitmap)
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(420)))
        } else if (item.mimeType.startsWith("video/")) {
            val videoView = VideoView(this)
            video = videoView
            val controls = MediaController(this)
            controls.setAnchorView(videoView)
            videoView.setMediaController(controls)
            videoView.setVideoPath(file.absolutePath)
            content.addView(videoView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280)))
        }
        val dialog = AlertDialog.Builder(this)
            .setView(content)
            .setPositiveButton("Close", null)
            .create()
        dialog.setOnDismissListener {
            runCatching { video?.stopPlayback() }
            runCatching { file.delete() }
            if (activePreviewFile == file) activePreviewFile = null
        }
        dialog.show()
        if (item.mimeType.startsWith("video/")) video?.start()
    }

    @Deprecated("Legacy activity result used for broad Android compatibility without AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        isPickingFile = false

        if (requestCode == EXPORT_FILE_REQUEST) {
            val item = pendingExportItem
            pendingExportItem = null
            val destination = if (resultCode == RESULT_OK) data?.data else null
            if (item == null || destination == null || !isUnlocked) return
            isBusy = true
            busyMessage = "Decrypting and exporting…"
            showVault()
            worker.execute {
                val result = runCatching { vaultStore.exportItem(contentResolver, item, destination) }
                runOnUiSafe {
                    isBusy = false
                    busyMessage = "Encrypting files…"
                    if (isUnlocked) {
                        toast(if (result.isSuccess) "File exported to your chosen location. The exported copy is not encrypted." else "Export failed. The vault copy remains encrypted.")
                        showVault()
                    }
                }
            }
            return
        }

        if (requestCode != PICK_FILE_REQUEST) return
        if (resultCode != RESULT_OK || data == null || !isUnlocked) return
        val selected = mutableListOf<Uri>()
        data.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) clip.getItemAt(index)?.uri?.let(selected::add)
        }
        if (selected.isEmpty()) data.data?.let(selected::add)
        if (selected.isEmpty()) return

        isBusy = true
        busyMessage = "Encrypting 1 of ${selected.size} selected file(s)…"
        showVault()
        worker.execute {
            var imported = 0
            var failed = 0
            selected.forEachIndexed { index, uri ->
                runOnUiSafe {
                    busyMessage = "Encrypting ${index + 1} of ${selected.size} selected file(s)…"
                }
                if (runCatching { vaultStore.encryptIntoVault(contentResolver, uri) }.isSuccess) imported++ else failed++
            }
            runOnUiSafe {
                isBusy = false
                busyMessage = "Encrypting files…"
                if (isUnlocked) {
                    toast("Imported: $imported   Failed: $failed")
                    showVault()
                }
            }
        }
    }

    private fun showSettings() {
        currentScreen = Screen.SETTINGS
        val (scroll, root) = makeScrollableRoot(centerVertically = false)

        val owner = dpm.isDeviceOwnerApp(packageName)
        val wipeEnabled = vaultStore.isFullWipeEnabled()

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "SECURITY SETTINGS"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.14f
            setTextColor(VaultPalette.accent)
        })
        titleCol.addView(TextView(this).apply {
            text = "Emergency Protection"
            textSize = 23f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(VaultPalette.textPrimary)
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(makeSecondaryButton(this, "Back") { showVault() })
        root.addView(header, matchWrap(bottomMarginDp = 16, context = this))

        root.addView(makePrimaryButton(this, "Emergency SOS Setup") {
            startActivity(Intent(this, EmergencySosActivity::class.java))
        }, matchWrap(bottomMarginDp = 14, context = this))

        // Optional screen-wake companion. Android only permits a notification here;
        // ordinary apps cannot launch over the secure keyguard on every screen wake.
        val wakeEnabled = getSharedPreferences("wake_companion", Context.MODE_PRIVATE)
            .getBoolean("enabled", false)
        val wakeCard = makeCard(this, paddingDp = 16)
        wakeCard.addView(TextView(this).apply {
            text = "SCREEN-WAKE COMPANION"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(VaultPalette.accent)
        }, matchWrap(bottomMarginDp = 8, context = this))
        wakeCard.addView(TextView(this).apply {
            text = "When enabled, a small ongoing notification keeps the companion active. When the display turns on, Duress Privacy posts a notification you can tap to open its PIN screen. Android does not allow this app to replace or appear over the secure system lock screen."
            textSize = 13f
            setTextColor(VaultPalette.textSecondary)
            setLineSpacing(0f, 1.2f)
        }, matchWrap(bottomMarginDp = 12, context = this))
        wakeCard.addView(if (wakeEnabled) {
            makeSecondaryButton(this, "Disable Screen-Wake Companion") {
                stopService(Intent(this, WakeCompanionService::class.java))
                getSharedPreferences("wake_companion", Context.MODE_PRIVATE)
                    .edit().putBoolean("enabled", false).apply()
                showSettings()
            }
        } else {
            makePrimaryButton(this, "Enable Screen-Wake Companion") {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQUEST_WAKE_NOTIFICATIONS)
                } else {
                    startWakeCompanion()
                }
            }
        }, matchWrap())
        root.addView(wakeCard, matchWrap(bottomMarginDp = 14, context = this))

        // Device Owner & Full Wipe card
        val wipeCard = makeCard(this, paddingDp = 16)
        wipeCard.addView(TextView(this).apply {
            text = "DEVICE WIPE POLICY"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(VaultPalette.textMuted)
        }, matchWrap(bottomMarginDp = 10, context = this))

        wipeCard.addView(
            makeStatusRow(
                "Device Owner",
                if (owner) "AVAILABLE" else "NOT CONFIGURED",
                if (owner) VaultPalette.successBg else VaultPalette.warningBg,
                if (owner) VaultPalette.successStroke else VaultPalette.warningStroke,
                if (owner) VaultPalette.successText else VaultPalette.warningText
            ),
            matchWrap(bottomMarginDp = 8, context = this)
        )

        wipeCard.addView(
            makeStatusRow(
                "Full-Device Wipe",
                if (wipeEnabled) "ENABLED" else "OFF",
                if (wipeEnabled) VaultPalette.dangerBg else VaultPalette.surfaceElevated,
                if (wipeEnabled) VaultPalette.dangerStroke else VaultPalette.border,
                if (wipeEnabled) VaultPalette.dangerText else VaultPalette.textSecondary
            ),
            matchWrap(bottomMarginDp = 12, context = this)
        )

        wipeCard.addView(TextView(this).apply {
            text = if (owner) {
                "Device Owner is active. When enabled, entering the duress PIN asks Android to factory-reset this entire device (irreversible)."
            } else {
                "Full-device wipe requires Device Owner provisioning on a factory-reset test device via ADB. Enabling this toggle alone does not grant wipe privileges."
            }
            textSize = 13f
            setTextColor(VaultPalette.textSecondary)
            setLineSpacing(0f, 1.25f)
        }, matchWrap(bottomMarginDp = 12, context = this))

        if (!owner) {
            val adbCmd = "adb shell dpm set-device-owner com.example.duressprivacy/.DuressAdminReceiver"
            val cmdBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedDrawable(this@MainActivity, VaultPalette.inputBg, radiusDp = 10, strokeColor = VaultPalette.border)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            cmdBox.addView(TextView(this).apply {
                text = adbCmd
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(VaultPalette.accent)
            })
            cmdBox.addView(makeSecondaryButton(this, "Copy ADB Command") {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ADB Device Owner Command", adbCmd))
                toast("ADB command copied.")
            }, matchWrap(topMarginDp = 10, context = this))
            wipeCard.addView(cmdBox, matchWrap(bottomMarginDp = 12, context = this))
        }

        val toggleBtn = if (wipeEnabled) {
            makeSecondaryButton(this, "Disable Full-Device Wipe") {
                vaultStore.setFullWipeEnabled(false)
                toast("Full-device wipe turned OFF.")
                showSettings()
            }
        } else {
            makeDangerButton(this, "Enable Full-Device Wipe") {
                val explanation = if (owner) {
                    "If the duress PIN is entered, Android will be asked to factory-reset this entire device. This is irreversible. Enable only on a device you own and have backed up."
                } else {
                    "This phone is not provisioned as Device Owner. Enabling this preference will not grant reset privileges. Provisioning requires a factory-reset test device and ADB. Save this preference anyway?"
                }
                AlertDialog.Builder(this)
                    .setTitle("Enable full-device wipe?")
                    .setMessage(explanation)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("I understand") { _, _ ->
                        vaultStore.setFullWipeEnabled(true)
                        showSettings()
                    }
                    .show()
            }
        }
        wipeCard.addView(toggleBtn, matchWrap())
        root.addView(wipeCard, matchWrap(bottomMarginDp = 14, context = this))

        // PIN management card
        val pinCard = makeCard(this, paddingDp = 16)
        pinCard.addView(TextView(this).apply {
            text = "ACCESS CREDENTIALS"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(VaultPalette.textMuted)
        }, matchWrap(bottomMarginDp = 8, context = this))
        pinCard.addView(TextView(this).apply {
            text = "Rotate both your normal unlock PIN and emergency duress PIN. Both are stored solely as salted PBKDF2-HMAC-SHA256 digests."
            textSize = 13f
            setTextColor(VaultPalette.textSecondary)
            setLineSpacing(0f, 1.25f)
        }, matchWrap(bottomMarginDp = 12, context = this))
        pinCard.addView(makePrimaryButton(this, "Change PINs") { showChangePins() }, matchWrap())
        root.addView(pinCard, matchWrap(bottomMarginDp = 14, context = this))

        // Security profile card
        val specCard = makeCard(this, paddingDp = 16)
        specCard.addView(TextView(this).apply {
            text = "SECURITY PROFILE"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(VaultPalette.textMuted)
        }, matchWrap(bottomMarginDp = 10, context = this))
        specCard.addView(makeKvRow("File Encryption", "AES-256-GCM"), matchWrap(bottomMarginDp = 6, context = this))
        specCard.addView(makeKvRow("Key Storage", "Android Keystore"), matchWrap(bottomMarginDp = 6, context = this))
        specCard.addView(makeKvRow("PIN KDF", "PBKDF2-SHA256 (310k)"), matchWrap(bottomMarginDp = 6, context = this))
        specCard.addView(makeKvRow("Screen Capture", "Blocked (FLAG_SECURE)"), matchWrap(bottomMarginDp = 6, context = this))
        specCard.addView(makeKvRow("Auto-Lock", "On app background"), matchWrap(bottomMarginDp = 6, context = this))
        specCard.addView(makeKvRow("Network Access", "None (0 permissions)"), matchWrap(bottomMarginDp = 6, context = this))
        specCard.addView(makeKvRow("Backups / Transfer", "Disabled"), matchWrap(bottomMarginDp = 6, context = this))
        specCard.addView(makeKvRow("Version", "2.0.1 (build 3)"), matchWrap())
        root.addView(specCard, matchWrap(bottomMarginDp = 14, context = this))

        // Limitations card
        val limCard = makeCard(this, paddingDp = 16)
        limCard.addView(TextView(this).apply {
            text = "IMPORTANT LIMITATIONS"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(VaultPalette.warningText)
        }, matchWrap(bottomMarginDp = 8, context = this))
        limCard.addView(TextView(this).apply {
            text = "• Protects only this app; cannot replace Android's lock-screen PIN.\n" +
                "• Original files in Downloads, Gallery, SD cards, or cloud backups are not erased.\n" +
                "• Flash storage wear-leveling prevents forensic erasure guarantees.\n" +
                "• Prototype build — conduct independent review before storing sensitive material."
            textSize = 12.5f
            setTextColor(VaultPalette.textSecondary)
            setLineSpacing(0f, 1.35f)
        })
        root.addView(limCard, matchWrap())

        setContentView(scroll)
    }

    private fun startWakeCompanion() {
        val intent = Intent(this, WakeCompanionService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
            getSharedPreferences("wake_companion", Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", true).apply()
            toast("Screen-wake companion enabled. It shows a notification, not an overlay.")
            showSettings()
        } catch (_: Exception) {
            toast("Could not start the companion. Check notification permission and try again.")
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_WAKE_NOTIFICATIONS) {
            if (grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                startWakeCompanion()
            } else {
                toast("Notification permission is required for the screen-wake companion.")
            }
        }
    }

    private fun showChangePins() {
        currentScreen = Screen.CHANGE_PINS
        val (scroll, root) = makeScrollableRoot(centerVertically = false)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "ACCESS CREDENTIALS"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.14f
            setTextColor(VaultPalette.accent)
        })
        titleCol.addView(TextView(this).apply {
            text = "Change PINs"
            textSize = 23f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(VaultPalette.textPrimary)
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(makeSecondaryButton(this, "Cancel") { showSettings() })
        root.addView(header, matchWrap(bottomMarginDp = 16, context = this))

        val card = makeCard(this, paddingDp = 18)
        card.addView(makeFieldLabel(this, "CURRENT NORMAL PIN"), matchWrap())
        val currentField = makePinField(this, "Enter current normal PIN")
        card.addView(currentField, matchWrap())

        card.addView(View(this).apply {
            setBackgroundColor(VaultPalette.border)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(16)
            bottomMargin = dp(6)
        })

        card.addView(makeFieldLabel(this, "NEW NORMAL PIN (6–32 DIGITS)"), matchWrap())
        val newNormalField = makePinField(this, "Enter new normal PIN")
        card.addView(newNormalField, matchWrap())

        card.addView(makeFieldLabel(this, "CONFIRM NEW NORMAL PIN"), matchWrap(topMarginDp = 6, context = this))
        val confirmNormalField = makePinField(this, "Re-enter new normal PIN")
        card.addView(confirmNormalField, matchWrap())

        card.addView(makeFieldLabel(this, "NEW DURESS PIN (6–32 DIGITS)"), matchWrap(topMarginDp = 10, context = this))
        val newDuressField = makePinField(this, "Enter new duress PIN")
        card.addView(newDuressField, matchWrap())

        card.addView(makeFieldLabel(this, "CONFIRM NEW DURESS PIN"), matchWrap(topMarginDp = 6, context = this))
        val confirmDuressField = makePinField(this, "Re-enter new duress PIN", EditorInfo.IME_ACTION_DONE)
        card.addView(confirmDuressField, matchWrap())

        val errorView = makeInlineError()
        card.addView(errorView, matchWrap(topMarginDp = 12, context = this))

        val progressRow = makeProgressRow("Updating PIN hashes…")
        card.addView(progressRow, matchWrap(topMarginDp = 8, context = this))

        val allFields = listOf(currentField, newNormalField, confirmNormalField, newDuressField, confirmDuressField)
        lateinit var saveBtn: Button
        val saveAction = {
            if (!isBusy) {
                val cur = currentField.text.toString()
                val n = newNormalField.text.toString()
                val cn = confirmNormalField.text.toString()
                val d = newDuressField.text.toString()
                val cd = confirmDuressField.text.toString()

                val validationError = when {
                    cur.isEmpty() -> "Enter your current normal PIN."
                    else -> VaultCrypto.validateChangePins(n, cn, d, cd)
                }
                if (validationError != null) {
                    errorView.text = validationError
                    errorView.visibility = View.VISIBLE
                } else {
                    hideKeyboard()
                    errorView.visibility = View.GONE
                    isBusy = true
                    saveBtn.isEnabled = false
                    allFields.forEach { it.isEnabled = false }
                    progressRow.visibility = View.VISIBLE

                    val curChars = cur.toCharArray()
                    val nChars = n.toCharArray()
                    val dChars = d.toCharArray()
                    worker.execute {
                        val validCurrent = vaultStore.verifyNormalPin(curChars)
                        val saved = if (validCurrent) {
                            runCatching { vaultStore.savePins(nChars, dChars) }.isSuccess
                        } else {
                            nChars.fill('\u0000')
                            dChars.fill('\u0000')
                            false
                        }
                        runOnUiSafe {
                            isBusy = false
                            when {
                                !validCurrent -> {
                                    saveBtn.isEnabled = true
                                    allFields.forEach { it.isEnabled = true }
                                    progressRow.visibility = View.GONE
                                    currentField.text.clear()
                                    errorView.text = "Current normal PIN is incorrect."
                                    errorView.visibility = View.VISIBLE
                                }
                                saved -> {
                                    allFields.forEach { it.text.clear() }
                                    toast("PINs updated.")
                                    showSettings()
                                }
                                else -> {
                                    saveBtn.isEnabled = true
                                    allFields.forEach { it.isEnabled = true }
                                    progressRow.visibility = View.GONE
                                    errorView.text = "Could not update PINs. Please try again."
                                    errorView.visibility = View.VISIBLE
                                }
                            }
                        }
                    }
                }
            }
        }

        saveBtn = makePrimaryButton(this, "Save New PINs", saveAction)
        confirmDuressField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveAction()
                true
            } else {
                false
            }
        }
        card.addView(saveBtn, matchWrap(topMarginDp = 14, context = this))
        root.addView(card, matchWrap())

        setContentView(scroll)
    }

    private fun triggerDuress() {
        isUnlocked = false
        if (vaultStore.isFullWipeEnabled() && dpm.isDeviceOwnerApp(packageName)) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    dpm.wipeDevice(0)
                } else {
                    @Suppress("DEPRECATION")
                    dpm.wipeData(0)
                }
                return
            } catch (_: Exception) {
                // Fall back to app-vault erasure if Android rejects the device wipe.
            }
        }
        worker.execute {
            vaultStore.wipeVaultAndKeys()
            runOnUiSafe { showDecoyScreen() }
        }
    }

    /**
     * Neutral empty state shown after vault erasure; intentionally omits any
     * destructive warning or reference to duress mode.
     */
    private fun showDecoyScreen() {
        currentScreen = Screen.DECOY
        val (scroll, root) = makeScrollableRoot(centerVertically = true)

        addCenteredHeader(
            root,
            R.drawable.ic_shield_lock,
            eyebrow = "DURESS PRIVACY",
            title = "Private Vault",
            subtitle = "No saved items yet."
        )

        val card = makeCard(this, paddingDp = 18)
        card.addView(TextView(this).apply {
            text = "Get started by setting up your vault."
            textSize = 14f
            setTextColor(VaultPalette.textSecondary)
            gravity = Gravity.CENTER
        }, matchWrap(bottomMarginDp = 14, context = this))
        card.addView(makePrimaryButton(this, "Continue") { showSetup() }, matchWrap())
        root.addView(card, matchWrap())

        setContentView(scroll)
    }

    private fun makeStatusRow(
        label: String,
        badgeText: String,
        badgeBg: Int,
        badgeStroke: Int,
        badgeTextColor: Int
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(this@MainActivity).apply {
            text = label
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(VaultPalette.textPrimary)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(makeBadge(this@MainActivity, badgeText, badgeBg, badgeStroke, badgeTextColor))
    }

    private fun makeKvRow(label: String, value: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(this@MainActivity).apply {
            text = label
            textSize = 13f
            setTextColor(VaultPalette.textMuted)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(this@MainActivity).apply {
            text = value
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(VaultPalette.textPrimary)
        })
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQUEST_WAKE_NOTIFICATIONS = 4103
        private const val PICK_FILE_REQUEST = 4102
        private const val EXPORT_FILE_REQUEST = 4104
        private const val CRASH_PREFS_NAME = "duress_crash_log"
        private const val KEY_LAST_CRASH = "last_crash"

        private fun buildErrorReport(error: Throwable): String = buildString {
            appendLine("Duress Privacy error report")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("App: 2.0.1 (build 3)")
            appendLine()
            appendLine(android.util.Log.getStackTraceString(error).take(2500))
        }
    }
}
