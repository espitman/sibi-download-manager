@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
package com.espitman.sdm.ui

import android.hardware.fingerprint.FingerprintManager
import android.os.CancellationSignal
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.espitman.sdm.data.AppLock
import com.espitman.sdm.data.LockOptions
import com.espitman.sdm.ui.theme.*
import kotlinx.coroutines.*

@Composable internal fun LockSettings() {
    val context = LocalContext.current
    val options by AppLock.options.collectAsState()
    var action by remember { mutableStateOf("") }
    val fingerprint = remember { runCatching {
        context.getSystemService(FingerprintManager::class.java)?.hasEnrolledFingerprints() == true
    }.getOrDefault(false) }
    SettingsGroup("PRIVACY & SECURITY") {
        ToggleRow(SdmIcons.Lock,"App lock","Require a PIN to open SDM",options.enabled) {
            action = if (it) "Create PIN" else "Disable app lock"
        }
        if (options.enabled) {
            SettingDivider()
            if (fingerprint || options.fingerprint) {
                ToggleRow(SdmIcons.Finger,"Fingerprint","Unlock with your fingerprint",options.fingerprint) {
                    if (it) action = "Enable fingerprint" else AppLock.save(options.copy(fingerprint = false))
                }
            } else ValueRow(SdmIcons.Finger,"Fingerprint","Set up a fingerprint on your phone first")
            SettingDivider()
            ValueRow(SdmIcons.Keypad,"Change PIN","Update your six-digit PIN",chevron = true) { action = "Change PIN" }
            SettingDivider()
            ValueRow(SdmIcons.Schedule,"Auto-lock","After leaving SDM")
            Row(Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,bottom=12.dp), horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                listOf(0,1,5,15).forEach { time ->
                    val active = options.minutes == time
                    Surface(Modifier.weight(if(time==0) 1.65f else 1f).heightIn(min=44.dp)
                        .semantics { selected = active }.clickable { AppLock.save(options.copy(minutes=time)) },
                        shape=RoundedCornerShape(10.dp), color=if(active) SdmGold else SdmSurface,
                        border=BorderStroke(1.dp, if(active) SdmGold else SdmLine)) {
                        Box(contentAlignment=Alignment.Center) {
                            Text(if(time==0) "Immediately" else "$time min",fontWeight=FontWeight.Bold,
                                fontSize=11.sp,color=if(active) androidx.compose.ui.graphics.Color.Black else SdmText)
                        }
                    }
                }
            }
            SettingDivider()
            ToggleRow(SdmIcons.Notifications,"Hide notification details","Hide file names and progress",options.hide) {
                AppLock.save(options.copy(hide=it))
                com.espitman.sdm.notification.TransferNotificationCoordinator(context).refreshPrivacy()
            }
        }
    }
    Text("App lock doesn’t restrict file manager access or disconnect approved browsers.",
        color=SdmMuted,fontSize=11.sp,modifier=Modifier.padding(10.dp))
    if (action.isNotEmpty()) Dialog({action=""}, properties=DialogProperties(
        usePlatformDefaultWidth=false, securePolicy=SecureFlagPolicy.SecureOn)) {
        PinScreen(action) { action="" }
    }
}

@Composable internal fun PinScreen(action: String = "Unlock SDM", close: () -> Unit = {}) {
    val unlock = action == "Unlock SDM"
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val options by AppLock.options.collectAsState()
    var stage by remember { mutableStateOf(action) }
    var digits by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val fingerprintEnabled = unlock && options.fingerprint
    val view = LocalView.current
    var retry by remember { mutableIntStateOf(0) }
    if (fingerprintEnabled) DisposableEffect(view, retry) {
        val lifecycle = requireNotNull(view.findViewTreeLifecycleOwner()).lifecycle
        var active: CancellationSignal? = null
        fun stop() {
            active?.cancel()
            active = null
        }
        fun start() {
            if (active != null) return
            val attempt = CancellationSignal()
            active = attempt
            fun current() = active === attempt && !attempt.isCanceled &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            runCatching {
                val sensor = requireNotNull(context.getSystemService(FingerprintManager::class.java))
                check(sensor.hasEnrolledFingerprints())
                sensor.authenticate(null, attempt, 0, object : FingerprintManager.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: FingerprintManager.AuthenticationResult) {
                        if (current()) AppLock.unlock()
                    }
                    override fun onAuthenticationError(code: Int, text: CharSequence) {
                        if (current()) message = "Use your PIN"
                    }
                    override fun onAuthenticationFailed() {
                        if (current()) message = "Try again or use your PIN"
                    }
                }, null)
            }.onFailure { message = "Use your PIN" }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> start()
                Lifecycle.Event.ON_PAUSE -> stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stop()
        }
    }
    fun submit(pin: String) {
        busy=true
        scope.launch {
            try {
                when (stage) {
                    "Create PIN" -> { first=pin; stage="Confirm PIN" }
                    "Confirm PIN" -> if (first != pin) {
                        message="PINs don’t match. Try again."
                        stage="Create PIN"
                    } else {
                        AppLock.save(options.copy(enabled=true),pin)
                        close()
                    }
                    else -> if (!withContext(Dispatchers.IO) { AppLock.verify(pin) }) {
                        message="Incorrect PIN"
                    } else when (stage) {
                        "Unlock SDM" -> AppLock.unlock()
                        "Change PIN" -> stage="Create PIN"
                        "Disable app lock" -> {
                            AppLock.save(LockOptions())
                            if (options.hide) com.espitman.sdm.notification.TransferNotificationCoordinator(context).refreshPrivacy()
                            close()
                        }
                        "Enable fingerprint" -> { AppLock.save(options.copy(fingerprint=true)); close() }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = if (e.message?.startsWith("Too many")==true) e.message!! else "Could not verify PIN" }
            finally { digits=""; busy=false }
        }
    }
    Column(Modifier.fillMaxSize().background(SdmBackground).systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Text("SD",Modifier.border(1.dp,SdmGold,RoundedCornerShape(14.dp)).padding(14.dp),color=SdmGoldHigh,fontSize=18.sp,fontWeight=FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        Text(stage,color=SdmText,fontSize=24.sp,fontWeight=FontWeight.Bold)
        Text(when(stage) {
            "Create PIN" -> "Choose a six-digit PIN"
            "Confirm PIN" -> "Enter it again"
            else -> if (fingerprintEnabled) "Use your fingerprint or enter your PIN" else "Enter your PIN"
        },color=SdmMuted,modifier=Modifier.padding(10.dp))
        Row(Modifier.padding(14.dp),horizontalArrangement=Arrangement.spacedBy(17.dp)) {
            repeat(6) { Box(Modifier.size(12.dp).then(if(it<digits.length) Modifier.background(SdmGoldHigh,CircleShape) else Modifier.border(1.dp,SdmMuted,CircleShape))) }
        }
        Text(message,Modifier.heightIn(min=36.dp),fontSize=13.sp,color=SdmDanger)
        listOf("123","456","789","F0X").forEach { row ->
            Row(horizontalArrangement=Arrangement.spacedBy(24.dp),modifier=Modifier.padding(vertical=6.dp)) {
                row.forEach { ch ->
                    if(ch=='F' && !fingerprintEnabled) Spacer(Modifier.size(64.dp))
                    else Surface(onClick={
                        message=""
                        when(ch) {
                            'X' -> digits=digits.dropLast(1)
                            'F' -> retry++
                            else -> { digits+=ch; if(digits.length==6) submit(digits) }
                        }
                    }, enabled=!busy,shape=CircleShape,color=SdmSurface,modifier=Modifier.size(64.dp)) {
                        Box(contentAlignment=Alignment.Center) {
                            when(ch) {
                                'F' -> Icon(SdmIcons.Finger,"Fingerprint",tint=SdmGoldHigh)
                                'X' -> Icon(SdmIcons.Erase,"Delete digit",tint=SdmGoldHigh)
                                else -> Text(ch.toString(),fontSize=23.sp,color=SdmText,fontWeight=FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        if(!unlock) TextButton(onClick=close) { Text("Cancel",color=SdmGoldHigh) }
    }
}
