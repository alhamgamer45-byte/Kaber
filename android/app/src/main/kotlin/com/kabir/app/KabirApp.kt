package com.kabir.app

import android.app.Application
import android.content.Context
import com.kabir.app.engine.KabirEngine

/** One engine per process, shared by the full app and the floating assistant. */
class KabirApp : Application() {
    val engine: KabirEngine by lazy { KabirEngine(this) }
}

val Context.engine: KabirEngine get() = (applicationContext as KabirApp).engine
