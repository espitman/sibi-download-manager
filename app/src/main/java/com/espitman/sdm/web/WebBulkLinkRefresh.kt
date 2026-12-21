package com.espitman.sdm.web

import android.content.Context

internal class WebBulkLinkRefresh(context: Context) :
    com.espitman.sdm.data.BulkLinkRefreshCommands(context, { WebPanelRuntime.access.browsers.value.map { it.id }.toSet() },
        { throw AccessDenied() })
