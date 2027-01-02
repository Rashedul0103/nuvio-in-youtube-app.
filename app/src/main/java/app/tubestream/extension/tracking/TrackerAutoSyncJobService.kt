package app.tubestream.extension.tracking

import android.app.job.JobParameters
import android.app.job.JobService

/**
 * Lightweight periodic background sync job scheduled via Android JobScheduler
 * when Tracking Auto sync is enabled and at least one tracker is connected.
 */
class TrackerAutoSyncJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        TrackerSyncManager.runAutoSyncFromJob(applicationContext) {
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
