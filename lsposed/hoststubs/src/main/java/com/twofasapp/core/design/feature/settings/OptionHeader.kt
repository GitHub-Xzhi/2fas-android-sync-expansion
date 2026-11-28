// 宿主类型桩（编译期）：官方 OptionHeaderKt.OptionHeader(String, Modifier, PaddingValues) 的组合函数 JVM 形态。
// 备份页入口注入就 Hook 这个函数；签名与默认参数必须和官方一致。
package com.twofasapp.core.design.feature.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

val OptionHeaderContentPadding = PaddingValues(
    start = 16.dp,
    top = 28.dp,
    end = 16.dp,
    bottom = 8.dp,
)

val OptionHeaderContentPaddingFirst = PaddingValues(
    start = 16.dp,
    top = 12.dp,
    end = 16.dp,
    bottom = 8.dp,
)

@Composable
fun OptionHeader(
    text: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = OptionHeaderContentPadding,
) {
    error("hoststubs: OptionHeader is compile-only")
}
