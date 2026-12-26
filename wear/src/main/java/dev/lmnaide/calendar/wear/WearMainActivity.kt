package dev.lmnaide.calendar.wear

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lmnaide.calendar.wear.ui.WearNavHost
import dev.lmnaide.calendar.wear.ui.theme.CHRISTMAS
import dev.lmnaide.calendar.wear.ui.theme.Snowfall
import dev.lmnaide.calendar.wear.ui.theme.WearCalendarTheme

class WearMainActivity : ComponentActivity() {
    /** The tile or complication link still to be opened. */
    private var link by mutableStateOf<WearLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreated activity restores its own screen; the link was opened the first time.
        if (savedInstanceState == null) link = intent.wearLink()
        setContent {
            val sync by wearContainer.wearSettings.state.collectAsStateWithLifecycle()
            WearCalendarTheme(sync.themeName) {
                WearNavHost(wearContainer, link, onLinkOpened = { link = null })
                if (sync.themeName == CHRISTMAS) Snowfall(Modifier.fillMaxSize())
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.wearLink()?.let { link = it }
    }

    override fun onResume() {
        super.onResume()
        wearContainer.wearSync.requestSyncAsync(onlyIfStale = true)
    }
}
