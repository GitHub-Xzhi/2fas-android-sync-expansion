// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
// 宿主进程父优先类加载会命中官方实现，桩体不会被真正执行。
package com.twofasapp.common.time

interface TimeProvider {
    fun systemCurrentTime(): Long
    fun systemElapsedTime(): Long
    fun realCurrentTime(): Long
}
