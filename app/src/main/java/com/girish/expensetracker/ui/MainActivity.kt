package com.girish.expensetracker.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.girish.expensetracker.notify.SpendService

/** What the app still needs from the user before it can work in the background. */
data class Setup(val sms: Boolean, val notifications: Boolean, val batteryUnrestricted: Boolean) {
    val ready: Boolean get() = sms && notifications
}

class MainActivity : ComponentActivity() {

    // Bumped on every resume so the screens reload (new SMS may have arrived while away).
    private val tick = mutableIntStateOf(0)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            tick.intValue++
            startServiceIfReady()
        }

    // "system", "dark" or "light"; dark is the default look, light follows the phone when set to system.
    private val lock by lazy { AppLock(this) }

    private val theme by lazy { mutableStateOf(getSharedPreferences("ui", MODE_PRIVATE).getString("theme", "dark") ?: "dark") }

    /** A payment to open, from the quick-tag notification's "More". */
    private val openSms = mutableStateOf<Long?>(null)

    /** Open the weekly recap, from Sunday's notification. */
    private val openWeek = mutableStateOf(false)

    /** A statement PDF shared to Spend or opened with it. */
    private val sharedStatement = mutableStateOf<Uri?>(null)

    private fun takeStatement(intent: Intent?) {
        // Reopened from Recents: the share was handled already, and its read access may have expired.
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val uri = when (intent.action) {
            Intent.ACTION_SEND -> if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        if (uri != null) sharedStatement.value = uri
        // Handled once: a rotation or theme change recreates the activity with the same intent.
        setIntent(Intent(intent).setAction(Intent.ACTION_MAIN).setData(null).apply { removeExtra(Intent.EXTRA_STREAM) })
    }

    private fun takeSms(intent: Intent?) {
        if (intent?.getBooleanExtra(com.girish.expensetracker.notify.Digest.EXTRA_WEEK, false) == true) {
            openWeek.value = true
            intent.removeExtra(com.girish.expensetracker.notify.Digest.EXTRA_WEEK)
        }
        intent?.getLongExtra(com.girish.expensetracker.notify.QuickTag.EXTRA_SMS, -1L)?.takeIf { it >= 0 }?.let {
            openSms.value = it
            com.girish.expensetracker.notify.QuickTag.dismiss(this, it)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeSms(intent)
        takeStatement(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Masking.load(this)
        takeSms(intent)
        // Only on a fresh start: a recreated activity (rotation, theme) gets the same intent again.
        if (savedInstanceState == null) takeStatement(intent)
        setContent {
            val dark = when (theme.value) {
                "light" -> false
                "system" -> isSystemInDarkTheme()
                else -> true
            }
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            SpendTheme(dark = dark) {
                if (lock.locked.value) {
                    LockScreen(onUnlock = lock::unlock)
                    return@SpendTheme
                }
                AppRoot(
                    tick = tick.intValue,
                    setup = setup(),
                    onRequestPermissions = ::requestPermissions,
                    onOpenBatterySettings = ::openBatterySettings,
                    onOpenAppSettings = ::openAppSettings,
                    theme = theme.value,
                    onTheme = { v ->
                        theme.value = v
                        getSharedPreferences("ui", MODE_PRIVATE).edit().putString("theme", v).apply()
                    },
                    openSms = openSms.value,
                    onSmsOpened = { openSms.value = null },
                    openWeek = openWeek.value,
                    onWeekOpened = { openWeek.value = false },
                    sharedStatement = sharedStatement.value,
                    onStatementOpened = { sharedStatement.value = null },
                    lockOn = lock.enabled.value,
                    onLock = lock::setEnabled,
                    screenshotsOn = lock.screenshots.value,
                    onScreenshots = lock::allowScreenshots,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lock.onStart()
    }

    override fun onStop() {
        super.onStop()
        lock.onStop()
    }

    override fun onResume() {
        super.onResume()
        tick.intValue++
        startServiceIfReady()
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun setup() = Setup(
        sms = granted(Manifest.permission.RECEIVE_SMS) && granted(Manifest.permission.READ_SMS),
        notifications = granted(Manifest.permission.POST_NOTIFICATIONS),
        batteryUnrestricted = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
    )

    private fun startServiceIfReady() {
        if (setup().ready) SpendService.start(this)
    }

    private fun requestPermissions() {
        permissionLauncher.launch(
            arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS, Manifest.permission.POST_NOTIFICATIONS)
        )
    }

    private fun openBatterySettings() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        runCatching { startActivity(direct) }.onFailure { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }

    /** App info page: where "Allow restricted settings" lives for sideloaded apps. */
    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }
}
