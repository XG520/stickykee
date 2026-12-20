package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.DomainOf
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlin.time.TimeSource

/**
 * 桌面执行器：点击即预写状态（UI 在点击帧内变色，不等网络），再发请求并记录往返耗时。
 * 抽屉页脚显示真实往返延迟，超过 100ms 时用 warn 色标出——这里显示的是网络往返，
 * 而用户感知的反馈延迟由乐观预写保证。
 *
 * 网络往返放在非 UI 线程执行：渲染帧不被等待占用，实体状态保持毫秒级更新（§4）。
 * 失败只报错，不撤销已经生效的乐观状态——本类与同步模块无任何联系（§7）。
 */
class LauncherActions(
    private val entityApi: EntityApi,
    private val store: EntityStateStore,
) {

    var busyEntity by mutableStateOf<String?>(null)
        private set

    var lastLatencyMs by mutableStateOf(0L)
        private set

    /** 期望状态：按服务名推断，无法推断时取反当前状态；纯参数类服务返回 null 不预写。 */
    private fun expected(entityId: String, service: String): String? = when (service) {
        "turn_on", "lock", "open_cover", "start" -> "on"
        "turn_off", "unlock", "close_cover", "stop", "return_to_base" -> "off"
        "media_play_pause" -> {
            val cur = store.states.value[entityId]?.state.orEmpty()
            if (cur == "playing") "paused" else "playing"
        }
        // 音量 / 温度 / 位置 / 模式 / 档位 / 色温 / 找设备：不改双态，不做乐观翻转
        "volume_up", "volume_down", "set_temperature", "set_cover_position",
        "set_hvac_mode", "set_fan_mode", "set_preset_mode", "set_value", "color_temp", "locate", "pause",
        -> null
        else -> {
            val cur = store.states.value[entityId]?.state.orEmpty()
            if (OFF_STATES.contains(cur)) "on" else "off"
        }
    }

    /** 执行服务。返回错误信息，null 表示成功。 */
    suspend fun invoke(
        entityId: String,
        service: String,
        serviceData: Map<String, JsonElement> = emptyMap(),
    ): String? {
        val domain = DomainOf(entityId)
        val expected = expected(entityId, service)
        if (expected != null) store.applyOptimistic(entityId, expected)

        val start = TimeSource.Monotonic.markNow()
        busyEntity = entityId
        val error = runCatching {
            withContext(Dispatchers.Default) {
                entityApi.callService(domain, service, entityId, serviceData)
            }
        }.exceptionOrNull()?.message

        lastLatencyMs = start.elapsedNow().inWholeMilliseconds
        busyEntity = null
        if (error != null && expected != null) store.dropOptimistic(entityId)
        return error
    }

    /**
     * 数值实体（number / input_number）：乐观写入新数值，再调 set_value。
     * 失败时回滚到调节前的状态，避免图标副行停留在没有生效的数值上。
     */
    suspend fun setNumberValue(
        entityId: String,
        rawState: String,
        serviceData: Map<String, JsonElement>,
    ): String? {
        val domain = DomainOf(entityId)
        val prevState = store.states.value[entityId]?.state
        store.applyOptimistic(entityId, rawState)

        val start = TimeSource.Monotonic.markNow()
        busyEntity = entityId
        val error = runCatching {
            withContext(Dispatchers.Default) {
                entityApi.callService(domain, "set_value", entityId, serviceData)
            }
        }.exceptionOrNull()?.message

        lastLatencyMs = start.elapsedNow().inWholeMilliseconds
        busyEntity = null
        if (error != null) {
            store.dropOptimistic(entityId)
            if (prevState != null) store.applyOptimistic(entityId, prevState)
        }
        return error
    }
}
