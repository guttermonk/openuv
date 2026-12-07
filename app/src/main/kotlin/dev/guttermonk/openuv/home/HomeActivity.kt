package dev.guttermonk.openuv.home

import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import dev.guttermonk.openuv.config.ConfigActivity

/**
 * The app's own screen: what the widgets show, with room to show it properly.
 *
 * The launcher entry point, where the settings screen used to be. Opening an app to be
 * presented with its preferences is a reasonable thing for a widget-only app to do and an
 * unreasonable one for an app that has something to say — and this one has a forecast.
 */
class HomeActivity : ComponentActivity() {

    private val viewModel: HomeViewModel by viewModels { HomeViewModel.factory(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            UvTheme {
                HomeScreen(
                    viewModel = viewModel,
                    onOpenSettings = {
                        startActivity(Intent(this, ConfigActivity::class.java))
                    },
                    hourLabel = ::hourLabel,
                )
            }
        }
    }

    /**
     * Chart hour labels in the device's own convention.
     *
     * Bare numbers on a 12-hour phone would read as ambiguous at exactly the hours that
     * matter — "1" over the middle of the danger window is not obviously the afternoon.
     */
    private fun hourLabel(hour: Int): String = if (DateFormat.is24HourFormat(this)) {
        "%02d".format(hour)
    } else {
        when {
            hour == 0 -> "12am"
            hour == 12 -> "12pm"
            hour < 12 -> "${hour}am"
            else -> "${hour - 12}pm"
        }
    }
}

@Composable
private fun UvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}
