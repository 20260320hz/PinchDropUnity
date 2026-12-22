package com.xibihe.pinchdrop.pico.platform

import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity
import com.xibihe.pinchdrop.pico.content.SceneRecorder

class LaunchActivity : SpatialLaunchActivity() {
    companion object {
        val requested = androidx.compose.runtime.mutableStateOf<String?>(null)
        val entry = androidx.compose.runtime.mutableIntStateOf(0)
        val foreground = androidx.compose.runtime.mutableStateOf(false)
    }

    override fun onCreate(state: android.os.Bundle?) {
        requested.value = intent.getStringExtra("gallery_scene")
        super.onCreate(state)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        requested.value = intent.getStringExtra("gallery_scene")
        if (!SceneRecorder.busy.value && foreground.value) entry.intValue++
    }

    override fun onStart() {
        super.onStart()
        foreground.value = true
    }

    override fun onStop() {
        foreground.value = false
        super.onStop()
    }

    override fun onRestart() {
        super.onRestart()
        // Keep the launcher registered while Android returns the recording grant.
        if (!SceneRecorder.busy.value) entry.intValue++
    }
}

