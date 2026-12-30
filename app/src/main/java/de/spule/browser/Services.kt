package de.spule.browser

import mozilla.components.feature.downloads.AbstractFetchDownloadService
import mozilla.components.feature.downloads.DefaultFileSizeFormatter
import mozilla.components.feature.downloads.DefaultPackageNameProvider
import mozilla.components.feature.downloads.DownloadEstimator
import mozilla.components.feature.downloads.filewriter.DefaultDownloadFileWriter
import mozilla.components.feature.media.service.AbstractMediaSessionService
import mozilla.components.concept.base.crash.CrashReporting
import mozilla.components.support.utils.DefaultDateTimeProvider

class DownloadService : AbstractFetchDownloadService() {
    override val httpClient by lazy { components.client }
    override val store by lazy { components.store }
    override val notificationsDelegate by lazy { components.notifications }
    override val packageNameProvider by lazy { DefaultPackageNameProvider(applicationContext) }
    override val fileSizeFormatter by lazy { DefaultFileSizeFormatter(applicationContext) }
    override val downloadEstimator by lazy { DownloadEstimator(DefaultDateTimeProvider()) }
    override val downloadFileUtils by lazy { components.downloadFiles }
    override val downloadFileWriter by lazy { DefaultDownloadFileWriter(applicationContext, downloadFileUtils) }
}

class MediaService : AbstractMediaSessionService() {
    override val store by lazy { components.store }
    override val crashReporter: CrashReporting? = null
    override val notificationsDelegate by lazy { components.notifications }
}
