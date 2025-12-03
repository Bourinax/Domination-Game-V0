package com.zone.domination

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var topButton: Button   // ELF (haut)
    private lateinit var bottomButton: Button // ORC (bas)
    private lateinit var resetButton: ImageButton
    private lateinit var pauseButton: ImageButton

    private var startTimeMs: Long = DEFAULT_START_TIME_MS
    private var orcTimeMs: Long = DEFAULT_START_TIME_MS
    private var elfTimeMs: Long = DEFAULT_START_TIME_MS

    private var activeTeam: Team? = null
    private var hasWinner: Boolean = false
    private var timer: CountDownTimer? = null
    private var isPaused: Boolean = false

    private var mediaPlayer: MediaPlayer? = null
    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private enum class Team { ORC, ELF }

    private val resetHandler = Handler(Looper.getMainLooper())
    private val resetHoldMillis = 2000L
    private var resetRunnablePosted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        topButton = findViewById(R.id.btnElfTop)
        bottomButton = findViewById(R.id.btnOrcBottom)
        resetButton = findViewById(R.id.btnReset)
        pauseButton = findViewById(R.id.btnPause)

        val durationSeconds = intent.getIntExtra("duration_seconds", DEFAULT_DURATION_SECONDS)
        startTimeMs = (durationSeconds * 1000L).coerceAtLeast(1_000L)
        orcTimeMs = startTimeMs
        elfTimeMs = startTimeMs

        updateButtonVisuals()
        playStartSound()

        resetButton.setOnTouchListener { _, event -> handleResetTouch(event) }
        pauseButton.setOnClickListener { togglePause() }
        topButton.setOnClickListener { startForTeam(Team.ELF) }
        bottomButton.setOnClickListener { startForTeam(Team.ORC) }

        updatePauseButtonStyle()
    }

    private fun startForTeam(team: Team) {
        if (hasWinner || activeTeam == team || isPaused) return
        if ((team == Team.ORC && orcTimeMs <= 0L) || (team == Team.ELF && elfTimeMs <= 0L)) return
        startCountdown(team, playCaptureSound = true)
    }

    private fun startCountdown(team: Team, playCaptureSound: Boolean) {
        timer?.cancel()
        timer = null

        if (playCaptureSound) {
            playCaptureSound(team)
        }
        activeTeam = team
        val startTime = if (team == Team.ORC) orcTimeMs else elfTimeMs

        updateButtonVisuals()

        timer = object : CountDownTimer(startTime, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                if (team == Team.ORC) {
                    orcTimeMs = millisUntilFinished
                } else {
                    elfTimeMs = millisUntilFinished
                }
                updateButtonVisuals()
            }

            override fun onFinish() {
                if (team == Team.ORC) {
                    orcTimeMs = 0
                } else {
                    elfTimeMs = 0
                }
                updateButtonVisuals()
                playVictorySound(team)
                hasWinner = true
                activeTeam = null
                isPaused = false
                updatePauseButtonStyle()
                timer = null
            }
        }.start()
    }

    private fun resetGame(playSound: Boolean = true) {
        timer?.cancel()
        timer = null
        hasWinner = false
        activeTeam = null
        orcTimeMs = startTimeMs
        elfTimeMs = startTimeMs
        isPaused = false
        updatePauseButtonStyle()
        stopAllSounds()
        updateButtonVisuals()
        if (playSound) {
            playResetSound()
        }
    }

    private fun handleResetTouch(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (!resetRunnablePosted) {
                    resetRunnablePosted = true
                    resetHandler.postDelayed({
                        resetRunnablePosted = false
                        resetToStart()
                    }, resetHoldMillis)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                resetHandler.removeCallbacksAndMessages(null)
                resetRunnablePosted = false
                return true
            }
        }
        return false
    }

    private fun resetToStart() {
        resetGame()
        val intent = Intent(this, StartActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivity(intent)
        finish()
    }

    private fun updateButtonVisuals() {
        val orcLabel = if (activeTeam == Team.ORC) "▶ ORC" else "ORC"
        val elfLabel = if (activeTeam == Team.ELF) "▶ ELF" else "ELF"

        topButton.text = elfLabel + "\n" + formatTime(elfTimeMs)
        bottomButton.text = orcLabel + "\n" + formatTime(orcTimeMs)

        val orcActive = ContextCompat.getColor(this, R.color.team_orc_active)
        val orcInactive = ContextCompat.getColor(this, R.color.team_orc_inactive)
        val elfActive = ContextCompat.getColor(this, R.color.team_elf_active)
        val elfInactive = ContextCompat.getColor(this, R.color.team_elf_inactive)
        val gold = ContextCompat.getColor(this, R.color.team_gold_border)
        val textColor = ContextCompat.getColor(this, R.color.team_text)

        fun applyStyle(button: Button, isActive: Boolean, activeColor: Int, inactiveColor: Int) {
            val bgColor = if (isActive) activeColor else inactiveColor
            val strokeColor = if (isActive) gold else Color.TRANSPARENT
            val strokeWidthPx = if (isActive) resources.getDimensionPixelSize(R.dimen.active_border_width) else 0

            val drawable = GradientDrawable()
            drawable.setColor(bgColor)
            drawable.cornerRadius = 0f
            drawable.setStroke(strokeWidthPx, strokeColor)
            button.background = drawable
            button.setTextColor(textColor)
        }

        applyStyle(topButton, activeTeam == Team.ELF, elfActive, elfInactive)
        applyStyle(bottomButton, activeTeam == Team.ORC, orcActive, orcInactive)
    }

    private fun togglePause() {
        if (hasWinner) return
        if (!isPaused) {
            timer?.cancel()
            timer = null
            isPaused = true
            updatePauseButtonStyle()
        } else {
            isPaused = false
            updatePauseButtonStyle()
            activeTeam?.let { startCountdown(it, playCaptureSound = false) }
        }
    }

    private fun updatePauseButtonStyle() {
        val gold = ContextCompat.getColor(this, R.color.team_gold_border)
        val black = Color.parseColor("#000000")
        val strokeWidth = resources.getDimensionPixelSize(R.dimen.active_border_width)
        val padding = (12 * resources.displayMetrics.density).toInt()

        val drawable = GradientDrawable().apply {
            setColor(black)
            cornerRadius = 12f
            if (isPaused) {
                setStroke(strokeWidth, gold)
            }
        }
        pauseButton.background = drawable
        pauseButton.setPadding(padding, padding, padding, padding)
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = ms / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%02d:%02d".format(minutes, seconds)
    }

    private fun playCaptureSound(team: Team) {
        val (cryRes, captureRes) = when (team) {
            Team.ORC -> R.raw.orcs_victory_cry to R.raw.orcs_capture
            Team.ELF -> R.raw.elves_victory_cry to R.raw.elves_capture
        }
        val event = when (team) {
            Team.ORC -> SoundEvent.CAPTURE_ORC
            Team.ELF -> SoundEvent.CAPTURE_ELF
        }
        broadcastGameSound(event)
        playSoundSequence(cryRes, captureRes)
    }

    private fun playResetSound() {
        resetButton.playSoundEffect(SoundEffectConstants.CLICK)
        broadcastGameSound(SoundEvent.RESET)
    }

    private fun playVictorySound(team: Team) {
        val (victoryRes, cryRes) = when (team) {
            Team.ORC -> R.raw.orcs_victory to R.raw.orcs_victory_cry
            Team.ELF -> R.raw.elves_victory to R.raw.elves_victory_cry
        }
        val event = when (team) {
            Team.ORC -> SoundEvent.VICTORY_ORC
            Team.ELF -> SoundEvent.VICTORY_ELF
        }
        broadcastGameSound(event)
        playSoundSequence(victoryRes, cryRes)
    }

    private fun playStartSound() {
        broadcastGameSound(SoundEvent.START)
        playSoundSequence(R.raw.game_start_v1)
    }

    private fun playSoundSequence(vararg resIds: Int) {
        stopAllSounds()
        playSoundAtIndex(resIds.toList(), 0)
    }

    private fun playSoundAtIndex(resIds: List<Int>, index: Int) {
        if (index >= resIds.size) {
            mediaPlayer = null
            return
        }
        val fd = resources.openRawResourceFd(resIds[index]) ?: run {
            playSoundAtIndex(resIds, index + 1)
            return
        }
        val mp = MediaPlayer()
        mediaPlayer = mp
        mp.setAudioAttributes(audioAttributes)
        mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
        fd.close()
        mp.setVolume(1f, 1f)
        mp.setOnCompletionListener {
            it.release()
            if (index + 1 < resIds.size) {
                playSoundAtIndex(resIds, index + 1)
            } else {
                mediaPlayer = null
            }
        }
        mp.setOnErrorListener { player, _, _ ->
            player.release()
            if (index + 1 < resIds.size) {
                playSoundAtIndex(resIds, index + 1)
            } else {
                mediaPlayer = null
            }
            true
        }
        mp.prepare()
        mp.start()
    }

    private fun stopAllSounds() {
        mediaPlayer?.setOnCompletionListener(null)
        mediaPlayer?.setOnErrorListener(null)
        mediaPlayer?.stop()
        mediaPlayer?.release()
        mediaPlayer = null
    }

    override fun onDestroy() {
        super.onDestroy()
        timer?.cancel()
        stopAllSounds()
        stopTcpServer()
    }

    companion object {
        private const val DEFAULT_DURATION_SECONDS = 10
        private const val DEFAULT_START_TIME_MS: Long = DEFAULT_DURATION_SECONDS * 1000L
    }

    // No-op TCP server retained to avoid removing layout logic; not used for network now
    private fun startTcpServer() {}
    private fun broadcastTcp(message: String) {}
    private fun stopTcpServer() {}

    private fun broadcastGameSound(event: SoundEvent) {
        SoundSyncService.sendEvent(this, event, playLocal = false)
    }
}
