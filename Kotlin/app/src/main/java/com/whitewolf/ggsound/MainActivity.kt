package com.whitewolf.ggsound

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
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
import androidx.lifecycle.lifecycleScope
import com.whitewolf.ggsound.databinding.ActivityMainBinding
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
        setupUiListeners()
        refreshLocalIp()
        observeStreamState()
    }

    private fun restorePrefs() {
        binding.editTargetIp.setText(prefs.getString("target_ip", "192.168.1.5"))
        binding.editPort.setText(prefs.getString("port", "5005"))
        selectedMode = if (prefs.getString("mode", "RECEIVER") == "SENDER")
            StreamMode.SENDER else StreamMode.RECEIVER
        selectedSource = if (prefs.getString("source", "INTERNAL_AUDIO") == "MICROPHONE")
            SenderAudioSource.MICROPHONE else SenderAudioSource.INTERNAL_AUDIO

        applyModeUi()
        applySourceUi()
    }

    private fun savePrefs() {
        prefs.edit()
            .putString("target_ip", binding.editTargetIp.text.toString().trim())
            .putString("port", binding.editPort.text.toString().trim())
            .putString("mode", selectedMode.name)
            .putString("source", selectedSource.name)
            .apply()
    }

    private fun setupUiListeners() {
        binding.btnModeReceiver.setOnClickListener {
            if (StreamState.uiState.value.isRunning) return@setOnClickListener
            selectedMode = StreamMode.RECEIVER
            applyModeUi()
            refreshLocalIp()
            savePrefs()
        }

        binding.btnModeSender.setOnClickListener {
            if (StreamState.uiState.value.isRunning) return@setOnClickListener
            selectedMode = StreamMode.SENDER
            applyModeUi()
            savePrefs()
        }

        binding.btnSourceInternal.setOnClickListener {
            if (StreamState.uiState.value.isRunning) return@setOnClickListener
            selectedSource = SenderAudioSource.INTERNAL_AUDIO
            applySourceUi()
            savePrefs()
        }

        binding.btnSourceMic.setOnClickListener {
            if (StreamState.uiState.value.isRunning) return@setOnClickListener
            selectedSource = SenderAudioSource.MICROPHONE
            applySourceUi()
            savePrefs()
        }

        binding.btnRefreshIp.setOnClickListener { refreshLocalIp() }

        binding.btnCopyIp.setOnClickListener {
            val ip = binding.txtLocalIp.text.toString()
            if (ip.contains(".")) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("GGSound IP", ip))
                lifecycleScope.launch {
                    binding.btnCopyIp.text = "کپی شد ✓"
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
        }

        binding.switchEq.setOnCheckedChangeListener { _, isChecked ->
            StreamState.setEqEnabled(isChecked)
            binding.txtEqState.text = if (isChecked) "فعال" else "خاموش"
            binding.txtEqState.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (isChecked) R.color.accent_green_soft else R.color.text_muted
                )
            )
            if (isChecked && !eqExpanded) {
                eqExpanded = true
                binding.eqBodyPanel.visibility = View.VISIBLE
                binding.txtEqArrow.text = "▾"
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
                    updateEqLabel(index, gain)
                    StreamState.setEqBand(index, gain)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        binding.btnToggle.setOnClickListener {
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
                updateEqLabel(i, gains[i])
            }
        } finally {
            updatingSliders = false
        }
        StreamState.setAllEqGains(gains)
        if (name != "Flat" && !binding.switchEq.isChecked) {
            binding.switchEq.isChecked = true
        }
    }

    private fun updateEqLabel(band: Int, gain: Float) {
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
    }

    private fun applyModeUi() {
        val isReceiver = selectedMode == StreamMode.RECEIVER
        binding.receiverPanel.visibility = if (isReceiver) View.VISIBLE else View.GONE
        binding.senderPanel.visibility = if (isReceiver) View.GONE else View.VISIBLE

        binding.btnModeReceiver.setBackgroundResource(
            if (isReceiver) R.drawable.bg_segment_active else 0
        )
        binding.btnModeReceiver.setTextColor(
            ContextCompat.getColor(this, if (isReceiver) R.color.text_primary else R.color.text_secondary)
        )

        binding.btnModeSender.setBackgroundResource(
            if (!isReceiver) R.drawable.bg_segment_active else 0
        )
        binding.btnModeSender.setTextColor(
            ContextCompat.getColor(this, if (!isReceiver) R.color.text_primary else R.color.text_secondary)
        )

        if (!StreamState.uiState.value.isRunning) {
            binding.btnToggle.text = if (isReceiver) "شروع دریافت صدا" else "شروع ارسال صدا"
        }
    }

    private fun applySourceUi() {
        val isInternal = selectedSource == SenderAudioSource.INTERNAL_AUDIO
        binding.btnSourceInternal.setBackgroundResource(
            if (isInternal) R.drawable.bg_segment_active else 0
        )
        binding.btnSourceInternal.setTextColor(
            ContextCompat.getColor(this, if (isInternal) R.color.text_primary else R.color.text_secondary)
        )

        binding.btnSourceMic.setBackgroundResource(
            if (!isInternal) R.drawable.bg_segment_active else 0
        )
        binding.btnSourceMic.setTextColor(
            ContextCompat.getColor(this, if (!isInternal) R.color.text_primary else R.color.text_secondary)
        )
    }

    private fun refreshLocalIp() {
        binding.txtLocalIp.text = NetworkUtils.getLocalIpAddress()
    }

    private fun startStreaming() {
        savePrefs()
        val port = binding.editPort.text.toString().trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            binding.txtStatus.text = "پورت وارد شده معتبر نیست."
            return
        }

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
            StreamState.uiState.collect { state ->
                binding.txtStatus.text = state.statusText
                binding.txtFormatInfo.text = state.formatInfo

                val dotDrawable = binding.statusDot.background as? GradientDrawable
                dotDrawable?.setColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (state.isRunning) R.color.accent_green else R.color.text_muted
                    )
                )

                binding.editTargetIp.isEnabled = !state.isRunning
                binding.editPort.isEnabled = !state.isRunning

                if (state.isRunning) {
                    binding.btnToggle.text = "توقف"
                    binding.btnToggle.setBackgroundResource(R.drawable.bg_btn_danger)
                } else {
                    binding.btnToggle.text = if (selectedMode == StreamMode.RECEIVER)
                        "شروع دریافت صدا" else "شروع ارسال صدا"
                    binding.btnToggle.setBackgroundResource(R.drawable.bg_btn_primary)
                }

                // VU bar width
                val maxW = binding.vuContainer.width
                if (maxW > 0) {
                    val targetW = (state.vuLevel * maxW * 1.35f).coerceIn(0f, maxW.toFloat()).toInt()
                    val lp = binding.vuBar.layoutParams
                    if (lp.width != targetW) {
                        lp.width = targetW
                        binding.vuBar.layoutParams = lp
                    }
                }
            }
        }
    }
}
