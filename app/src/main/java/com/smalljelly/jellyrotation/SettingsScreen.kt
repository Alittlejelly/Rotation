package com.smalljelly.jellyrotation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haooz.nexioui.basiccomponent.BasicComponent
import com.haooz.nexioui.card.Card
import com.haooz.nexioui.dropdown.DropdownEntry
import com.haooz.nexioui.dropdown.DropdownItem
import com.haooz.nexioui.dropdown.OptionDropdownMenu
import com.haooz.nexioui.scaffold.Scaffold
import com.haooz.nexioui.smalltitle.SmallTitle
import com.haooz.nexioui.switch.Switch
import com.haooz.nexioui.text.NexioText
import com.haooz.nexioui.theme.NexioTheme
import com.haooz.softglass.backdrop.backdrops.LayerBackdrop
import com.haooz.softglass.backdrop.backdrops.layerBackdrop
import com.haooz.softglass.backdrop.backdrops.rememberLayerBackdrop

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
    /** 当前安装的 versionName，显示在底部并用于比对。 */
    val currentVersion: String = "",
    /** 「检测更新」正在跑，按钮置灰。 */
    val checkingUpdate: Boolean = false,
    /** 上一次检测的结论，直接显示给用户；null = 还没查过。 */
    val updateText: String? = null,
    /** 检测到新版本时的 Release 页面；非空时按钮变成「打开下载页」。 */
    val updateUrl: String? = null,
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
    data object OpenNexioSchedule : SettingsAction
    data object CheckUpdate : SettingsAction
    data object OpenUpdatePage : SettingsAction
}

/**
 * 行尾状态文字的字号。
 *
 * 与 NexioUI 下拉触发区同号（`OptionDropdownMenu` 里写死的 14.2sp）——
 * 整列行尾文字必须一个号，否则「Root」会比旁边的「已授权 / 未开启」大一圈。
 */
private val EndActionFontSize = 14.2.sp

/**
 * 设置页，组件全部来自 NexioUI：
 * 折叠顶栏 [NexioTopBar]、[Card]、[BasicComponent]、[SmallTitle]、[Switch]、
 * 以及 [OptionDropdownMenu]（玻璃下拉）。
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
                                    fontSize = EndActionFontSize,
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
                                    fontSize = EndActionFontSize,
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
                                    fontSize = EndActionFontSize,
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
                        SettingRow(
                            title = stringResource(R.string.thanks_nexioschedule),
                            summary = stringResource(R.string.thanks_nexioschedule_summary),
                            onClick = { onAction(SettingsAction.OpenNexioSchedule) },
                        )
                        UpdateRow(state = state, onAction = onAction)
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

/**
 * 「其他」里的检测更新行：标题固定是「检测更新」，副标题随状态换。
 *
 * 平时副标题是当前版本，点一下请求 GitHub Releases；查到新版本后副标题变成
 * 「发现新版本 x（当前 y），点一下打开下载页」，再点直接落到 Release 页面。
 */
@Composable
private fun UpdateRow(state: SettingsState, onAction: (SettingsAction) -> Unit) {
    val hasUpdate = state.updateUrl != null
    val summary = when {
        state.checkingUpdate -> stringResource(R.string.check_update_running)
        state.updateText != null -> state.updateText
        state.currentVersion.isNotEmpty() ->
            stringResource(R.string.version_current, state.currentVersion)
        else -> stringResource(R.string.version_unknown)
    }

    SettingRow(
        title = stringResource(R.string.check_update),
        summary = summary,
        enabled = !state.checkingUpdate,
        onClick = {
            onAction(if (hasUpdate) SettingsAction.OpenUpdatePage else SettingsAction.CheckUpdate)
        },
    )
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
                    fontSize = EndActionFontSize,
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
 * 「执行方式」行：一行 [OptionDropdownMenu]，右侧是「当前值 + 上下箭头」的玻璃胶囊。
 *
 * 写法与 NexioSchedule 的 `OverlayDropdownMenu` 完全一致（NexioUI 0.1.5 已把它上游化）：
 * 触发区是 BasicComponent 的 endActions，面板由库测出的触发区尺寸原位长开，
 * 收起态文案由 `collapseContent` 在面板里画 —— 展开期间触发区整体置透明，
 * 两者不会同帧出现，所以没有重影；预见式返回的进度也由库直接接给面板，
 * 不再需要页面级的中转浮层。
 *
 * 次要文案（summary）保持清晰：展开时左侧那行不该跟着变。
 */
@Composable
private fun BackendDropdownRow(
    title: String,
    summary: String,
    options: List<String>,
    selectedIndex: Int,
    backdrop: LayerBackdrop,
    onSelect: (Int) -> Unit,
) {
    OptionDropdownMenu(
        entry = DropdownEntry(
            items = options.mapIndexed { index, label ->
                DropdownItem(
                    text = label,
                    selected = index == selectedIndex,
                    onClick = { onSelect(index) },
                )
            },
        ),
        title = title,
        summary = summary,
        // 与其它设置行同一套内边距，行高才对得上
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        // 面板是玻璃，条目再铺实色会在玻璃上切出小方块（同 NexioSchedule 的 liquidGlassDropdownColors）
        dropdownColors = menuDropdownColors(),
        collapseOnSelection = true,
        liquidGlassBackdrop = backdrop,
    )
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


