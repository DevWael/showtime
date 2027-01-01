package app.showtime

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.showtime.core.nav.RealAppGraph

class ShowtimeApp : Application() {
    lateinit var graph: RealAppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = RealAppGraph(this)
        graph.modules.all.forEach { it.onAppStart() }
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    graph.volume.refresh()
                    graph.modules.all.forEach { it.onForeground() }
                }

                override fun onStop(owner: LifecycleOwner) = graph.modules.all.forEach { it.onBackground() }
            },
        )
    }
}
