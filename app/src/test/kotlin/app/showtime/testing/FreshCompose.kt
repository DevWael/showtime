package app.showtime.testing

import androidx.compose.ui.platform.AndroidUiDispatcher
import org.junit.rules.ExternalResource
import org.robolectric.util.ReflectionHelpers
import kotlin.coroutines.ContinuationInterceptor

/**
 * For tests of the real activity, as the first rule. Compose keeps one dispatcher for as long as the process lives. When
 * the test before ended with work waiting, Robolectric threw that away, the dispatcher still waits for it, and nothing is
 * drawn any more.
 */
class FreshCompose : ExternalResource() {
    override fun before() {
        val dispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor]!!
        ReflectionHelpers.setField(dispatcher, "scheduledTrampolineDispatch", false)
        ReflectionHelpers.setField(dispatcher, "scheduledFrameDispatch", false)
    }
}
