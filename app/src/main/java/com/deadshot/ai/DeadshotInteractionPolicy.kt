package com.deadshot.ai

import androidx.compose.animation.core.Spring

/**
 * App-wide interaction tokens for DEADSHOT.
 *
 * Keep feedback short and restrained: touch response should confirm an action,
 * never delay it. Components should use these shared tokens instead of inventing
 * local animation values.
 */
internal object DeadshotInteractionPolicy {
    /** Subtle scale feedback while a control is physically pressed. */
    const val PRESS_SCALE = 0.965f
    const val PRESS_DAMPING = Spring.DampingRatioMediumBouncy
    const val PRESS_STIFFNESS = Spring.StiffnessMedium

    /** Shared timing guidance for future interaction components (milliseconds). */
    const val FEEDBACK_ENTER_MS = 120
    const val FEEDBACK_EXIT_MS = 160
    const val STATE_TRANSITION_MS = 180
    const val TOAST_ENTER_MS = 180
    const val TOAST_EXIT_MS = 140

    /** Avoid high-frequency decorative motion on the primary navigation surface. */
    const val IDLE_ORB_MIN_ROTATION_MS = 22_000
    const val IDLE_ORB_PULSE_MS = 2_100

    /** Shared accessibility and performance requirements. */
    const val MIN_TOUCH_TARGET_DP = 48
    const val DECORATIVE_ANIMATION_MUST_NOT_BLOCK_INPUT = true
    const val RESPECT_SYSTEM_ANIMATION_SCALE = true
    const val SUPPORT_REDUCED_MOTION = true
}
