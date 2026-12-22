package com.xibihe.pinchdrop.pico

import androidx.compose.runtime.key
import com.xibihe.pinchdrop.pico.platform.LaunchActivity
import com.xibihe.pinchdrop.pico.content.HomeStage
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultStage
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        DefaultStage {
            PicoTheme {
                // A hidden spatial surface may return with a detached panel. Recreate
                // the view and its attachment together for each new launcher entry.
                key(LaunchActivity.entry.intValue) {
                    HomeStage()
                }
            }
        }
    }
