package cn.stickykee.nativeapp.ui.settings

import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.InstanceInfo
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.realtime.WsStatus
import cn.stickykee.nativeapp.common.sync.SyncConfig
import cn.stickykee.nativeapp.common.sync.SyncState
import cn.stickykee.nativeapp.ui.theme.ThemeState

/**
 * 设置页共享状态与回调：主页与各二级页从同一份引用读取，避免每个 Composable 参数爆炸。
 * 不含任何 Compose state —— 全部来自 ShellScreen 的快照状态，读取即订阅。
 */
data class SettingsContext(
    val session: UserSession,
    val serverUrl: String,
    val instances: List<InstanceInfo>,
    val activeInstanceId: Long?,
    val wsStatus: WsStatus,
    val networkOnline: Boolean,
    val theme: ThemeState,
    val syncState: SyncState,
    val syncConfig: SyncConfig,
    /** REST 客户端：接口与密钥 / 账号密码 / 设备别名等二级页自行构造域 API 使用。 */
    val apiClient: ApiClient,
    /** 本机设备 id（ANDROID_ID），用于通话等通用身份。 */
    val deviceId: String,
    /** 原生传感器专用设备 id（ANDROID_ID + "-native"），与 web 套壳隔离：
     *  服务端 devices / mobile_app webhook / sensor_config / 传感器实体登记均按它索引，
     *  避免原生上报复用套壳设备导致 HA 里看不到独立实体或改到套壳的开关。 */
    val sensorDeviceId: String,
    // 回调
    val onSync: (String, String) -> Unit,
    val onSyncConfig: (SyncConfig) -> Unit,
    val onSwitchInstance: (Long) -> Unit,
    val onReconnect: () -> Unit,
    /** 修改密码成功后上抛新会话（服务端重发 token），外壳据此刷新全局登录态。 */
    val onSessionRefresh: (UserSession) -> Unit,
    /** 把本机信息立即上报并注册到 HA（trigger: manual / periodic），由外壳采集并提示结果。 */
    val onReportSensors: (String) -> Unit,
    val onThemeStore: () -> Unit,
    /** 打开原生主题定制（字体/图标/动效/背景/形状密度细粒度配置） */
    val onThemeStudio: () -> Unit,
    val onChangeServer: () -> Unit,
    val onLogout: () -> Unit,
)
