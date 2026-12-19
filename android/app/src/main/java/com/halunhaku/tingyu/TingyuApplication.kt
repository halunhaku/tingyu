package com.halunhaku.tingyu

import android.app.Application
import com.halunhaku.tingyu.di.AppContainer

/** Process-wide owner of the manual dependency graph. */
class TingyuApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
