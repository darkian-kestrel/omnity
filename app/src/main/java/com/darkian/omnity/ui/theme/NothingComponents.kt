// Nothing Phone components, adapted from Nothing Modes (GPL-3.0).
//
// Source: Nothing Modes, ui/theme/NothingComponents.kt at commit
// 5bc79e99113893ccfbbdb95b6f33ab166158820e. Omnity and Nothing Modes are both
// GPL-3.0; this keeps the reference primitives (cards, section headers,
// labels, dividers, red dot, dot row, dot-matrix background, hardware toggle,
// pill buttons, micro tag, segmented control) with their token values, adapted
// to Omnity's types: semantic colours read the shared design tokens
// (LocalDesignTokens) instead of NothingColors, and icons are the caller's
// Omnity ImageVectors. Used by the global-theme preview and available to any
// surface under the Nothing theme; the Dynamic Island's native views use the
// same tokens (see dynamicisland/ui).
package com.darkian.omnity.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ── Cards ────────────────────────────────────────────────────────────────────

@Composable
fun NothingCard(
    modifier: Modifier = Modifier,
    borderless: Boolean = false,
    dotGrid: Boolean = false,
    content: @Composable () -> Unit,
) {
    val tokens = LocalDesignTokens.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = NothingShapeTokens.card,
        border = if (borderless) null else androidx.compose.foundation.BorderStroke(1.dp, Color(tokens.outlineVariant)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .then(if (dotGrid) Modifier.nothingDotMatrixBg() else Modifier)
                .padding(NothingTokensPx.cardPadding),
        ) { content() }
    }
}

@Composable
fun NothingCardLarge(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val tokens = LocalDesignTokens.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = NothingShapeTokens.cardLarge,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(tokens.outlineVariant)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(NothingTokensPx.cardPadding)) { content() }
    }
}

// ── Section heading / label / info row ───────────────────────────────────────

@Composable
fun NothingSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 0.8.sp,
        modifier = modifier.padding(top = NothingSpacing.md, bottom = NothingSpacing.sm),
    )
}

@Composable
fun NothingLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        letterSpacing = 0.7.sp,
        modifier = modifier,
    )
}

@Composable
fun NothingInfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NothingLabel(text = label)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
            fontFamily = NothingSpaceMono,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.padding(start = NothingSpacing.md),
        )
    }
}

@Composable
fun NothingDivider(modifier: Modifier = Modifier) {
    val tokens = LocalDesignTokens.current
    HorizontalDivider(color = Color(tokens.lineStrong), thickness = 1.dp, modifier = modifier)
}

// ── Red accent dot / dot row ─────────────────────────────────────────────────

@Composable
fun NothingRedDot(modifier: Modifier = Modifier, size: Float = 5f) {
    val tokens = LocalDesignTokens.current
    Box(
        modifier = modifier
            .size(size.dp)
            .clip(RoundedCornerShape(1.dp))
            .background(Color(tokens.accent)),
    )
}

@Composable
fun NothingDotRow(
    total: Int,
    filled: Int,
    modifier: Modifier = Modifier,
    dotSize: Float = 6f,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    spacing: Float = 4f,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(spacing.dp)) {
        val count = total.coerceAtLeast(0)
        val active = filled.coerceIn(0, count)
        repeat(count) { index ->
            Box(
                Modifier
                    .size(dotSize.dp)
                    .clip(CircleShape)
                    .background(if (index < active) activeColor else MaterialTheme.colorScheme.surfaceVariant),
            )
        }
    }
}

/** Uppercase Space Mono eyebrow with optional 5x5 red-dot square marker. */
@Composable
fun NothingEyebrow(
    text: String,
    modifier: Modifier = Modifier,
    showRedDot: Boolean = false,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showRedDot) NothingRedDot(size = 5f)
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.72.sp),
            color = color,
            fontFamily = NothingSpaceMono,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

enum class NothingBadgeTone { NEUTRAL, GREEN, AMBER, RED }

/** Rounded-6dp micro status badge (reference `.micro-tag`). */
@Composable
fun NothingMicroTag(text: String, modifier: Modifier = Modifier, tone: NothingBadgeTone = NothingBadgeTone.NEUTRAL) {
    val tokens = LocalDesignTokens.current
    val (bg, fg) = when (tone) {
        NothingBadgeTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        NothingBadgeTone.GREEN -> Color(tokens.successSubtle) to Color(tokens.success)
        NothingBadgeTone.AMBER -> Color(tokens.warningSubtle) to Color(tokens.warning)
        NothingBadgeTone.RED -> Color(tokens.accentSubtle) to Color(tokens.accent)
    }
    Surface(color = bg, shape = NothingShapeTokens.microTag, modifier = modifier) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp, letterSpacing = 0.48.sp),
            color = fg,
            fontFamily = NothingSpaceMono,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

// ── Dot-matrix background ────────────────────────────────────────────────────

/** Subtle radial dot-matrix background (reference `.dot-bg`). */
@Composable
fun Modifier.nothingDotMatrixBg(spacingDp: Float = 14f, radiusDp: Float = 1f): Modifier {
    val tokens = LocalDesignTokens.current
    val dotColor = Color(tokens.dotGrid)
    return this.drawBehind {
        val step = spacingDp.dp.toPx()
        val r = radiusDp.dp.toPx()
        var y = step / 2f
        while (y < size.height) {
            var x = step / 2f
            while (x < size.width) {
                drawCircle(color = dotColor, radius = r, center = Offset(x, y))
                x += step
            }
            y += step
        }
    }
}

// ── Hardware toggle ──────────────────────────────────────────────────────────

@Composable
fun NothingToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalDesignTokens.current
    // Pure Nothing 3.0 monochrome hardware switch (.sw: 40x23dp, 3dp inset, 17dp thumb).
    val thumbOffset by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(150),
        label = "toggle",
    )
    val trackWidth = 40.dp
    val trackHeight = 23.dp
    val thumbSize = 17.dp
    val thumbPadding = 3.dp
    val trackColor = if (checked) MaterialTheme.colorScheme.primary else Color(tokens.switchOffTrack)
    val thumbColor = if (checked) MaterialTheme.colorScheme.onPrimary else Color(tokens.switchOffThumb)
    Box(
        modifier = modifier
            .width(trackWidth)
            .height(trackHeight)
            .clip(CircleShape)
            .background(trackColor)
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .padding(start = thumbPadding + ((trackWidth - thumbSize - thumbPadding * 2) * thumbOffset))
                .size(thumbSize)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

// ── Segmented control ────────────────────────────────────────────────────────

@Composable
fun NothingSegmentedControl(
    segments: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(NothingShapeTokens.pill)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        segments.forEachIndexed { index, label ->
            val isSelected = index == selectedIndex
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(NothingShapeTokens.pill)
                    .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .clickable { onSelected(index) },
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}

// ── Buttons ──────────────────────────────────────────────────────────────────

@Composable
fun NothingPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    Surface(
        color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        shape = NothingShapeTokens.pill,
        modifier = modifier.height(36.dp).clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 14.dp),
            ) {
                if (icon != null) {
                    Icon(
                        icon, contentDescription = null,
                        tint = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
fun NothingSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val tokens = LocalDesignTokens.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = NothingShapeTokens.pill,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(tokens.outlineVariant)),
        modifier = modifier.height(36.dp).clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 14.dp),
            ) {
                if (icon != null) {
                    Icon(
                        icon, contentDescription = null,
                        tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
fun NothingGhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Token dp values without a Compose import cycle: card padding from the shared tokens. */
private object NothingTokensPx {
    val cardPadding = NothingSpacing.cardPadding
}
