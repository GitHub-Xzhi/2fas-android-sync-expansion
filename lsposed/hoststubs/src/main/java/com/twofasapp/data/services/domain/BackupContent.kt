// 宿主类型桩（编译期）：CurrentSchema 为 const，syncx-core 的引用会被编译期内联，不产生运行时依赖。
package com.twofasapp.data.services.domain

class BackupContent {
    companion object {
        const val CurrentSchema = 4
    }
}
