package com.espitman.sdm.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.data.ProtectedBackup
import com.espitman.sdm.ui.theme.*
import com.espitman.sdm.web.WebPanelRuntime
import kotlinx.coroutines.*

@Composable internal fun BackupPassword(label: String, value: String, error: String? = null, change: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(value, change, singleLine=true, label={ Text(label) },
        modifier=Modifier.fillMaxWidth(), shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp), isError=error!=null,
        colors=OutlinedTextFieldDefaults.colors(focusedBorderColor=SdmGold,unfocusedBorderColor=SdmLine),
        visualTransformation=if(visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),
        trailingIcon={ TextButton({ visible=!visible }) { Text(if(visible) "Hide" else "Show",color=SdmGoldHigh) } })
    if(error!=null) Text(error, color=SdmDanger, fontSize=12.sp)
}

@Composable internal fun BackupApprovalSheet() {
    val approvals = WebPanelRuntime.backupApproval
    val current by approvals.requests.collectAsState()
    val request = current ?: return
    key(request.token) {
        var password by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val close = { approvals.finish(request, null) }
        EdgeSheet(true, close, canDismiss=!busy) {
            Column(Modifier.fillMaxWidth().padding(16.dp).imePadding().verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(if(request.export) "Export backup" else "Verify backup",fontSize=20.sp,fontWeight=FontWeight.Bold,color=SdmText)
                Text(request.browser,color=SdmMuted)
                BackupPassword("Password", password, error) { password=it;error=null }
                if(request.export) {
                    BackupPassword("Confirm password", confirm) { confirm=it;error=null }
                    Text("Use at least 8 characters. Lost passwords cannot be recovered.",color=SdmMuted,fontSize=12.sp)
                } else Text("Verification creates a preview. Your data won’t change.",color=SdmMuted,fontSize=12.sp)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    ArchiveButton("Cancel",false,Modifier.weight(1f),!busy,close)
                    ArchiveButton(if(busy) "Working…" else if(request.export) "Export backup" else "Verify backup",
                        true,Modifier.weight(1f),!busy && password.isNotEmpty()) {
                        val input=password
                        busy=true
                        scope.launch {
                            try {
                                if(request.export) ProtectedBackup.validate(input,confirm)
                                val result = withContext(Dispatchers.IO) { request.operation(input) }
                                approvals.finish(request,result)
                            } catch(c: CancellationException) { throw c }
                            catch(e: IllegalArgumentException) { error=e.message }
                            catch(_: Exception) { error="Could not process backup" }
                            finally { busy=false }
                        }
                    }
                }
            }
        }
    }
}
