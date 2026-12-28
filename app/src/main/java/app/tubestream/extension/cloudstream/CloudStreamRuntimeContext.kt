@file:Suppress("unused")

package app.tubestream.extension.cloudstream

import android.app.Activity
import android.content.Context
import android.util.Log
import com.lagradost.cloudstream3.AcraApplication
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.app
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Supplies the small set of Android app globals expected by CloudStream extensions.
 * TubeStream remains the host application and keeps ownership of navigation and playback.
 */
object CloudStreamRuntimeContext {
    private const val TAG = "TubeStreamCSRuntime"

    @Volatile private var applicationContext: Context? = null

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        synchronized(this) {
            if (applicationContext === appContext) return
            applicationContext = appContext

            AcraApplication.context = appContext
            CloudStreamApp.context = appContext

            // Give provider code a regular TLS-validating HTTP client. Do not silently
            // disable certificate validation or install a global trust-all manager.
            runCatching {
                app.baseClient = OkHttpClient.Builder()
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(35, TimeUnit.SECONDS)
                    .writeTimeout(20, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .retryOnConnectionFailure(true)
                    .build()
            }.onFailure {
                Log.w(TAG, "Could not configure CloudStream HTTP client; keeping library defaults.", it)
            }
        }
    }

    fun setActivity(activity: Activity?) {
        val context = applicationContext ?: activity?.applicationContext ?: return
        AcraApplication.context = context
        AcraApplication.setActivity(activity)
        CommonActivity.activity = activity
    }

    fun applicationContext(): Context? = applicationContext

    fun activity(): Activity? = AcraApplication.getActivity()
}
