package com.smalljelly.jellyrotation

import android.view.Surface

/**
 * 方向 / 执行方式 → 文案资源的映射。
 * 磁贴副标题和设置页都要用，放一处免得两边各写一份。
 */

/** Surface.ROTATION_* → 方向文案。 */
internal fun directionRes(rotation: Int): Int = when (rotation) {
    Surface.ROTATION_90 -> R.string.direction_landscape
    Surface.ROTATION_180 -> R.string.direction_reverse_portrait
    Surface.ROTATION_270 -> R.string.direction_reverse_landscape
    else -> R.string.direction_portrait
}

/** 执行方式 → 方案文案。 */
internal fun backendRes(appliedBy: RotationController.AppliedBy): Int = when (appliedBy) {
    RotationController.AppliedBy.ROOT -> R.string.backend_root
    RotationController.AppliedBy.ACCESSIBILITY -> R.string.backend_accessibility
}
