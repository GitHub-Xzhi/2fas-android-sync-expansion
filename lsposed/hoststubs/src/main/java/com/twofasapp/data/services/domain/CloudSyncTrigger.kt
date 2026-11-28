// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
package com.twofasapp.data.services.domain

enum class CloudSyncTrigger {
    FirstConnect,
    ServicesChanged,
    GroupsChanged,
    AppStart,
    AppBackground,
    EnterPassword,
    SetPassword,
    RemovePassword,
}
