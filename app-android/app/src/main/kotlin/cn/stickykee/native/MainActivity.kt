package cn.stickykee.native

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import cn.stickykee.native.common.realtime.EntityStateStore
import cn.stickykee.native.common.server.ServerConfigRepository
import cn.stickykee.native.common.storage.KeyValueStore
import cn.stickykee.native.ui.nav.NavGraph
import cn.stickykee.native.ui.theme.StickyKeeTheme

/**
 * 应用入口。组装依赖（KeyValueStore → ServerConfigRepository → EntityStateStore），
 * 交给 NavGraph 驱动路由。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val kvStore = KeyValueStore(applicationContext)
        val repo = ServerConfigRepository(kvStore)
        val store = EntityStateStore()

        setContent {
            StickyKeeTheme {
                NavGraph(repo = repo, store = store)
            }
        }
    }
}
