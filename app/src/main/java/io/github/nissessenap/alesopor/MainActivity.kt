package io.github.nissessenap.alesopor

import android.Manifest
import android.app.TimePickerDialog
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scheduleDaily(this)
        if (Build.VERSION.SDK_INT >= 33) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent { AppTheme { Surface(Modifier.fillMaxSize()) { App() } } }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    var address by remember { mutableStateOf(prefs(ctx).getString("address", null)) }
    Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Sophämtning Ale", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val a = address
            if (a == null) {
                SearchScreen { picked ->
                    prefs(ctx).edit { putString("address", picked) }
                    address = picked
                }
            } else {
                MainScreen(a) {
                    prefs(ctx).edit { remove("address") }
                    address = null
                }
            }
        }
        Text("Inofficiell app – ej kopplad till Ale kommun", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun SearchScreen(onPick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf(emptyList<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query) { // restarted on every keystroke = debounce
        error = null
        if (query.trim().length < 3) { hits = emptyList(); return@LaunchedEffect }
        delay(600)
        hits = try { Api.search(query.trim()) } catch (e: Exception) { error = "Sökningen misslyckades"; emptyList() }
    }
    OutlinedTextField(
        value = query, onValueChange = { query = it },
        label = { Text("Sök din adress, t.ex. Ale Torg 7") },
        singleLine = true, shape = RoundedCornerShape(32.dp), modifier = Modifier.fillMaxWidth(),
    )
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    LazyColumn {
        items(hits) { hit ->
            Text(hit, Modifier.fillMaxWidth().clickable { onPick(hit) }.padding(vertical = 14.dp))
            HorizontalDivider()
        }
    }
}

@Composable
fun MainScreen(address: String, onChangeAddress: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var bins by remember { mutableStateOf<List<Bin>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var time by remember { mutableStateOf(notifyTime(ctx)) }
    LaunchedEffect(address) {
        try { bins = Api.schedule(address) } catch (e: Exception) { error = "Kunde inte hämta schemat" }
    }
    Text(address, style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onChangeAddress, shape = MaterialTheme.shapes.small, modifier = Modifier.heightIn(min = 44.dp)) { Text("Byt adress") }
        Button({ scope.launch { check(ctx, force = true) } }, shape = MaterialTheme.shapes.small, modifier = Modifier.heightIn(min = 44.dp)) {
            Text("Testa notis nu")
        }
    }
    OutlinedButton(
        onClick = {
            TimePickerDialog(ctx, { _, h, m ->
                prefs(ctx).edit { putInt("hour", h); putInt("minute", m) }
                time = notifyTime(ctx)
                scheduleDaily(ctx)
            }, time.hour, time.minute, true).show()
        },
        shape = MaterialTheme.shapes.small, modifier = Modifier.heightIn(min = 44.dp),
    ) { Text("Notis kvällen före kl. $time") }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (bins?.isEmpty() == true) Text("Inga hämtningar hittades för adressen.")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(bins.orEmpty()) { b ->
            OutlinedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                Column(Modifier.padding(16.dp)) {
                    Text(b.type, style = MaterialTheme.typography.titleMedium)
                    Text("Nästa hämtning: ${b.next}" + if (b.moved) " (flyttad, helgdag)" else "", fontWeight = FontWeight.SemiBold)
                    Text(b.frequency, style = MaterialTheme.typography.bodyMedium)
                    Text(b.size, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

// Theme from docs/STYLE.md (light only for the PoC; system SansSerif instead of bundled Open Sans).
private val Green700 = Color(0xFF006A32)
private val Ink = Color(0xFF2F302E)
private val Sage = Color(0xFFB9D5B8)
private val Colors = lightColorScheme(
    primary = Green700, onPrimary = Color.White,
    primaryContainer = Color(0xFFCCE4D7), onPrimaryContainer = Color(0xFF00210D),
    secondary = Color(0xFF007838), onSecondary = Color.White,
    secondaryContainer = Sage, onSecondaryContainer = Ink,
    tertiary = Color(0xFF00853E), onTertiary = Color.White,
    error = Color(0xFFBE4848), onError = Color.White,
    background = Color.White, onBackground = Ink, surface = Color.White, onSurface = Ink,
    surfaceVariant = Color(0xFFF2F2F2), onSurfaceVariant = Color(0xFF49506D),
    outline = Sage, outlineVariant = Color(0xFFCCCDCF),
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
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = Colors, typography = Type, shapes = AppShapes, content = content)
