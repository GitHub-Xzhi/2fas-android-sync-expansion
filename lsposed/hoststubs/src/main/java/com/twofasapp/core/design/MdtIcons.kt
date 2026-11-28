// 宿主类型桩（编译期）：官方 com.twofasapp.core.design.MdtIcons。
// 属性都是 @Composable getter，宿主进程命中官方实现；只保留入口注入用到的三个图标。
package com.twofasapp.core.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.painter.Painter

@Immutable
@Stable
object MdtIcons {
    val CloudUpload: Painter @Composable get() = error("hoststubs: MdtIcons is compile-only")
    val Settings: Painter @Composable get() = error("hoststubs: MdtIcons is compile-only")
    val ExternalLink: Painter @Composable get() = error("hoststubs: MdtIcons is compile-only")
}
