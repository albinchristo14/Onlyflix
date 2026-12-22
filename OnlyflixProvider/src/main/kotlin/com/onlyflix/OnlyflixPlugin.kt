package com.onlyflix

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class OnlyflixPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(OnlyflixProvider())
    }
}
