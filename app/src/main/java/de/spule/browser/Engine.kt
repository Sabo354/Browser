package de.spule.browser

import android.content.Context
import android.util.Log
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebExtension

/** Eine Firefox-Engine pro App-Prozess, dazu die mitgelieferte Player-Erweiterung. */
object Engine {
    private var runtime: GeckoRuntime? = null
    lateinit var extension: GeckoResult<WebExtension>
        private set

    fun get(context: Context): GeckoRuntime = runtime ?: run {
        val settings = GeckoRuntimeSettings.Builder()
            .contentBlocking(
                ContentBlocking.Settings.Builder()
                    .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT)
                    .antiTracking(ContentBlocking.AntiTracking.STRICT)
                    .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                    .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                    .build()
            )
            .preferredColorScheme(GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM)
            .remoteDebuggingEnabled(BuildConfig.DEBUG)
            .consoleOutput(BuildConfig.DEBUG)
            .build()
        GeckoRuntime.create(context.applicationContext, settings).also { r ->
            runtime = r
            extension = r.webExtensionController.ensureBuiltIn("resource://android/assets/player/", "player@spule.app")
            extension.accept({}, { e -> Log.e("Spule", "Player-Erweiterung nicht geladen", e) })
        }
    }
}
