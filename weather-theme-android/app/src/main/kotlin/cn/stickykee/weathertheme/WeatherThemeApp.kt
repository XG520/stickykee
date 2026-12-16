package cn.stickykee.weathertheme

import android.app.Application
import cn.stickykee.weathertheme.service.WeatherRefreshScheduler

class WeatherThemeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        WeatherRefreshScheduler.schedule(this)
    }
}
