package com.espitman.sdm.ui

import com.espitman.sdm.domain.PanelControl

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.ui.theme.*
import com.espitman.sdm.web.WebPanelRuntime

@Composable internal fun WebPanelSheet(onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val context = LocalContext.current
    val status by WebPanelRuntime.status.collectAsState()
    var devices by remember { mutableStateOf(false) }
    if (devices) {
        DevicesSheet({ devices = false }, onToast)
        return
    }
    var enabled by remember { mutableStateOf(WebPanelRuntime.enabled(context)) }
    var port by remember { mutableStateOf(WebPanelRuntime.port(context).toString()) }
    var code by remember { mutableStateOf(WebPanelRuntime.access.code()) }
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(Unit) {
        while (true) {
            WebPanelRuntime.access.expire()
            enabled = WebPanelRuntime.enabled(context)
            code = WebPanelRuntime.access.code()
            kotlinx.coroutines.delay(1_000)
        }
    }
    SettingsSheet(SdmIcons.Wifi, "LOCAL NETWORK", "Web panel", "Control SDM from a browser. Downloads stay on your phone.", onDismiss, true) {
        Column(Modifier.padding(top = 16.dp).heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ToggleRow(SdmIcons.Wifi, "Enable web panel", "Allow approved browsers on your network", enabled) { next ->
                if (next) {
                    val value = PanelControl.port(port)
                    if (value == null) { onToast(PanelControl.PORT_ERROR); return@ToggleRow }
                    runCatching { WebPanelRuntime.start(context, value); enabled = true }
                        .onFailure { onToast("Could not start the web panel") }
                } else { WebPanelRuntime.stop(context); enabled = false; code = null }
            }
            Text("LAN address", color = SdmMuted, fontSize = 11.sp)
            Text(status.address ?: status.error ?: "Enable the panel to get its address", color = if (status.address != null) SdmGoldHigh else SdmMuted, fontSize = 13.sp)
            if (status.address != null) WebPanelButton("Copy address") { clipboard.setText(AnnotatedString(status.address!!)); onToast("Address copied") }
            Text("Port", color = SdmMuted, fontSize = 11.sp)
            Surface(color = SdmSurface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, SdmLine)) {
                BasicTextField(port, { text -> if (text.length <= 5 && text.all(Char::isDigit)) port = text },
                    modifier = Modifier.fillMaxWidth().padding(13.dp), singleLine = true,
                    textStyle = TextStyle(color = SdmText, fontSize = 14.sp))
            }
            if (port != WebPanelRuntime.port(context).toString() ) WebPanelButton("Apply port", true) {
                val value = PanelControl.port(port)
                if (value == null) onToast(PanelControl.PORT_ERROR)
                else runCatching { WebPanelRuntime.setPort(context, value); onToast("Port updated") }.onFailure { onToast("Could not change the port") }
            }
            if (enabled) {
                Text("PAIRING", color = SdmGoldHigh, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("Approve a request on this phone or share a one-time code.", color = SdmMuted, fontSize = 11.sp)
                code?.let { Text(it.value.chunked(3).joinToString(" "), color = SdmText, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
                WebPanelButton(if (code == null) "Generate pairing code" else "Regenerate pairing code") { code = WebPanelRuntime.access.regenerateCode() }
                Text("Codes expire after two minutes and can be used once.", color = SdmMuted, fontSize = 10.sp)
            }
            if (status.running) {
                Text("SDM COMPANION", color = SdmGoldHigh, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("In Chrome on your computer, open the LAN address and go to Settings → Web panel → SDM Companion. The extension includes this LAN address. Open it and choose Connect to phone.", color = SdmMuted, fontSize = 11.sp)
                Text("Send links only · Up to 24 hours · Trusted networks only", color = SdmMuted, fontSize = 10.sp)
            }
            SettingsCard {
                ValueRow(SdmIcons.Browser, "Connected devices", "Review activity and revoke access", chevron = true) {
                    devices = true
                }
            }
            Text("Stopping the panel does not stop downloads.", color = SdmMuted, fontSize = 10.sp)
        }
    }
}

@Composable internal fun WebAccessApproval() {
    val requests by WebPanelRuntime.access.requests.collectAsState()
    val request = requests.firstOrNull() ?: return
    val decline = { WebPanelRuntime.access.deny(request.id) }
    key(request.id) {
        EdgeSheet(visible = true, dismiss = decline) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    if (request.linksOnly) "Allow link sharing?" else "Allow web panel access?",
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, color = SdmText,
                )
                SettingsCard {
                    ValueRow(SdmIcons.Browser, request.browser, request.address)
                }
                Text(
                    if (request.linksOnly)
                        "This extension can send download links for up to 24 hours. It can’t browse files or change settings."
                    else "This browser will have full control of SDM, including your downloads, files and settings.",
                    fontSize = 14.sp, lineHeight = 20.sp, color = SdmText,
                )
                Text(
                    "Only allow devices you trust. You can revoke access in Settings.",
                    fontSize = 12.sp, lineHeight = 17.sp, color = SdmMuted,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WebPanelButton("Decline", danger = true, modifier = Modifier.weight(1f), onClick = decline)
                    WebPanelButton("Allow", primary = true, modifier = Modifier.weight(1f)) {
                        WebPanelRuntime.access.approve(request.id)
                    }
                }
            }
        }
    }
}

@Composable private fun WebPanelButton(label: String, primary: Boolean = false, danger: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(color = if (primary) SdmGold else SdmSurface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, if (primary) SdmGold else SdmLine),
        modifier = modifier.heightIn(min = 44.dp).clickable(remember { MutableInteractionSource() }, null, onClick = onClick)) {
        Box(Modifier.padding(horizontal = 15.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, color = if (primary) androidx.compose.ui.graphics.Color(0xFF090909) else if (danger) androidx.compose.ui.graphics.Color(0xFFD98181) else SdmText,
                fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable private fun DevicesSheet(close: () -> Unit, toast: (String) -> Unit) {
    val access = WebPanelRuntime.access
    val devices by access.browsers.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var target by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            access.expire()
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(5000)
        }
    }
    EdgeSheet(true, close) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Connected devices", color=SdmText, fontSize=20.sp, fontWeight=FontWeight.Bold)
            if (devices.isEmpty()) {
                Text("No approved devices", color=SdmMuted)
            } else {
                SettingsCard {
                    Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())) {
                        devices.forEachIndexed { index, browser ->
                            if(index > 0) SettingDivider()
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                SettingIcon(if(browser.linksOnly) SdmIcons.Link else SdmIcons.Browser)
                                Column(Modifier.weight(1f)) {
                                    Text(browser.browser, color=SdmText, fontWeight=FontWeight.Bold, fontSize=13.sp)
                                    Text("${browser.address} · ${browser.scopeLabel}", color=SdmMuted, fontSize=11.sp)
                                    Text(browser.activityLabel(now), color=if(browser.isActive(now)) SdmGoldHigh else SdmMuted, fontSize=11.sp)
                                }
                                androidx.compose.material3.TextButton(onClick={ target=browser.id }) {
                                    Text("Revoke",color=SdmDanger,fontWeight=FontWeight.Bold,fontSize=12.sp)
                                }
                            }
                        }
                    }
                }
                if (target == null) WebPanelButton("Disconnect all",danger=true,modifier=Modifier.fillMaxWidth()) { target="all" }
                else {
                    val id = target!!
                    val label = devices.firstOrNull { it.id==id }?.browser
                    Text(if(id=="all") "Disconnect all devices?" else "Revoke access for ${label ?: "this device"}?", color=SdmText)
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        WebPanelButton("Cancel",modifier=Modifier.weight(1f)) { target=null }
                        WebPanelButton("Disconnect",danger=true,modifier=Modifier.weight(1f)) {
                            runCatching { access.disconnect(id) }.onFailure { toast("Could not revoke access") }
                            target=null
                        }
                    }
                }
            }
        }
    }
}
