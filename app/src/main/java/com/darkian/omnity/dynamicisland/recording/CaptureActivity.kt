// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md. Ported from upstream's
// modules/screen CaptureActivity as a native island tool in v1.11.3 (a plain
// ComponentActivity behind Omnity's translucent theme instead of AppCompat).
package com.darkian.omnity.dynamicisland.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.darkian.omnity.dynamicisland.core.Prefs

/**
 * Invisible screen behind the island's "Record screen" tool. If a recording is running it
 * stops it. Otherwise it asks for what's needed (notifications; microphone only when a
 * sound choice that needs it is selected in Settings), then Android's own "Start
 * recording?" prompt, which Android 14+ shows every time, and hands the answer to
 * [RecorderService]. Recording is always explicitly initiated here — nothing is
 * captured in the background, and unseen.
 */
class CaptureActivity : ComponentActivity() {
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == RESULT_OK && data != null) {
            try { RecorderService.start(this, res.resultCode, data) } catch (e: Exception) {
                Toast.makeText(this, "Couldn't start recording: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (audioChoice(this).needsPermission && !has(Manifest.permission.RECORD_AUDIO)) {
            // Record without sound rather than not at all, and say so.
            Toast.makeText(this, "No microphone access, so this recording has no sound", Toast.LENGTH_LONG).show()
            RecorderService.noSoundOnce = true
        }
        askConsent()
    }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        if (RecorderService.active) { RecorderService.command(this, RecorderService.ACTION_STOP); finish(); return }
        val need = needed(this).filterNot(::has)
        if (need.isEmpty()) askConsent() else ask.launch(need.toTypedArray())
    }

    private fun askConsent() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        try { consent.launch(mpm.createScreenCaptureIntent()) } catch (e: Exception) {
            Toast.makeText(this, "This phone can't record the screen", Toast.LENGTH_LONG).show(); finish()
        }
    }

    companion object {
        fun audioChoice(c: Context): RecordingAudio =
            runCatching { RecordingAudio.valueOf(Prefs(c).recordingAudio) }.getOrDefault(RecordingAudio.NONE)

        fun needed(c: Context): List<String> = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (audioChoice(c).needsPermission) add(Manifest.permission.RECORD_AUDIO)
        }
    }
}
