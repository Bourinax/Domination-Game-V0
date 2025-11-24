package com.zone.domination

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

class SoundPlayer(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null
    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    fun play(resIds: List<Int>) {
        stop()
        playSequence(resIds, 0)
    }

    fun stop() {
        mediaPlayer?.setOnCompletionListener(null)
        mediaPlayer?.setOnErrorListener(null)
        mediaPlayer?.stop()
        mediaPlayer?.release()
        mediaPlayer = null
    }

    private fun playSequence(resIds: List<Int>, index: Int) {
        if (index >= resIds.size) {
            mediaPlayer = null
            return
        }
        val fd = context.resources.openRawResourceFd(resIds[index]) ?: run {
            playSequence(resIds, index + 1)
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
                playSequence(resIds, index + 1)
            } else {
                mediaPlayer = null
            }
        }
        mp.setOnErrorListener { player, _, _ ->
            player.release()
            if (index + 1 < resIds.size) {
                playSequence(resIds, index + 1)
            } else {
                mediaPlayer = null
            }
            true
        }
        mp.prepare()
        mp.start()
    }
}
