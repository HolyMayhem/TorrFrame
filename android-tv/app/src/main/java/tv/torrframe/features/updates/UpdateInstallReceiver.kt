package tv.torrframe.features.updates

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import tv.torrframe.TorrFrameApplication

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updates = (context.applicationContext as TorrFrameApplication).graph.updates
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pending = goAsync()
                updates.packageReplaced(pending::finish)
            }
            UpdateManager.INSTALL_RESULT -> updates.installResult(intent)
        }
    }
}
