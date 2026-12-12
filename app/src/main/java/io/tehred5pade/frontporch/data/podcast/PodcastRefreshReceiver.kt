package io.tehred5pade.frontporch.data.podcast

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.tehred5pade.frontporch.FrontPorchApp
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import java.io.File

/** Refreshes subscribed podcasts at 12am/12pm and restores the alarm after boot/update. */
class PodcastRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val isRefresh = intent.action == PodcastUpdateScheduler.ACTION_REFRESH
        val isReschedule = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!isRefresh && !isReschedule) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val appContext = context.applicationContext
                val settings = UserSettingsRepository(appContext).settingsFlow.first()
                if (isRefresh && settings.podcastAutoRefreshEnabled) {
                    val app = appContext as FrontPorchApp
                    val dao = FrontPorchDatabase.getDatabase(appContext).podcastDao()
                    val repository = ApplePodcastRepository(app.apiHttpClient, dao)
                    val downloadJobs = mutableListOf<Job>()
                    val scope = this
                    repository.onNewEpisodesDiscovered = { discovered ->
                        downloadJobs += scope.launch {
                            discovered.forEach { episode ->
                                runCatching {
                                    val ok = ApplePodcastRepository.downloadEpisodeMedia(
                                        okHttpClient = app.okHttpClient,
                                        context = appContext,
                                        episodeId = episode.episodeId,
                                        mediaUrl = episode.mediaUrl
                                    ) { _, _ -> }
                                    if (ok) {
                                        val file = File(appContext.filesDir, ApplePodcastRepository.podcastFileName(episode.episodeId))
                                        dao.updateEpisodeLocalPath(episode.episodeId, file.absolutePath)
                                    }
                                }
                            }
                        }
                    }
                    repository.refreshSubscriptions()
                    downloadJobs.joinAll()
                }
                PodcastUpdateScheduler.configure(appContext, settings.podcastAutoRefreshEnabled)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
