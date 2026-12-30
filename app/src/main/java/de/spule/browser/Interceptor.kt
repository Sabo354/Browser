package de.spule.browser

import android.content.Context
import mozilla.components.browser.errorpages.ErrorPages
import mozilla.components.concept.engine.request.ErrorType
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.request.RequestInterceptor
import mozilla.components.feature.app.links.AppLinksInterceptor

/** Öffnet Links in passenden Apps und zeigt verständliche Fehlerseiten. */
class Interceptor(private val context: Context, private val settings: Settings) : RequestInterceptor {
    private val appLinks by lazy { AppLinksInterceptor(context, launchInApp = { settings.openInApps != "never" }) }

    override fun onLoadRequest(
        engineSession: EngineSession, uri: String, lastUri: String?, hasUserGesture: Boolean, isSameDomain: Boolean,
        isRedirect: Boolean, isDirectNavigation: Boolean, isSubframeRequest: Boolean,
    ) = appLinks.onLoadRequest(engineSession, uri, lastUri, hasUserGesture, isSameDomain, isRedirect, isDirectNavigation, isSubframeRequest)

    override fun onErrorRequest(session: EngineSession, errorType: ErrorType, uri: String?) =
        RequestInterceptor.ErrorResponse(ErrorPages.createUrlEncodedErrorPage(context, errorType, uri))
}
