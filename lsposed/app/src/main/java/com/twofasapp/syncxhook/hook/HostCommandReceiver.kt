package com.twofasapp.syncxhook.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.twofasapp.syncxhook.config.ConfigContracts

// 宿主进程的命令接收器：模块 App 无法直接调用官方 2FAS 的仓库层，
// 模块 App 配置页的「立即同步 / 删除云端备份」通过广播交给宿主进程执行。
class HostCommandReceiver(private val context: Context) {

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            if (intent?.action != ConfigContracts.COMMAND_ACTION) {
                return
            }

            when (intent.getStringExtra(ConfigContracts.EXTRA_COMMAND)) {
                ConfigContracts.COMMAND_SYNC_NOW -> {
                    HostCommands.syncNow(intent.getStringExtra(ConfigContracts.EXTRA_PASSWORD))
                }

                ConfigContracts.COMMAND_WIPE_SYNCX -> {
                    HostCommands.wipeSyncx()
                }
            }
        }
    }

    fun register() {
        context.registerReceiver(receiver, IntentFilter(ConfigContracts.COMMAND_ACTION))
    }
}
