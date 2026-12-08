package app.hapi.companion.feature.sessions

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.hapi.companion.R

/**
 * Quick machine picker above the session list (web "machine chips" twin,
 * fitted to a phone): one horizontally scrolling row of chips — "All (n)"
 * first, then the machines with the most sessions — and an expand toggle
 * that lays every machine out like the web. Selection is the same state as
 * the filter sheet's machine choice.
 */
@Composable
internal fun MachineQuickPicker(
    filters: List<MachineFilterUi>,
    active: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (filters.size < 2) return
    val ordered = remember(filters) { quickPickerOrder(filters) }
    val total = remember(filters) { filters.sumOf { it.sessionCount } }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // Keep the selected chip in view (e.g. picked from the expanded layout or the filter sheet).
    LaunchedEffect(active, ordered) {
        val index = if (active == null) 0 else ordered.indexOfFirst { it.id == active } + 1
        if (index >= 0 && !expanded) listState.animateScrollToItem(index)
    }

    Column(modifier.fillMaxWidth().animateContentSize().testTag("machine-quick-picker")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (expanded) {
                Text(
                    text = stringResource(R.string.sessions_filter_machines),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(start = 16.dp),
                )
            } else {
                LazyRow(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 12.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item(key = "all") { MachineChip(stringResource(R.string.sessions_filter_all), total, active == null) { onSelect(null) } }
                    items(ordered, key = { it.id }) { filter ->
                        MachineChip(machineFilterLabel(filter), filter.sessionCount, filter.id == active) {
                            onSelect(if (filter.id == active) null else filter.id)
                        }
                    }
                }
            }
            IconButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("machine-picker-expand")) {
                Icon(
                    painter = painterResource(R.drawable.ic_sym_expand_more),
                    contentDescription = stringResource(
                        if (expanded) R.string.sessions_machine_picker_collapse else R.string.sessions_machine_picker_expand,
                    ),
                    modifier = Modifier.size(20.dp).rotate(if (expanded) 180f else 0f),
                )
            }
        }
        if (expanded) {
            ExpandedMachineChips(ordered, total, active) { id ->
                onSelect(id)
                expanded = false
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpandedMachineChips(
    ordered: List<MachineFilterUi>,
    total: Int,
    active: String?,
    onSelect: (String?) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MachineChip(stringResource(R.string.sessions_filter_all), total, active == null) { onSelect(null) }
        ordered.forEach { filter ->
            MachineChip(machineFilterLabel(filter), filter.sessionCount, filter.id == active) { onSelect(filter.id) }
        }
    }
}

@Composable
private fun MachineChip(label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    val countColor = MaterialTheme.colorScheme.onSurfaceVariant
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = buildAnnotatedString {
                    append(label)
                    withStyle(SpanStyle(color = countColor)) { append("  $count") }
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp),
            )
        },
    )
}

/** Busiest machines first so the usual targets sit under the thumb; unknown last. */
internal fun quickPickerOrder(filters: List<MachineFilterUi>): List<MachineFilterUi> =
    filters.sortedWith(
        compareBy<MachineFilterUi> { if (it.id == UNKNOWN_MACHINE_ID) 1 else 0 }
            .thenByDescending { it.sessionCount }
            .thenBy { it.label.lowercase(java.util.Locale.ROOT) },
    )
