// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
package com.twofasapp.common.coroutines

import kotlinx.coroutines.CoroutineDispatcher

interface Dispatchers {
    val io: CoroutineDispatcher
}
