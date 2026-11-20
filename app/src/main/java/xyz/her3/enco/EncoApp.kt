package xyz.her3.enco

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import xyz.her3.enco.campus.CampusCardStore
import xyz.her3.enco.campus.CampusReminders

class EncoApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            CampusCardStore(this@EncoApp)
                .cards
                .distinctUntilChanged()
                .retryWhen { error, _ ->
                    Log.w("enco.campus.reminders", "无法读取校园卡片：${error.javaClass.simpleName}")
                    delay(5_000)
                    true
                }.collect {
                    CampusReminders.refresh(this@EncoApp)
                }
        }
    }
}
