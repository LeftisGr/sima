package app.blacktree.sima

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Helps people nearby find a person they cannot see: behind a door, on another floor, under debris.
 * Three loud beeps and three flashes, then a pause: three signals is the old distress call of
 * whistles and lights. Runs only while the person wants it, stops by itself after half an hour to
 * save the battery, and never in the discreet mode, where noise could put the person in danger.
 */
class Siren(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        _on.value = true
        job = scope.launch {
            val audio = context.getSystemService(AudioManager::class.java)
            val before = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }
            val tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME) }.getOrNull()
            val torch = torchId()
            // The screen may be off: without this the phone would sleep between beeps.
            val wake = context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sima:siren").apply { acquire(LIMIT_MS + 5_000) }
            val until = System.currentTimeMillis() + LIMIT_MS
            try {
                while (isActive && System.currentTimeMillis() < until) {
                    repeat(3) {
                        tone?.startTone(ToneGenerator.TONE_DTMF_D, 350)
                        light(torch, true)
                        delay(350)
                        light(torch, false)
                        delay(250)
                    }
                    delay(1_800)
                }
            } finally {
                light(torch, false)
                tone?.release()
                runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, before, 0) }
                if (wake.isHeld) wake.release()
                _on.value = false
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _on.value = false
    }

    private fun torchId(): String? = runCatching {
        val cameras = context.getSystemService(CameraManager::class.java)
        cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }.getOrNull()

    private fun light(id: String?, on: Boolean) {
        if (id == null) return
        runCatching { context.getSystemService(CameraManager::class.java).setTorchMode(id, on) }
    }

    companion object {
        private const val LIMIT_MS = 30 * 60_000L
    }
}
