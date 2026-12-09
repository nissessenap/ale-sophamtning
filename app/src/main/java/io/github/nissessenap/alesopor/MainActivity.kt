package io.github.nissessenap.alesopor

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/** [ctx] with the in-app language from prefs applied ("" = follow system). Use it for notification text too. */
fun localized(ctx: Context): Context {
    val tag = prefs(ctx).getString("lang", "").orEmpty()
    if (tag.isEmpty()) return ctx
    val cfg = Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
    return ctx.createConfigurationContext(cfg)
}

// ponytail: no appcompat / per-app locales_config; the pref + attachBaseContext covers API 26+.
class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(localized(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge() // status bar icons follow light/dark
        super.onCreate(savedInstanceState)
        ensureChannel(this)
        schedulePeriodicFetch(this)
        setContent { AppTheme { Surface(Modifier.fillMaxSize()) { App() } } }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    var address by remember { mutableStateOf(prefs(ctx).getString("address", null)) }
    var showAbout by rememberSaveable { mutableStateOf(false) } // saveable: survives recreate() on language change
    // Ask for POST_NOTIFICATIONS when it matters (address picked, test button), then run the action.
    var afterAsk by remember { mutableStateOf<(() -> Unit)?>(null) }
    val asker = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { afterAsk?.invoke(); afterAsk = null }
    val askThen = { action: () -> Unit ->
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            afterAsk = action
            asker.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else action()
    }
    Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            TextButton({ showAbout = true }) { Text(stringResource(R.string.about)) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val a = address
            if (a == null) {
                SearchScreen { picked ->
                    prefs(ctx).edit { putString("address", picked) }
                    address = picked
                    askThen {}
                }
            } else {
                MainScreen(a, askThen) {
                    prefs(ctx).edit { remove("address") }
                    address = null
                }
            }
        }
        Text(stringResource(R.string.disclaimer_short), style = MaterialTheme.typography.bodySmall)
    }
    if (showAbout) AboutDialog { showAbout = false }
}

@Composable
fun AboutDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    val lang = prefs(ctx).getString("lang", "").orEmpty()
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
        title = { Text(stringResource(R.string.about_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.about_text))
                Text(stringResource(R.string.about_holidays), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.about_privacy))
                TextButton({ uri.openUri("https://github.com/NissesSenap/ale-sophamtning") }) { Text(stringResource(R.string.source_code)) }
                Text(stringResource(R.string.licenses_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.licenses_app))
                Text(stringResource(R.string.licenses_deps), style = MaterialTheme.typography.bodySmall)
                TextButton({ uri.openUri("https://www.apache.org/licenses/LICENSE-2.0") }) { Text(stringResource(R.string.licenses_link)) }
                Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium)
                listOf("" to R.string.lang_system, "sv" to R.string.lang_sv, "en" to R.string.lang_en).forEach { (tag, label) ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            if (tag != lang) {
                                prefs(ctx).edit(commit = true) { putString("lang", tag) }
                                (ctx as Activity).recreate()
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = tag == lang, onClick = null)
                        Text(stringResource(label), Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp))
                    }
                }
            }
        },
    )
}

@Composable
fun SearchScreen(onPick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf(emptyList<String>()) }
    var error by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(query) { // restarted on every keystroke = debounce
        error = null
        if (query.trim().length < 3) { hits = emptyList(); return@LaunchedEffect }
        delay(600)
        hits = try { Api.search(query.trim()) } catch (e: CancellationException) { throw e } catch (_: Exception) { error = R.string.search_failed; emptyList() }
    }
    OutlinedTextField(
        value = query, onValueChange = { query = it },
        label = { Text(stringResource(R.string.search_label)) },
        singleLine = true, shape = RoundedCornerShape(32.dp), modifier = Modifier.fillMaxWidth(),
    )
    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    LazyColumn {
        items(hits) { hit ->
            Text(hit, Modifier.fillMaxWidth().clickable { onPick(hit) }.padding(vertical = 14.dp))
            HorizontalDivider()
        }
    }
}

@Composable
fun MainScreen(address: String, askThen: (() -> Unit) -> Unit, onChangeAddress: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var bins by remember { mutableStateOf(cachedBins(ctx)) }
    var error by remember { mutableStateOf(false) }
    var time by remember { mutableStateOf(notifyTime(ctx)) }
    var blocked by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { // re-check when coming back from settings or the permission dialog
        blocked = notificationsBlocked(ctx)
        onPauseOrDispose {}
    }
    LaunchedEffect(address) { // app start / address change: refresh the cache the alarm reads
        try {
            error = !fetch(ctx)
            if (error) fetchSoon(ctx) else bins = cachedBins(ctx)
        } finally { // also when the user leaves mid-fetch
            armAlarm(ctx) // after the fetch: a first alarm may fire at once (see nextAlarm); also undoes a force-stop
        }
    }
    if (blocked) {
        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.notif_blocked), color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton({
                    ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                }) { Text(stringResource(R.string.notif_open_settings)) }
            }
        }
    }
    Text(address, style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onChangeAddress, shape = MaterialTheme.shapes.small, modifier = Modifier.heightIn(min = 44.dp)) {
            Text(stringResource(R.string.change_address))
        }
        Button({
            askThen {
                scope.launch { // fresh data, then always post something
                    val ok = fetch(ctx)
                    if (ok) bins = cachedBins(ctx)
                    deliver(ctx, LocalDate.now(STOCKHOLM), force = true, fetchFailed = !ok)
                }
            }
        }, shape = MaterialTheme.shapes.small, modifier = Modifier.heightIn(min = 44.dp)) {
            Text(stringResource(R.string.test_notification))
        }
    }
    OutlinedButton(
        onClick = {
            TimePickerDialog(ctx, { _, h, m ->
                prefs(ctx).edit { putInt("hour", h); putInt("minute", m) }
                time = notifyTime(ctx)
                armAlarm(ctx)
                schedulePeriodicFetch(ctx, timeChanged = true)
                fetchSoon(ctx)
            }, time.hour, time.minute, true).show()
        },
        shape = MaterialTheme.shapes.small, modifier = Modifier.heightIn(min = 44.dp),
    ) { Text(stringResource(R.string.notify_time, time.toString())) }
    if (error) Text(stringResource(R.string.schedule_failed), color = MaterialTheme.colorScheme.error)
    if (bins?.isEmpty() == true) Text(stringResource(R.string.no_pickups))
    Text(stringResource(R.string.holiday_short), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(bins.orEmpty()) { b ->
            OutlinedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                Column(Modifier.padding(16.dp)) {
                    Text(b.type, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(if (b.moved) R.string.next_pickup_moved else R.string.next_pickup, b.next), fontWeight = FontWeight.SemiBold)
                    if (b.unverifiedHoliday) Text(stringResource(R.string.notif_unverified_holiday), color = MaterialTheme.colorScheme.error)
                    Text(b.frequency, style = MaterialTheme.typography.bodyMedium)
                    Text(b.size, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

// Theme from docs/STYLE.md (ponytail: system SansSerif instead of bundled Open Sans; dynamic colour off).
private val Ink = Color(0xFF2F302E)
private val Sage = Color(0xFFB9D5B8)
private val LightColors = lightColorScheme(
    primary = Color(0xFF006A32), onPrimary = Color.White,
    primaryContainer = Color(0xFFCCE4D7), onPrimaryContainer = Color(0xFF00210D),
    secondary = Color(0xFF007838), onSecondary = Color.White,
    secondaryContainer = Sage, onSecondaryContainer = Ink,
    tertiary = Color(0xFF00853E), onTertiary = Color.White,
    error = Color(0xFFBE4848), onError = Color.White,
    background = Color.White, onBackground = Ink, surface = Color.White, onSurface = Ink,
    surfaceVariant = Color(0xFFF2F2F2), onSurfaceVariant = Color(0xFF49506D),
    surfaceContainer = Color(0xFFF7F7F7), surfaceContainerHigh = Color(0xFFF2F2F2), // dialogs; M3 default is lavender
    outline = Sage, outlineVariant = Color(0xFFCCCDCF),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD8A0), onPrimary = Color(0xFF00391A),
    primaryContainer = Color(0xFF006A32), onPrimaryContainer = Color(0xFFCCE4D7),
    secondary = Sage, onSecondary = Color(0xFF1F3520),
    secondaryContainer = Color(0xFF2E4A30), onSecondaryContainer = Sage,
    tertiary = Color(0xFF8FD3A8), onTertiary = Color(0xFF00391A),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    background = Color(0xFF121412), onBackground = Color(0xFFE2E3DF),
    surface = Color(0xFF121412), onSurface = Color(0xFFE2E3DF),
    surfaceVariant = Color(0xFF2A2D2A), onSurfaceVariant = Color(0xFFC1C9C0),
    surfaceContainer = Color(0xFF1C1F1C), surfaceContainerHigh = Color(0xFF242824),
    outline = Color(0xFF5E7A60), outlineVariant = Color(0xFF3A403A),
)
private val base = Typography()
private val Type = Typography(
    headlineSmall = base.headlineSmall.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.ExtraBold),
    titleMedium = base.titleMedium.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold),
)
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(3.dp), small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp), large = RoundedCornerShape(16.dp),
)

@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = Type, shapes = AppShapes, content = content)
