package dev.guttermonk.uvwidget.config

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import dev.guttermonk.uvwidget.UvGraph

/**
 * The settings screen, doubling as the widget configuration activity.
 *
 * The app-widget result contract is load-bearing on API 30 and below, where a provider
 * declaring `android:configure` is *required* to confirm placement: the launcher only adds
 * the widget once this activity returns `RESULT_OK` with the widget id. The default stays
 * `RESULT_CANCELED` so backing out abandons the placement instead of leaving a widget that
 * was never configured. From API 31 the providers also declare `configuration_optional`,
 * which places the widget first and makes this screen a reconfiguration step.
 */
class ConfigActivity : ComponentActivity() {

    private val viewModel: ConfigViewModel by viewModels { ConfigViewModel.factory(this) }

    private val appWidgetId: Int
        get() = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED, resultIntent())

        setContent {
            UvTheme {
                ConfigScreen(
                    viewModel = viewModel,
                    locationPermission = Manifest.permission.ACCESS_COARSE_LOCATION,
                    hasLocationPermission = { UvGraph.from(this).coarseLocation.hasPermission() },
                    onFinished = ::finishSuccessfully,
                )
            }
        }
    }

    private fun finishSuccessfully() {
        setResult(RESULT_OK, resultIntent())
        finish()
    }

    /**
     * Carries the widget id back even on cancel. A config activity that returns a result
     * without it is treated as a failure by the launcher.
     */
    private fun resultIntent(): Intent =
        Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
}

@Composable
private fun UvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}
