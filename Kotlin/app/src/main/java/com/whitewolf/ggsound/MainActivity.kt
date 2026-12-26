package com.whitewolf.ggsound

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.whitewolf.ggsound.databinding.ActivityMainBinding
import com.whitewolf.ggsound.ui.CyberFrameDrawable
import com.whitewolf.ggsound.ui.CyberMotion
import com.whitewolf.ggsound.ui.CyberPalette
import com.whitewolf.ggsound.ui.CyberThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val prefs by lazy { getSharedPreferences("ggsound_prefs", Context.MODE_PRIVATE) }

    private var selectedMode = StreamMode.RECEIVER
    private var selectedSource = SenderAudioSource.INTERNAL_AUDIO
    private var eqExpanded = false
    private var updatingSliders = false
    private var isRunningUi = false
    private var copyResetJob: Job? = null

    private var themeMode = CyberThemeMode.NIGHT_CITY
    private var fxEnabled = true
    private var palette = CyberPalette.NightCity

    private var statusDotDrawable: CyberFrameDrawable? = null
    private var ctaDrawable: CyberFrameDrawable? = null

    private val dp get() = resources.displayMetrics.density

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional on API 33+ */ }

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            proceedStartSender()
        } else {
            Toast.makeText(this, "مجوز ضبط صدا برای ارسال لازم است.", Toast.LENGTH_SHORT).show()
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            launchSenderService(result.resultCode, result.data)
        } else {
            Toast.makeText(this, "مجوز ضبط صدای داخلی لغو شد.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        restorePrefs()
        applyTheme(animate = false)
        setupUiListeners()
        refreshLocalIp()
        observeStreamState()

        binding.vuMeter.onPeakPercentChanged = { pct ->
            binding.txtPeakReadout.text = String.format(Locale.US, "PK %02d%%", pct)
            binding.txtPeakReadout.setTextColor(
                when {
                    pct >= 85 -> palette.crimsonText
                    pct >= 65 -> if (palette.isLight) palette.text else palette.yellow
                    else -> palette.muted
                }
            )
        }

        binding.root.post {
            triggerSandevistanPulse()
        }
    }

    override fun onResume() {
        super.onResume()
        binding.cyberGridBg.setHostActive(true)
    }

    override fun onPause() {
        binding.cyberGridBg.setHostActive(false)
        super.onPause()
    }

    private fun restorePrefs() {
        binding.editTargetIp.setText(prefs.getString("target_ip", "192.168.1.5"))
        binding.editPort.setText(prefs.getString("port", "5005"))
        selectedMode = if (prefs.getString("mode", "RECEIVER") == "SENDER")
            StreamMode.SENDER else StreamMode.RECEIVER
        selectedSource = if (prefs.getString("source", "INTERNAL_AUDIO") == "MICROPHONE")
            SenderAudioSource.MICROPHONE else SenderAudioSource.INTERNAL_AUDIO
        themeMode = if (prefs.getString("theme_mode", "NIGHT_CITY") == "CORP_LIGHT")
            CyberThemeMode.CORP_LIGHT else CyberThemeMode.NIGHT_CITY
        fxEnabled = prefs.getBoolean("fx_enabled", true)
        palette = CyberPalette.forMode(themeMode)
    }

    private fun savePrefs() {
        prefs.edit()
            .putString("target_ip", binding.editTargetIp.text.toString().trim())
            .putString("port", binding.editPort.text.toString().trim())
            .putString("mode", selectedMode.name)
            .putString("source", selectedSource.name)
            .putString("theme_mode", themeMode.name)
            .putBoolean("fx_enabled", fxEnabled)
            .apply()
    }

    private fun frame(
        fill: Int,
        stroke: Int,
        cutDp: Float = 9f,
        strokeDp: Float = 1f,
        reticle: Int = 0
    ): CyberFrameDrawable = CyberFrameDrawable(
        fillColor = fill,
        strokeColor = stroke,
        strokeWidthPx = strokeDp * dp,
        cutPx = cutDp * dp,
        reticleColor = reticle
    )

    private fun applyTheme(animate: Boolean) {
        palette = CyberPalette.forMode(themeMode)

        window.statusBarColor = palette.headerBg
        window.navigationBarColor = palette.bg
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = palette.isLight
        }

        binding.rootFrame.setBackgroundColor(palette.bg)
        binding.cyberGridBg.applyPalette(palette)
        binding.cyberGridBg.setFxEnabled(fxEnabled)
        binding.hazardStripe.applyPalette(palette)
        binding.vuMeter.applyPalette(palette)
        binding.sandySweep.applyPalette(palette)

        binding.hudCard.background = frame(palette.bg, palette.borderStrong, cutDp = 12f, strokeDp = 1.5f, reticle = palette.yellow)
        binding.headerBar.setBackgroundColor(palette.headerBg)
        binding.headerAccentRule.setBackgroundColor(palette.yellow)

        binding.txtEyebrow.setTextColor(palette.yellow)
        binding.txtAppTitle.setTextColor(palette.headerFg)
        binding.titleGlitchCyan.setTextColor(palette.cyan)
        binding.titleGlitchCrimson.setTextColor(palette.crimson)
        binding.badgeProtocol.background = frame(palette.badgeBg, palette.badgeBorder, cutDp = 4f, strokeDp = 1f)
        binding.badgeProtocol.setTextColor(palette.badgeFg)

        // Status beacon
        val dotFill = if (isRunningUi) palette.lime else palette.statusIdle
        statusDotDrawable = CyberFrameDrawable(
            fillColor = dotFill,
            strokeColor = palette.borderStrong,
            strokeWidthPx = 1f * dp,
            cutPx = 3f * dp,
            cutTopLeft = true,
            cutTopRight = false,
            cutBottomLeft = false,
            cutBottomRight = true
        )
        binding.statusDot.background = statusDotDrawable

        // Utility buttons (FX & Theme)
        applyFxButtonUi()
        binding.btnThemeToggle.background = frame(Color.TRANSPARENT, palette.headerMuted, cutDp = 5f, strokeDp = 1f)
        binding.imgThemeIcon.setColorFilter(palette.headerFg)
        binding.txtThemeShort.setTextColor(palette.yellow)
        binding.txtThemeShort.text = if (palette.isLight) "CL" else "NC"

        // Section labels & accent bars
        binding.barSectionMode.setBackgroundColor(palette.sectionBar)
        binding.barSectionTarget.setBackgroundColor(palette.cyan)
        binding.barSectionSource.setBackgroundColor(palette.cyan)
        binding.barSectionPort.setBackgroundColor(palette.sectionBar)

        listOf(
            binding.lblSectionMode, binding.lblLocalHost, binding.lblLocalIpHint,
            binding.lblSectionTarget, binding.lblTargetIpFa, binding.lblSectionSource,
            binding.lblSourceFa, binding.lblSectionPort, binding.lblPortFa,
            binding.lblSigPrefix, binding.lblDbLow, binding.lblDbMid, binding.lblFooterBrand,
            binding.lblFreq0, binding.lblFreq1, binding.lblFreq2, binding.lblFreq3, binding.lblFreq4
        ).forEach { it.setTextColor(palette.muted) }

        binding.txtModeCode.setTextColor(palette.cyan)
        binding.lblEqTitle.setTextColor(palette.textStrong)
        binding.lblEqCode.setTextColor(palette.cyan)
        binding.imgEqArrow.setColorFilter(palette.cyan)
        binding.txtLocalIp.setTextColor(palette.textStrong)
        binding.txtFormatInfo.setTextColor(palette.cyan)
        binding.txtStatus.setTextColor(palette.muted)
        binding.txtThemeLabel.text = if (palette.isLight) "CORP LIGHT" else "NIGHT CITY"
        binding.txtThemeLabel.setTextColor(if (palette.isLight) palette.text else palette.yellow)

        // Cards
        binding.modeContainer.background = frame(palette.shell, palette.border, cutDp = 8f)
        binding.sourceContainer.background = frame(palette.shell, palette.border, cutDp = 8f)
        binding.localIpCard.background = frame(palette.panel, palette.border, cutDp = 9f, reticle = palette.cyan)
        binding.badgeBind.background = frame(palette.limeSoft, palette.lime, cutDp = 4f)
        binding.badgeBind.setTextColor(palette.lime)
        binding.eqCard.background = frame(palette.panel, palette.border, cutDp = 9f)
        binding.vuCard.background = frame(palette.panel, palette.border, cutDp = 9f)

        // Small action buttons
        binding.btnRefreshIp.background = frame(palette.panelElev, palette.border, cutDp = 6f)
        binding.btnRefreshIp.setColorFilter(palette.text)
        binding.btnCopyIp.background = frame(palette.panelElev, palette.border, cutDp = 6f)
        binding.btnCopyIp.setTextColor(palette.text)

        // Inputs
        binding.editTargetIp.background = frame(palette.input, palette.border, cutDp = 7f)
        binding.editTargetIp.setTextColor(palette.text)
        binding.editTargetIp.setHintTextColor(palette.muted)
        binding.editPort.background = frame(palette.input, palette.border, cutDp = 7f)
        binding.editPort.setTextColor(palette.text)

        // Presets
        val presetBtns = listOf(
            binding.btnPresetFlat, binding.btnPresetBass, binding.btnPresetVocal,
            binding.btnPresetRock, binding.btnPresetTreble
        )
        presetBtns.forEach {
            it.background = frame(palette.input, palette.border, cutDp = 5f)
            it.setTextColor(palette.muted)
        }

        // EQ labels & theme-matched SeekBar tints
        listOf(binding.txtEq0, binding.txtEq1, binding.txtEq2, binding.txtEq3, binding.txtEq4)
            .forEach { it.setTextColor(palette.cyan) }

        val cyanTint = ColorStateList.valueOf(palette.cyan)
        val trackTint = ColorStateList.valueOf(if (palette.isLight) Color.parseColor("#C7CDD8") else Color.parseColor("#2A354A"))
        listOf(binding.seekEq0, binding.seekEq1, binding.seekEq2, binding.seekEq3, binding.seekEq4).forEach { sb ->
            sb.progressTintList = cyanTint
            sb.thumbTintList = cyanTint
            sb.progressBackgroundTintList = trackTint
        }

        val eqStates = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        binding.switchEq.thumbTintList = ColorStateList(eqStates, intArrayOf(palette.cyan, palette.muted))
        binding.switchEq.trackTintList = ColorStateList(eqStates, intArrayOf(palette.cyanSoft, if (palette.isLight) Color.parseColor("#CFD5E0") else Color.parseColor("#1F2736")))

        updateEqStateText()
        applyModeUi(animate = false)
        applySourceUi()
        applyRunningUi(isRunningUi)

        if (animate) triggerSandevistanPulse()
    }

    private fun applyFxButtonUi() {
        val activeColor = if (fxEnabled) palette.cyan else palette.headerMuted
        binding.btnFxToggle.background = frame(
            Color.TRANSPARENT,
            if (fxEnabled) palette.cyan else palette.borderStrong,
            cutDp = 5f,
            strokeDp = 1f
        )
        binding.imgFxIcon.setColorFilter(activeColor)
        binding.txtFxLabel.setTextColor(activeColor)
        binding.btnFxToggle.alpha = if (fxEnabled) 1f else 0.65f
    }

    private fun triggerSandevistanPulse() {
        binding.sandySweep.trigger(fxEnabled)
        CyberMotion.glitchTitle(
            binding.txtAppTitle,
            binding.titleGlitchCyan,
            binding.titleGlitchCrimson,
            fxEnabled
        )
    }

    private fun updateEqStateText() {
        val checked = binding.switchEq.isChecked
        binding.txtEqState.text = if (checked) "فعال" else "خاموش"
        binding.txtEqState.setTextColor(if (checked) palette.lime else palette.muted)
    }

    private fun applyRunningUi(running: Boolean) {
        isRunningUi = running
        binding.editTargetIp.isEnabled = !running
        binding.editPort.isEnabled = !running
        binding.editTargetIp.alpha = if (running) 0.55f else 1f
        binding.editPort.alpha = if (running) 0.55f else 1f

        val modeAlpha = if (running) 0.52f else 1f
        binding.btnModeReceiver.alpha = modeAlpha
        binding.btnModeSender.alpha = modeAlpha
        binding.btnSourceInternal.alpha = modeAlpha
        binding.btnSourceMic.alpha = modeAlpha

        statusDotDrawable?.updateColors(
            fill = if (running) palette.lime else palette.statusIdle,
            stroke = palette.borderStrong
        )

        binding.txtTelemetryBadge.text = if (running) "LIVE TCP" else "STANDBY"
        binding.txtTelemetryBadge.setTextColor(if (running) palette.lime else palette.muted)

        if (running) {
            binding.btnToggle.text = "توقف استریم"
            ctaDrawable = frame(palette.ctaRunBg, palette.ctaRunBorder, cutDp = 10f, strokeDp = 1.5f, reticle = palette.yellow)
            binding.btnToggle.background = ctaDrawable
            binding.btnToggle.setTextColor(palette.ctaRunFg)
        } else {
            binding.btnToggle.text = if (selectedMode == StreamMode.RECEIVER)
                "شروع دریافت صدا" else "شروع ارسال صدا"
            ctaDrawable = frame(palette.ctaIdleBg, palette.ctaIdleBorder, cutDp = 10f, strokeDp = 1.5f, reticle = palette.cyan)
            binding.btnToggle.background = ctaDrawable
            binding.btnToggle.setTextColor(palette.ctaIdleFg)
        }
    }

    private fun setupUiListeners() {
        binding.btnFxToggle.setOnClickListener {
            fxEnabled = !fxEnabled
            binding.cyberGridBg.setFxEnabled(fxEnabled)
            applyFxButtonUi()
            savePrefs()
            if (fxEnabled) triggerSandevistanPulse()
        }

        binding.btnThemeToggle.setOnClickListener {
            themeMode = if (themeMode == CyberThemeMode.NIGHT_CITY)
                CyberThemeMode.CORP_LIGHT else CyberThemeMode.NIGHT_CITY
            applyTheme(animate = true)
            savePrefs()
        }

        binding.btnModeReceiver.setOnClickListener {
            if (StreamState.uiState.value.isRunning || selectedMode == StreamMode.RECEIVER) return@setOnClickListener
            selectedMode = StreamMode.RECEIVER
            applyModeUi(animate = true)
            refreshLocalIp()
            savePrefs()
        }

        binding.btnModeSender.setOnClickListener {
            if (StreamState.uiState.value.isRunning || selectedMode == StreamMode.SENDER) return@setOnClickListener
            selectedMode = StreamMode.SENDER
            applyModeUi(animate = true)
            savePrefs()
        }

        binding.btnSourceInternal.setOnClickListener {
            if (StreamState.uiState.value.isRunning) return@setOnClickListener
            selectedSource = SenderAudioSource.INTERNAL_AUDIO
            applySourceUi()
            CyberMotion.pop(it, fxEnabled, 1.04f, 160L)
            savePrefs()
        }

        binding.btnSourceMic.setOnClickListener {
            if (StreamState.uiState.value.isRunning) return@setOnClickListener
            selectedSource = SenderAudioSource.MICROPHONE
            applySourceUi()
            CyberMotion.pop(it, fxEnabled, 1.04f, 160L)
            savePrefs()
        }

        binding.btnRefreshIp.setOnClickListener {
            refreshLocalIp()
            CyberMotion.pop(it, fxEnabled, 1.12f, 170L)
        }

        binding.btnCopyIp.setOnClickListener {
            val ip = binding.txtLocalIp.text.toString()
            if (ip.contains(".")) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("GGSound IP", ip))
                copyResetJob?.cancel()
                copyResetJob = lifecycleScope.launch {
                    binding.btnCopyIp.text = "کپی شد"
                    CyberMotion.pop(binding.btnCopyIp, fxEnabled, 1.08f, 160L)
                    delay(1400)
                    binding.btnCopyIp.text = "کپی IP"
                }
            }
        }

        // Equalizer header expand/collapse
        binding.eqHeader.setOnClickListener {
            eqExpanded = !eqExpanded
            binding.eqBodyPanel.visibility = if (eqExpanded) View.VISIBLE else View.GONE
            binding.txtEqArrow.text = if (eqExpanded) "▾" else "▸"
            CyberMotion.rotateTo(binding.imgEqArrow, if (eqExpanded) 0f else 90f, fxEnabled, 210L)
            if (eqExpanded) {
                CyberMotion.revealPanel(binding.eqBodyPanel, fxEnabled, fromYDp = -8f, durationMs = 220L)
            }
        }

        binding.switchEq.setOnCheckedChangeListener { _, isChecked ->
            StreamState.setEqEnabled(isChecked)
            updateEqStateText()
            CyberMotion.pop(binding.txtEqState, fxEnabled, 1.12f, 160L)
            if (isChecked && !eqExpanded) {
                eqExpanded = true
                binding.eqBodyPanel.visibility = View.VISIBLE
                binding.txtEqArrow.text = "▾"
                CyberMotion.rotateTo(binding.imgEqArrow, 0f, fxEnabled, 210L)
                CyberMotion.revealPanel(binding.eqBodyPanel, fxEnabled, fromYDp = -8f, durationMs = 220L)
            }
        }

        val presets = listOf(
            binding.btnPresetFlat to "Flat",
            binding.btnPresetBass to "Bass",
            binding.btnPresetVocal to "Vocal",
            binding.btnPresetRock to "Rock",
            binding.btnPresetTreble to "Treble"
        )
        for ((btn, name) in presets) {
            btn.setOnClickListener {
                applyEqPreset(name)
                CyberMotion.pop(btn, fxEnabled, 1.08f, 160L)
            }
        }

        val sliders = listOf(
            binding.seekEq0, binding.seekEq1, binding.seekEq2, binding.seekEq3, binding.seekEq4
        )
        sliders.forEachIndexed { index, seekBar ->
            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (updatingSliders) return
                    val gain = ((progress - 120) / 10f * 10f).roundToInt() / 10f
                    updateEqLabel(index, gain, pop = fromUser)
                    StreamState.setEqBand(index, gain)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        binding.btnToggle.setOnClickListener {
            CyberMotion.pop(it, fxEnabled, 0.96f, 150L)
            triggerSandevistanPulse()
            if (StreamState.uiState.value.isRunning) {
                val stopIntent = Intent(this, AudioStreamService::class.java).apply {
                    action = AudioStreamService.ACTION_STOP
                }
                startService(stopIntent)
            } else {
                startStreaming()
            }
        }
    }

    private fun applyEqPreset(name: String) {
        val gains = FiveBandEqualizer.presetGains(name)
        val sliders = listOf(
            binding.seekEq0, binding.seekEq1, binding.seekEq2, binding.seekEq3, binding.seekEq4
        )
        updatingSliders = true
        try {
            for (i in gains.indices) {
                sliders[i].progress = ((gains[i] + 12f) * 10f).roundToInt()
                updateEqLabel(i, gains[i], pop = true)
            }
        } finally {
            updatingSliders = false
        }
        StreamState.setAllEqGains(gains)
        if (name != "Flat" && !binding.switchEq.isChecked) {
            binding.switchEq.isChecked = true
        }
    }

    private fun updateEqLabel(band: Int, gain: Float, pop: Boolean = false) {
        val label: TextView = when (band) {
            0 -> binding.txtEq0
            1 -> binding.txtEq1
            2 -> binding.txtEq2
            3 -> binding.txtEq3
            else -> binding.txtEq4
        }
        val sign = if (gain > 0.05f) "+" else ""
        val txt = if (gain % 1f == 0f) "${gain.toInt()}" else String.format(Locale.US, "%.1f", gain)
        label.text = "$sign$txt dB"
        label.setTextColor(
            if (kotlin.math.abs(gain) >= 6f && !palette.isLight) palette.yellow else palette.cyan
        )
        if (pop) CyberMotion.pop(label, fxEnabled, 1.12f, 150L)
    }

    private fun applyModeUi(animate: Boolean) {
        val isReceiver = selectedMode == StreamMode.RECEIVER
        binding.receiverPanel.visibility = if (isReceiver) View.VISIBLE else View.GONE
        binding.senderPanel.visibility = if (isReceiver) View.GONE else View.VISIBLE
        binding.txtModeCode.text = if (isReceiver) "RX DOWNLINK" else "TX UPLINK"

        binding.btnModeReceiver.background = if (isReceiver)
            frame(palette.modeActiveBg, palette.modeActiveBg, cutDp = 6f) else null
        binding.btnModeReceiver.setTextColor(if (isReceiver) palette.modeActiveFg else palette.muted)

        binding.btnModeSender.background = if (!isReceiver)
            frame(palette.modeActiveBg, palette.modeActiveBg, cutDp = 6f) else null
        binding.btnModeSender.setTextColor(if (!isReceiver) palette.modeActiveFg else palette.muted)

        if (!StreamState.uiState.value.isRunning) {
            binding.btnToggle.text = if (isReceiver) "شروع دریافت صدا" else "شروع ارسال صدا"
        }

        if (animate) {
            CyberMotion.revealPanel(
                if (isReceiver) binding.receiverPanel else binding.senderPanel,
                fxEnabled,
                fromYDp = 10f,
                durationMs = 240L
            )
            triggerSandevistanPulse()
        }
    }

    private fun applySourceUi() {
        val isInternal = selectedSource == SenderAudioSource.INTERNAL_AUDIO
        binding.btnSourceInternal.background = if (isInternal)
            frame(palette.modeActiveBg, palette.modeActiveBg, cutDp = 6f) else null
        binding.btnSourceInternal.setTextColor(if (isInternal) palette.modeActiveFg else palette.muted)

        binding.btnSourceMic.background = if (!isInternal)
            frame(palette.modeActiveBg, palette.modeActiveBg, cutDp = 6f) else null
        binding.btnSourceMic.setTextColor(if (!isInternal) palette.modeActiveFg else palette.muted)
    }

    private fun refreshLocalIp() {
        binding.txtLocalIp.text = NetworkUtils.getLocalIpAddress()
    }

    private fun startStreaming() {
        savePrefs()
        val port = binding.editPort.text.toString().trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            binding.txtStatus.text = "پورت وارد شده معتبر نیست."
            binding.txtStatus.setTextColor(palette.crimsonText)
            return
        }

        binding.txtStatus.setTextColor(palette.muted)
        if (selectedMode == StreamMode.RECEIVER) {
            val intent = Intent(this, AudioStreamService::class.java).apply {
                action = AudioStreamService.ACTION_START_RECEIVER
                putExtra(AudioStreamService.EXTRA_PORT, port)
            }
            ContextCompat.startForegroundService(this, intent)
        } else {
            val ip = binding.editTargetIp.text.toString().trim()
            if (ip.isEmpty()) {
                binding.txtStatus.text = "آی‌پی کامپیوتر گیرنده را وارد کنید."
                binding.txtStatus.setTextColor(palette.crimsonText)
                return
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                return
            }
            proceedStartSender()
        }
    }

    private fun proceedStartSender() {
        if (selectedSource == SenderAudioSource.INTERNAL_AUDIO) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                Toast.makeText(
                    this,
                    "ضبط صدای داخلی نیازمند اندروید ۱۰ به بالا است. حالت میکروفون را انتخاب کنید.",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        } else {
            launchSenderService(Activity.RESULT_CANCELED, null)
        }
    }

    private fun launchSenderService(projCode: Int, projData: Intent?) {
        val port = binding.editPort.text.toString().trim().toIntOrNull() ?: 5005
        val ip = binding.editTargetIp.text.toString().trim()

        val intent = Intent(this, AudioStreamService::class.java).apply {
            action = AudioStreamService.ACTION_START_SENDER
            putExtra(AudioStreamService.EXTRA_TARGET_IP, ip)
            putExtra(AudioStreamService.EXTRA_PORT, port)
            putExtra(AudioStreamService.EXTRA_SOURCE, selectedSource.name)
            putExtra(AudioStreamService.EXTRA_PROJECTION_CODE, projCode)
            if (projData != null) {
                putExtra(AudioStreamService.EXTRA_PROJECTION_DATA, projData)
            }
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun observeStreamState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                StreamState.uiState.collect { state ->
                    binding.txtStatus.text = state.statusText
                    binding.txtFormatInfo.text = state.formatInfo

                    if (state.isRunning != isRunningUi) {
                        applyRunningUi(state.isRunning)
                    }

                    if (state.isRunning) {
                        binding.vuMeter.setLevel(state.vuLevel)
                    } else if (state.vuLevel <= 0.001f) {
                        binding.vuMeter.reset()
                    }
                }
            }
        }
    }
}
