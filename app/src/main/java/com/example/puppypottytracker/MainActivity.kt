package com.example.puppypottytracker

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

data class LogEntry(
    val id: Long,
    val type: String,
    val nextMins: Int,
    val timestamp: Long
)

class MainActivity : ComponentActivity() {

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF0A0A0A)
                ) {
                    PuppyPottyTrackerScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PuppyPottyTrackerScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("puppy_potty_es", Context.MODE_PRIVATE) }

    var pisMins by remember { mutableIntStateOf(prefs.getInt("pis_mins", 60)) }
    var noPisMins by remember { mutableIntStateOf(prefs.getInt("no_pis_mins", 30)) }
    var activeMode by remember { mutableStateOf(prefs.getString("active_mode", "PIS") ?: "PIS") }
    var totalDurationMillis by remember { mutableLongStateOf(prefs.getLong("total_duration", 60 * 60_000L)) }
    var targetEndTime by remember { mutableLongStateOf(prefs.getLong("target_end_time", 0L)) }
    var isPaused by remember { mutableStateOf(prefs.getBoolean("is_paused", false)) }
    var pausedRemainingMillis by remember { mutableLongStateOf(prefs.getLong("paused_remaining", 0L)) }
    var logs by remember { mutableStateOf(loadLogs(prefs)) }
    var alarmRinging by remember { mutableStateOf(false) }
    var entryToDelete by remember { mutableStateOf<LogEntry?>(null) }

    var remainingMillis by remember { mutableLongStateOf(0L) }

    LaunchedEffect(targetEndTime, isPaused, pausedRemainingMillis) {
        while (true) {
            if (isPaused) {
                remainingMillis = pausedRemainingMillis
            } else if (targetEndTime > 0L) {
                val diff = targetEndTime - System.currentTimeMillis()
                if (diff > 0L) {
                    remainingMillis = diff
                } else {
                    if (remainingMillis > 0L) {
                        alarmRinging = true
                        playInAppAlarm(context)
                    }
                    remainingMillis = 0L
                    targetEndTime = 0L
                    prefs.edit().putLong("target_end_time", 0L).apply()
                }
            } else {
                remainingMillis = 0L
            }
            delay(500L)
        }
    }

    fun startTimer(mode: String, minutes: Int, addLog: Boolean) {
        alarmRinging = false
        val now = System.currentTimeMillis()
        val duration = minutes * 60_000L
        val end = now + duration

        activeMode = mode
        totalDurationMillis = duration
        targetEndTime = end
        isPaused = false
        pausedRemainingMillis = 0L
        remainingMillis = duration

        prefs.edit()
            .putString("active_mode", mode)
            .putLong("total_duration", duration)
            .putLong("target_end_time", end)
            .putBoolean("is_paused", false)
            .putLong("paused_remaining", 0L)
            .apply()

        scheduleExactAlarm(context, end, "Último registro: $mode ($minutes min)")

        if (addLog) {
            val updated = listOf(LogEntry(now, mode, minutes, now)) + logs
            logs = updated
            saveLogs(prefs, updated)
        }
    }

    fun togglePause() {
        if (targetEndTime == 0L && !isPaused) return
        if (!isPaused) {
            val rem = (targetEndTime - System.currentTimeMillis()).coerceAtLeast(0L)
            isPaused = true
            pausedRemainingMillis = rem
            targetEndTime = 0L
            cancelExactAlarm(context)
            prefs.edit()
                .putBoolean("is_paused", true)
                .putLong("paused_remaining", rem)
                .putLong("target_end_time", 0L)
                .apply()
        } else {
            val newEnd = System.currentTimeMillis() + pausedRemainingMillis
            isPaused = false
            targetEndTime = newEnd
            prefs.edit()
                .putBoolean("is_paused", false)
                .putLong("target_end_time", newEnd)
                .apply()
            scheduleExactAlarm(context, newEnd, "Temporizador reanudado ($activeMode)")
        }
    }

    val progressFraction = if (totalDurationMillis > 0L && remainingMillis > 0L) {
        ((totalDurationMillis - remainingMillis).toFloat() / totalDurationMillis.toFloat()).coerceIn(0f, 1f)
    } else if (targetEndTime == 0L && !isPaused && logs.isNotEmpty()) {
        1f
    } else {
        0f
    }
    val percentComplete = (progressFraction * 100).roundToInt()

    if (entryToDelete != null) {
        val target = entryToDelete!!
        val dateTimeStr = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(target.timestamp))
        AlertDialog(
            onDismissRequest = { entryToDelete = null },
            containerColor = Color(0xFF1A1A1A),
            title = {
                Text("¿Eliminar registro?", color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "Se borrará "${target.type}" ($dateTimeStr) del historial.",
                    color = Color(0xFFD4D4D4)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val updated = logs.filterNot { it.id == target.id }
                        logs = updated
                        saveLogs(prefs, updated)
                        entryToDelete = null
                    }
                ) {
                    Text("Eliminar", color = Color(0xFFEF4444), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { entryToDelete = null }) {
                    Text("Cancelar", color = Color(0xFFA3A3A3))
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0A))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (alarmRinging) {
            Surface(
                color = Color(0xFFFACC15),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { alarmRinging = false }
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "⏰ ¡TIEMPO CUMPLIDO! Toca para silenciar",
                        color = Color.Black,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(86.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF171717))
                    .border(1.dp, Color(0xFF2C2C2C), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.puppy_logo),
                    contentDescription = "Cachorro",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(14.dp))
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFACC15))
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF141414))
                    .border(1.dp, Color(0xFF282828), RoundedCornerShape(18.dp))
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFFACC15))
                            )
                            Text(
                                "Próxima salida",
                                color = Color(0xFFA3A3A3),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                color = Color(0xFF262210),
                                border = BorderStroke(1.dp, Color(0xFFFACC15).copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = activeMode,
                                    color = Color(0xFFFACC15),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .clickable { togglePause() },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isPaused) "▶" else "||",
                                    color = Color.Black,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Text(
                            text = formatDigitalClock(remainingMillis),
                            color = Color(0xFFFACC15),
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "$percentComplete % completado",
                            color = Color(0xFF737373),
                            fontSize = 11.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF262626))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressFraction)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFF3B82F6))
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            TactilePillButton(
                label = "PIS",
                topColor = Color(0xFF4ADE80),
                bottomColor = Color(0xFF16A34A),
                borderColor = Color(0xFF15803D),
                textColor = Color.Black,
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp),
                onClick = { startTimer("PIS", pisMins, addLog = true) }
            )

            TactilePillButton(
                label = "NO PIS",
                topColor = Color(0xFFFDE047),
                bottomColor = Color(0xFFEAB308),
                borderColor = Color(0xFFA16207),
                textColor = Color.Black,
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp),
                onClick = { startTimer("NO PIS", noPisMins, addLog = true) }
            )
        }

        TactilePillButton(
            label = "▲  ACCIDENTE",
            topColor = Color(0xFFEF4444),
            bottomColor = Color(0xFFB91C1C),
            borderColor = Color(0xFF7F1D1D),
            textColor = Color.Black,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            onClick = {
                val now = System.currentTimeMillis()
                val nextMins = if (activeMode == "PIS") pisMins else noPisMins
                val updated = listOf(LogEntry(now, "ACCIDENTE", nextMins, now)) + logs
                logs = updated
                saveLogs(prefs, updated)
            }
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF141414))
                .border(1.dp, Color(0xFF262626), RoundedCornerShape(20.dp))
                .padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                StripedIntervalSlider(
                    title = "Intervalo PIS",
                    minutes = pisMins,
                    activeGradient = Brush.horizontalGradient(
                        listOf(Color(0xFFFDE047), Color(0xFFEAB308))
                    ),
                    onMinutesChange = { newVal ->
                        pisMins = newVal
                        prefs.edit().putInt("pis_mins", newVal).apply()
                    }
                )

                StripedIntervalSlider(
                    title = "Intervalo NO PIS",
                    minutes = noPisMins,
                    activeGradient = Brush.horizontalGradient(
                        listOf(Color(0xFF737373), Color(0xFF525252))
                    ),
                    onMinutesChange = { newVal ->
                        noPisMins = newVal
                        prefs.edit().putInt("no_pis_mins", newVal).apply()
                    }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Historial reciente",
                color = Color(0xFFD4D4D4),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "${logs.size} registros (mantén pulsado para borrar)",
                color = Color(0xFF737373),
                fontSize = 11.sp
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(logs, key = { it.id }) { entry ->
                val dotColor = when (entry.type) {
                    "PIS" -> Color(0xFFFACC15)
                    "NO PIS" -> Color(0xFF737373)
                    else -> Color(0xFFEF4444)
                }
                val dateTimeStr = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(entry.timestamp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF161616))
                        .border(1.dp, Color(0xFF242424), RoundedCornerShape(14.dp))
                        .combinedClickable(
                            onClick = { },
                            onLongClick = { entryToDelete = entry }
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = entry.type,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Próx. ${entry.nextMins}m",
                            color = Color(0xFF737373),
                            fontSize = 12.sp
                        )
                        Text(
                            text = dateTimeStr,
                            color = Color(0xFFE5E5E5),
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TactilePillButton(
    label: String,
    topColor: Color,
    bottomColor: Color,
    borderColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(borderColor)
            .padding(bottom = 4.dp)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(topColor, bottomColor)))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 18.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
fun StripedIntervalSlider(
    title: String,
    minutes: Int,
    activeGradient: Brush,
    onMinutesChange: (Int) -> Unit
) {
    val minVal = 5
    val maxVal = 180
    val fraction = ((minutes - minVal).toFloat() / (maxVal - minVal).toFloat()).coerceIn(0.18f, 1f)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, color = Color(0xFFD4D4D4), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                "$minutes min",
                color = Color(0xFFFACC15),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable { onMinutesChange((minutes - 5).coerceAtLeast(minVal)) },
                contentAlignment = Alignment.Center
            ) {
                Text("-", color = Color.Black, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1F1F1F))
                    .border(1.dp, Color(0xFF2E2E2E), CircleShape)
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, _ ->
                            val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val raw = minVal + (ratio * (maxVal - minVal))
                            val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(minVal, maxVal)
                            onMinutesChange(snapped)
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stripeWidth = 10.dp.toPx()
                    val step = stripeWidth * 2f
                    var x = -size.height
                    while (x < size.width + size.height) {
                        drawLine(
                            color = Color(0xFF2B2B2B),
                            start = Offset(x, size.height),
                            end = Offset(x + size.height, 0f),
                            strokeWidth = stripeWidth
                        )
                        x += step
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(activeGradient)
                        .padding(end = 10.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Text("▼", color = Color.Black, fontSize = 10.sp)
                }
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable { onMinutesChange((minutes + 5).coerceAtMost(maxVal)) },
                contentAlignment = Alignment.Center
            ) {
                Text("+", color = Color.Black, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

fun playInAppAlarm(context: Context) {
    try {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val ringtone = RingtoneManager.getRingtone(context, uri)
        ringtone?.play()
    } catch (_: Exception) { }
}

fun scheduleExactAlarm(context: Context, triggerAtMillis: Long, reason: String) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val intent = Intent(context, AlarmReceiver::class.java).apply {
        putExtra("REASON", reason)
    }
    val pendingIntent = PendingIntent.getBroadcast(
        context, 1001, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
    } else {
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
    }
}

fun cancelExactAlarm(context: Context) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val intent = Intent(context, AlarmReceiver::class.java)
    val pendingIntent = PendingIntent.getBroadcast(
        context, 1001, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    alarmManager.cancel(pendingIntent)
}

fun formatDigitalClock(millis: Long): String {
    val totalSeconds = millis / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}

fun saveLogs(prefs: android.content.SharedPreferences, logs: List<LogEntry>) {
    val array = JSONArray()
    logs.forEach {
        val obj = JSONObject()
        obj.put("id", it.id)
        obj.put("type", it.type)
        obj.put("nextMins", it.nextMins)
        obj.put("timestamp", it.timestamp)
        array.put(obj)
    }
    prefs.edit().putString("potty_logs_es", array.toString()).apply()
}

fun loadLogs(prefs: android.content.SharedPreferences): List<LogEntry> {
    val raw = prefs.getString("potty_logs_es", null) ?: return emptyList()
    val list = mutableListOf<LogEntry>()
    val array = JSONArray(raw)
    for (i in 0 until array.length()) {
        val obj = array.getJSONObject(i)
        list.add(
            LogEntry(
                id = obj.getLong("id"),
                type = obj.getString("type"),
                nextMins = obj.optInt("nextMins", 60),
                timestamp = obj.getLong("timestamp")
            )
        )
    }
    return list
}
 
