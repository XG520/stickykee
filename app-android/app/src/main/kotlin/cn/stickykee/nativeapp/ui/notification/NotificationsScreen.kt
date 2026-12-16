package cn.stickykee.nativeapp.ui.notification

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.components.AppSnackbarHost
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkHero
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkPage
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.im.ChatTime
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/** HA 持久通知合成实体的域（服务端 live.go 合成）。 */
internal const val NOTIFICATION_DOMAIN = "persistent_notification"

private fun attr(e: DisplayEntity, key: String): String? {
    val obj = e.attributes as? JsonObject ?: return null
    val v = obj[key] ?: return null
    return runCatching { v.jsonPrimitive.content }.getOrNull()?.takeIf { it.isNotBlank() }
}

internal fun notifTitle(e: DisplayEntity): String =
    attr(e, "title") ?: e.friendlyName.ifBlank { e.entityId.substringAfter('.') }

internal fun notifBody(e: DisplayEntity): String =
    e.state.ifBlank { attr(e, "message").orEmpty() }

/**
 * HA 通知页：列出 HA 侧 persistent_notification 推送的提醒（服务端已合成为同域实体，
 * 经 WS 全量/增量进入实体缓存）。支持单条关闭与全部清除，调用 HA 的
 * `persistent_notification.dismiss` 服务；成功后本地摘除对应实体，等权威帧再收敛。
 */
@Composable
fun NotificationsScreen(
    entityApi: EntityApi,
    store: EntityStateStore,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val states by store.states.collectAsState()
    var clearing by remember { mutableStateOf(false) }

    val notifications = states.values
        .filter { it.domain == NOTIFICATION_DOMAIN }
        .sortedByDescending { it.lastUpdated }

    suspend fun dismissOne(e: DisplayEntity): Boolean {
        val rawId = attr(e, "notification_id") ?: e.entityId.substringAfter('.')
        return runCatching {
            entityApi.callService(
                domain = NOTIFICATION_DOMAIN,
                service = "dismiss",
                entityId = "",
                serviceData = mapOf("notification_id" to JsonPrimitive(rawId)),
            )
        }.onSuccess { store.applyRemoved(listOf(e.entityId)) }
            .isSuccess
    }

    fun clearAll() = scope.launch {
        if (clearing || notifications.isEmpty()) return@launch
        clearing = true
        var failed = 0
        for (e in notifications) {
            if (!dismissOne(e)) failed++
        }
        clearing = false
        if (failed > 0) snackbar.showSnackbar("有 $failed 条通知关闭失败")
    }

    Box(Modifier.fillMaxSize()) {
        SkPage {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                SkHero(
                    title = "通知",
                    subtitle = if (notifications.isEmpty()) "暂无提醒" else "${notifications.size} 条提醒",
                    onBack = onBack,
                    actions = {
                        if (notifications.isNotEmpty()) {
                            SkIconButton(
                                icon = Icons.Outlined.DeleteSweep,
                                contentDescription = "全部清除",
                                onClick = { clearAll() },
                                tint = p.warn,
                            )
                        }
                    },
                )

                if (notifications.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        SkEmpty(
                            title = "暂无通知",
                            hint = "设备、自动化产生的提醒会出现在这里",
                            icon = Icons.Outlined.Notifications,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = Sk.pageH,
                            end = Sk.pageH,
                            top = 4.dp,
                            bottom = Sk.listBottom,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(notifications, key = { it.entityId }) { e ->
                            NotificationCard(
                                entity = e,
                                onDismiss = {
                                    scope.launch {
                                        if (!dismissOne(e)) {
                                            snackbar.showSnackbar("关闭失败：${notifTitle(e)}")
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        AppSnackbarHost(snackbar)
    }
}

@Composable
private fun NotificationCard(
    entity: DisplayEntity,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val severity = attr(entity, "severity") ?: "info"
    val critical = severity == "warning" || severity == "critical"
    val icon: ImageVector = if (critical) Icons.Outlined.WarningAmber else Icons.Outlined.Info
    val tone = if (critical) p.warn else p.info

    SkSurface(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkIconBadge(icon = icon, tone = tone, size = Sk.badgeSm, glyphSize = Sk.glyphSm)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = notifTitle(entity),
                    style = SkType.rowTitle,
                    color = p.textHi,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                val body = notifBody(entity)
                if (body.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = body,
                        style = SkType.sub,
                        color = p.textMid,
                        maxLines = 4,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = ChatTime.divider(entity.lastUpdated),
                    style = SkType.sub,
                    color = p.textLow,
                )
            }
            Spacer(Modifier.width(8.dp))
            SkIconButton(
                icon = Icons.Outlined.Close,
                contentDescription = "关闭通知",
                onClick = onDismiss,
                tint = p.textLow,
            )
        }
    }
}
