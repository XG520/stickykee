package cn.stickykee.nativeapp.common.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Android DataStore 实现。使用独立 preference 文件 "stickykee_native"，
 * 与旧 WebView 壳（SharedPreferences "stickykee"）物理隔离，符合「另起炉灶」约定。
 */
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "stickykee_native")

/** KeyValueStore 的 Android 工厂：由 app 模块在 Application/Activity 初始化时传入 Context。 */
fun KeyValueStore(context: Context): KeyValueStore = AndroidKeyValueStore(context.applicationContext)

private class AndroidKeyValueStore(
    private val appContext: Context,
) : KeyValueStore {

    private val store get() = appContext.dataStore

    override suspend fun getString(key: String): String? =
        store.data.map { it[stringPreferencesKey(key)] }.first()

    override suspend fun putString(key: String, value: String) {
        store.edit { prefs ->
            prefs[stringPreferencesKey(key)] = value
        }
    }

    override suspend fun remove(key: String) {
        store.edit { prefs -> prefs.remove(stringPreferencesKey(key)) }
    }

    override suspend fun clear() {
        store.edit { prefs -> prefs.clear() }
    }

    override fun observe(): Flow<Map<String, String>> =
        store.data.map { prefs ->
            prefs.asMap().mapNotNull { (k, v) ->
                val key = k as? Preferences.Key<String>
                val value = v as? String
                if (key != null && value != null) key.name to value else null
            }.toMap()
        }
}
