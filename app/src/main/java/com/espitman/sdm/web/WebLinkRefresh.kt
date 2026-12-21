package com.espitman.sdm.web

import android.content.Context

internal class WebLinkRefresh(context: Context, clock: () -> Long = System::currentTimeMillis) :
    com.espitman.sdm.data.LinkRefreshCommands(context, { WebPanelRuntime.access.browsers.value.map { it.id }.toSet() },
        { throw AccessDenied() }, clock)
