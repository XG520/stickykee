package cn.stickykee.nativeapp.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.im.WeChatAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 用户头像：有 data URL 时解码渲染圆形图片，否则回退 [WeChatAvatar] 首字彩色头像。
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
    var bitmap by remember(username, data) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(username, data) {
        bitmap = null
        if (data.isEmpty()) return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) { AvatarRepository.decode(data) }
    }
    val bm = bitmap
    if (bm != null) {
        Image(
            bitmap = bm.asImageBitmap(),
            contentDescription = "$username 头像",
            contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(CircleShape),
        )
    } else {
        WeChatAvatar(username, size, modifier)
    }
}
