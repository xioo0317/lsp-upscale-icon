package cn.hy.clipbridge

import android.Manifest
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.InputDialog
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.layout.Scaffold
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CouiTheme(darkTheme = isSystemInDarkTheme()) {
                PermissionGuideScreen()
            }
        }
    }
}

@Composable
private fun PermissionGuideScreen() {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var nonce by remember { mutableIntStateOf(0) }
    var showWriteDialog by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(TextFieldValue("")) }

    // 每秒刷新一次权限 / 服务 / 快照状态
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            tick++
        }
    }

    val key = tick + nonce
    val colors = CouiPageDefaults.themeColors()
    val notificationsGranted = remember(key) { notificationsEnabled(context) }
    val overlayGranted = remember(key) { Settings.canDrawOverlays(context) }
    val serviceRunning = remember(key) { BridgeService.running }
    val token = remember(key) { BridgeSettings.token(context) }
    val lastError = remember(key) { BridgeService.lastError }
    val snapshot = remember(key) { ClipStore.get().text() }
    val snapshotTime = remember(key) { ClipStore.get().time() }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) openNotificationSettings(context)
        nonce++
    }

    Scaffold(containerColor = colors.background) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .consumeWindowInsets(padding)
                .padding(bottom = 32.dp)
        ) {
            Text(
                text = "剪贴桥",
                kind = CouiTextKind.HomeTitle,
                color = colors.title,
                textAlign = TextAlign.Start,
                modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 16.dp, bottom = 4.dp)
            )
            Text(
                text = "给脚本与第三方程序提供剪贴板通道。先把下面的权限配置好，通道才能稳定工作。",
                kind = CouiTextKind.ItemSummary,
                color = colors.summary,
                textAlign = TextAlign.Start,
                modifier = Modifier.padding(horizontal = 32.dp)
            )

            Group(
                title = "权限引导",
                footer = "悬浮窗权限用于后台实时读取（live）；写入通道不依赖它。",
                colors = colors
            ) {
                Item(
                    title = { Text(text = "通知权限", kind = CouiTextKind.ItemTitle) },
                    summary = {
                        Text(
                            text = "通道常驻的前台服务通知，Android 13+ 需要授权",
                            kind = CouiTextKind.ItemSummary
                        )
                    },
                    trailing = {
                        Text(
                            text = if (notificationsGranted) "已授权" else "去开启",
                            kind = CouiTextKind.ItemValue,
                            color = if (notificationsGranted) colors.summary else colors.accent
                        )
                    },
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 33
                            && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            openNotificationSettings(context)
                        }
                    }
                )
                Divider()
                Item(
                    title = { Text(text = "悬浮窗权限", kind = CouiTextKind.ItemTitle) },
                    summary = {
                        Text(
                            text = "允许后台拉起透明页面，实时读取剪贴板",
                            kind = CouiTextKind.ItemSummary
                        )
                    },
                    trailing = {
                        Text(
                            text = if (overlayGranted) "已授权" else "去开启",
                            kind = CouiTextKind.ItemValue,
                            color = if (overlayGranted) colors.summary else colors.accent
                        )
                    },
                    onClick = { openOverlaySettings(context) }
                )
            }

            Group(
                title = "通道",
                footer = lastError.ifEmpty { null },
                colors = colors
            ) {
                Item(
                    title = { Text(text = "HTTP 服务", kind = CouiTextKind.ItemTitle) },
                    summary = {
                        Text(
                            text = "http://127.0.0.1:${BridgeSettings.PORT}",
                            kind = CouiTextKind.ItemSummary
                        )
                    },
                    trailing = {
                        Text(
                            text = if (serviceRunning) "运行中" else "已停止",
                            kind = CouiTextKind.ItemValue,
                            color = if (serviceRunning) colors.summary else colors.accent
                        )
                    },
                    onClick = {
                        toggleService(context)
                        nonce++
                    }
                )
                Divider()
                Item(
                    title = { Text(text = "访问令牌", kind = CouiTextKind.ItemTitle) },
                    summary = {
                        Text(
                            text = "点按复制，脚本请求时需携带",
                            kind = CouiTextKind.ItemSummary
                        )
                    },
                    trailing = { Text(text = token, kind = CouiTextKind.ItemValue) },
                    onClick = {
                        writeClipboard(context, token)
                        toast(context, "令牌已复制")
                        nonce++
                    }
                )
            }

            Group(
                title = "剪贴板",
                footer = "Android 10+ 后台无法读取剪贴板：快照只在 App 位于前台时更新。",
                colors = colors
            ) {
                Item(
                    title = { Text(text = "最近快照", kind = CouiTextKind.ItemTitle) },
                    summary = {
                        Text(
                            text = if (snapshot.isEmpty()) "（空）" else snapshot,
                            kind = CouiTextKind.ItemSummary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailing = {
                        Text(
                            text = if (snapshotTime == 0L) "读取" else formatTime(snapshotTime),
                            kind = CouiTextKind.ItemValue,
                            color = colors.accent
                        )
                    },
                    onClick = {
                        readClipboard(context)
                        nonce++
                    }
                )
                Divider()
                Item(
                    title = { Text(text = "写入剪贴板", kind = CouiTextKind.ItemTitle) },
                    summary = {
                        Text(
                            text = "手动输入文本并写入系统剪贴板",
                            kind = CouiTextKind.ItemSummary
                        )
                    },
                    trailing = {
                        Text(
                            text = "写入",
                            kind = CouiTextKind.ItemValue,
                            color = colors.accent
                        )
                    },
                    onClick = {
                        draft = TextFieldValue("")
                        showWriteDialog = true
                    }
                )
            }

            Text(
                text = "UI：COUI-Kit · 需要 Android 12+",
                kind = CouiTextKind.GroupFooter,
                color = colors.summary,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp, bottom = 8.dp)
            )
        }
    }

    InputDialog(
        value = draft,
        onValueChange = { draft = it },
        onDismissRequest = { showWriteDialog = false },
        title = "写入剪贴板",
        placeholder = "输入要写入的文本",
        clearContentDescription = "清空输入",
        confirmAction = CouiDialogAction(
            text = "写入",
            onClick = {
                writeClipboard(context, draft.text)
                showWriteDialog = false
                nonce++
            },
            enabled = draft.text.isNotEmpty(),
            style = CouiDialogActionStyle.Primary
        ),
        dismissAction = CouiDialogAction("取消", { showWriteDialog = false }),
        visible = showWriteDialog
    )
}

// ------------------------------------------------------------------ 权限与通道

private fun notificationsEnabled(context: Context): Boolean {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (!manager.areNotificationsEnabled()) {
        return false
    }
    return if (Build.VERSION.SDK_INT >= 33) {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    runCatching { context.startActivity(intent) }
        .onFailure { toast(context, "无法打开通知设置") }
}

private fun openOverlaySettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    )
    runCatching { context.startActivity(intent) }
        .onFailure { toast(context, "无法打开悬浮窗设置") }
}

private fun toggleService(context: Context) {
    if (BridgeService.running) {
        context.stopService(Intent(context, BridgeService::class.java))
    } else {
        context.startForegroundService(Intent(context, BridgeService::class.java))
    }
}

private fun readClipboard(context: Context) {
    runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = manager.primaryClip
        val text = if (clip == null || clip.itemCount == 0) {
            ""
        } else {
            clip.getItemAt(0).coerceToText(context).toString()
        }
        ClipStore.get().update(text, "app")
    }
}

private fun writeClipboard(context: Context, text: String) {
    runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("ClipBridge", text))
        ClipStore.get().update(text, "app")
    }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))

private fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
