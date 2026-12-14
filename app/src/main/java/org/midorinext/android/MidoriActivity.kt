package org.midorinext.android

import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.viewmodel.CreationExtras
import org.midorinext.android.ext.withoutIntentDefaultArgs
import org.midorinext.android.ui.theme.enableEdgeToEdgeBeforeAndroid15

open class MidoriActivity: AppCompatActivity() {
    private var imm: InputMethodManager? = null
    private var onKeyboardHiddenCallback: (() -> Unit)? = null
    private var rootView: View? = null

    override val defaultViewModelCreationExtras: CreationExtras
        get() = super.defaultViewModelCreationExtras.withoutIntentDefaultArgs()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.enableEdgeToEdgeBeforeAndroid15()
        imm = ContextCompat.getSystemService(this, InputMethodManager::class.java)
    }

    fun bindRootView(v: View) {
        rootView = v
        ViewCompat.setOnApplyWindowInsetsListener(v) { view, insets ->
            if (!insets.isVisible(WindowInsetsCompat.Type.ime())) {
                onKeyboardHiddenCallback?.invoke()
            }
            ViewCompat.onApplyWindowInsets(view, insets)
        }
    }

    fun forceHideKeyboard() {
        rootView?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    fun registerOnKeyboardHiddenCallback(callback: () -> Unit) {
        onKeyboardHiddenCallback = callback
    }

    fun unregisterOnKeyboardHiddenCallback() {
        onKeyboardHiddenCallback = null
    }

    fun quit() {
        // Let Android keep or reclaim the cached process. Killing it explicitly skips normal
        // lifecycle cleanup and guarantees a slower cold start the next time Midori opens.
        finishAndRemoveTask()
    }
}
