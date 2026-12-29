package com.sj010.ghid.ui.trackpad

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sj010.ghid.domain.model.ConnectionStatus
import com.sj010.ghid.domain.model.TargetOs
import com.sj010.ghid.domain.pointer.MouseButton
import com.sj010.ghid.domain.pointer.PointerMath
import com.sj010.ghid.domain.pointer.WheelAccumulator
import com.sj010.ghid.service.HidService
import com.sj010.ghid.ui.theme.ExpressiveShapes
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Virtual trackpad with notification-style Gestures pull-down shade.
 *
 * Closed: Seamlessly integrated status bar with "gestures" title and drag handle.
 * When pulled down: reveals the full Gestures Gallery (3-finger & 4-finger precision shortcuts,
 * practice pad, and OS toggles).
 * On-pad: The clean, full-size virtual trackpad detects 1-finger pointer motion, taps,
 * scroll rail inputs, click deck, AND 3/4-finger live swipes.
 */
@Composable
fun TrackpadScreen(
    service: HidService?,
    config: TrackpadConfig = DefaultTrackpadConfig
) {
    val connectionState by service?.connectionState?.collectAsState()
        ?: remember { mutableStateOf(ConnectionStatus.DISCONNECTED) }
    val isLinked = connectionState == ConnectionStatus.CONNECTED
    val motion = remember(config) { PointerMotionState(config) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    val detectedOs by service?.effectiveTargetOs?.collectAsState()
        ?: remember { mutableStateOf(TargetOs.WINDOWS) }
    var targetOs by rememberSaveable { mutableStateOf(TargetOs.WINDOWS) }

    LaunchedEffect(detectedOs) {
        if (detectedOs.isKnown) {
            targetOs = detectedOs
        }
    }

    var activeGestureHud by remember { mutableStateOf<TrackpadGesture?>(null) }
    var clickHud by remember { mutableStateOf<ClickHud?>(null) }
    var clickHudToken by remember { mutableIntStateOf(0) }

    fun showClickHud(hud: ClickHud) {
        clickHudToken += 1
        val token = clickHudToken
        activeGestureHud = null
        clickHud = hud
        scope.launch {
            delay(1200)
            if (clickHudToken == token) {
                clickHud = null
            }
        }
    }

    val handleTriggerGesture: (TrackpadGesture) -> Unit = { gesture ->
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val combo = gesture.comboFor(targetOs)
        service?.executeCombo(combo)
        clickHud = null
        activeGestureHud = gesture
        scope.launch {
            delay(2200)
            if (activeGestureHud == gesture) {
                activeGestureHud = null
            }
        }
    }

    val handleGestureTap: (MouseButton) -> Unit = { button ->
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        service?.sendMouseButton(button)
        when (button) {
            MouseButton.RIGHT -> showClickHud(
                ClickHud(button = button, title = "RIGHT CLICK", subtitle = "2-finger tap")
            )
            MouseButton.MIDDLE -> showClickHud(
                ClickHud(button = button, title = "MIDDLE CLICK", subtitle = "3-finger tap")
            )
            else -> Unit
        }
    }

    GesturesShade(
        service = service,
        targetOs = targetOs,
        onToggleOs = {
            targetOs = if (targetOs == TargetOs.WINDOWS) TargetOs.MACOS else TargetOs.WINDOWS
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Main Pointer Pad & Scroll Rail
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PointerPad(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    service = service,
                    config = config,
                    motion = motion,
                    isLinked = isLinked,
                    activeGestureHud = activeGestureHud,
                    clickHud = clickHud,
                    targetOs = targetOs,
                    onGestureTap = handleGestureTap,
                    onMultiFingerGesture = handleTriggerGesture
                )
                Column(
                    modifier = Modifier
                        .width(58.dp)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ScrollStepKey(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        isUp = true,
                        enabled = isLinked,
                        onClick = {
                            service?.sendMouseMove(0, 0, wheel = config.scrollStepNotches)
                        }
                    )
                    ScrollRail(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        service = service,
                        config = config,
                        enabled = isLinked,
                        onMiddleClick = {
                            service?.sendMouseButton(MouseButton.MIDDLE)
                            showClickHud(
                                ClickHud(
                                    button = MouseButton.MIDDLE,
                                    title = "MIDDLE CLICK",
                                    subtitle = "Rail wheel tap"
                                )
                            )
                        }
                    )
                    ScrollStepKey(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        isUp = false,
                        enabled = isLinked,
                        onClick = {
                            service?.sendMouseMove(0, 0, wheel = -config.scrollStepNotches)
                        }
                    )
                }
            }

            // Mouse Click Deck
            ClickDeck(
                enabled = isLinked,
                onLeftDown = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    service?.setMouseButton(MouseButton.LEFT, true)
                },
                onLeftUp = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    service?.setMouseButton(MouseButton.LEFT, false)
                },
                onRightDown = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    service?.setMouseButton(MouseButton.RIGHT, true)
                },
                onRightUp = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    service?.setMouseButton(MouseButton.RIGHT, false)
                }
            )
        }
    }
}

/** Transient confirmation shown on the pad after a gesture-triggered click. */
private data class ClickHud(
    val button: MouseButton,
    val title: String,
    val subtitle: String
)

// -----------------------------------------------------------------------------
// Pointer surface
// -----------------------------------------------------------------------------

/**
 * Fractional motion accumulator. Keeping the remainder is what makes a slow
 * drag move the cursor at all after sensitivity is applied.
 */
private class PointerMotionState(private val config: TrackpadConfig) {
    private var remainderX = 0f
    private var remainderY = 0f

    fun reset() {
        remainderX = 0f
        remainderY = 0f
    }

    fun drag(dx: Float, dy: Float, emit: (Int, Int) -> Unit) {
        val stepX = PointerMath.accumulate(remainderX, dx, config.pointerSensitivity)
        remainderX = stepX.remainder
        val stepY = PointerMath.accumulate(remainderY, dy, config.pointerSensitivity)
        remainderY = stepY.remainder

        if (stepX.delta != 0 || stepY.delta != 0) {
            emit(stepX.delta, stepY.delta)
        }
    }
}

@Composable
private fun PointerPad(
    modifier: Modifier,
    service: HidService?,
    config: TrackpadConfig,
    motion: PointerMotionState,
    isLinked: Boolean,
    activeGestureHud: TrackpadGesture?,
    clickHud: ClickHud?,
    targetOs: TargetOs,
    onGestureTap: (MouseButton) -> Unit,
    onMultiFingerGesture: (TrackpadGesture) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var pressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var isGrabHint by remember { mutableStateOf(false) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    var rippleOrigin by remember { mutableStateOf(Offset.Zero) }
    val ripple = remember { Animatable(1f) }

    val idleAlpha by animateFloatAsState(
        targetValue = if (pressed || isDragging) 0f else 1f,
        animationSpec = tween(180),
        label = "padIdleAlpha"
    )
    val glowStrength by animateFloatAsState(
        targetValue = if (isDragging) 1.2f else if (pressed) 1f else 0f,
        animationSpec = tween(120),
        label = "padGlow"
    )

    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.13f)
    val bracketColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    )
                )
            )
            .border(
                width = if (isDragging) 2.5.dp else 1.dp,
                color = if (isDragging) accent else if (pressed) accent.copy(alpha = 0.75f) else bracketColor,
                shape = shape
            )
            .drawWithCache {
                val areaWidth = size.width
                val areaHeight = size.height
                val dotSpacing = 26.dp.toPx()
                val dots = buildList {
                    var x = dotSpacing / 2f
                    while (x < areaWidth) {
                        var y = dotSpacing / 2f
                        while (y < areaHeight) {
                            add(Offset(x, y))
                            y += dotSpacing
                        }
                        x += dotSpacing
                    }
                }
                val bracketInset = 14.dp.toPx()
                val bracketArm = 20.dp.toPx()
                val bracketStroke = 1.6.dp.toPx()
                onDrawBehind {
                    drawPoints(
                        points = dots,
                        pointMode = PointMode.Points,
                        color = dotColor,
                        strokeWidth = 2.4.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawCornerBrackets(bracketColor, bracketInset, bracketArm, bracketStroke)
                }
            }
            .trackpadGestures(
                service = service,
                motion = motion,
                config = config,
                isLinked = isLinked,
                targetOs = targetOs,
                onPressedChange = { pressed = it },
                onTouchChange = { touch = it },
                onDraggingChange = { dragging ->
                    if (dragging && !isDragging) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    } else if (!dragging && isDragging) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    isDragging = dragging
                },
                onGrabHintChange = { isGrabHint = it },
                onTapRipple = { pos ->
                    rippleOrigin = pos
                    scope.launch {
                        ripple.snapTo(0f)
                        ripple.animateTo(1f, tween(360, easing = FastOutSlowInEasing))
                    }
                },
                onGestureTap = onGestureTap,
                onMultiFingerGesture = onMultiFingerGesture
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawTouchFeedback(touch, glowStrength, accent, isDragging = isDragging)
            drawTapRipple(ripple.value, rippleOrigin, accent)
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp)
                .alpha(idleAlpha),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(ExpressiveShapes.Ghostish)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.8f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Mouse, contentDescription = null, tint = accent.copy(alpha = 0.9f), modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = if (isLinked) "Drag to move" else "Not connected",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
            )
            if (isLinked) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "2-finger slide: grab · 2-tap: right · 3-tap: middle",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                    maxLines = 2
                )
            }
        }

        // Grab hint / active drag HUD Overlay
        AnimatedVisibility(
            visible = isDragging || isGrabHint,
            enter = scaleIn(spring(stiffness = 500f)) + fadeIn(),
            exit = scaleOut(spring(stiffness = 500f)) + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 18.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                shadowElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenWith,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Column {
                        Text(
                            text = if (isDragging) "HOLD & DRAG" else "SLIDE TO GRAB",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = if (isDragging) "Window / Item grabbed" else "2-finger drag",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Animated Gesture HUD Overlay
        AnimatedVisibility(
            visible = !isDragging && activeGestureHud != null,
            enter = scaleIn(spring(stiffness = 500f)) + fadeIn(),
            exit = scaleOut(spring(stiffness = 500f)) + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 18.dp)
        ) {
            activeGestureHud?.let { gesture ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                    shadowElevation = 8.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(gesture.resolveShape())
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = gesture.resolveIcon(),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Column {
                            Text(
                                text = "${if (gesture.fingers == FingerCount.THREE) "3" else "4"}-Finger ${gesture.title}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = gesture.actionNameFor(targetOs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        // Gesture-triggered mouse button confirmation HUD
        AnimatedVisibility(
            visible = !isDragging && activeGestureHud == null && clickHud != null,
            enter = scaleIn(spring(stiffness = 500f)) + fadeIn(),
            exit = scaleOut(spring(stiffness = 500f)) + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 18.dp)
        ) {
            clickHud?.let { hud ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                    shadowElevation = 8.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            MouseButtonGlyph(
                                button = hud.button,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Column {
                            Text(
                                text = hud.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = hud.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Handles pointer events on the trackpad.
 * Supports:
 * - 1-finger move: relative cursor motion
 * - 1-finger tap: left click; double tap: twice left click
 * - Double tap and hold (or slide): hold LEFT and drag
 * - 2-finger slide: hold LEFT and drag (Task View / Mission Control thumbnails)
 * - 2-finger tap: right click
 * - 3-finger tap: middle click
 * - 3-finger & 4-finger swipes (Up, Down, Left, Right)
 */
private fun Modifier.trackpadGestures(
    service: HidService?,
    motion: PointerMotionState,
    config: TrackpadConfig,
    isLinked: Boolean,
    targetOs: TargetOs,
    onPressedChange: (Boolean) -> Unit,
    onTouchChange: (Offset?) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    onGrabHintChange: (Boolean) -> Unit,
    onTapRipple: (Offset) -> Unit,
    onGestureTap: (MouseButton) -> Unit,
    onMultiFingerGesture: (TrackpadGesture) -> Unit
): Modifier = pointerInput(isLinked, config, targetOs) {
    val tapTimeoutMs = config.tapMaxDurationMs
    val doubleTapTimeoutMs = 320L
    val doubleTapHoldMs = 180L
    val slopPx = 10.dp.toPx()
    val dragSlopPx = slopPx + config.dragStartDp.dp.toPx()
    val gestureThresholdPx = 45.dp.toPx()

    var lastTapUpTime = 0L
    var lastTapPos = Offset.Zero

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onPressedChange(true)
        onTouchChange(down.position)
        motion.reset()

        val downTime = System.currentTimeMillis()
        val isDoubleTapCandidate = (downTime - lastTapUpTime) <= doubleTapTimeoutMs &&
            (down.position - lastTapPos).getDistance() <= slopPx * 2.5f

        val initialPointers = mutableMapOf<Long, Offset>()
        initialPointers[down.id.value] = down.position

        var lastSinglePos = down.position
        var maxFingerCount = 1
        var maxFingerTravel = 0f
        var multiTouchFired = false
        var isDragging = false
        var dragFinished = false
        var dragWithTwoFingers = false
        var twoFingerTravel = 0f
        var twoFingerCentroid: Offset? = null
        var grabHint = false

        fun setGrabHint(value: Boolean) {
            if (grabHint == value) return
            grabHint = value
            onGrabHintChange(value)
        }

        fun startDrag(twoFingers: Boolean) {
            if (isDragging || dragFinished) return
            isDragging = true
            dragWithTwoFingers = twoFingers
            setGrabHint(false)
            onDraggingChange(true)
            if (isLinked) {
                service?.setMouseButton(MouseButton.LEFT, true)
            }
        }

        fun releaseDrag() {
            if (!isDragging) return
            isDragging = false
            dragFinished = true
            setGrabHint(false)
            onDraggingChange(false)
            if (isLinked) {
                service?.setMouseButton(MouseButton.LEFT, false)
            }
        }

        // Second tap held stationary: promote it into a drag instead of waiting for lift.
        var pendingEvent: PointerEvent? = null
        if (isDoubleTapCandidate) {
            val firstEvent = withTimeoutOrNull(doubleTapHoldMs) { awaitPointerEvent() }
            if (firstEvent == null) {
                startDrag(twoFingers = false)
            } else {
                pendingEvent = firstEvent
            }
        }

        try {
            while (true) {
                val event = pendingEvent ?: awaitPointerEvent()
                pendingEvent = null
                val pressedChanges = event.changes.filter { it.pressed }

                if (pressedChanges.isEmpty()) {
                    onPressedChange(false)
                    onTouchChange(null)
                    setGrabHint(false)

                    if (isDragging) {
                        releaseDrag()
                        lastTapUpTime = 0L
                        lastTapPos = Offset.Zero
                        break
                    }

                    val upTime = System.currentTimeMillis()
                    val duration = upTime - downTime

                    if (!dragFinished && !multiTouchFired && isLinked &&
                        duration <= tapTimeoutMs && maxFingerTravel <= slopPx
                    ) {
                        when (maxFingerCount) {
                            1 -> {
                                onTapRipple(lastSinglePos)
                                service?.sendMouseButton(MouseButton.LEFT)
                                if (isDoubleTapCandidate) {
                                    lastTapUpTime = 0L
                                    lastTapPos = Offset.Zero
                                } else {
                                    lastTapUpTime = upTime
                                    lastTapPos = lastSinglePos
                                }
                            }
                            2 -> {
                                lastTapUpTime = 0L
                                lastTapPos = Offset.Zero
                                onGestureTap(MouseButton.RIGHT)
                            }
                            3 -> {
                                lastTapUpTime = 0L
                                lastTapPos = Offset.Zero
                                onGestureTap(MouseButton.MIDDLE)
                            }
                        }
                    } else {
                        lastTapUpTime = 0L
                        lastTapPos = Offset.Zero
                    }
                    break
                }

                maxFingerCount = maxOf(maxFingerCount, pressedChanges.size)
                pressedChanges.forEach { change ->
                    val id = change.id.value
                    val origin = initialPointers[id]
                    if (origin == null) {
                        initialPointers[id] = change.position
                    } else {
                        maxFingerTravel = maxOf(
                            maxFingerTravel,
                            (change.position - origin).getDistance()
                        )
                    }
                }

                // Lifting or adding a finger ends an active drag immediately so LEFT
                // never stays stuck down.
                if (isDragging) {
                    val expected = if (dragWithTwoFingers) 2 else 1
                    if (pressedChanges.size != expected) {
                        releaseDrag()
                    }
                }

                // 2-finger slide becomes a LEFT-held drag once it moves past the slop.
                if (!multiTouchFired && maxFingerCount == 2 &&
                    pressedChanges.size == 2 && !dragFinished
                ) {
                    val centroid = Offset(
                        x = (pressedChanges[0].position.x + pressedChanges[1].position.x) / 2f,
                        y = (pressedChanges[0].position.y + pressedChanges[1].position.y) / 2f
                    )
                    val previous = twoFingerCentroid
                    twoFingerCentroid = centroid

                    if (previous != null) {
                        val delta = centroid - previous
                        if (!isDragging) {
                            twoFingerTravel += delta.getDistance()
                            if (twoFingerTravel >= dragSlopPx) {
                                startDrag(twoFingers = true)
                            }
                        }
                        if (isDragging && dragWithTwoFingers) {
                            onTouchChange(centroid)
                            if (isLinked) {
                                motion.drag(delta.x, delta.y) { dx, dy ->
                                    service?.sendMouseMove(dx, dy)
                                }
                            }
                            pressedChanges.forEach { it.consume() }
                        }
                    }
                } else if (pressedChanges.size != 2) {
                    twoFingerCentroid = null
                }

                setGrabHint(
                    !isDragging && !dragFinished && !multiTouchFired &&
                        maxFingerCount == 2 && pressedChanges.size == 2
                )

                // 3-finger and 4-finger swipes.
                if (!dragFinished && !multiTouchFired && pressedChanges.size in 3..4) {
                    var dxSum = 0f
                    var dySum = 0f
                    var validCount = 0

                    pressedChanges.forEach { change ->
                        val origin = initialPointers[change.id.value]
                        if (origin != null) {
                            dxSum += (change.position.x - origin.x)
                            dySum += (change.position.y - origin.y)
                            validCount++
                        }
                    }

                    if (validCount >= 3) {
                        val dxAvg = dxSum / validCount
                        val dyAvg = dySum / validCount
                        val distance = hypot(dxAvg, dyAvg)

                        if (distance >= gestureThresholdPx) {
                            val fingerCount = if (pressedChanges.size >= 4) FingerCount.FOUR else FingerCount.THREE
                            val direction = if (abs(dyAvg) > abs(dxAvg)) {
                                if (dyAvg < 0) GestureDirection.UP else GestureDirection.DOWN
                            } else {
                                if (dxAvg < 0) GestureDirection.LEFT else GestureDirection.RIGHT
                            }

                            val gesture = TrackpadGestureRegistry.find(fingerCount, direction)
                            if (gesture != null) {
                                multiTouchFired = true
                                lastTapUpTime = 0L
                                lastTapPos = Offset.Zero
                                onMultiFingerGesture(gesture)
                                pressedChanges.forEach { it.consume() }
                            }
                        }
                    }
                }

                // 1-finger relative cursor motion. Multi-finger touches never move the cursor.
                if (!multiTouchFired && maxFingerCount == 1) {
                    val change = pressedChanges.firstOrNull { it.id == down.id }
                    if (change != null) {
                        val delta = change.position - lastSinglePos
                        lastSinglePos = change.position
                        onTouchChange(change.position)

                        // Double-tap-and-slide promotes the second tap into a drag.
                        if (isDoubleTapCandidate && !isDragging && !dragFinished &&
                            maxFingerTravel >= dragSlopPx
                        ) {
                            startDrag(twoFingers = false)
                        }

                        if (delta.getDistance() > 0.5f) {
                            if (isLinked) {
                                motion.drag(delta.x, delta.y) { dx, dy ->
                                    service?.sendMouseMove(dx, dy)
                                }
                            }
                            change.consume()
                        }
                    }
                }
            }
        } finally {
            setGrabHint(false)
            if (isDragging) {
                isDragging = false
                onDraggingChange(false)
                if (isLinked) {
                    service?.setMouseButton(MouseButton.LEFT, false)
                }
            }
            onPressedChange(false)
            onTouchChange(null)
        }
    }
}

private fun DrawScope.drawCornerBrackets(color: Color, inset: Float, arm: Float, stroke: Float) {
    val corners = listOf(
        Triple(Offset(inset, inset), 1f, 1f),
        Triple(Offset(size.width - inset, inset), -1f, 1f),
        Triple(Offset(inset, size.height - inset), 1f, -1f),
        Triple(Offset(size.width - inset, size.height - inset), -1f, -1f)
    )
    corners.forEach { (origin, directionX, directionY) ->
        drawLine(
            color = color,
            start = origin,
            end = Offset(origin.x + arm * directionX, origin.y),
            strokeWidth = stroke
        )
        drawLine(
            color = color,
            start = origin,
            end = Offset(origin.x, origin.y + arm * directionY),
            strokeWidth = stroke
        )
    }
}

private fun DrawScope.drawTouchFeedback(
    point: Offset?,
    strength: Float,
    color: Color,
    isDragging: Boolean = false
) {
    if (point == null || strength <= 0.01f) return

    val radius = if (isDragging) 180.dp.toPx() else 150.dp.toPx()
    val baseAlpha = if (isDragging) 0.45f else 0.26f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = baseAlpha * strength), Color.Transparent),
            center = point,
            radius = radius
        ),
        radius = radius,
        center = point
    )
    drawCircle(color = color.copy(alpha = if (isDragging) 0.65f else 0.4f * strength), radius = (if (isDragging) 20.dp else 14.dp).toPx(), center = point)
    drawCircle(
        color = color.copy(alpha = 0.95f * strength),
        radius = (if (isDragging) 7.5.dp else 5.5.dp).toPx(),
        center = point
    )
}

private fun DrawScope.drawTapRipple(
    progress: Float,
    origin: Offset,
    color: Color
) {
    if (progress >= 1f) return

    val eased = FastOutSlowInEasing.transform(progress)
    drawCircle(
        color = color.copy(alpha = (1f - progress.coerceIn(0f, 1f)) * 0.55f),
        radius = 10.dp.toPx() + 42.dp.toPx() * eased,
        center = origin,
        style = Stroke(width = 2.dp.toPx())
    )
}

// -----------------------------------------------------------------------------
// Scroll rail
// -----------------------------------------------------------------------------

@Composable
private fun ScrollRail(
    modifier: Modifier,
    service: HidService?,
    config: TrackpadConfig,
    enabled: Boolean,
    onMiddleClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var dragY by remember { mutableStateOf<Float?>(null) }
    var middleHeld by remember { mutableStateOf(false) }

    val middleAlpha by animateFloatAsState(
        targetValue = if (!enabled) 0.45f else if (dragY != null) 0.28f else 1f,
        animationSpec = tween(140),
        label = "railMiddleAlpha"
    )

    val shape = RoundedCornerShape(14.dp)
    val accent = MaterialTheme.colorScheme.primary
    val tickColor = MaterialTheme.colorScheme.outlineVariant
    val middleAccent = MaterialTheme.colorScheme.tertiary

    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape)
            .pointerInput(service, config, enabled) {
                val halfHitWidth = 26.dp.toPx()
                val halfHitHeight = 27.dp.toPx()
                val touchSlop = viewConfiguration.touchSlop
                val stepPx = config.scrollStepDp.dp.toPx()

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val accumulator = WheelAccumulator(stepPx)
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val onMiddle = abs(down.position.x - center.x) <= halfHitWidth &&
                        abs(down.position.y - center.y) <= halfHitHeight
                    var dragged = false
                    var lastY = down.position.y
                    var maxTravel = 0f
                    if (onMiddle) middleHeld = true

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break

                            val dy = change.position.y - lastY
                            lastY = change.position.y
                            maxTravel = maxOf(maxTravel, (change.position - down.position).getDistance())

                            if (!dragged && maxTravel > touchSlop) {
                                dragged = true
                                middleHeld = false
                            }

                            if (dragged) {
                                change.consume()
                                dragY = change.position.y
                                val notches = accumulator.feed(dy)
                                if (notches != 0 && enabled) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    service?.sendMouseMove(0, 0, wheel = notches)
                                }
                            }
                        }
                    } finally {
                        dragY = null
                        middleHeld = false
                        accumulator.reset()
                    }

                    // Only a stationary tap becomes Middle Click. Any vertical drag
                    // scrolls, even when it started on the middle-button chip.
                    if (!dragged && onMiddle && enabled) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onMiddleClick()
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawScrollTicks(tickColor = tickColor, activeY = dragY)
            dragY?.let { y -> drawScrollThumb(centerY = y, color = accent) }
        }

        // Visual only: the rail owns all pointer input, so this chip never blocks scrolling.
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .alpha(middleAlpha)
                .size(width = 42.dp, height = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (middleHeld) middleAccent else MaterialTheme.colorScheme.tertiaryContainer
                )
                .border(
                    width = 1.2.dp,
                    color = middleAccent.copy(alpha = if (middleHeld) 1f else 0.65f),
                    shape = RoundedCornerShape(12.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            val contentColor = if (middleHeld) {
                MaterialTheme.colorScheme.onTertiary
            } else {
                MaterialTheme.colorScheme.onTertiaryContainer
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                MouseButtonGlyph(
                    button = MouseButton.MIDDLE,
                    color = contentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "MID",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        letterSpacing = 0.5.sp
                    ),
                    fontWeight = FontWeight.Black,
                    color = contentColor,
                    maxLines = 1
                )
            }
        }
    }
}

private fun DrawScope.drawScrollTicks(tickColor: Color, activeY: Float?) {
    val step = 15.dp.toPx()
    val inset = 20.dp.toPx()
    val influence = (size.height * 0.22f).coerceAtLeast(1f)

    var y = step
    while (y < size.height - step / 2f) {
        val proximity = if (activeY == null) 0f else (1f - abs(y - activeY) / influence).coerceIn(0f, 1f)
        drawLine(
            color = tickColor.copy(alpha = 0.28f + 0.5f * proximity),
            start = Offset(inset, y),
            end = Offset(size.width - inset, y),
            strokeWidth = 1.dp.toPx()
        )
        y += step
    }
}

private fun DrawScope.drawScrollThumb(centerY: Float, color: Color) {
    val height = 46.dp.toPx()
    val top = (centerY - height / 2f).coerceIn(4.dp.toPx(), size.height - height - 4.dp.toPx())

    drawRoundRect(
        color = color.copy(alpha = 0.16f),
        topLeft = Offset(6.dp.toPx(), top),
        size = Size(size.width - 12.dp.toPx(), height),
        cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx())
    )
    drawRoundRect(
        color = color.copy(alpha = 0.55f),
        topLeft = Offset(6.dp.toPx(), top),
        size = Size(size.width - 12.dp.toPx(), height),
        cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx()),
        style = Stroke(width = 1.5.dp.toPx())
    )
}

// -----------------------------------------------------------------------------
// Stepped scroll buttons & continuous rail
// -----------------------------------------------------------------------------

@Composable
private fun ScrollStepKey(
    modifier: Modifier,
    isUp: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scope = rememberCoroutineScope()
    val nudge = remember { Animatable(0f) }
    val direction = if (isUp) 1f else -1f

    val scaleX by animateFloatAsState(
        targetValue = if (pressed) 1.05f else 1f,
        animationSpec = spring(dampingRatio = 0.32f, stiffness = 900f),
        label = "scrollStepScaleX"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.30f, stiffness = 850f),
        label = "scrollStepScaleY"
    )
    val arrowOffset by animateDpAsState(
        targetValue = if (pressed) 3.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.4f, stiffness = 900f),
        label = "scrollStepArrow"
    )

    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .scale(scaleX, scaleY)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    // Material 3 Expressive confirmation: the arrow follows the
                    // scroll step, then springs back.
                    scope.launch {
                        nudge.snapTo(0f)
                        nudge.animateTo(1f, animationSpec = tween(90, easing = FastOutSlowInEasing))
                        nudge.animateTo(0f, animationSpec = spring(dampingRatio = 0.45f, stiffness = 500f))
                    }
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        // Shape only, mirrored at the bottom so both caps point away from the
        // rail while the arrow itself stays upright.
        Box(
            modifier = Modifier
                .matchParentSize()
                .rotate(if (isUp) 0f else 180f)
                .clip(ExpressiveShapes.Arch)
                .background(MaterialTheme.colorScheme.primary)
        )

        Icon(
            imageVector = if (isUp) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = if (isUp) "Scroll up" else "Scroll down",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .offset(y = (arrowOffset + (nudge.value * 4f).dp) * direction)
                .size(22.dp)
        )
    }
}

// -----------------------------------------------------------------------------
// Mouse Click Deck
// -----------------------------------------------------------------------------

@Composable
private fun ClickDeck(
    enabled: Boolean,
    onLeftDown: () -> Unit,
    onLeftUp: () -> Unit,
    onRightDown: () -> Unit,
    onRightUp: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PointerActionKey(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            label = "Left",
            button = MouseButton.LEFT,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            enabled = enabled,
            onDown = onLeftDown,
            onUp = onLeftUp
        )
        PointerActionKey(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            label = "Right",
            button = MouseButton.RIGHT,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            enabled = enabled,
            onDown = onRightDown,
            onUp = onRightUp
        )
    }
}

@Composable
private fun PointerActionKey(
    modifier: Modifier,
    label: String,
    button: MouseButton,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean,
    onDown: () -> Unit,
    onUp: () -> Unit
) {
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.945f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "keyScale"
    )

    Box(
        modifier = modifier
            .scale(scale)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.verticalGradient(
                    colors = if (isPressed) {
                        listOf(
                            containerColor.copy(alpha = 0.78f),
                            containerColor
                        )
                    } else {
                        listOf(
                            containerColor,
                            containerColor.copy(alpha = 0.86f)
                        )
                    }
                )
            )
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        onDown()
                        val released = tryAwaitRelease()
                        isPressed = false
                        onUp()
                    }
                )
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MouseButtonGlyph(button = button, color = contentColor)
            Spacer(modifier = Modifier.width(9.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Miniature mouse outline with the relevant button highlighted. */
@Composable
private fun MouseButtonGlyph(
    button: MouseButton,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(22.dp)) {
        val stroke = 1.6.dp.toPx()
        val corner = CornerRadius(5.5.dp.toPx(), 5.5.dp.toPx())
        val split = size.height * 0.44f

        drawRoundRect(
            color = color.copy(alpha = 0.9f),
            cornerRadius = corner,
            style = Stroke(width = stroke)
        )
        if (button == MouseButton.LEFT || button == MouseButton.RIGHT) {
            clipRect(
                left = if (button == MouseButton.RIGHT) size.width / 2f else 0f,
                right = if (button == MouseButton.RIGHT) size.width else size.width / 2f,
                top = 0f,
                bottom = split
            ) {
                drawRoundRect(
                    color = color.copy(alpha = 0.38f),
                    cornerRadius = corner
                )
            }
        } else if (button == MouseButton.MIDDLE) {
            val wheelWidth = size.width * 0.2f
            val wheelHeight = size.height * 0.28f
            drawRoundRect(
                color = color,
                topLeft = Offset(
                    x = size.width / 2f - wheelWidth / 2f,
                    y = size.height * 0.18f
                ),
                size = Size(wheelWidth, wheelHeight),
                cornerRadius = CornerRadius(wheelWidth / 2f, wheelWidth / 2f)
            )
        }
        drawLine(
            color = color.copy(alpha = 0.65f),
            start = Offset(size.width / 2f, 0f),
            end = Offset(size.width / 2f, split),
            strokeWidth = stroke
        )
    }
}
