package com.girish.expensetracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.SpendView

/**
 * Shown when a payment is filed as "For family": who it was for, then what for. It writes an ordinary tag
 * ([SpendView.familyTag]), which is what puts the payment under that person on the Family pages.
 * [names] are the people used before; [at] is where the payment sits now; [onPick] gets the tag to save.
 */
@Composable
internal fun FamilyPicker(names: List<String>, at: SpendView.Place?, onPick: (String?) -> Unit) {
    val t = LocalTones.current
    var who by remember { mutableStateOf(at?.group) }
    var what by remember { mutableStateOf(at?.line?.let { if (it == "Shopping card") "Card" else it }) }
    var typing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    fun pick(w: String?, x: String?) { who = w; what = x; onPick(w?.takeIf(String::isNotBlank)?.let { SpendView.familyTag(it, x) }) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Who is it for?", style = MaterialTheme.typography.titleSmall, color = t.ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(SpendView.HOME) + names + SpendView.usualPeople).distinct().forEach { p ->
                val on = !typing && who == p
                FilterChip(on, { typing = false; pick(p, null) }, { Text(if (p == SpendView.HOME) "Home, parents" else p) }, colors = chipColors(), border = chipBorder(on))
            }
            FilterChip(typing, { typing = true; pick(name, null) }, { Text("Someone else") }, colors = chipColors(), border = chipBorder(typing))
        }
        if (typing) OutlinedTextField(
            name, { v -> name = v.filter { !it.isWhitespace() && it != '-' && it != '_' && it != '|' }.take(20); pick(name.replaceFirstChar(Char::uppercase), what) },
            label = { Text("Name (one word)") }, singleLine = true, colors = fieldColors(), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth(),
        )
        if (!who.isNullOrBlank()) {
            Text("What for? (optional)", style = MaterialTheme.typography.titleSmall, color = t.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val lines = if (who == SpendView.HOME) SpendView.homeLines else SpendView.personLines
                (lines + listOfNotNull(what)).distinct().forEach { l ->
                    FilterChip(what == l, { pick(who, l) }, { Text(l) }, colors = chipColors(), border = chipBorder(what == l))
                }
            }
        }
    }
}
