package com.zone.domination

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
    private lateinit var pingTestButton: Button
    private lateinit var pingTestStats: TextView
    private lateinit var batteryButton: Button
    private lateinit var appInfoButton: Button

    private var currentDurationSeconds: Int = DEFAULT_DURATION_SECONDS
    private var currentRole: SyncRole = SyncRole.IDLE
    private var pingTestEnabled: Boolean = false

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
        pingTestButton = findViewById(R.id.btnPingTest)
        pingTestStats = findViewById(R.id.txtPingTestStats)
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
        pingTestButton.setOnClickListener { togglePingTest() }
        batteryButton.setOnClickListener { SoundSyncService.openBatteryOptimization(this) }
        appInfoButton.setOnClickListener { SoundSyncService.openAppInfo(this) }

        updateRoleUI()
    }

    override fun onResume() {
        super.onResume()
        currentRole = SoundSyncService.currentRole
        pingTestEnabled = SoundSyncService.pingTestRequested
        registerReceiver(pingTestReceiver, IntentFilter(SoundSyncService.ACTION_PING_TEST_STATS), Context.RECEIVER_NOT_EXPORTED)
        updateRoleUI()
    }

    override fun onPause() {
        super.onPause()
        runCatching { unregisterReceiver(pingTestReceiver) }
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
        val isMaster = currentRole == SyncRole.MASTER
        testBeepButton.visibility = if (isMaster) View.VISIBLE else View.GONE
        pingTestButton.visibility = if (isMaster) View.VISIBLE else View.GONE
        pingTestStats.visibility = if (isMaster) View.VISIBLE else View.GONE
        pingTestButton.text = if (pingTestEnabled) "${getString(R.string.ping_test)} (ON)" else getString(R.string.ping_test)
        SoundSyncService.lastPingTestStats?.let { stats ->
            if (isMaster) {
                pingTestStats.text = formatPingTestStats(stats.avgRttMs, stats.lossFraction)
            }
        }
    }

    private fun sendTestBeep() {
        SoundSyncService.sendEvent(this, SoundEvent.BEEP, playLocal = true)
    }

    private fun togglePingTest() {
        pingTestEnabled = !pingTestEnabled
        if (pingTestEnabled) {
            SoundSyncService.ensureRunning(this)
            SoundSyncService.startPingTest(this)
        } else {
            SoundSyncService.stopPingTest(this)
        }
        updateRoleUI()
    }

    private fun formatPingTestStats(rtt: Double, loss: Double): String {
        val lossPercent = loss * 100.0
        return "RTT ${"%.1f".format(rtt)} ms | Loss ${"%.1f".format(lossPercent)}% (2s)"
    }

    private val pingTestReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != SoundSyncService.ACTION_PING_TEST_STATS) return
            val rtt = intent.getDoubleExtra(SoundSyncService.EXTRA_PING_TEST_RTT, -1.0)
            val loss = intent.getDoubleExtra(SoundSyncService.EXTRA_PING_TEST_LOSS, -1.0)
            if (rtt >= 0 && loss >= 0 && currentRole == SyncRole.MASTER) {
                pingTestStats.text = formatPingTestStats(rtt, loss)
            }
        }
    }

    companion object {
        private const val MIN_DURATION_SECONDS = 5
        private const val MAX_DURATION_SECONDS = 600
        private const val DEFAULT_DURATION_SECONDS = 10
    }
}
