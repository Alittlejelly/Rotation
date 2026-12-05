package com.smalljelly.jellyrotation

import androidx.compose.foundation.layout.navigationBars
import android.os.Build
import com.haooz.softglass.backdrop.backdrops.LayerBackdrop
import com.haooz.softglass.backdrop.backdrops.layerBackdrop
import com.haooz.softglass.backdrop.backdrops.rememberLayerBackdrop
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haooz.nexioui.basiccomponent.BasicComponent
import com.haooz.nexioui.card.Card
import com.haooz.nexioui.dropdown.DropdownEntry
import com.haooz.nexioui.dropdown.DropdownItem
import com.haooz.nexioui.dropdown.DropdownMaskMode
import com.haooz.nexioui.dropdown.DropdownPanelDragSelectState
import com.haooz.nexioui.dropdown.OverlayDropdownPopup
import com.haooz.nexioui.icon.NexioIcons
import com.haooz.nexioui.icon.basic.ArrowUpDown
import com.haooz.nexioui.scaffold.Scaffold
import com.haooz.nexioui.smalltitle.SmallTitle
import com.haooz.nexioui.switch.Switch
import com.haooz.nexioui.text.NexioText
import com.haooz.nexioui.theme.NexioTheme
import com.haooz.nexioui.topappbar.CollapsibleTopAppBar

/** 设置页要显示的全部状态。由 MainActivity 在 onResume 与每次操作后重算。 */
data class SettingsState(
    val force: RotationController.ForceState =
        RotationController.ForceState(enabled = false, appliedBy = null, systemLockedRotation = null),
    val backend: RotationController.Backend = RotationController.Backend.AUTO,
    val accessibilityEnabled: Boolean = false,
    val rootState: RootShell.State = RootShell.State.UNKNOWN,
    val rootProbing: Boolean = false,
    val batteryWhitelisted: Boolean = false,
    val iconHidden: Boolean = false,
    val message: String? = null,
)

/** 设置页能触发的动作。 */
sealed interface SettingsAction {
    data class ToggleForce(val enabled: Boolean) : SettingsAction
    data class SelectBackend(val backend: RotationController.Backend) : SettingsAction
    data object CheckRoot : SettingsAction
    data object ResetAll : SettingsAction
    data object OpenAccessibility : SettingsAction
    data object AllowBackground : SettingsAction
    data object AddTile : SettingsAction
    data object HideIcon : SettingsAction
    data object OpenCredit : SettingsAction
}

/**
 * 设置页，组件全部来自 NexioUI：
 * 折叠顶栏 [CollapsibleTopAppBar]、[Card]、[BasicComponent]、[SmallTitle]、[Switch]。
 */
@Composable
fun SettingsScreen(state: SettingsState, onAction: (SettingsAction) -> Unit) {
    val topBarState = rememberNexioTopBarState()
    val backdrop = rememberLayerBackdrop()
    val colors = NexioTheme.colorScheme

    Scaffold(
        containerColor = colors.background,
        // 顶栏盖在内容上（渐进模糊需要内容从屏幕顶端铺到底）
        contentWindowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
        topBar = {
            NexioTopBar(
                state = topBarState,
                title = stringResource(R.string.app_name),
                largeTitle = stringResource(R.string.app_name),
                backdrop = backdrop,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 采样层必须包住页底色，否则顶栏玻璃只剩一块灰板
                .layerBackdrop(backdrop)
                .background(colors.background)
                .nestedScroll(topBarState.scrollBehavior.nestedScrollConnection)
                .verticalScroll(rememberScrollState()),
        ) {
            // 顶栏让位放在滚动内容里，内容才能滚进糊带
            NexioTopContentSpacer(topBarState)
            Column(Modifier.padding(horizontal = 12.dp)) {
                    Spacer(Modifier.height(12.dp))
                    OverviewCard(state = state)

                    state.message?.let { message ->
                        NexioText(
                            text = message,
                            color = colors.primary,
                            style = NexioTheme.textStyles.footnote1,
                            // 横向 16dp = 次标题 / 卡片内文字的缩进，跟下面的分组对齐
                            modifier = Modifier.padding(
                                start = 16.dp,
                                end = 16.dp,
                                top = 12.dp,
                            ),
                        )
                    }

                    // ---- 总开关 ----
                    SectionHeader(stringResource(R.string.section_force))
                    Card {
                        SettingRow(
                            title = stringResource(R.string.force_title),
                            summary = stringResource(R.string.force_summary),
                            endActions = {
                                Switch(
                                    checked = state.force.enabled,
                                    onCheckedChange = { onAction(SettingsAction.ToggleForce(it)) },
                                )
                            },
                            onClick = { onAction(SettingsAction.ToggleForce(!state.force.enabled)) },
                        )
                    }

                    // ---- 执行方式 ----
                    // 三项收进一个玻璃下拉：右侧胶囊是锚点，面板从它长大并采样下面整页。
                    SectionHeader(stringResource(R.string.section_backend))
                    Card {
                        BackendDropdownRow(
                            title = stringResource(R.string.backend_current),
                            summary = stringResource(backendSummaryRes(state.backend)),
                            value = stringResource(backendLabelRes(state.backend)),
                            options = BACKENDS.map { stringResource(backendLabelRes(it)) },
                            selectedIndex = BACKENDS.indexOf(state.backend),
                            backdrop = backdrop,
                            onSelect = { index ->
                                onAction(SettingsAction.SelectBackend(BACKENDS[index]))
                            },
                        )
                    }

                    // ---- 准备 ----
                    SectionHeader(stringResource(R.string.section_setup))
                    Card {
                        SettingRow(
                            title = stringResource(R.string.root_title),
                            summary = stringResource(R.string.root_summary),
                            endActions = {
                                NexioText(
                                    text = stringResource(rootLabelRes(state)),
                                    fontSize = 13.sp,
                                    color = if (state.rootState == RootShell.State.AVAILABLE) {
                                        colors.primary
                                    } else {
                                        colors.onSurfaceVariantSummary
                                    },
                                )
                            },
                            onClick = { onAction(SettingsAction.CheckRoot) },
                        )
                        SettingRow(
                            title = stringResource(R.string.accessibility_title),
                            summary = stringResource(R.string.accessibility_summary),
                            endActions = {
                                NexioText(
                                    text = boolLabel(
                                        state.accessibilityEnabled,
                                        R.string.accessibility_on,
                                        R.string.accessibility_off,
                                    ),
                                    fontSize = 13.sp,
                                    color = boolColor(state.accessibilityEnabled),
                                )
                            },
                            onClick = { onAction(SettingsAction.OpenAccessibility) },
                        )
                        SettingRow(
                            title = stringResource(R.string.battery_title),
                            summary = stringResource(R.string.battery_summary),
                            endActions = {
                                NexioText(
                                    text = boolLabel(
                                        state.batteryWhitelisted,
                                        R.string.battery_on,
                                        R.string.battery_off,
                                    ),
                                    fontSize = 13.sp,
                                    color = boolColor(state.batteryWhitelisted),
                                )
                            },
                            onClick = { onAction(SettingsAction.AllowBackground) },
                        )
                    }

                    // ---- 磁贴 ----
                    SectionHeader(stringResource(R.string.section_tile))
                    Card {
                        SettingRow(
                            title = stringResource(R.string.add_tile),
                            summary = stringResource(R.string.tile_summary),
                            onClick = { onAction(SettingsAction.AddTile) },
                        )
                    }

                    // ---- 其他 ----
                    SectionHeader(stringResource(R.string.section_other))
                    Card {
                        SettingRow(
                            title = stringResource(
                                if (state.iconHidden) R.string.icon_hidden else R.string.hide_icon,
                            ),
                            summary = stringResource(R.string.hide_icon_summary),
                            enabled = !state.iconHidden,
                            onClick = { onAction(SettingsAction.HideIcon) },
                        )
                        SettingRow(
                            title = stringResource(R.string.reset_title),
                            summary = stringResource(R.string.reset_summary),
                            onClick = { onAction(SettingsAction.ResetAll) },
                        )
                        SettingRow(
                            title = stringResource(R.string.credit_title),
                            summary = stringResource(R.string.credit_project),
                            onClick = { onAction(SettingsAction.OpenCredit) },
                        )
                    }


                Spacer(
                    Modifier.height(
                        32.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                    ),
                )
            }
        }
    }
}

/** 顶部「应用 + 当前状态」概览卡。 */
@Composable
private fun OverviewCard(state: SettingsState) {
    val colors = NexioTheme.colorScheme
    Card {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            androidx.compose.foundation.layout.Row(
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Column(androidx.compose.ui.Modifier.weight(1f)) {
                    // 字号全部走主题的 textStyles，跟下面 BasicComponent 的行完全一致
                    NexioText(
                        text = stringResource(R.string.app_name),
                        color = colors.onSurfaceContainer,
                        style = NexioTheme.textStyles.headline1.copy(fontWeight = FontWeight.Medium),
                    )
                    Spacer(Modifier.height(2.dp))
                    NexioText(
                        text = overviewSummary(state),
                        color = colors.onSurfaceVariantSummary,
                        style = NexioTheme.textStyles.body2,
                    )
                }
                NexioText(
                    text = stringResource(
                        if (state.force.enabled) R.string.state_ready else R.string.state_not_ready,
                    ),
                    fontSize = 13.sp,
                    color = if (state.force.enabled) colors.primary else colors.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun overviewSummary(state: SettingsState): String {
    val force = state.force
    if (!force.enabled) return stringResource(R.string.overview_off)
    val locked = force.systemLockedRotation ?: return stringResource(R.string.overview_on_sensor)
    val appliedBy = force.appliedBy ?: return stringResource(R.string.overview_no_backend)
    return stringResource(
        R.string.overview_on_forced,
        stringResource(directionRes(locked)),
        stringResource(backendRes(appliedBy)),
    )
}

/** 分组标题：左对齐到卡片正文（外层 12dp + 行内 16dp）。 */
@Composable
private fun SectionHeader(text: String) {
    Spacer(Modifier.height(16.dp))
    SmallTitle(
        text = text,
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** 设置项：统一行高。 */
@Composable
private fun SettingRow(
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    endActions: (@Composable RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    BasicComponent(
        title = title,
        summary = summary,
        enabled = enabled,
        endActions = endActions,
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        onClick = onClick,
    )
}

/**
 * 「执行方式」行：右侧胶囊（anchor）是下拉锚点，面板从胶囊里长开。
 *
 * 形态照 batterydata 的 `AppearanceSettingsScreen`：
 * 锚点用 `graphicsLayer` 随进度淡出 + 模糊 + 轻微缩小，`collapseSize` 传实测尺寸、
 * `collapseContent` 放同样内容、`anchorOffsetX/Y = 0`，面板收起时缩回的正好是这颗胶囊。
 * 唯一差别是进度来源 —— batterydata 用库上报的 `onFractionProgress`，
 * 但 0.1.1 不下发这个回调，所以这里用同一条 200ms 曲线自己驱动。
 *
 * 次要文案刻意不加模糊：展开时左侧那行应该保持清晰。
 */
@Composable
private fun BackendDropdownRow(
    title: String,
    summary: String,
    value: String,
    options: List<String>,
    selectedIndex: Int,
    backdrop: LayerBackdrop,
    onSelect: (Int) -> Unit,
) {
    val colors = NexioTheme.colorScheme
    var showMenu by remember { mutableStateOf(false) }
    var anchorSize by remember { mutableStateOf(IntSize.Zero) }
    // 面板自己的展开进度（库上报，开合两个方向都有）+ 是否已经完全收起
    var fraction by remember { mutableFloatStateOf(0f) }
    var dismissed by remember { mutableStateOf(true) }
    LaunchedEffect(showMenu) { if (showMenu) dismissed = false }

    // 锚点胶囊：和面板共用一份进度（库里 snapshotFlow 上报的 fraction），所以开合都对得上。
    // 展开：前 18% 内淡出 + 模糊 → 由面板接手；
    // 收起：整个回收过程 a 保持 0（胶囊不露面），直到 onDismissFinished 面板正好落在胶囊上，
    //       这一刻 dismissed 翻成 true、a 回到 1，交接点完全重合 —— 这就是“连贯”。
    val fade = Modifier.graphicsLayer {
        val a = if (dismissed) {
            1f
        } else if (showMenu) {
            (1f - fraction / 0.18f).coerceIn(0f, 1f)
        } else {
            0f
        }
        alpha = a
        val s = 0.95f + 0.05f * a
        scaleX = s
        scaleY = s
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val r = (1f - a) * 3f * density
            renderEffect = if (r > 0.1f) BlurEffect(r, r, TileMode.Clamp) else null
        }
    }

    /** 胶囊内容：锚点本身（也是面板收起态要缩回去的那颗）。 */
    @Composable
    fun anchorContent() {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NexioText(
                text = value,
                fontSize = 14.sp,
                color = colors.onSurfaceVariantSummary,
            )
            Spacer(Modifier.width(6.dp))
            // 上下双箭头 = 这是下拉选择，不是跳转（库自带图标，和 batterydata 一致）
            Icon(
                imageVector = NexioIcons.Basic.ArrowUpDown,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = colors.onSurfaceVariantSummary,
            )
        }
    }

    BasicComponent(
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        endActions = {
            Box {
                Box(
                    modifier = Modifier
                        .onGloballyPositioned { anchorSize = it.size }
                        .then(fade),
                ) {
                    anchorContent()
                }
                OverlayDropdownPopup(
                    entry = remember(selectedIndex, options) {
                        DropdownEntry(
                            items = options.mapIndexed { index, label ->
                                DropdownItem(
                                    text = label,
                                    selected = index == selectedIndex,
                                    onClick = { onSelect(index) },
                                )
                            },
                        )
                    },
                    show = showMenu,
                    onDismiss = { showMenu = false },
                    onDismissFinished = {
                        dismissed = true
                        fraction = 0f
                    },
                    onFractionProgress = { fraction = it },
                    // 按住面板上下滑就连续切换，松手才落定（跟手滑选）
                    dragSelectState = remember {
                        DropdownPanelDragSelectState(maskMode = DropdownMaskMode.Sliding)
                    },
                    maxHeight = null,
                    dropdownColors = menuDropdownColors(),
                    renderInRootScaffold = true,
                    liquidGlassBackdrop = backdrop,
                    // 收起态玻璃矩形 = 胶囊实测尺寸，交接时看不出位移
                    collapseSize = anchorSize.takeIf { it.width > 0 && it.height > 0 },
                    // 收起态里放同样内容（源码版库才有 anchorOffsetX/Y，能把它和胶囊对齐到 0）
                    collapseContent = { anchorContent() },
                    anchorOffsetX = 0.dp,
                    anchorOffsetY = 0.dp,
                )
            }
        },
        onClick = { showMenu = true },
    ) {
        NexioText(
            text = title,
            color = colors.onSurfaceContainer,
            style = NexioTheme.textStyles.headline1.copy(fontWeight = FontWeight.Medium),
        )
        NexioText(
            text = summary,
            color = colors.onSurfaceVariantSummary,
            style = NexioTheme.textStyles.body2,
        )
    }
}

@Composable
private fun boolLabel(value: Boolean, whenTrue: Int, whenFalse: Int): String =
    stringResource(if (value) whenTrue else whenFalse)

@Composable
private fun boolColor(value: Boolean) =
    if (value) NexioTheme.colorScheme.primary else NexioTheme.colorScheme.onSurfaceVariantSummary

/** 执行方式的候选顺序。 */
private val BACKENDS = listOf(
    RotationController.Backend.AUTO,
    RotationController.Backend.ROOT,
    RotationController.Backend.ACCESSIBILITY,
)

private fun backendLabelRes(backend: RotationController.Backend): Int = when (backend) {
    RotationController.Backend.AUTO -> R.string.backend_auto
    RotationController.Backend.ACCESSIBILITY -> R.string.backend_accessibility
    RotationController.Backend.ROOT -> R.string.backend_root
}

private fun backendSummaryRes(backend: RotationController.Backend): Int = when (backend) {
    RotationController.Backend.AUTO -> R.string.backend_auto_summary
    RotationController.Backend.ACCESSIBILITY -> R.string.backend_accessibility_summary
    RotationController.Backend.ROOT -> R.string.backend_root_summary
}

private fun rootLabelRes(state: SettingsState): Int = if (state.rootProbing) {
    R.string.root_checking
} else {
    when (state.rootState) {
        RootShell.State.AVAILABLE -> R.string.root_on
        RootShell.State.DENIED -> R.string.root_denied
        RootShell.State.NO_SU -> R.string.root_no_su
        RootShell.State.TIMEOUT -> R.string.root_timeout
        RootShell.State.UNKNOWN -> R.string.root_off
    }
}


