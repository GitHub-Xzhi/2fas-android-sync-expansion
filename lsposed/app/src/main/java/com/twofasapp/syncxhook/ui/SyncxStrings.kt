package com.twofasapp.syncxhook.ui

import com.twofasapp.syncxhook.R
import java.util.Locale

// 宿主进程内的注入界面不能跨包读取模块资源：
// Android 11+ 的包可见性会直接拒绝 createPackageContext("com.twofasapp.syncxhook")，
// 因此宿主内一律使用这里内置的文案表，按系统语言选择中/英文。
internal object SyncxStrings {

    private val chinese: Boolean = Locale.getDefault().language.startsWith("zh")

    fun resolve(id: Int): String = when (id) {
        R.string.app_name -> "2FAS SyncX Hook"

        R.string.syncx_entry_header -> text("其他同步方式", "Other sync methods")
        R.string.syncx_entry_webdav_title -> text("WebDAV 同步", "WebDAV Sync")
        R.string.syncx_entry_s3_title -> text("S3 同步", "S3 Sync")
        R.string.syncx_backup_entry_subtitle -> text(
            "将加密备份同步到你自己的存储",
            "Sync the encrypted backup to your own storage",
        )
        R.string.syncx_settings_title -> text("同步设置", "Sync settings")

        R.string.hook_note -> text(
            "LSPosed 模块已安装。请在 LSPosed 管理器中勾选本模块，随后在官方 2FAS 的备份页即可看到扩展同步入口。",
            "The LSPosed module is installed. Enable it in LSPosed Manager, then the extended sync entries appear on the official 2FAS backup screen.",
        )
        R.string.hook_provider_webdav -> text("WebDAV 同步", "WebDAV Sync")
        R.string.hook_provider_s3 -> text("S3 同步", "S3 Sync")
        R.string.hook_provider_webdav_desc -> text(
            "Nextcloud、群晖、Alist 或任何标准 WebDAV 服务",
            "Nextcloud, Synology, Alist or any standard WebDAV server",
        )
        R.string.hook_provider_s3_desc -> text(
            "AWS S3、MinIO、Cloudflare R2 或任何兼容 S3 的存储",
            "AWS S3, MinIO, Cloudflare R2 or any S3-compatible storage",
        )

        R.string.syncx_back -> text("返回", "Back")
        R.string.syncx_enable -> text("启用同步", "Enable sync")
        R.string.syncx_status -> text("状态", "Status")
        R.string.syncx_status_enabled -> text("已启用", "Enabled")
        R.string.syncx_status_disabled -> text("未启用", "Disabled")
        R.string.syncx_status_active -> text("生效中", "Active")
        R.string.syncx_last_sync -> text("最后同步", "Last sync")
        R.string.syncx_never -> text("从未", "Never")
        R.string.syncx_test_connection -> text("测试连接", "Test connection")
        R.string.syncx_save -> text("保存", "Save")
        R.string.syncx_save_failed -> text("保存失败", "Save failed")
        R.string.syncx_testing -> text("测试中…", "Testing…")
        R.string.syncx_test_success -> text("连接测试成功", "Connection test succeeded")
        R.string.syncx_test_failed -> text("连接测试失败", "Connection test failed")

        R.string.syncx_field_server_url -> text("服务器地址", "Server URL")
        R.string.syncx_field_username -> text("用户名", "Username")
        R.string.syncx_field_password -> text("密码", "Password")
        R.string.syncx_field_directory -> text("目录", "Directory")
        R.string.syncx_field_use_https -> text("使用 HTTPS", "Use HTTPS")
        R.string.syncx_field_endpoint -> "Endpoint"
        R.string.syncx_field_region -> "Region"
        R.string.syncx_field_bucket -> "Bucket"
        R.string.syncx_field_prefix -> text("前缀", "Prefix")
        R.string.syncx_field_access_key -> "Access Key"
        R.string.syncx_field_secret_key -> "Secret Key"
        R.string.syncx_field_session_token -> text("Session Token（可选）", "Session Token (optional)")
        R.string.syncx_field_path_style -> "Path style"

        R.string.syncx_enable_confirm_title -> text("启用扩展同步", "Enable extended sync")
        R.string.syncx_enable_confirm_msg -> text("云端账号将显示为：\n%s", "The cloud account will be set to:\n%s")
        R.string.syncx_disable_confirm_title -> text("停用同步", "Disable sync")
        R.string.syncx_disable_confirm_msg -> text("停用后不会删除云端文件。", "Cloud files will not be deleted.")
        R.string.syncx_confirm -> text("确认", "Confirm")
        R.string.syncx_cancel -> text("取消", "Cancel")

        R.string.syncx_account -> text("同步账号", "Sync account")
        R.string.syncx_not_configured -> text("未配置", "Not configured")
        R.string.syncx_sync_now -> text("立即同步", "Sync now")
        R.string.syncx_cmd_sent -> text("命令已发送", "Command sent")
        R.string.syncx_sync_status_label -> text("同步状态", "Sync status")
        R.string.syncx_sync_status_syncing -> text("同步中", "Syncing")
        R.string.syncx_sync_status_synced -> text("已同步", "Synced")
        R.string.syncx_sync_status_error -> text("同步出错", "Sync error")
        R.string.syncx_sync_status_default -> text("空闲", "Idle")
        R.string.syncx_encrypted -> text("已加密", "Encrypted")
        R.string.syncx_plain -> text("未加密", "Not encrypted")
        R.string.syncx_password_title -> text("备份密码", "Backup password")
        R.string.syncx_password_hint -> text("备份未加密时留空", "Leave empty if the backup is not encrypted")
        R.string.syncx_wipe -> text("删除云端备份", "Delete cloud backup")
        R.string.syncx_wipe_confirm_title -> text("删除扩展同步的云端备份", "Delete extended cloud backup")
        R.string.syncx_wipe_confirm_msg -> text(
            "删除 WebDAV/S3 云端备份？此操作不会影响 Google Drive。",
            "Delete WebDAV/S3 cloud backups? Google Drive is not affected.",
        )
        R.string.syncx_wipe_done -> text("已删除", "Deleted")

        R.string.syncx_err_webdav_url -> text("服务器地址无效", "Invalid server URL")
        R.string.syncx_err_webdav_http -> text("启用 HTTPS 时不能使用 http:// 地址", "http:// address is not allowed when HTTPS is on")
        R.string.syncx_err_s3_endpoint -> text("Endpoint 无效", "Invalid endpoint")
        R.string.syncx_err_s3_http -> text("启用 HTTPS 时不能使用 http:// endpoint", "http:// endpoint is not allowed when HTTPS is on")
        R.string.syncx_err_s3_region -> text("Region 不能为空", "Region is required")
        R.string.syncx_err_s3_bucket -> text("Bucket 不能为空且不能包含 /", "Bucket is required and must not contain /")
        R.string.syncx_err_s3_access_key -> text("Access Key 不能为空", "Access Key is required")
        R.string.syncx_err_s3_secret_key -> text("Secret Key 不能为空", "Secret Key is required")
        R.string.syncx_err_configuration -> text("配置无效", "Configuration is invalid")
        R.string.syncx_err_auth -> text("认证失败", "Authentication failed")
        R.string.syncx_err_network -> text("网络不可用", "Network unavailable")
        R.string.syncx_err_http -> text("服务器错误", "Server error")
        R.string.syncx_err_unknown -> text("未知错误", "Unknown error")

        else -> text("未知文案", "Unknown string")
    }

    private fun text(zh: String, en: String): String = when {
        chinese -> zh
        else -> en
    }
}
