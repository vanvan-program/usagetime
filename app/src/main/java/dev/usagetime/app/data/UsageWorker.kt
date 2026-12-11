package dev.usagetime.app.data

import android.content.*
import androidx.work.*
import dev.usagetime.app.UsageTimeApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class UsageWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    override suspend fun doWork():Result=try {
        if(!applicationContext.getSystemService(android.os.UserManager::class.java).isUserUnlocked)throw SyncUnavailable("用户解锁后补记")
        val app=applicationContext as UsageTimeApplication
        app.startupWorkGate.awaitReportIfLaunching()
        val store=app.store
        if (store.recording && store.permitted() && store.collect() == COLLECTION_SAVED) {
            store.prepareTodayPreview()
            dev.usagetime.app.UsageWidgetProvider.requestUpdate(applicationContext)
        }
        Result.success()
    }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:SyncUnavailable){if(runAttemptCount<5)Result.retry()else Result.failure()}catch(_:SecurityException){Result.success()}catch(_:Exception){if(runAttemptCount<3)Result.retry()else Result.failure()}
}
class RescheduleReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        val pending=goAsync()
        val appContext=context.applicationContext
        val action=intent.action
        val scope=(appContext as? UsageTimeApplication)?.observationScope
        if(scope!=null){
            scope.launch(Dispatchers.IO){
                try{runCatching{usageWorkScheduler(appContext).onBroadcast(action)}}
                finally{pending?.finish()}
            }
        }else{
            try{runCatching{usageWorkScheduler(appContext).onBroadcast(action)}}
            finally{pending?.finish()}
        }
    }
}
