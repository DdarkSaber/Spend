@file:OptIn(ExperimentalMaterial3Api::class)

package com.girish.expensetracker.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.girish.expensetracker.core.Forecast
import com.girish.expensetracker.core.SpendView
import com.girish.expensetracker.core.NewRecurring
import com.girish.expensetracker.core.Streak
import com.girish.expensetracker.data.Snapshot
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

// ---------------------------------------------------------------- forecast (Month · Overview, running month)

/** Where this month is heading: fixed costs (paid and still to come) plus everyday spending at today's pace. */
@Composable
internal fun ForecastPanel(f: Forecast, onLeft: () -> Unit = {}) {
    val t = LocalTones.current
    Panel {
        PanelHeader("Month-end forecast", "${count(f.daysLeft, "day")} left")
        Text(rupees(f.totalPaise), style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight(700)), color = t.ink)
        Text("expected by the end of this month", style = MaterialTheme.typography.bodySmall, color = t.ink2)
        Gap(14.dp)
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(rupees(f.fixedPaise), style = AmountStyle, color = t.ink)
                Text("fixed costs", style = MaterialTheme.typography.labelMedium, color = t.ink2)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text("${rupees(f.perDay)}/day", style = AmountStyle, color = t.ink)
                Text("everyday spending so far", style = MaterialTheme.typography.labelMedium, color = t.ink2)
            }
        }
        Gap(12.dp)
        Hairline()
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onLeft), verticalAlignment = Alignment.CenterVertically) {
            Text("What's still to come", style = MaterialTheme.typography.bodyLarge, color = t.ink, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = t.ink2)
        }
    }
}

// ---------------------------------------------------------------- habits (its own page, from Home's calendar)

@Composable
internal fun HabitsScreen(snap: Snapshot, onBack: () -> Unit) {
    val t = LocalTones.current
    val h = snap.habits
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Row(Modifier.padding(top = 16.dp)) { RoundIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack) } }
        item { ScreenTitle("Habits", "Everyday spending, last 12 weeks · rent, bills, SIPs and family left out") }
        item {
            Panel {
                PanelHeader("Every day")
                Heatmap(h.perDay, h.from, h.to)
            }
        }
        item {
            StatGrid(
                listOf(
                    Stat("Weekdays", "${rupees(h.weekdayAvg)}", sub = "a day on average"),
                    Stat("Weekends", "${rupees(h.weekendAvg)}", sub = "a day on average", up = if (h.weekdayAvg > 0) h.weekendAvg > h.weekdayAvg else null),
                ),
            )
        }
        item {
            Panel {
                PanelHeader("Time of day", h.busiestWeekday?.let { "busiest: ${it.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}" })
                val total = h.byTime.sumOf { it.second }.coerceAtLeast(1)
                h.byTime.forEach { (name, amt) ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Row {
                            Text(name, style = MaterialTheme.typography.bodyMedium, color = t.ink, modifier = Modifier.weight(1f))
                            Text("${rupees(amt)} · ${(amt * 100 / total)}%", style = MaterialTheme.typography.bodySmall, color = t.ink2)
                        }
                        Gap(4.dp)
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(t.raised)) {
                            Box(Modifier.fillMaxWidth(amt.toFloat() / total).fillMaxHeight().clip(CircleShape).background(t.accent))
                        }
                    }
                }
            }
        }
    }
}

/** Twelve weeks as a grid: one column per week, Monday at the top; darker means more spent that day. */
@Composable
private fun Heatmap(perDay: Map<LocalDate, Long>, from: LocalDate, to: LocalDate) {
    val t = LocalTones.current
    val start = from.minusDays((from.dayOfWeek.value - 1).toLong())
    val weeks = ((java.time.temporal.ChronoUnit.DAYS.between(start, to) / 7) + 1).toInt()
    val max = perDay.values.maxOrNull()?.coerceAtLeast(1) ?: 1
    Row {
        Column(Modifier.padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            DayOfWeek.entries.forEach { d ->
                Box(Modifier.height(18.dp), contentAlignment = Alignment.Center) {
                    Text(if (d.value % 2 == 1) d.getDisplayName(TextStyle.NARROW, Locale.ENGLISH) else "", style = DataLabel, color = t.ink3)
                }
            }
        }
        Canvas(Modifier.weight(1f).height((7 * 21).dp).semantics { contentDescription = "Spending per day for 12 weeks" }) {
            val gap = 3.dp.toPx()
            val cell = minOf((size.width - gap * (weeks - 1)) / weeks, 18.dp.toPx())
            for (w in 0 until weeks) for (d in 0 until 7) {
                val day = start.plusDays((w * 7 + d).toLong())
                if (day.isBefore(from) || day.isAfter(to)) continue
                val v = perDay[day] ?: 0L
                val color = if (v <= 0) t.section else t.accent.copy(alpha = 0.2f + 0.8f * (v.toFloat() / max))
                drawRoundRect(color, Offset(w * (cell + gap), d * (cell + gap)), Size(cell, cell), CornerRadius(3.dp.toPx()))
            }
        }
    }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("less", style = DataLabel, color = t.ink3)
        listOf(0f, 0.3f, 0.6f, 1f).forEach { a ->
            Spacer(Modifier.width(4.dp))
            Box(Modifier.width(12.dp).aspectRatio(1f).clip(RoundedCornerShape(2.dp)).background(if (a == 0f) t.section else t.accent.copy(alpha = 0.2f + 0.8f * a)))
        }
        Spacer(Modifier.width(4.dp))
        Text("more", style = DataLabel, color = t.ink3)
    }
}

// ---------------------------------------------------------------- low-spend streak (More)

@Composable
internal fun StreakSheet(s: Streak, custom: Boolean, onDismiss: () -> Unit, onSave: (Long?) -> Unit) {
    val t = LocalTones.current
    var limit by remember { mutableStateOf(if (custom) (s.limitPaise / 100).toString() else "") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Low-spend streak", style = MaterialTheme.typography.headlineSmall, color = t.ink)
            Text("Days in a row under your limit. Rent, bills and SIPs don't count.",
                style = MaterialTheme.typography.bodyMedium, color = t.ink2)
            StatGrid(listOf(Stat("Now", count(s.current, "day"), highlight = true), Stat("Best", count(s.best, "day"), sub = "last 12 weeks")))
            OutlinedTextField(
                limit, { limit = it.filter(Char::isDigit) }, label = { Text("Daily limit, ₹") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = fieldColors(), shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
                supportingText = { Text(if (custom) "Leave empty to go back to the suggestion." else "Suggested from your typical day: ${plainRupees(s.limitPaise)}.") },
            )
            PrimaryButton("Save", { onSave(parseRupees(limit)?.takeIf { it > 0 }) })
        }
    }
}

// ---------------------------------------------------------------- new recurring (Month · Recurring)

@Composable
internal fun NewRecurringPanel(items: List<NewRecurring>) {
    if (items.isEmpty()) return
    val t = LocalTones.current
    Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
        PanelHeader("New recurring", "${items.size}")
        items.forEachIndexed { k, n ->
            if (k > 0) Hairline()
            ListRow(
                title = n.name,
                subtitle = if (n.trial) "${rupeesExact(n.amountPaise)} on ${n.day.format(dayMonth)} · often a free trial that renews" else "New autopay since ${n.day.format(dayMonth)}",
                trailing = { Tag(if (n.trial) "trial?" else "new") },
            )
        }
    }
}

// ---------------------------------------------------------------- year in Spend (More)

/** The year for sharing: own spend only, the same numbers as "Me" on Your year (family stays off the picture). */
internal class YearSummary(val from: LocalDate, val to: LocalDate, val spent: Long, val perMonth: Long, val categories: List<Pair<String, Long>>)

internal fun yearOf(snap: Snapshot, year: Int): YearSummary {
    val from = LocalDate.of(year, 1, 1)
    val to = minOf(LocalDate.of(year, 12, 31), snap.today)
    val inYear = snap.txns.filter { it.day in from..to }
    val spent = inYear.sumOf(SpendView::mine)
    val first = maxOf(from, snap.txns.minOfOrNull { it.day } ?: from)
    val parts = inYear.groupBy { it.category }.mapValues { (_, l) -> l.sumOf(SpendView::mine) }
    return YearSummary(from, to, spent, spent / (to.monthValue - first.monthValue + 1).coerceAtLeast(1), SpendView.top(parts, spent))
}

/** Draws the year card as a picture and opens Android's share sheet. Real amounts, even while they're hidden on screen. */
internal fun shareYear(context: Context, snap: Snapshot, tones: Tones, year: Int) {
    val y = yearOf(snap, year)
    val w = 1080
    val h = 1350
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    c.drawColor(tones.ground.toArgb())
    fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color; typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }
    val ink = tones.ink.toArgb()
    val ink2 = tones.ink2.toArgb()
    val accent = tones.accent.toArgb()
    var yy = 140f
    c.drawText("My $year in Spend", 80f, yy, paint(64f, ink, bold = true)); yy += 60f
    c.drawText("${y.from.format(dayMonth)} ${y.from.year} – ${y.to.format(dayMonth)} ${y.to.year}", 80f, yy, paint(36f, ink2)); yy += 120f
    c.drawText(plainRupees(y.spent), 80f, yy, paint(110f, accent, bold = true)); yy += 56f
    c.drawText("my own spend · ${plainRupees(y.perMonth)} a month", 80f, yy, paint(36f, ink2)); yy += 90f
    c.drawText("Where it went", 80f, yy, paint(40f, ink2)); yy += 64f
    y.categories.forEach { (cat, amt) ->
        c.drawText(cat, 80f, yy, paint(44f, ink))
        val txt = plainRupees(amt); val p = paint(44f, ink, bold = true)
        c.drawText(txt, w - 80f - p.measureText(txt), yy, p); yy += 64f
    }
    c.drawText("Made with Spend · offline, from bank SMS", 80f, h - 80f, paint(32f, ink2))
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    val file = File(dir, "spend-year.png")
    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share your year").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

