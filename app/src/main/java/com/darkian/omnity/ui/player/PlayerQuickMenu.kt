package com.darkian.omnity.ui.player

/*
 * The player's compact quick-actions pop-up, anchored to the active title row's "…"
 * button. It exposes More, repeat cycling, sharing, downloading and playlist selection.
 *
 * The animated glass-button treatment is adapted from Mochy Music by realidkroo
 * (GPL-3.0); Omnity keeps its own action model, labels, anchor ownership and handlers.
 */

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The quick actions, top to bottom as they stack above the "…" button. */
internal enum class QuickAction { MORE, REPEAT, SHARE, DOWNLOAD, PLAYLIST }

/** One row of the pop-up, built by the player from its own state. */
internal data class QuickItem(
    val action: QuickAction,
    val label: String,
    val icon: Int,
    val active: Boolean = false,
    /** A small mark on the rim, Mochy's repeat-one "1". */
    val badge: String? = null,
)

/** Mochy's ChevronMenuDim: how dark the cover goes under the pop-up. */
private const val QUICK_MENU_DIM = 0.72f


/**
 * The pop-up itself. [visible] and [items] are read only in here, so opening it never
 * recomposes the player behind it. [getAnchorRect] is the "…" button's rect in the
 * overlay's own (root) coordinates, or null before it has been placed.
 */
@Composable
internal fun QuickActionOverlay(
    visible: () -> Boolean,
    onDismiss: () -> Unit,
    items: () -> List<QuickItem>,
    getAnchorRect: () -> Rect?,
    reduceAnimation: Boolean,
    onAction: (QuickAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isVisible = visible()
    // Back closes the pop-up, not the player under it.
    androidx.activity.compose.BackHandler(enabled = isVisible) { onDismiss() }
    var isRendered by remember { mutableStateOf(false) }
    if (!isVisible && !isRendered) return

    val menuItems = items()
    // Mochy's NavFade, the scrim's exit spring.
    val navFade = spring<Float>(dampingRatio = 1.0f, stiffness = 480f)
    val density = LocalDensity.current
    val itemProgress = remember(menuItems.size) { List(menuItems.size) { Animatable(0f) } }
    val bgAlpha = remember { Animatable(0f) }
    val blurCache = remember { QuickBlurCache() }

    LaunchedEffect(isVisible, menuItems.size) {
        if (isVisible) {
            isRendered = true
            if (reduceAnimation) {
                bgAlpha.snapTo(QUICK_MENU_DIM)
                itemProgress.forEach { it.snapTo(1f) }
            } else {
                launch {
                    bgAlpha.animateTo(
                        targetValue = QUICK_MENU_DIM,
                        animationSpec = tween(durationMillis = 350, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
                    )
                }
                itemProgress.forEachIndexed { index, anim ->
                    launch {
                        // Nearest the button first: the bottom item leads.
                        delay((menuItems.size - 1 - index) * 40L)
                        anim.animateTo(targetValue = 1f, animationSpec = spring(dampingRatio = 0.54f, stiffness = 320f))
                    }
                }
            }
        } else if (isRendered) {
            if (reduceAnimation) {
                bgAlpha.snapTo(0f)
                itemProgress.forEach { it.snapTo(0f) }
                isRendered = false
            } else {
                val bgJob = launch { bgAlpha.animateTo(targetValue = 0f, animationSpec = navFade) }
                val itemsJob = launch {
                    val exitJobs = itemProgress.mapIndexed { index, anim ->
                        launch {
                            delay(index * 20L)
                            anim.animateTo(targetValue = 0f, animationSpec = spring(dampingRatio = 0.90f, stiffness = 420f))
                        }
                    }
                    exitJobs.forEach { it.join() }
                }
                bgJob.join()
                itemsJob.join()
                isRendered = false
            }
        }
    }

    if (!isRendered) return

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val screenWidth = maxWidth
        val screenHeight = maxHeight
        val anchorRect = getAnchorRect()
        val anchorBottomDp = if (anchorRect != null) {
            val bottomPx = (with(density) { screenHeight.toPx() } - anchorRect.bottom).coerceAtLeast(0f)
            with(density) { bottomPx.toDp() }
        } else {
            (screenHeight * 0.19f + 93.dp).coerceAtLeast(0.dp)
        }
        val menuBottomDp = if (anchorRect != null) {
            val topPx = (with(density) { screenHeight.toPx() } - anchorRect.top).coerceAtLeast(0f)
            with(density) { (topPx + 14.dp.toPx()).toDp() }
        } else {
            anchorBottomDp + 48.dp
        }
        val anchorCenterDp = if (anchorRect != null) {
            with(density) { anchorRect.center.x.toDp() }
        } else {
            screenWidth / 2f
        }

        Box(
            Modifier
                .fillMaxSize()
                .testTag("quickActions")
                .drawBehind { drawRect(Color.Black, alpha = bgAlpha.value) }
                .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(x = anchorCenterDp - screenWidth / 2f)
                    .padding(bottom = menuBottomDp)
                    .then(
                        if (88.dp * menuItems.size > screenHeight - menuBottomDp) {
                            Modifier.verticalScroll(rememberScrollState(), reverseScrolling = true)
                        } else {
                            Modifier
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                menuItems.forEachIndexed { index, item ->
                    val itemAnim = itemProgress[index]
                    // Each row in its own scope: its spring ticking recomposes only the row.
                    val itemShown by remember(itemAnim) { derivedStateOf { itemAnim.value > 0.005f } }
                    if (itemShown) {
                        val interactionSource = remember { MutableInteractionSource() }
                        val isPressed by interactionSource.collectIsPressedAsState()
                        val tint = if (item.active) Color.White else Color.White.copy(alpha = 0.85f)
                        val containerColor = if (item.active) Color.White.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.16f)
                        // v1.11.6 (full-screen player popover, NOT the island menu):
                        // every action is a vertical icon-over-label item — the icon
                        // sits directly ABOVE its title, the title directly BELOW the
                        // icon, both centred. The whole item (icon + label) is one
                        // generous touch target (>= 48dp), so a tap on the words works
                        // exactly like a tap on the circle. Callbacks and ordering are
                        // unchanged: Repeat stays up (it cycles); the rest dismiss
                        // first, then act (Mochy's rule).
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .graphicsLayer {
                                    val progress = itemAnim.value.coerceIn(0f, 1.25f)
                                    alpha = progress.coerceIn(0f, 1f)
                                    translationY = (1f - progress) * 55f
                                    val scale = (0.7f + 0.3f * progress).coerceAtLeast(0.01f)
                                    scaleX = scale
                                    scaleY = scale
                                    val blurPx = (1f - progress.coerceIn(0f, 1f)) * 20f
                                    renderEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) blurCache.effect(blurPx) else null
                                }
                                .widthIn(min = 64.dp, max = 112.dp)
                                .defaultMinSize(minWidth = 64.dp, minHeight = 64.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    role = Role.Button,
                                    onClickLabel = item.label,
                                    onClick = {
                                        if (item.action == QuickAction.REPEAT) onAction(item.action)
                                        else {
                                            onDismiss()
                                            onAction(item.action)
                                        }
                                    },
                                )
                                // The item itself carries its name: an icon's description
                                // alone doesn't merge into this clickable's node, so
                                // screen readers (and tests) would find a label with no
                                // action behind it.
                                .semantics { contentDescription = item.label }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .testTag("quickAction_${item.action.name}"),
                        ) {
                            QuickActionIcon(
                                icon = item.icon,
                                tint = tint,
                                containerColor = containerColor,
                                badgeText = item.badge,
                                pressed = isPressed,
                                modifier = Modifier.testTag("quickActionIcon_${item.action.name}"),
                            )
                            Text(
                                text = item.label,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                letterSpacing = (-0.035).em,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                style = androidx.compose.ui.text.TextStyle(
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    letterSpacing = (-0.035).em,
                                    shadow = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, with(density) { 1.dp.toPx() }), with(density) { 8.dp.toPx() }),
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("quickActionLabel_${item.action.name}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The round glass icon over the popover item's label (v1.11.6 icon-above-label
 *  layout). Purely visual now: the surrounding item column owns the click, the
 *  pressed state and the scale-under-finger (Mochy's PressScaleActionButton,
 *  split so the label below the icon is inside the same touch target). */
@Composable
private fun QuickActionIcon(
    icon: Int,
    tint: Color,
    containerColor: Color,
    badgeText: String?,
    pressed: Boolean,
    modifier: Modifier = Modifier,
) {
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 720f),
        label = "quickActionPressScale",
    )
    Box(modifier.size(48.dp)) {
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale }) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize().clip(CircleShape).background(containerColor),
            ) {
                Icon(ImageVector.vectorResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
            }
            // Outside the round clip, sitting on the rim: inside it the mark would be cut.
            if (badgeText != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 2.dp, y = 2.dp)
                        .size(16.dp)
                        .clip(RoundedCornerShape(50))
                        .background(tint),
                ) {
                    Text(
                        text = badgeText,
                        color = Color.Black,
                        fontSize = 9.sp,
                        lineHeight = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/** One blur effect at a time, remade only when its half-pixel step changes. */
private class QuickBlurCache {
    private var step = -1
    private var effect: RenderEffect? = null

    fun effect(px: Float): RenderEffect? {
        if (px < 0.5f) return null
        val s = kotlin.math.round(px * 2f).toInt()
        if (s != step || effect == null) {
            step = s
            val radius = s / 2f
            effect = BlurEffect(radius, radius, TileMode.Decal)
        }
        return effect
    }
}
