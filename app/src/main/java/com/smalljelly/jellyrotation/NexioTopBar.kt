package com.smalljelly.jellyrotation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.haooz.nexioui.progressiveblurtopbar.ProgressiveBlurTopBar
import com.haooz.nexioui.theme.NexioTheme
import com.haooz.nexioui.topappbar.CollapsibleTopAppBar
import com.haooz.nexioui.topappbar.CollapsibleTopAppBarDefaults
import com.haooz.nexioui.topappbar.SharedScrollBehavior
import com.haooz.nexioui.topappbar.rememberSharedScrollBehavior
import com.haooz.nexioui.topbarmaterial.LocalTopBarMaterial
import com.haooz.nexioui.topbarmaterial.TopBarMaterialState
import com.haooz.nexioui.topbarmaterial.rememberTopBarMaterialState
import com.haooz.softglass.backdrop.GlassBackdrop
import kotlin.math.roundToInt

/**
 * 大标题相对状态栏再收紧多少。
 *
 * 库里的大标题压在折叠标题行（52dp）下面，平板上这段留白显得太空。
 * 负值上移；顶栏高度与内容让位都由大标题实测高度推出来，会跟着一起变。
 * 想更紧 / 更松只改这一处（单位是 dp：× 屏幕密度才是物理像素）。
 */
private val LargeTitleTopOffset = (-20).dp

/**
 * 页面顶栏的共享状态：折叠进度、材质 alpha 和「内容顶部让位」都读它。
 *
 * 抄自 batterydata 的同名组件（去掉那边的材质档体系）。一页只能建一份 ——
 * 顶栏、模糊带、内容让位必须共用一个 [SharedScrollBehavior]，否则折叠量各算各的，
 * 内容会被推两次。
 */
@Stable
class NexioTopBarState internal constructor(
    val scrollBehavior: SharedScrollBehavior,
    val materialState: TopBarMaterialState,
) {
    /** 大标题块所需高度（px）：顶栏上报的实测高度减去折叠高度 */
    internal var largeTitleHeightPx by mutableFloatStateOf(0f)

    /**
     * 顶栏自己的实测高度（px），用来兜底。
     *
     * 小窗 / 分屏里库的 `scrollBehavior.currentHeightPx` 会一直是 0，
     * 让位 Spacer 就只剩「折叠行」那么高，大标题会压在内容上。
     */
    internal var measuredBarHeightPx by mutableFloatStateOf(0f)
}

/** 建一份页面顶栏状态（内部已包含滚动行为与材质状态）。 */@Composable
fun rememberNexioTopBarState(): NexioTopBarState {
    val behavior = rememberSharedScrollBehavior()
    val material = rememberTopBarMaterialState(behavior)
    return remember(behavior, material) { NexioTopBarState(behavior, material) }
}

/**
 * 在子项上方追加一段随顶栏折叠收起的让位，**布局阶段**读取折叠高度，不触发重组。
 *
 * 总量的语义是「状态栏 + 顶栏高」，与库的 `topBarContentTopPadding` 一致：
 * 大标题展开时列表紧贴栏底，收起时让位随之归零。
 *
 * ⚠ 两个高度来源的基准差一个状态栏，不能直接比大小：
 * - 库的 `currentHeightPx` 在 `windowInsetsPadding` **内侧**测量，是纯栏高；
 * - `measuredBarHeightPx` 是外层 `onGloballyPositioned` 量的，**含状态栏**。
 *
 * 早先直接 `maxOf` 两者，等于把状态栏加了两遍，大标题下面就凭空多出一条状态栏高的空白。
 *
 * ⚠ 也不能只用库的值：分屏 / 小窗里它可能只报「折叠态」高度甚至 0，
 * 那样大标题会压住列表。所以仍保留实测兜底，只是先减掉状态栏把它换算到同一基准。
 */
private fun Modifier.collapsingTopSpace(
    state: NexioTopBarState,
    statusBar: Dp,
): Modifier = layout { measurable, constraints ->
        val collapsedPx = CollapsibleTopAppBarDefaults.CollapsedHeight.roundToPx()
        val reportedPx = state.scrollBehavior.currentHeightPx
        // 实测值换成「纯栏高」再参与比较，两种来源才是同一把尺子
        val measuredPx = (state.measuredBarHeightPx - statusBar.toPx()).coerceAtLeast(0f)
        val barPx = maxOf(reportedPx, measuredPx)
        val extraPx = if (barPx > 0f) {
            (barPx.roundToInt() - collapsedPx).coerceAtLeast(0)
        } else {
            0
        }
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height + extraPx) {
            placeable.place(0, extraPx)
        }
    }

/**
 * 滚动内容里的首个「顶栏让位」Spacer。
 *
 * 必须放进**滚动内容里**，不能套在滚动容器外面：外层 padding 会把滚动视口裁到糊带之下，
 * 内容永远滚不进顶栏糊带，渐进模糊就糊不到东西。
 */
@Composable
fun NexioTopContentSpacer(state: NexioTopBarState, modifier: Modifier = Modifier) {
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Spacer(
        modifier
            .collapsingTopSpace(state, statusBar)
            .height(statusBar + CollapsibleTopAppBarDefaults.CollapsedHeight),
    )
}

/**
 * 顶栏：库的 [CollapsibleTopAppBar]（大标题折叠 + 材质）垫在 [ProgressiveBlurTopBar]
 * 的渐进模糊带上，两者共享同一个 [NexioTopBarState]。
 *
 * 糊带只盖「状态栏 + 折叠行」：大标题在带下方保持清晰，内容上滚进带里才被渐进糊掉。
 */
@Composable
fun NexioTopBar(
    state: NexioTopBarState,
    title: String,
    largeTitle: String?,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    navigation: (@Composable (backdropAlpha: Float, shadowAlpha: Float) -> Unit)? = null,
    actions: (@Composable (backdropAlpha: Float, shadowAlpha: Float) -> Unit)? = null,
) {
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bandHeight = statusBar + CollapsibleTopAppBarDefaults.CollapsedHeight
    val actionRow: (@Composable (Float, Float) -> Unit)? = actions?.let { content ->
        { a, b ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                content(a, b)
            }
        }
    }

    Box(modifier.fillMaxWidth().zIndex(10f)) {
        CompositionLocalProvider(LocalTopBarMaterial provides state.materialState) {
            ProgressiveBlurTopBar(
                backdrop = backdrop,
                modifier = Modifier.fillMaxWidth(),
                height = bandHeight,
                tintIntensity = 0.2f,
                blurAlpha = 1f,
                useGradientMask = false,
            ) {
                CollapsibleTopAppBar(
                    title = title,
                    largeTitle = largeTitle ?: title,
                    showLargeTitle = largeTitle != null,
                    materialState = state.materialState,
                    scrollBehavior = state.scrollBehavior,
                    // 大标题再往上收一点：库默认在状态栏下留整整一行（52dp）给折叠标题行，
                    // 平板上这段空得明显。顶栏高度与内容让位会跟着一起变，不用另外补。
                    largeTitleTopOffset = LargeTitleTopOffset,
                    titleColor = NexioTheme.colorScheme.onSurface,
                    // 小窗 / 分屏里库不上报高度，这里自己量一份给让位 Spacer 兜底
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned {
                            state.measuredBarHeightPx = it.size.height.toFloat()
                        },
                    contentPadding = { reported ->
                        val px = reported.value - CollapsibleTopAppBarDefaults.CollapsedHeight.value
                        if (px > state.largeTitleHeightPx) state.largeTitleHeightPx = px
                    },
                    startAction = navigation,
                    endAction = actionRow,
                )
            }
        }
    }
}
