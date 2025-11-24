package com.zone.domination

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class StartActivity : AppCompatActivity() {

    private lateinit var durationLabel: TextView
    private lateinit var durationSeek: SeekBar
    private lateinit var startButton: Button
    private lateinit var roleStatus: TextView
    private lateinit var masterButton: Button
    private lateinit var speakerButton: Button
    private lateinit var testBeepButton: Button
    private lateinit var batteryButton: Button
    private lateinit var appInfoButton: Button

    private var currentDurationSeconds: Int = DEFAULT_DURATION_SECONDS
    private var currentRole: SyncRole = SyncRole.IDLE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_start)

        durationLabel = findViewById(R.id.txtDuration)
        durationSeek = findViewById(R.id.seekDuration)
        startButton = findViewById(R.id.btnStart)
        roleStatus = findViewById(R.id.txtRoleStatus)
        masterButton = findViewById(R.id.btnDefineMaster)
        speakerButton = findViewById(R.id.btnDefineSpeaker)
        testBeepButton = findViewById(R.id.btnTestBeep)
        batteryButton = findViewById(R.id.btnBatteryOptimization)
        appInfoButton = findViewById(R.id.btnAppInfo)

        durationSeek.max = MAX_DURATION_SECONDS - MIN_DURATION_SECONDS
        currentDurationSeconds = DEFAULT_DURATION_SECONDS
        durationSeek.progress = currentDurationSeconds - MIN_DURATION_SECONDS

        updateLabel()

        durationSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                currentDurationSeconds = MIN_DURATION_SECONDS + progress
                updateLabel()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        startButton.setOnClickListener {
            val intent = Intent(this, MainActivity::class.java)
            intent.putExtra("duration_seconds", currentDurationSeconds)
            startActivity(intent)
        }

        masterButton.setOnClickListener { setRole(SyncRole.MASTER) }
        speakerButton.setOnClickListener { setRole(SyncRole.SPEAKER) }
        testBeepButton.setOnClickListener { sendTestBeep() }
        batteryButton.setOnClickListener { SoundSyncService.openBatteryOptimization(this) }
        appInfoButton.setOnClickListener { SoundSyncService.openAppInfo(this) }

        updateRoleUI()
    }

    override fun onResume() {
        super.onResume()
        currentRole = SoundSyncService.currentRole
        updateRoleUI()
    }

    private fun updateLabel() {
        durationLabel.text = "${currentDurationSeconds} s"
    }

    private fun setRole(role: SyncRole) {
        currentRole = role
        SoundSyncService.ensureRunning(this)
        SoundSyncService.updateRole(this, role)
        updateRoleUI()
    }

    private fun updateRoleUI() {
        val label = when (currentRole) {
            SyncRole.MASTER -> getString(R.string.role_master)
            SyncRole.SPEAKER -> getString(R.string.role_speaker)
            SyncRole.IDLE -> getString(R.string.role_idle)
        }
        roleStatus.text = label
        testBeepButton.visibility = if (currentRole == SyncRole.MASTER) View.VISIBLE else View.GONE
    }

    private fun sendTestBeep() {
        SoundSyncService.sendEvent(this, SoundEvent.BEEP, playLocal = true)
    }

    companion object {
        private const val MIN_DURATION_SECONDS = 5
        private const val MAX_DURATION_SECONDS = 600
        private const val DEFAULT_DURATION_SECONDS = 10
    }
}
