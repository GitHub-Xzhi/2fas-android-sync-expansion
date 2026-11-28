// 宿主类型桩（编译期）：官方 OptionEntryKt.OptionEntry 的组合函数 JVM 形态。
// 注入入口复用官方 OptionEntry 渲染，16 个参数必须逐参对齐。
package com.twofasapp.core.design.feature.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.twofasapp.core.design.MdtIcons
import com.twofasapp.core.design.MdtTheme

val OptionEntryPaddingHorizontal = 16.dp
val OptionEntryPadding = PaddingValues(
    start = OptionEntryPaddingHorizontal,
    top = 14.dp,
    end = OptionEntryPaddingHorizontal,
    bottom = 14.dp,
)

@Composable
fun OptionEntry(
    title: String?,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = OptionEntryPadding,
    subtitle: String? = null,
    subtitleAnnotated: AnnotatedString? = null,
    value: String? = null,
    icon: Painter? = null,
    externalIcon: Painter = MdtIcons.ExternalLink,
    image: Painter? = null,
    iconTint: Color? = null,
    titleColor: Color = MdtTheme.color.onSurface,
    subtitleColor: Color = MdtTheme.color.onSurfaceVariant,
    external: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
) {
    error("hoststubs: OptionEntry is compile-only")
}
