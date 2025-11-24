package com.zone.domination

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class StartActivity : AppCompatActivity() {

    private lateinit var durationLabel: TextView
    private lateinit var durationSeek: SeekBar
    private lateinit var startButton: Button

    private var currentDurationSeconds: Int = DEFAULT_DURATION_SECONDS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_start)

        durationLabel = findViewById(R.id.txtDuration)
        durationSeek = findViewById(R.id.seekDuration)
        startButton = findViewById(R.id.btnStart)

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
    }

    private fun updateLabel() {
        durationLabel.text = "${currentDurationSeconds} s"
    }

    companion object {
        private const val MIN_DURATION_SECONDS = 5
        private const val MAX_DURATION_SECONDS = 600
        private const val DEFAULT_DURATION_SECONDS = 10
    }
}
