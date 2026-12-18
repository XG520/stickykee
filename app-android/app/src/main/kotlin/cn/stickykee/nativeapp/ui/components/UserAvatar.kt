package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import cn.stickykee.nativeapp.R
import cn.stickykee.nativeapp.common.api.AssistantUser
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.im.avatarColor
import cn.stickykee.nativeapp.ui.im.avatarShape
import cn.stickykee.nativeapp.ui.im.WeChatAvatar
import cn.stickykee.nativeapp.ui.im.weChatPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 用户头像：有 data URL 时解码渲染图片，否则回退默认形象。
 * 形状统一走 [avatarShape]（圆角方块），与 [WeChatAvatar] 一致；助手（ha-assistant）
 * 未自定义形象时用项目内的机器人头像资源 [R.drawable.ic_assistant_avatar]，底色走微信头像配色。
 * 解码在 IO 线程，失败静默回退，不阻塞 UI。
 */
@Composable
fun UserAvatar(
    username: String,
    avatar: String?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val data = avatar ?: ""
    val entityId = AvatarRepository.entitiesFor(username).firstOrNull().orEmpty()
    // 缓存命中直接渲染（无 IO hop，不会先闪默认头像）；未命中才在 IO 线程解码
    val cached = AvatarRepository.decodeIfCached(data)
    var bitmap by remember(username, data) { mutableStateOf(cached) }
    var entityBitmap by remember(username, entityId) {
        mutableStateOf(AvatarRepository.cachedEntityPicture(entityId))
    }
    LaunchedEffect(username, data, entityId) {
        if (data.isNotEmpty() && cached == null) {
            bitmap = withContext(Dispatchers.IO) { AvatarRepository.decode(data) }
        }
        if (bitmap == null && entityId.isNotEmpty()) {
            entityBitmap = withContext(Dispatchers.IO) {
                AvatarRepository.loadEntityPicture(entityId)
            }
        }
    }
    val bm = bitmap ?: entityBitmap
    if (bm != null) {
        Image(
            bitmap = bm.asImageBitmap(),
            contentDescription = "$username 头像",
            contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(avatarShape),
        )
    } else if (username == AssistantUser) {
        val c = weChatPalette()
        Box(
            modifier = modifier
                .size(size)
                .clip(avatarShape)
                .background(avatarColor(username, c)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_assistant_avatar),
                contentDescription = "助手默认头像",
                modifier = Modifier.size(size * 0.68f),
            )
        }
    } else {
        WeChatAvatar(username, size, modifier)
    }
}
