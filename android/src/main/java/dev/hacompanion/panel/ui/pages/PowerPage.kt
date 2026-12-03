package dev.hacompanion.panel.ui.pages

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.hacompanion.panel.ui.components.PanelText
import dev.hacompanion.panel.ui.model.DayBar
import dev.hacompanion.panel.ui.model.OutageBand
import dev.hacompanion.panel.ui.model.OutageTone
import dev.hacompanion.panel.ui.model.PowerModel
import dev.hacompanion.panel.ui.model.batteryNote
import dev.hacompanion.panel.ui.slab.Band
import dev.hacompanion.panel.ui.slab.CellRule
import dev.hacompanion.panel.ui.slab.lineBox
import dev.hacompanion.panel.ui.theme.LocalPanelColors
import dev.hacompanion.panel.ui.theme.LocalPanelSize
import dev.hacompanion.panel.ui.theme.LocalPanelSpace
import dev.hacompanion.panel.ui.theme.LocalPanelType

/**
 * The house battery, as the canvas draws it: header, battery level, Grid and
 * AC output, the outage band, then today and tomorrow as 24 h bars.
 *
 * Read-only. The canvas offers AC from the panel as optional; this build
 * leaves it out, so the AC cell is a reading and nothing on the page acts.
 */
@Composable
fun PowerPage(title: String, model: PowerModel) {
    val colors = LocalPanelColors.current
    Column(Modifier.fillMaxSize().background(colors.canvas)) {
        Header(title, model)
        Battery(model)
        Cells(model)
        Outage(model.band)
        Bars(model)
    }
}

@Composable
private fun Header(title: String, model: PowerModel) {
    val colors = LocalPanelColors.current
    val type = LocalPanelType.current
    Band(LocalPanelSize.current.powerHeader, fill = colors.canvas) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = LocalPanelSpace.current.edge),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PanelText(title, type.subtitle, Modifier.weight(1f), semibold = true, maxLines = 1)
            val status = when (model.grid) {
                "lost" -> "ON BATTERY"
                "present" -> "ON GRID"
                else -> null
            }
            if (model.problems > 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(Modifier.size(LocalPanelSize.current.dot).background(colors.outageOrange, CircleShape))
                    PanelText(
                        "${model.problems} ${if (model.problems == 1) "PROBLEM" else "PROBLEMS"}", type.label,
                        semibold = true, letterSpacing = type.labelTracking, maxLines = 1,
                    )
                }
                if (status != null) Box(Modifier.width(LocalPanelSize.current.stroke).height(22.dp).background(colors.line))
            }
            if (status != null) {
                PanelText(
                    status, type.label,
                    semibold = true, letterSpacing = type.labelTracking, maxLines = 1,
                    color = if (model.onBattery) colors.outageOrange else colors.muted,
                )
            }
        }
    }
}

/** A level band with no thumb: the fill runs to the level, its edge orange on battery. */
@Composable
private fun Battery(model: PowerModel) {
    val colors = LocalPanelColors.current
    val type = LocalPanelType.current
    val size = LocalPanelSize.current
    Band(size.powerBattery, fill = colors.canvas) {
        val level = model.level
        if (level != null) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(level.coerceIn(0, 100) / 100f)
                    .background(colors.cardSecondary),
            ) {
                Box(
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(size.railRule)
                        .background(if (model.onBattery) colors.outageOrange else colors.muted),
                )
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = LocalPanelSpace.current.edge),
            verticalArrangement = Arrangement.Center,
        ) {
            PanelText("BATTERY", type.label, muted = true, semibold = true, letterSpacing = type.labelTrackingWide, maxLines = 1)
            Row(
                Modifier.padding(top = 6.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val density = LocalDensity.current
                Row(verticalAlignment = Alignment.Top) {
                    PanelText(
                        level?.toString() ?: "—", 80.sp,
                        Modifier.lineBox(with(density) { (80 * type.displayLeading).sp.toDp() }),
                        bold = true, maxLines = 1,
                    )
                    if (level != null) {
                        PanelText(
                            "%", 34.sp,
                            Modifier.padding(start = 6.dp).lineBox(with(density) { (34 * type.displayLeading).sp.toDp() }),
                            semibold = true, muted = true, maxLines = 1,
                        )
                    }
                }
                val note = batteryNote(model)
                if (note.isNotEmpty()) {
                    PanelText(note, type.body, Modifier.padding(bottom = 2.dp), muted = true, lineHeight = 1.3.em, maxLines = 2)
                }
            }
        }
    }
}

@Composable
private fun Cells(model: PowerModel) {
    val colors = LocalPanelColors.current
    Band(LocalPanelSize.current.powerCells, fill = colors.canvas) {
        Row(Modifier.fillMaxSize()) {
            val (grid, gridInk) = when (model.grid) {
                "present" -> "On" to colors.ink
                "lost" -> "Off" to colors.danger
                else -> "—" to colors.muted
            }
            Cell("GRID", grid, gridInk, model.gridNote, colors.canvas, Modifier.weight(1f))
            CellRule()
            val (ac, acInk) = when (model.acOn) {
                true -> "On" to colors.accent
                false -> "Off" to colors.muted
                null -> "—" to colors.muted
            }
            // Display only: no switch from the panel in this build.
            Cell(
                "AC OUTPUT", ac, acInk, "",
                if (model.acOn == true) colors.accentWash else colors.panel,
                Modifier.weight(1f).semantics { contentDescription = "Battery AC output: $ac" },
            )
        }
    }
}

@Composable
private fun Cell(label: String, value: String, ink: Color, note: String, fill: Color, modifier: Modifier) {
    val type = LocalPanelType.current
    Column(
        modifier.fillMaxHeight().background(fill).padding(horizontal = LocalPanelSpace.current.edge),
        verticalArrangement = Arrangement.Center,
    ) {
        PanelText(label, type.label, muted = true, semibold = true, letterSpacing = type.labelTracking, maxLines = 1)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PanelText(value, type.reading, Modifier.alignByBaseline(), bold = true, color = ink, lineHeight = type.reading, maxLines = 1)
            if (note.isNotEmpty()) {
                PanelText(note, type.bodySmall, Modifier.alignByBaseline(), muted = true, maxLines = 1)
            }
        }
    }
}

/** Coloured like the strip's pill; plain when the next cut is not today. */
@Composable
private fun Outage(band: OutageBand) {
    val colors = LocalPanelColors.current
    val type = LocalPanelType.current
    val fill = when (band.tone) {
        OutageTone.Orange -> colors.outageOrange
        OutageTone.Red -> colors.outageRed
        OutageTone.Plain -> colors.panel
    }
    val ink = if (band.tone == OutageTone.Plain) colors.ink else colors.onOutage
    Band(LocalPanelSize.current.powerOutage, fill = fill) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = LocalPanelSpace.current.edge),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PanelText(
                band.label, type.label, Modifier.width(88.dp),
                bold = true, color = ink, letterSpacing = type.labelTrackingWide, lineHeight = 1.25.em, maxLines = 2,
            )
            PanelText(band.value, 30.sp, bold = true, color = ink, lineHeight = 30.sp, maxLines = 1)
            Box(Modifier.weight(1f))
            if (band.note.isNotEmpty()) {
                PanelText(
                    band.note, type.bodySmall,
                    semibold = true, align = TextAlign.End, lineHeight = 1.3.em, maxLines = 2,
                    color = if (band.tone == OutageTone.Plain) colors.muted else colors.onOutage,
                )
            }
        }
    }
}

@Composable
private fun Bars(model: PowerModel) {
    val colors = LocalPanelColors.current
    val size = LocalPanelSize.current
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(size.stroke).background(colors.line))
        Column(
            Modifier.fillMaxWidth().padding(
                start = LocalPanelSpace.current.edge, end = LocalPanelSpace.current.edge, top = size.powerBarsTop,
            ),
            verticalArrangement = Arrangement.spacedBy(size.powerBarGap),
        ) {
            DayRow("TODAY", model.today, model.now)
            DayRow("TMRW", model.tomorrow, null)
            Row(
                Modifier.fillMaxWidth().padding(start = size.powerBarLabel).height(size.powerTicks),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                listOf("00", "06", "12", "18", "24").forEach { tick ->
                    PanelText(tick, 12.sp, muted = true, semibold = true, maxLines = 1)
                }
            }
        }
    }
}

/**
 * One day: the track, planned windows hatched orange, real cuts solid blue
 * over them, and on today a white line for now that overhangs the bar.
 */
@Composable
private fun DayRow(label: String, bar: DayBar, now: Float?) {
    val colors = LocalPanelColors.current
    val type = LocalPanelType.current
    val size = LocalPanelSize.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        PanelText(
            label, type.label, Modifier.width(size.powerBarLabel),
            muted = true, semibold = true, letterSpacing = type.labelTracking, maxLines = 1,
        )
        Canvas(Modifier.weight(1f).height(size.powerBar)) {
            drawRect(colors.cardSecondary)
            val stripe = 4.dp.toPx()
            // 9 px apart across the stripes, which at 45° is 9√2 along the bar.
            val step = 9.dp.toPx() * 1.41421356f
            bar.planned.forEach { span ->
                val left = span.start * this.size.width
                val right = span.endInclusive * this.size.width
                clipRect(left = left, right = right) {
                    // Each stripe runs a stroke width past the bar at both
                    // ends, so its square caps fall outside and the clip
                    // leaves clean diagonals to every edge.
                    val h = this.size.height
                    var x = left - h - stripe
                    while (x < right + stripe) {
                        drawLine(
                            colors.outageOrange,
                            Offset(x - stripe, h + stripe), Offset(x + h + stripe, -stripe),
                            strokeWidth = stripe,
                        )
                        x += step
                    }
                }
            }
            bar.actual.forEach { span ->
                drawRect(
                    colors.outageActual,
                    topLeft = Offset(span.start * this.size.width, 0f),
                    size = Size((span.endInclusive - span.start) * this.size.width, this.size.height),
                )
            }
            if (now != null) {
                val overhang = 4.dp.toPx()
                drawRect(
                    colors.ink,
                    topLeft = Offset(now * this.size.width, -overhang),
                    size = Size(2.dp.toPx(), this.size.height + 2 * overhang),
                )
            }
        }
    }
}
