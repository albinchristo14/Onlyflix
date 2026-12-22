package com.tamilyogi

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class TamilYogiPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(TamilYogiProvider())
    }
}
