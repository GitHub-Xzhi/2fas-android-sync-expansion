// 宿主类型桩（编译期）：官方 com.twofasapp.core.design.MdtTheme。
// 仅用于 OptionEntry 默认参数里的颜色引用；宿主进程命中官方实现。
package com.twofasapp.core.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import com.twofasapp.core.design.theme.ColorTokens

object MdtTheme {
    val color: ColorTokens
        @Composable
        @ReadOnlyComposable
        get() = error("hoststubs: MdtTheme is compile-only")
}
