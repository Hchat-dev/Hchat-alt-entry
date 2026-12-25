package h.Hchat.reload

import android.app.Application
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class ReloadApplication : Application(), XposedServiceHelper.OnServiceListener {
    internal val services = MutableStateFlow<List<XposedService>>(emptyList())

    override fun onCreate() {
        super.onCreate()
        XposedServiceHelper.registerListener(this)
    }

    override fun onServiceBind(service: XposedService) {
        services.update { if (service in it) it else it + service }
    }

    override fun onServiceDied(service: XposedService) {
        services.update { it - service }
    }
}
