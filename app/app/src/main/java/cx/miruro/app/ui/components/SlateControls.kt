package cx.miruro.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.LocalSlateDark
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateStrokes
import cx.miruro.app.ui.SlateTypography

/** 40×40 transparent app-bar trigger with a 20dp icon. */
@Composable
fun SlateIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    enabled: Boolean = true
) {
    val colors = LocalSlateColors.current
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint ?: colors.text,
            modifier = Modifier.size(20.dp)
        )
    }
}

/** Full-width 46dp pill; dark theme gets a light button, light theme a dark teal button. */
@Composable
fun SlatePillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val colors = LocalSlateColors.current
    val shape = RoundedCornerShape(23.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(shape)
            .background(
                if (enabled) colors.primaryButtonBg else colors.primaryButtonBg.copy(alpha = 0.45f)
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.primaryButtonText,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = label,
            style = SlateTypography.PillButtonLabel,
            color = colors.primaryButtonText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 46dp round action with an optional selected state. */
@Composable
fun SlateCircleButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true
) {
    val colors = LocalSlateColors.current
    val shape = RoundedCornerShape(23.dp)
    Box(
        modifier = modifier
            .size(46.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surface)
            .border(
                SlateStrokes.Default,
                if (selected) colors.accentSoft else colors.line,
                shape
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) colors.accent else colors.text2,
            modifier = Modifier.size(18.dp)
        )
    }
}

/** 34dp chip: used for season chips and other 12.5sp choices. */
@Composable
fun SlateChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalSlateColors.current
    val shape = RoundedCornerShape(SlateRadii.SeasonChip)
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surface)
            .then(
                if (selected) {
                    Modifier
                } else {
                    Modifier.border(SlateStrokes.Default, colors.line, shape)
                }
            )
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = if (selected) SlateTypography.ChipActive else SlateTypography.ChipInactive,
            color = if (selected) colors.accentText else colors.text2,
            maxLines = 1
        )
    }
}

/** Genre/filter chip whose height and weight follow the active theme. */
@Composable
fun SlateFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalSlateColors.current
    val dark = LocalSlateDark.current
    val shape =
        RoundedCornerShape(
            if (dark) SlateRadii.FilterChipDark else SlateRadii.FilterChipLight
        )
    val style =
        when {
            selected -> SlateTypography.FilterChipActive
            dark -> SlateTypography.FilterChipInactive
            else -> SlateTypography.FilterChipInactiveLight
        }
    Box(
        modifier = modifier
            .height(if (dark) 30.dp else 32.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surface)
            .then(
                if (selected) {
                    Modifier
                } else {
                    Modifier.border(SlateStrokes.Default, colors.line, shape)
                }
            )
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = style,
            color = if (selected) colors.accentText else colors.text2,
            maxLines = 1
        )
    }
}

/** Rounded 10dp icon square: 32dp for section heads, 36dp for sheet rows. */
@Composable
fun SlateIconTile(
    icon: ImageVector,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    selected: Boolean = false,
    iconTint: Color? = null
) {
    val colors = LocalSlateColors.current
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(SlateRadii.IconTile))
            .background(if (selected) colors.accentSoft else colors.surface2),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint ?: colors.accent,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}

/** Surface card with a hairline border; radius defaults to 18dp. */
@Composable
fun SlateCard(
    modifier: Modifier = Modifier,
    radius: Dp = SlateRadii.SettingsCard,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalSlateColors.current
    val shape = RoundedCornerShape(radius)
    val click = onClick
    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.surface)
            .border(SlateStrokes.Default, colors.line, shape)
            .then(
                if (click != null) {
                    Modifier.clickable(role = Role.Button, onClick = click)
                } else {
                    Modifier
                }
            ),
        content = content
    )
}

/** 42dp search field with a focus border that follows the theme's stroke weight. */
@Composable
fun SlateSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search",
    leadingIcon: ImageVector = SlateIcons.Search,
    focusRequester: FocusRequester? = null,
    onSearch: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalSlateColors.current
    val dark = LocalSlateDark.current
    val shape = RoundedCornerShape(SlateRadii.SearchField)
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val borderColor = if (focused) colors.accent else colors.line
    val borderWidth =
        if (focused && !dark) SlateStrokes.FocusBorder else SlateStrokes.Default

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(shape)
            .background(colors.surface)
            .border(borderWidth, borderColor, shape)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = leadingIcon,
            contentDescription = null,
            tint = colors.text2,
            modifier = Modifier.size(16.dp)
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier =
                if (focusRequester != null) {
                    Modifier.weight(1f).focusRequester(focusRequester)
                } else {
                    Modifier.weight(1f)
                },
            singleLine = true,
            textStyle = SlateTypography.SearchField.copy(color = colors.text),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
            interactionSource = interactionSource,
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = SlateTypography.SearchField,
                            color = colors.text2,
                            maxLines = 1
                        )
                    }
                    innerTextField()
                }
            }
        )
        if (trailing != null) {
            trailing()
        }
    }
}

/** Section header: accent icon and 15sp title. */
@Composable
fun SlateSectionHead(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    emphasized: Boolean = false
) {
    val colors = LocalSlateColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(15.dp)
            )
        }
        Text(
            text = title,
            style =
                if (emphasized) {
                    SlateTypography.SectionHeadLibrary
                } else {
                    SlateTypography.SectionHead
                },
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** Equal-width segmented selector for any number of options. */
@Composable
fun <T> SlateSegmentedControl(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: (T) -> String = { it.toString() }
) {
    val colors = LocalSlateColors.current
    val dark = LocalSlateDark.current
    val outerShape = RoundedCornerShape(SlateRadii.Segmented)
    val segmentShape = RoundedCornerShape(SlateRadii.Segment)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(outerShape)
            .background(if (dark) colors.bg else colors.surface2)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(segmentShape)
                    .then(
                        if (isSelected) {
                            Modifier.background(colors.primaryButtonBg)
                        } else {
                            Modifier
                        }
                    )
                    .selectable(
                        selected = isSelected,
                        role = Role.Tab,
                        onClick = { onSelect(option) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label(option),
                    style =
                        if (isSelected) {
                            SlateTypography.SegmentedActive
                        } else {
                            SlateTypography.SegmentedInactive
                        },
                    color = if (isSelected) colors.primaryButtonText else colors.text2,
                    maxLines = 1
                )
            }
        }
    }
}

/** 40×24 switch with a 16dp white thumb. */
@Composable
fun SlateSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalSlateColors.current
    Box(
        modifier = modifier
            .size(width = 40.dp, height = 24.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (checked) colors.switchTrack else colors.surface2)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(horizontal = 4.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(RoundedCornerShape(SlateRadii.ToggleKnob))
                .background(colors.switchThumb)
        )
    }
}

/** Thin 3dp progress track with an accent fill. */
@Composable
fun SlateProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    trackColor: Color? = null,
    fillColor: Color? = null
) {
    val colors = LocalSlateColors.current
    val shape = RoundedCornerShape(SlateRadii.Dot)
    val fraction = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .height(3.dp)
            .clip(shape)
            .background(trackColor ?: colors.track)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .clip(shape)
                .background(fillColor ?: colors.accent)
        )
    }
}
