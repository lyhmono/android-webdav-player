package com.example.webdavplayer.ui.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.webdavplayer.domain.model.ColorPalette
import com.example.webdavplayer.domain.model.ThemeMode
import com.example.webdavplayer.ui.theme.AppearanceViewModel
import com.example.webdavplayer.ui.theme.appearanceColorScheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppearanceSettings(viewModel: AppearanceViewModel) {
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val enabled = appearance != null && !isLoading && !isSaving

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Default.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("外观", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "明暗模式与配色独立选择，更改后自动保存并立即应用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            errorMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            when {
                isLoading -> Text("正在读取外观设置…", style = MaterialTheme.typography.bodySmall)
                appearance == null -> Text("外观设置未读取成功，暂不可修改。", style = MaterialTheme.typography.bodySmall)
                isSaving -> Text("正在保存外观设置…", style = MaterialTheme.typography.bodySmall)
            }
            if (isLoading || isSaving) LinearProgressIndicator(Modifier.fillMaxWidth())

            Text("明暗模式", style = MaterialTheme.typography.titleSmall)
            FlowRow(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = appearance?.themeMode == mode,
                        onClick = { viewModel.setThemeMode(mode) },
                        enabled = enabled,
                        label = { Text(when (mode) {
                            ThemeMode.SYSTEM -> "跟随系统"
                            ThemeMode.LIGHT -> "浅色"
                            ThemeMode.DARK -> "深色"
                        }) },
                    )
                }
            }
            Text("配色", style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ColorPalette.entries.forEach { palette ->
                    PaletteOption(
                        palette = palette,
                        selected = appearance?.colorPalette == palette,
                        enabled = enabled,
                        onSelect = { viewModel.setColorPalette(palette) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PaletteOption(palette: ColorPalette, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val light = appearanceColorScheme(palette, darkTheme = false)
    val dark = appearanceColorScheme(palette, darkTheme = true)
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(paletteLabel(palette), style = MaterialTheme.typography.titleSmall)
                if (palette == ColorPalette.DYNAMIC) {
                    Text(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "使用系统壁纸配色" else "当前设备使用森林绿（Android 12 起支持壁纸取色）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                // Stack samples vertically so large font sizes and narrow screens remain usable.
                PaletteSample("浅色", light)
                PaletteSample("深色", dark)
            }
        }
    }
}

@Composable
private fun PaletteSample(label: String, scheme: ColorScheme) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Row(
            Modifier.background(scheme.surface, CircleShape).border(1.dp, scheme.outlineVariant, CircleShape).padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(scheme.primary, scheme.secondary, scheme.tertiary).forEach { color ->
                Box(Modifier.size(18.dp).background(color, CircleShape))
            }
        }
    }
}

private fun paletteLabel(palette: ColorPalette): String = when (palette) {
    ColorPalette.DYNAMIC -> "动态莫奈"
    ColorPalette.FOREST -> "森林绿"
    ColorPalette.OCEAN -> "海洋蓝"
    ColorPalette.VIOLET -> "鸢尾紫"
    ColorPalette.ROSE -> "玫瑰粉"
    ColorPalette.AMBER -> "琥珀金"
}
