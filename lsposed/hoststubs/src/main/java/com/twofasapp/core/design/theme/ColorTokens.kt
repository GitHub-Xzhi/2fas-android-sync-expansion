// 宿主类型桩（编译期）：官方 com.twofasapp.core.design.theme.ColorTokens / MdtTheme。
// 仅用于 OptionEntry 默认参数里的颜色引用；宿主进程命中官方实现。
package com.twofasapp.core.design.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class ColorTokens(
    val primary: Color = Color.Unspecified,
    val onSurface: Color = Color.Unspecified,
    val onSurfaceVariant: Color = Color.Unspecified,
)
