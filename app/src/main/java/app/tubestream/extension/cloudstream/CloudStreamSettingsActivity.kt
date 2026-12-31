package app.tubestream.extension.cloudstream

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager

/**
 * A see-through host for an extension's own settings. Extensions expect the AppCompat activity
 * CloudStream gives them, which the rest of TubeStream is not. It closes itself once the
 * extension's dialog or sheet is gone.
 */
class CloudStreamSettingsActivity : AppCompatActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val closeIfIdle = Runnable {
        val showing = supportFragmentManager.fragments.any {
            it.isAdded && (it is DialogFragment || it.view != null)
        }
        // A plain dialog keeps the window focus away from this activity
        if (!showing && hasWindowFocus() && !isFinishing) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Extension fragments can't be restored by the system, so start clean
        super.onCreate(null)
        val name = intent.getStringExtra(EXTRA_EXTENSION).orEmpty()
        val open = CloudStreamBridge.settingsHook(name)
        if (open == null) {
            finish()
            return
        }
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentDetached(fm: FragmentManager, f: Fragment) {
                    scheduleClose()
                }
            },
            false
        )
        CloudStreamRuntimeContext.setActivity(this)
        try {
            open(this)
        } catch (t: Throwable) {
            Log.e("TubeStreamCSSettings", "Could not open the settings of $name", t)
            Toast.makeText(this, "These settings couldn't be opened here.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) scheduleClose() else handler.removeCallbacks(closeIfIdle)
    }

    override fun onDestroy() {
        handler.removeCallbacks(closeIfIdle)
        super.onDestroy()
    }

    private fun scheduleClose() {
        handler.removeCallbacks(closeIfIdle)
        handler.postDelayed(closeIfIdle, 800)
    }

    companion object {
        const val EXTRA_EXTENSION = "extension"
    }
}
