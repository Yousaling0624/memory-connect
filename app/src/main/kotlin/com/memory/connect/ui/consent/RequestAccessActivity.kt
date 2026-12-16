package com.memory.connect.ui.consent

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.memory.connect.AppGraph
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.sdk.MemoryContract
import com.memory.connect.ui.theme.MemoryTheme
import com.memory.connect.util.PackageSignatures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

class RequestAccessActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = AppGraph.from(this)
        val requestId = intent.getStringExtra(MemoryContract.EXTRA_REQUEST_ID).orEmpty()
        val request = graph.access.findAccessRequest(requestId)
        val callerPackage = request?.packageName.orEmpty()
        val storedCert = request?.certSha256.orEmpty()
        val actualCert = if (callerPackage.isNotBlank()) {
            PackageSignatures.sha256(packageManager, callerPackage).orEmpty()
        } else {
            ""
        }
        val certValid = request != null && storedCert.isNotBlank() && actualCert.isNotBlank() &&
            MessageDigest.isEqual(
                storedCert.lowercase().toByteArray(Charsets.UTF_8),
                actualCert.lowercase().toByteArray(Charsets.UTF_8),
            )
        val validRequest = request?.takeIf { certValid }
        val requestedScopes = MemoryScope.parseAll(request?.scopes.orEmpty())
            .ifEmpty { setOf(MemoryScope.BASIC) }
        val appLabel = runCatching {
            val info = packageManager.getApplicationInfo(callerPackage, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(callerPackage.ifBlank { "未知应用" })
        val appIcon: ImageBitmap? = runCatching {
            packageManager.getApplicationIcon(callerPackage).toBitmap(128, 128).asImageBitmap()
        }.getOrNull()

        setContent {
            MemoryTheme(dynamicColor = graph.preferences.dynamicColor) {
                var sensitive by rememberSaveable { mutableStateOf(false) }
                var media by rememberSaveable { mutableStateOf(false) }
                var saving by remember { mutableStateOf(false) }
                var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
                val scope = rememberCoroutineScope()
                val context = LocalContext.current
                Scaffold(
                    topBar = {
                        CenterAlignedTopAppBar(
                            title = { Text("应用授权") },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                            ),
                        )
                    },
                ) { padding ->
                    if (validRequest == null) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(padding)
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(56.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.height(16.dp))
                            Text("授权请求无效", style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "调用方应用签名校验失败，Memory Connect 没有授予任何权限。",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(24.dp))
                            Button(onClick = {
                                setResult(RESULT_CANCELED)
                                finish()
                            }) { Text("关闭") }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(padding)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                        ) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(20.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(64.dp),
                                    ) {
                                        if (appIcon != null) {
                                            Image(
                                                bitmap = appIcon,
                                                contentDescription = null,
                                                modifier = Modifier.padding(10.dp),
                                            )
                                        } else {
                                            Icon(
                                                Icons.Rounded.Apps,
                                                contentDescription = null,
                                                modifier = Modifier.padding(14.dp),
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            appLabel,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            callerPackage,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(24.dp))
                            Text(
                                "请求只读访问你的 Memory Connect 记忆",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(12.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ),
                            ) {
                                ListItem(
                                    supportingContent = {
                                        Text("摘要、原文、时间、来源、关键词、合集与标签")
                                    },
                                    leadingContent = {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    },
                                    colors = androidx.compose.material3.ListItemDefaults.colors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    ),
                                ) { Text("基础记忆（始终包含）") }
                            }
                            if (MemoryScope.SENSITIVE in requestedScopes) {
                                Spacer(Modifier.height(12.dp))
                                ScopeSwitchCard(
                                    title = "个人敏感记录",
                                    description = "账单、取件码、地址、实体、日程与个人记录",
                                    checked = sensitive,
                                    onCheckedChange = { sensitive = it },
                                )
                            }
                            if (MemoryScope.MEDIA in requestedScopes) {
                                Spacer(Modifier.height(12.dp))
                                ScopeSwitchCard(
                                    title = "截图与附件媒体",
                                    description = "读取截图和图片附件；不包含未勾选的其他类别",
                                    checked = media,
                                    onCheckedChange = { media = it },
                                )
                            }
                            Spacer(Modifier.height(20.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "此应用只能读取你允许的范围，不能写入或删除数据。你可以随时在 Memory Connect → 共享 → 应用授权 中撤销授权。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (errorMessage != null) {
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = errorMessage ?: "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            Spacer(Modifier.height(24.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                runCatching {
                                                    graph.access.finishAccessRequest(validRequest.id)
                                                }
                                            }
                                            setResult(RESULT_CANCELED, Intent().apply {
                                                putExtra(MemoryContract.EXTRA_GRANTED, false)
                                            })
                                            finish()
                                        }
                                    },
                                    enabled = !saving,
                                    modifier = Modifier.weight(1f),
                                ) { Text("拒绝") }
                                Button(
                                    onClick = {
                                        saving = true
                                        errorMessage = null
                                        val approved = buildSet {
                                            add(MemoryScope.BASIC)
                                            if (sensitive) add(MemoryScope.SENSITIVE)
                                            if (media) add(MemoryScope.MEDIA)
                                        }
                                        scope.launch {
                                            val error = withContext(Dispatchers.IO) {
                                                try {
                                                    val fresh = graph.access.findAccessRequest(validRequest.id)
                                                    if (fresh == null) {
                                                        "授权请求已过期或已处理，请回到应用重新发起"
                                                    } else if (fresh.packageName != callerPackage ||
                                                        !MessageDigest.isEqual(
                                                            fresh.certSha256.lowercase().toByteArray(Charsets.UTF_8),
                                                            actualCert.lowercase().toByteArray(Charsets.UTF_8),
                                                        )
                                                    ) {
                                                        "调用方应用签名发生变化，已取消授权"
                                                    } else {
                                                        graph.access.upsertAppGrant(
                                                            packageName = callerPackage,
                                                            certSha256 = actualCert,
                                                            clientName = appLabel,
                                                            scopes = approved,
                                                        )
                                                        graph.access.finishAccessRequest(fresh.id)
                                                        null
                                                    }
                                                } catch (failure: Throwable) {
                                                    failure.message ?: "保存授权失败，请重试"
                                                }
                                            }
                                            if (error != null) {
                                                errorMessage = error
                                                saving = false
                                            } else {
                                                setResult(RESULT_OK, Intent().apply {
                                                    putExtra(MemoryContract.EXTRA_GRANTED, true)
                                                    putStringArrayListExtra(
                                                        MemoryContract.EXTRA_GRANTED_SCOPES,
                                                        ArrayList(MemoryScope.toWire(approved)),
                                                    )
                                                })
                                                finish()
                                            }
                                        }
                                    },
                                    enabled = !saving,
                                    modifier = Modifier.weight(1f),
                                ) { Text(if (saving) "正在保存…" else "允许") }
                            }
                            Spacer(Modifier.height(12.dp))
                            Spacer(Modifier.navigationBarsPadding())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopeSwitchCard(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        ListItem(
            supportingContent = { Text(description) },
            trailingContent = {
                Switch(checked = checked, onCheckedChange = onCheckedChange)
            },
            colors = androidx.compose.material3.ListItemDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        ) { Text(title) }
    }
}

