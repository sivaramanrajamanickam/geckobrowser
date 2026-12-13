package app.geckobrowser

import android.app.Activity
import android.os.Bundle
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = GeckoView(this)
        val session = GeckoSession()
        session.open(GeckoRuntime.getDefault(this))
        view.setSession(session)
        session.loadUri("https://example.org")
        setContentView(view)
    }
}
