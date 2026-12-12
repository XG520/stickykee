package cn.stickykee.nativeapp.service

import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.PrefsApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 助手相关偏好的内存态：登录后从 /prefs 拉一次，设置页保存后即时写入本地态，
 * 供聊天 TTS（引擎/音色/自动朗读）与助手自定义形象（头像/名称）共享。
 * 服务端已将这些键加入 userScoped（按用户隔离）。
 */
object AssistantPrefs {
    private val _name = MutableStateFlow("")
    val name: StateFlow<String> = _name.asStateFlow()

    private val _avatar = MutableStateFlow("")
    val avatar: StateFlow<String> = _avatar.asStateFlow()

    private val _agent = MutableStateFlow("")
    val agent: StateFlow<String> = _agent.asStateFlow()

    private val _ttsEngine = MutableStateFlow("")
    val ttsEngine: StateFlow<String> = _ttsEngine.asStateFlow()

    private val _edgeVoice = MutableStateFlow("")
    val edgeVoice: StateFlow<String> = _edgeVoice.asStateFlow()

    private val _chatTtsAuto = MutableStateFlow(false)
    val chatTtsAuto: StateFlow<Boolean> = _chatTtsAuto.asStateFlow()

    private var api: ApiClient? = null

    fun attach(api: ApiClient) { this.api = api }

    /** 从服务端全量偏好刷新所有助手键；失败静默保留旧值。 */
    suspend fun load() {
        val a = api ?: return
        runCatching { PrefsApi(a).all() }.onSuccess { o ->
            _name.value = o.str(PrefsApi.Keys.ASSISTANT_NAME)
            _avatar.value = o.str(PrefsApi.Keys.ASSISTANT_AVATAR)
            _agent.value = o.str(PrefsApi.Keys.HA_ASSIST_AGENT)
            _ttsEngine.value = o.str(PrefsApi.Keys.TTS_ENGINE)
            _edgeVoice.value = o.str(PrefsApi.Keys.EDGE_VOICE)
            _chatTtsAuto.value = o.str(PrefsApi.Keys.CHAT_TTS_AUTO) == "true"
        }
    }

    // 设置页保存后即时回写内存态，避免重进才生效
    fun putName(v: String) { _name.value = v }
    fun putAvatar(v: String) { _avatar.value = v }
    fun putAgent(v: String) { _agent.value = v }
    fun putTtsEngine(v: String) { _ttsEngine.value = v }
    fun putEdgeVoice(v: String) { _edgeVoice.value = v }
    fun putChatTtsAuto(v: Boolean) { _chatTtsAuto.value = v }

    private fun JsonObject.str(k: String): String =
        (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
