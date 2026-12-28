package com.example.mymusic

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/** Averages left and right into both speakers while [enabled] is on. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MonoAudioProcessor : BaseAudioProcessor() {
    companion object {
        @Volatile var enabled = false
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount == 2) inputAudioFormat
        else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val output = replaceOutputBuffer(inputBuffer.remaining())
        if (enabled) while (inputBuffer.remaining() >= 4) {
            val mixed = ((inputBuffer.short + inputBuffer.short) / 2).toShort()
            output.putShort(mixed).putShort(mixed)
        }
        output.put(inputBuffer)
        output.flip()
    }
}