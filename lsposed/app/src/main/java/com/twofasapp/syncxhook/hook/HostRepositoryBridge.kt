package com.twofasapp.syncxhook.hook

import android.os.SystemClock
import android.util.Log
import com.twofasapp.feature.syncx.data.CloudListResult
import com.twofasapp.feature.syncx.data.CloudReadResult
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.CloudWriteResult
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.feature.syncx.data.createSyncxHttpClient
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.ui.SystemTimeProvider
import de.robv.android.xposed.XposedHelpers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

// 宿主进程里的仓库桥：
// 模块 APK 与宿主 APK 使用的是两个独立的 PathClassLoader，模块里编译期引用的
// com.twofasapp.* 桩类型与宿主同名类型不是同一个 Class 对象，任何 as? / 接口强转都会失败。
// 因此这里只持有 Any，并通过宿主 ClassLoader 反射调用宿主方法；挂到宿主 googleDrive
// 字段上的实现也用 Proxy 动态实现宿主自己的 GoogleDrive 接口。
internal object HostRepositoryBridge {

    private const val Tag = "SyncxHook"
    private const val RepositoryClass = "com.twofasapp.data.services.BackupRepositoryImpl"
    private const val GoogleDriveClass = "com.twofasapp.data.cloud.googledrive.GoogleDrive"
    private const val FileResultSuccessClass =
        "com.twofasapp.data.cloud.googledrive.GoogleDriveFileResult\$Success"
    private const val ResultSuccessClass =
        "com.twofasapp.data.cloud.googledrive.GoogleDriveResult\$Success"
    private const val FileResultFailureClass =
        "com.twofasapp.data.cloud.googledrive.GoogleDriveFileResult\$Failure"
    private const val ResultFailureClass =
        "com.twofasapp.data.cloud.googledrive.GoogleDriveResult\$Failure"
    private const val GoogleDriveErrorClass =
        "com.twofasapp.data.cloud.googledrive.GoogleDriveError"
    private const val CloudSyncStatusDefaultClass =
        "com.twofasapp.data.services.domain.CloudSyncStatus\$Default"

    @Volatile
    private var repository: Any? = null

    @Volatile
    private var localSource: Any? = null

    @Volatile
    private var fallbackDrive: Any? = null

    @Volatile
    private var driveProxy: Any? = null

    // 「立即同步」按当前页面提供方执行，不能走配置里的全局 primaryProvider。
    // 覆盖只在一次手动同步的生命周期内有效，避免影响后台自动同步与 Google Drive。
    @Volatile
    private var activeSyncProvider: SyncxProvider? = null

    @Volatile
    private var activeSyncStartedAt = 0L

    // 宿主仓库里的 Dispatchers.io（宿主自己的 CoroutineDispatcher），
    // suspend 桥接直接拿它当 Continuation.context，避免伪造空上下文导致 DataStore 内部报错。
    @Volatile
    private var hostContext: Any? = null

    @Volatile
    private var installed = false

    private val storeFactory by lazy {
        CloudStoreFactory(
            httpClient = createSyncxHttpClient(),
            timeProvider = SystemTimeProvider(),
            io = Dispatchers.IO,
        )
    }

    data class HostBackupState(
        val active: Boolean,
        val account: String?,
        val lastSyncMillis: Long,
        val encrypted: Boolean,
    )

    data class HostRemoteKey(
        val keyEncoded: String?,
        val saltEncoded: String?,
    ) {
        val isSet: Boolean get() = !keyEncoded.isNullOrBlank()
    }

    // 仓库构造 Hook 捕获实例后调用；不依赖配置存储，Proxy 可以立即装上。
    fun attach(repositoryObject: Any, drive: Any?, local: Any?) {
        repository = repositoryObject
        fallbackDrive = drive
        localSource = local
        hostContext = runCatching {
            val dispatchers = XposedHelpers.getObjectField(repositoryObject, "dispatchers")
            XposedHelpers.getObjectField(dispatchers, "io")
        }.getOrNull()
        HostState.backupRepositoryObject = repositoryObject
    }

    // 配置存储就绪后调用一次：给宿主 googleDrive 字段装上路由 Proxy，并按配置补一次状态。
    fun installIfReady() {
        val repositoryObject = repository ?: return
        if (installed) return

        val drive = fallbackDrive ?: return
        val loader = repositoryObject.javaClass.classLoader ?: return
        val proxy = createDriveProxy(loader, drive)
        XposedHelpers.setObjectField(repositoryObject, "googleDrive", proxy)
        driveProxy = proxy
        installed = true
        Log.i(Tag, "Host GoogleDrive proxy installed")

        reconcile()
    }
    // 官方仓库实例在模块 Hook 之后才构造、或 Hook 完全错过的兜底：
    // 从当前 Activity 的 ViewModelStore 里按类名找实例，再补装 Proxy。
    fun ensureRepository(): Any? {
        repository?.let {
            installIfReady()
            return it
        }

        val activity = HostState.currentActivity?.get() ?: return null
        val store = runCatching {
            activity.javaClass.getMethod("getViewModelStore").invoke(activity)
        }.getOrNull() ?: return null

        val map = store.javaClass.declaredFields
            .firstOrNull { Map::class.java.isAssignableFrom(it.type) }
            ?.apply { isAccessible = true }
            ?.get(store) as? Map<*, *>
            ?: return null

        for (value in map.values) {
            if (findByClassName(value, 0) != null) {
                installIfReady()
                return repository
            }
        }
        return null
    }

    private fun findByClassName(target: Any?, depth: Int): Any? {
        if (target == null || depth > 3) return null
        if (target.javaClass.name == RepositoryClass) {
            val drive = runCatching { XposedHelpers.getObjectField(target, "googleDrive") }.getOrNull()
            val local = runCatching { XposedHelpers.getObjectField(target, "local") }.getOrNull()
            attach(target, drive, local)
            Log.i(Tag, "BackupRepository resolved from ViewModelStore")
            return target
        }

        var type: Class<*>? = target.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(field.modifiers)) continue
                runCatching {
                    field.isAccessible = true
                    val value = field.get(target) ?: return@runCatching
                    if (value.javaClass.name == RepositoryClass) {
                        val drive = runCatching { XposedHelpers.getObjectField(value, "googleDrive") }.getOrNull()
                        val local = runCatching { XposedHelpers.getObjectField(value, "local") }.getOrNull()
                        attach(value, drive, local)
                        return value
                    }
                    if (depth < 3) {
                        findByClassName(value, depth + 1)?.let { return it }
                    }
                }
            }
            type = type.superclass
        }
        return null
    }

    fun backupState(): HostBackupState? {
        val local = localSource ?: return null
        return runCatching {
            val status = invokeSuspend(local, "getRemoteBackupStatus") ?: return@runCatching null
            val stateName = runCatching {
                (XposedHelpers.getObjectField(status, "state") as Enum<*>).name
            }.getOrNull()
            val reference = runCatching {
                XposedHelpers.getObjectField(status, "reference") as? String
            }.getOrNull()
            HostBackupState(
                active = stateName == "ACTIVE",
                account = runCatching {
                    XposedHelpers.getObjectField(status, "account") as? String
                }.getOrNull(),
                lastSyncMillis = runCatching {
                    XposedHelpers.getObjectField(status, "lastSyncMillis") as? Long
                }.getOrNull() ?: 0L,
                encrypted = !reference.isNullOrBlank(),
            )
        }.onFailure { Log.w(Tag, "read backup state failed", it) }
            .getOrNull()
    }

    // 页面「立即同步」开始与结束：只在这次同步内覆盖路由提供方。
    fun beginProviderSync(provider: SyncxProvider) {
        activeSyncProvider = provider
        activeSyncStartedAt = SystemClock.elapsedRealtime()
    }

    fun clearProviderSync(provider: SyncxProvider? = null) {
        if (provider == null || activeSyncProvider == provider) {
            activeSyncProvider = null
            activeSyncStartedAt = 0L
        }
    }

    private fun currentProviderOverride(): SyncxProvider? {
        val provider = activeSyncProvider ?: return null
        // 防止页面退出后覆盖一直残留，影响后台自动同步或 Google Drive。
        if (SystemClock.elapsedRealtime() - activeSyncStartedAt > TimeUnit.MINUTES.toMillis(2)) {
            activeSyncProvider = null
            activeSyncStartedAt = 0L
            return null
        }
        return provider
    }

    fun remoteKey(): HostRemoteKey? {
        val repositoryObject = repository ?: return null
        val key = invokeSuspend(repositoryObject, "getRemoteBackupKey") ?: return null
        return HostRemoteKey(
            keyEncoded = runCatching {
                XposedHelpers.getObjectField(key, "keyEncoded") as? String
            }.getOrNull(),
            saltEncoded = runCatching {
                XposedHelpers.getObjectField(key, "saltEncoded") as? String
            }.getOrNull(),
        )
    }

    fun createBackupContent(
        password: String?,
        keyEncoded: String?,
        saltEncoded: String?,
        account: String?,
    ): String? {
        val repositoryObject = repository ?: return null
        return invokeSuspend(
            repositoryObject,
            "createBackupContentSerialized",
            password,
            keyEncoded,
            saltEncoded,
            account,
        ) as? String
    }

    fun setCloudSyncActive(account: String): Boolean {
        val repositoryObject = repository ?: return false
        return runCatching {
            invokeSuspend(repositoryObject, "setCloudSyncActive", account)
            true
        }.getOrElse {
            Log.w(Tag, "setCloudSyncActive failed", it)
            false
        }
    }

    // 把统一云状态标记为扩展提供方，但保留已有的 reference / lastSync / key。
    // 宿主自己的 setCloudSyncActive 会重建状态并清空远端密钥，冷启动恢复状态时
    // 会把扩展已经设置的密码状态一起抹掉，这里只改 state 与 account。
    fun markCloudSyncActive(account: String): Boolean {
        val local = localSource ?: return false
        return runCatching {
            val status = invokeSuspend(local, "getRemoteBackupStatus") ?: return@runCatching false
            val stateField = status.javaClass.declaredFields.firstOrNull { it.name == "state" }
                ?: return@runCatching false
            val stateClass = stateField.type
            val active = java.lang.Enum.valueOf(
                stateClass.asSubclass(Enum::class.java) as Class<out Enum<*>>,
                "ACTIVE",
            )
            XposedHelpers.setObjectField(status, "state", active)
            XposedHelpers.setObjectField(status, "account", account)
            invokeSuspend(local, "setRemoteBackupStatus", status)
            true
        }.getOrElse {
            Log.w(Tag, "markCloudSyncActive failed", it)
            false
        }
    }

    fun setCloudSyncNotConfigured(): Boolean {
        val repositoryObject = repository ?: return false
        return runCatching {
            invokeSuspend(repositoryObject, "setCloudSyncNotConfigured")
            true
        }.getOrElse {
            Log.w(Tag, "setCloudSyncNotConfigured failed", it)
            false
        }
    }

    fun publishDefaultStatus() {
        val repositoryObject = repository ?: return
        runCatching {
            val loader = repositoryObject.javaClass.classLoader
            val defaultStatus = Class.forName(CloudSyncStatusDefaultClass, false, loader)
                .getField("INSTANCE")
                .get(null)
            val method = repositoryObject.javaClass.methods.firstOrNull {
                it.name == "publishCloudSyncStatus" && it.parameterCount == 1
            } ?: return
            method.invoke(repositoryObject, defaultStatus)
        }.onFailure { Log.w(Tag, "publishCloudSyncStatus failed", it) }
    }

    // 宿主用 R8 混淆了 androidx.work，模块里拿不到 WorkManager 类；唯一可靠的入口
    // 是宿主自己的 CloudSyncWorkDispatcher。它的 tryDispatch 会先要求宿主远端状态是
    // ACTIVE；扩展状态独立存在自己的配置里，不能长期改写宿主状态（那属于 Google Drive），
    // 所以只在入队这一瞬间临时置 ACTIVE，随后恢复。
    fun dispatch(trigger: String, password: String?): Boolean {
        val repositoryObject = repository ?: return false
        val dispatched = runCatching {
            dispatchWithDispatcher(repositoryObject, trigger, password)
        }.onFailure { Log.w(Tag, "dispatch through host dispatcher failed", it) }.getOrDefault(false)
        if (dispatched) {
            Log.i(Tag, "dispatched CloudSyncWork trigger=$trigger")
            return true
        }

        Log.w(Tag, "CloudSyncWork not enqueued (host state is not active)")
        return false
    }

    private fun dispatchWithDispatcher(
        repositoryObject: Any,
        trigger: String,
        password: String?,
    ): Boolean {
        val dispatcher = runCatching {
            XposedHelpers.getObjectField(repositoryObject, "cloudSyncWorkDispatcher")
        }.getOrNull() ?: return false
        val method = dispatcher.javaClass.methods.firstOrNull {
            it.name == "tryDispatch" && it.parameterCount >= 2 && it.parameterTypes[0].isEnum
        } ?: return false

        val local = localSource ?: return false
        val status = invokeSuspend(local, "getRemoteBackupStatus") ?: return false
        val originalState = XposedHelpers.getObjectField(status, "state") as? Enum<*> ?: return false
        val alreadyActive = originalState.name == "ACTIVE"
        if (!alreadyActive) {
            val active = java.lang.Enum.valueOf(
                originalState.javaClass.asSubclass(Enum::class.java) as Class<out Enum<*>>,
                "ACTIVE",
            )
            XposedHelpers.setObjectField(status, "state", active)
            invokeSuspend(local, "setRemoteBackupStatus", status)
        }

        return try {
            val triggerClass = method.parameterTypes[0]
            val triggerValue = java.lang.Enum.valueOf(
                triggerClass.asSubclass(Enum::class.java) as Class<out Enum<*>>,
                trigger,
            )
            method.invoke(dispatcher, triggerValue, password)
            true
        } finally {
            if (!alreadyActive) {
                XposedHelpers.setObjectField(status, "state", originalState)
                invokeSuspend(local, "setRemoteBackupStatus", status)
            }
        }
    }

    fun checkCloudBackupPassword(password: String?): Boolean {
        val repositoryObject = repository ?: return false
        return invokeSuspend(repositoryObject, "checkCloudBackupPassword", password) as? Boolean ?: false
    }

    // 读取宿主 cloudSyncStatusFlow 的当前值，用于同步页实时展示「正在同步 / 同步错误 / 已同步」。
    // StateFlow 的值通过反射 getValue() 取，不跨越模块与宿主的 Flow 类型。
    fun cloudSyncStatusName(): String? = cloudSyncStatusValue()?.javaClass?.simpleName

    fun cloudSyncStatusErrorName(): String? {
        val status = cloudSyncStatusValue() ?: return null
        return runCatching {
            (XposedHelpers.getObjectField(status, "error") as Enum<*>).name
        }.getOrNull()
    }

    private fun cloudSyncStatusValue(): Any? {
        val repositoryObject = repository ?: return null
        val flow = runCatching {
            XposedHelpers.getObjectField(repositoryObject, "cloudSyncStatusFlow")
        }.getOrNull() ?: runCatching {
            repositoryObject.javaClass.methods.firstOrNull {
                it.name == "observeCloudSyncStatus" && it.parameterCount == 0
            }?.invoke(repositoryObject)
        }.getOrNull() ?: return null
        return runCatching {
            flow.javaClass.methods.firstOrNull {
                it.name == "getValue" && it.parameterCount == 0
            }?.invoke(flow)
        }.getOrNull()
    }

    fun deleteRemoteBackupKey() {
        val repositoryObject = repository ?: return
        runCatching {
            invokeSuspend(repositoryObject, "deleteRemoteBackupKey")
        }.onFailure { Log.w(Tag, "deleteRemoteBackupKey failed", it) }
    }

    // 冷启动时按扩展配置补一次同步，但不改写宿主的云同步状态。
    // 宿主状态属于 Google Drive；WebDAV / S3 只维护自己的开关，三者互不影响。
    private fun reconcile() {
        val configStore = HostState.hookConfigStore ?: return
        GlobalScope.launch(Dispatchers.IO) {
            runCatching {
                val config = configStore.get().normalized()
                val status = backupState()
                val statusProvider = config.providerFromAccount(status?.account)

                // Google Drive 正在生效：保持官方状态与账号不动，扩展同步跟随宿主触发。
                if (status?.active == true && statusProvider == null) {
                    return@runCatching
                }

                val primary = config.primaryProvider()
                if (primary == null) {
                    // 扩展提供方全部关闭：只清理扩展自己写入的旧状态，Google Drive 状态不动。
                    if (status?.active == true && statusProvider != null) {
                        setCloudSyncNotConfigured()
                        publishDefaultStatus()
                    }
                    return@runCatching
                }

                // 扩展同步生效时统一状态必须标记为扩展提供方，Google Drive 页面会据此
                // 屏蔽扩展的账号、密码与密钥，和 syncx 的 SyncxActiveProviderTracker 一致。
                if (status?.active != true || statusProvider == null || config.isEnabled(statusProvider).not()) {
                    markCloudSyncActive(config.accountLabel(primary))
                }

                val lastSync = when (primary) {
                    SyncxProvider.WEBDAV -> config.webDavLastSyncMillis
                    SyncxProvider.S3 -> config.s3LastSyncMillis
                }
                dispatch(
                    trigger = if (lastSync > 0) "AppStart" else "FirstConnect",
                    password = HostState.backupPassword,
                )
            }.onFailure { Log.w(Tag, "reconcile failed", it) }
        }
    }

    // ---------- 宿主 googleDrive 字段的路由实现 ----------

    private fun createDriveProxy(loader: ClassLoader, fallback: Any): Any {
        val interfaceClass = Class.forName(GoogleDriveClass, false, loader)
        return Proxy.newProxyInstance(
            loader,
            arrayOf(interfaceClass),
            DriveHandler(loader, fallback),
        )
    }

    private class DriveHandler(
        private val loader: ClassLoader,
        private val fallback: Any,
    ) : InvocationHandler {

        override fun invoke(proxy: Any?, method: Method, args: Array<out Any?>?): Any? {
            return when (method.name) {
                "getBackupFile" -> readBackup(loader, fallback, method, args)
                "updateBackupFile" -> writeBackup(loader, fallback, method, args)
                "deleteBackupFiles" -> deleteBackups(loader, fallback, method, args)
                "toString" -> "SyncxRoutedGoogleDrive"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> invokeFallback(fallback, method, args)
            }
        }
    }

    private fun readBackup(
        loader: ClassLoader,
        fallback: Any,
        method: Method,
        args: Array<out Any?>?,
    ): Any? {
        val configStore = HostState.hookConfigStore ?: return invokeFallback(fallback, method, args)
        val config = runCatching { runBlocking { configStore.get().normalized() } }.getOrNull()
            ?: return invokeFallback(fallback, method, args)
        val status = backupState()
        val statusProvider = config.providerFromAccount(status?.account)
        val googleActive = status?.active == true && statusProvider == null

        if (googleActive) {
            return invokeFallback(fallback, method, args)
        }

        val provider = currentProviderOverride()
            ?: statusProvider?.takeIf { config.isEnabled(it) }
            ?: config.primaryProvider()
            ?: return invokeFallback(fallback, method, args)
        val store = storeFactory.create(config, provider)
            ?: return fileFailure(loader, "CredentialsNotFound")

        return runCatching {
            when (val result = runBlocking { store.read() }) {
                is CloudReadResult.Found -> fileSuccess(loader, result.content)
                is CloudReadResult.NotFound -> fileFailure(loader, "FileNotFound")
                is CloudReadResult.Failure -> fileFailure(loader, errorName(result.error))
            }
        }.getOrElse {
            Log.w(Tag, "routed read failed", it)
            fileFailure(loader, "Unknown")
        }
    }

    private fun writeBackup(
        loader: ClassLoader,
        fallback: Any,
        method: Method,
        args: Array<out Any?>?,
    ): Any? {
        val content = args?.firstOrNull() as? String ?: return invokeFallback(fallback, method, args)
        val configStore = HostState.hookConfigStore ?: return invokeFallback(fallback, method, args)
        val config = runCatching { runBlocking { configStore.get().normalized() } }.getOrNull()
            ?: return invokeFallback(fallback, method, args)

        val status = backupState()
        val override = currentProviderOverride()
        val googleActive = override == null && status?.active == true &&
            config.providerFromAccount(status.account) == null
        val providers = override?.let { listOf(it) } ?: config.enabledProviders()

        if (providers.isEmpty()) {
            return invokeFallback(fallback, method, args)
        }

        var hasSuccess = false
        var firstError: String? = null

        if (googleActive) {
            val fallbackResult = invokeFallback(fallback, method, args)
            if (fallbackResult?.javaClass?.simpleName == "Success") {
                hasSuccess = true
            } else {
                firstError = errorNameFromResult(fallbackResult)
            }
        }

        providers.forEach { provider ->
            val store = storeFactory.create(config, provider)
            if (store == null) {
                if (firstError == null) firstError = "CredentialsNotFound"
                return@forEach
            }

            when (val result = runBlocking { store.write(content) }) {
                is CloudWriteResult.Success -> {
                    hasSuccess = true
                    val latest = runCatching { runBlocking { configStore.get().normalized() } }.getOrNull()
                    if (latest != null) {
                        runCatching {
                            runBlocking {
                                configStore.save(latest.withLastSync(provider, System.currentTimeMillis()))
                            }
                        }
                    }
                }

                is CloudWriteResult.Failure -> {
                    if (firstError == null) firstError = errorName(result.error)
                }
            }
        }

        return if (hasSuccess) {
            resultSuccess(loader)
        } else {
            resultFailure(loader, firstError ?: "CredentialsNotFound")
        }
    }

    private fun deleteBackups(
        loader: ClassLoader,
        fallback: Any,
        method: Method,
        args: Array<out Any?>?,
    ): Any? {
        val config = HostState.hookConfigStore?.let { runCatching { runBlocking { it.get().normalized() } }.getOrNull() }
            ?: return invokeFallback(fallback, method, args)
        val providers = config.enabledProviders()
        if (providers.isEmpty()) {
            return invokeFallback(fallback, method, args)
        }

        var hasSuccess = false
        var firstError: String? = null
        providers.forEach { provider ->
            val store = storeFactory.create(config, provider)
            if (store == null) {
                if (firstError == null) firstError = "CredentialsNotFound"
                return@forEach
            }
            when (val result = runBlocking { store.delete() }) {
                is CloudWriteResult.Success -> hasSuccess = true
                is CloudWriteResult.Failure -> if (firstError == null) firstError = errorName(result.error)
            }
        }

        return if (hasSuccess) {
            resultSuccess(loader)
        } else {
            resultFailure(loader, firstError ?: "CredentialsNotFound")
        }
    }

    private fun invokeFallback(fallback: Any, method: Method, args: Array<out Any?>?): Any? {
        return runCatching {
            val target = fallback.javaClass.methods.firstOrNull {
                it.name == method.name && it.parameterCount == method.parameterCount
            } ?: fallback.javaClass.methods.first { it.name == method.name }
            target.invoke(fallback, *(args ?: emptyArray()))
        }.onFailure { Log.w(Tag, "fallback ${method.name} failed", it) }
            .getOrThrow()
    }

    private fun errorName(error: CloudStoreError): String = when (error) {
        CloudStoreError.AuthFailure -> "AuthFailure"
        CloudStoreError.NotFound -> "FileNotFound"
        CloudStoreError.NetworkUnavailable -> "NetworkUnavailable"
        CloudStoreError.HttpApiFailure -> "HttpApiFailure"
        CloudStoreError.Configuration -> "CredentialsNotFound"
        CloudStoreError.Unknown -> "Unknown"
    }

    private fun errorNameFromResult(result: Any?): String? {
        if (result == null) return null
        return runCatching {
            (XposedHelpers.getObjectField(result, "error") as Enum<*>).name
        }.getOrNull()
    }

    private fun fileSuccess(loader: ClassLoader, content: String): Any {
        val clazz = Class.forName(FileResultSuccessClass, false, loader)
        return clazz.getDeclaredConstructor(String::class.java).apply { isAccessible = true }
            .newInstance(content)
    }

    private fun fileFailure(loader: ClassLoader, errorName: String): Any {
        val clazz = Class.forName(FileResultFailureClass, false, loader)
        val error = googleDriveError(loader, errorName)
        val constructor = clazz.declaredConstructors.first {
            !it.isSynthetic && it.parameterCount in 1..2
        }.apply { isAccessible = true }
        return constructor.newInstance(error, *Array(constructor.parameterCount - 1) { null })
    }

    private fun resultSuccess(loader: ClassLoader): Any {
        return Class.forName(ResultSuccessClass, false, loader).getField("INSTANCE").get(null)!!
    }

    private fun resultFailure(loader: ClassLoader, errorName: String): Any {
        val clazz = Class.forName(ResultFailureClass, false, loader)
        val error = googleDriveError(loader, errorName)
        val constructor = clazz.declaredConstructors.first {
            !it.isSynthetic && it.parameterCount in 1..2
        }.apply { isAccessible = true }
        return constructor.newInstance(error, *Array(constructor.parameterCount - 1) { null })
    }

    private fun googleDriveError(loader: ClassLoader, name: String): Any {
        val enumClass = Class.forName(GoogleDriveErrorClass, false, loader)
        val constants = enumClass.enumConstants ?: emptyArray()
        val constant = constants.firstOrNull { (it as Enum<*>).name == name }
            ?: constants.first { (it as Enum<*>).name == "Unknown" }
        return constant as Any
    }

    // ---------- 宿主 suspend 方法桥 ----------

    // 用宿主 ClassLoader 里的 Continuation / EmptyCoroutineContext 造一个动态代理，
    // 这样把模块侧对象传给宿主 suspend 方法时不会触发 ClassCastException。
    private fun invokeSuspend(target: Any, methodName: String, vararg args: Any?): Any? {
        val loader = target.javaClass.classLoader
        val methods = target.javaClass.methods.filter {
            it.name == methodName &&
                it.parameterCount == args.size + 1 &&
                it.parameterTypes.last().name == "kotlin.coroutines.Continuation"
        }
        val method = methods.firstOrNull() ?: return null

        // 优先使用宿主仓库自己的 Dispatchers.io；拿不到时才退回空上下文代理。
        val contextClass = Class.forName("kotlin.coroutines.CoroutineContext", false, loader)
        val context = hostContext ?: Proxy.newProxyInstance(
            loader,
            arrayOf(contextClass),
            InvocationHandler { proxy, invoked, callArgs ->
                // R8 会把 CoroutineContext 的 get/plus/minusKey 方法名混淆掉，
                // 这里按返回类型识别，不能按方法名识别。
                when {
                    invoked.name == "fold" -> callArgs?.firstOrNull()
                    invoked.returnType == contextClass -> proxy
                    invoked.name == "hashCode" -> System.identityHashCode(proxy)
                    invoked.name == "equals" -> proxy === callArgs?.firstOrNull()
                    invoked.name == "toString" -> "SyncxEmptyCoroutineContext"
                    else -> null
                }
            },
        )

        val latch = CountDownLatch(1)
        val value = AtomicReference<Any?>()
        val failure = AtomicReference<Throwable?>()

        val continuationClass = Class.forName("kotlin.coroutines.Continuation", false, loader)
        val continuation = Proxy.newProxyInstance(
            loader,
            arrayOf(continuationClass),
            InvocationHandler { _, invoked, callArgs ->
                when (invoked.name) {
                    "resumeWith" -> {
                        val result = callArgs?.firstOrNull()
                        val failureClass = result?.javaClass?.name
                        if (failureClass == "kotlin.Result\$Failure") {
                            failure.set(
                                runCatching {
                                    XposedHelpers.getObjectField(result, "exception") as Throwable
                                }.getOrNull(),
                            )
                        } else {
                            value.set(result)
                        }
                        latch.countDown()
                        Unit
                    }

                    "getContext" -> context
                    "getCoroutineContext" -> context
                    "toString" -> "SyncxHostContinuation"
                    "hashCode" -> System.identityHashCode(this)
                    "equals" -> false
                    else -> null
                }
            },
        )

        val result = method.invoke(target, *args, continuation)
        // 挂起返回的是宿主里被 R8 保留的 CoroutineSingletons 枚举常量；
        // 其它返回值（Unit/String/Boolean/宿主数据类）都不是 enum。
        val suspended = result != null && result.javaClass.isEnum
        if (suspended) {
            latch.await(30, TimeUnit.SECONDS)
        }

        failure.get()?.let { throw it }
        return if (suspended) value.get() else result
    }
}
