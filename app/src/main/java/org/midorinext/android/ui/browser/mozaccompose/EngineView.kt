package org.midorinext.android.ui.browser.mozaccompose

import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineView
import org.mozilla.geckoview.GeckoView


@Composable
fun EngineView(
    engine: Engine,
    modifier: Modifier = Modifier,
    contextMenuGestureState: ContextMenuGestureState? = null,
    features: @Composable BoxScope.(EngineView) -> Unit = {},
) {
    var engineView: EngineView? by remember { mutableStateOf(null) }
    val latestFeatures by rememberUpdatedState(features)
    DisposableEffect(engineView, contextMenuGestureState) {
        val geckoView = engineView?.asView()?.let(::findGeckoView)
        geckoView?.setOnTouchListener(contextMenuGestureState?.let(::ContextMenuTouchListener))
        onDispose {
            geckoView?.setOnTouchListener(null)
            if (geckoView != null) contextMenuGestureState?.cancel()
        }
    }

    // GeckoView must receive the exact bounds allocated by Compose. Keeping this explicit avoids
    // a content-sized AndroidView when its caller provides only parent-data (for example weight).
    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.matchParentSize(),
            factory = { context ->
                engine.createView(context).asView().apply {
                    this.isNestedScrollingEnabled = true
                    // Avoid SurfaceView's synchronous compositor resize during Compose layout.
                    findGeckoView(this)?.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
                }
            },
            update = { view ->
                engineView = view as EngineView
            }
        )

        engineView?.let {
            DisposableEffect(it) {
                org.midorinext.android.diagnostics.ScenarioMetrics.surface(it.asView())
                onDispose { org.midorinext.android.diagnostics.ScenarioMetrics.removeSurface(it.asView()) }
            }
            latestFeatures(it)
        }
    }
}

private fun findGeckoView(view: View): GeckoView? = when (view) {
    is GeckoView -> view
    is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findGeckoView(view.getChildAt(it)) }
    else -> null
}
