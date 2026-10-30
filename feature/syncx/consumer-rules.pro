# 保留 WebDAV/S3 配置序列化器，避免 R8 裁剪后无法读取加密配置。
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-keepclassmembers class com.twofasapp.feature.syncx.data.** {
    *** Companion;
}

-keepclasseswithmembers class com.twofasapp.feature.syncx.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
