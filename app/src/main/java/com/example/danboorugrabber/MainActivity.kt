package com.example.danboorugrabber

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                DanbooruGrabberScreen()
            }
        }
    }
}

private data class RatingOption(val code: String, val folder: String, val label: String)

private data class DanbooruPost(
    val id: Long,
    val ext: String,
    val fileUrl: String?,
    val isMediaOrZip: Boolean
)

private enum class DownloadResult {
    SAVED,
    SKIPPED,
    FAILED
}

private const val USER_AGENT = "DanbooruGrabberAndroid/1.0 (Termux-Actions)"
private val MEDIA_OR_ZIP_EXTS = setOf("mp4", "webm", "zip", "ugoira")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DanbooruGrabberScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }

    var tag1 by remember { mutableStateOf("") }
    var tag2 by remember { mutableStateOf("") }
    var selectedRating by remember { mutableStateOf("e") }
    var limitText by remember { mutableStateOf("10") }
    var includeMediaAndZip by remember { mutableStateOf(true) }
    var autoNoMedia by remember { mutableStateOf(true) }
    var lowBandwidthMode by remember { mutableStateOf(true) }

    var doneCount by remember { mutableIntStateOf(0) }
    var skipCount by remember { mutableIntStateOf(0) }
    var failCount by remember { mutableIntStateOf(0) }
    var targetTotal by remember { mutableIntStateOf(0) }
    var currentStatus by remember { mutableStateOf("待機中（儲存至 Download/danbooru/<分級>）") }

    val logs = remember { mutableStateListOf<String>() }
    val ratings = listOf(
        RatingOption("g", "general", "General"),
        RatingOption("s", "sensitive", "Sensitive"),
        RatingOption("q", "questionable", "Questionable"),
        RatingOption("e", "explicit", "Explicit")
    )
    val currentRatingOpt = ratings.firstOrNull { it.code == selectedRating } ?: ratings[3]
    val quickTags = listOf("1girl", "solo", "scenery", "cat_ears", "original")

    val legacyPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        logs.add(0, if (granted) "已取得儲存權限" else "未取得儲存權限")
    }

    fun hasStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
                context.startActivity(intent)
            }.onFailure {
                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            legacyPermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    fun pushLog(msg: String) {
        if (logs.size >= 140) logs.removeAt(logs.lastIndex)
        logs.add(0, msg)
    }

    fun appendTag(tag: String) {
        if (tag1.isBlank()) tag1 = tag
        else if (tag2.isBlank() && tag2 != tag) tag2 = tag
        else tag1 = tag
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Danbooru Grabber", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (lowBandwidthMode) "3M 節流模式：逾時保護 / 串流寫檔" else "標準模式",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    OutlinedButton(
                        onClick = { logs.clear() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Text("清 Log")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("查詢與篩選", style = MaterialTheme.typography.titleMedium)

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = tag1,
                                onValueChange = { tag1 = it.trim() },
                                label = { Text("標籤 1") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = tag2,
                                onValueChange = { tag2 = it.trim() },
                                label = { Text("標籤 2（選填）") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            quickTags.forEach { tag ->
                                FilterChip(
                                    selected = tag1 == tag || tag2 == tag,
                                    onClick = { appendTag(tag) },
                                    label = { Text(tag) }
                                )
                            }
                        }

                        Text("分級子資料夾（rating:）", style = MaterialTheme.typography.labelLarge)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ratings.forEach { opt ->
                                FilterChip(
                                    selected = selectedRating == opt.code,
                                    onClick = { selectedRating = opt.code },
                                    label = { Text("${opt.code} · ${opt.label}") }
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = limitText,
                                onValueChange = { limitText = it.filter(Char::isDigit).take(3) },
                                label = { Text("數量") },
                                singleLine = true,
                                modifier = Modifier.weight(0.45f)
                            )
                            Column(modifier = Modifier.weight(0.55f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("影音 / zip", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = includeMediaAndZip,
                                        onCheckedChange = { includeMediaAndZip = it }
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("自動 .nomedia", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = autoNoMedia,
                                        onCheckedChange = { autoNoMedia = it }
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("3M 節流（單線程＋慢速退避）", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = lowBandwidthMode,
                                onCheckedChange = { lowBandwidthMode = it }
                            )
                        }

                        if (!hasStorageAccess()) {
                            OutlinedButton(
                                onClick = { requestStorageAccess() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("授予儲存權限（寫入 Download/danbooru）")
                            }
                        }
                    }
                }
            }

            item {
                Card {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("任務進度", style = MaterialTheme.typography.titleMedium)
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = "danbooru/${currentRatingOpt.folder}",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }

                        val progress = if (targetTotal > 0) {
                            ((doneCount + skipCount + failCount).toFloat() / targetTotal).coerceIn(0f, 1f)
                        } else 0f

                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                        )

                        Text(currentStatus, style = MaterialTheme.typography.bodySmall)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatBox("完成", doneCount, Modifier.weight(1f))
                            StatBox("跳過", skipCount, Modifier.weight(1f))
                            StatBox("失敗", failCount, Modifier.weight(1f))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                enabled = job == null,
                                onClick = {
                                    if (!hasStorageAccess()) {
                                        pushLog("WARN: 尚未取得完整儲存權限，先嘗試彈出授權頁")
                                        requestStorageAccess()
                                    }

                                    val total = (limitText.toIntOrNull() ?: 10).coerceIn(1, 200)
                                    val userTags = listOf(tag1, tag2)
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                        .take(2)
                                    val queryTags = userTags + "rating:${currentRatingOpt.code}"
                                    val folderName = currentRatingOpt.folder
                                    val keepMedia = includeMediaAndZip
                                    val writeNoMedia = autoNoMedia
                                    val throttle = lowBandwidthMode

                                    targetTotal = total
                                    doneCount = 0
                                    skipCount = 0
                                    failCount = 0
                                    currentStatus = "查詢 Danbooru JSON..."
                                    pushLog("查詢: ${queryTags.joinToString(" ")} (limit=$total)")

                                    job = scope.launch {
                                        val targetDir = ensureDownloadRatingDir(context, folderName, writeNoMedia) { note ->
                                            pushLog(note)
                                        }
                                        pushLog("目標目錄: ${targetDir.absolutePath}")

                                        val posts = try {
                                            withContext(Dispatchers.IO) {
                                                fetchDanbooruPosts(queryTags, total, throttle)
                                            }
                                        } catch (e: Exception) {
                                            failCount = total
                                            currentStatus = "JSON 查詢失敗：${e.message ?: "網路錯誤"}"
                                            pushLog("ERROR JSON: ${e.javaClass.simpleName}: ${e.message}")
                                            job = null
                                            return@launch
                                        }

                                        if (posts.isEmpty()) {
                                            currentStatus = "查無符合條件的貼文"
                                            pushLog("INFO: 回傳 0 筆資料")
                                            job = null
                                            return@launch
                                        }

                                        targetTotal = posts.size
                                        for ((idx, post) in posts.withIndex()) {
                                            if (!isActive) break
                                            val num = idx + 1
                                            currentStatus = "處理第 $num / ${posts.size} 筆 (id=${post.id})"

                                            if (post.isMediaOrZip && !keepMedia) {
                                                skipCount++
                                                pushLog("SKIP [${post.id}.${post.ext}] 已關閉影音/zip")
                                                continue
                                            }

                                            val url = post.fileUrl
                                            if (url.isNullOrBlank()) {
                                                skipCount++
                                                pushLog("SKIP [${post.id}] 無可用檔案網址")
                                                continue
                                            }

                                            val outFile = File(targetDir, "${post.id}.${post.ext}")
                                            val result = downloadWithRetry(
                                                url = url,
                                                outFile = outFile,
                                                lowBandwidthMode = throttle
                                            )
                                            when (result) {
                                                DownloadResult.SAVED -> {
                                                    doneCount++
                                                    pushLog("OK [${outFile.name}]")
                                                }
                                                DownloadResult.SKIPPED -> {
                                                    skipCount++
                                                    pushLog("SKIP [${outFile.name}] 已存在")
                                                }
                                                DownloadResult.FAILED -> {
                                                    failCount++
                                                    pushLog("FAIL [${outFile.name}] 下載逾時或失敗")
                                                }
                                            }

                                            if (throttle && idx < posts.lastIndex) {
                                                delay(350L)
                                            }
                                        }

                                        currentStatus = if (isActive) {
                                            "完成：成功 $doneCount / 跳過 $skipCount / 失敗 $failCount"
                                        } else {
                                            "已停止：成功 $doneCount / 跳過 $skipCount / 失敗 $failCount"
                                        }
                                        job = null
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("開始抓取")
                            }

                            OutlinedButton(
                                enabled = job != null,
                                onClick = {
                                    job?.cancel()
                                    job = null
                                    currentStatus = "已手動停止"
                                    pushLog("使用者停止任務")
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("停止")
                            }
                        }
                    }
                }
            }

            item {
                Text("執行紀錄", style = MaterialTheme.typography.titleMedium)
            }

            if (logs.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("尚無紀錄", fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "輸入 1～2 個標籤後按「開始抓取」。檔案會存入 Download/danbooru/<分級>，並視開關寫入 .nomedia。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(logs) { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}

private fun ensureDownloadRatingDir(
    context: android.content.Context,
    folderName: String,
    writeNoMedia: Boolean,
    log: (String) -> Unit
): File {
    val downloadRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val preferredDir = File(downloadRoot, "danbooru/$folderName")
    val dir = if (preferredDir.exists() || preferredDir.mkdirs()) {
        preferredDir
    } else {
        val fallback = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "danbooru/$folderName")
        fallback.mkdirs()
        log("WARN: Download 目錄無法建立，改用備援目錄")
        fallback
    }

    if (writeNoMedia) {
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) {
            runCatching {
                noMedia.createNewFile()
                log("已建立 .nomedia")
            }.onFailure {
                log("WARN: 建立 .nomedia 失敗 (${it.message})")
            }
        }
    }
    return dir
}

private fun fetchDanbooruPosts(
    queryTags: List<String>,
    limit: Int,
    lowBandwidthMode: Boolean
): List<DanbooruPost> {
    val encodedTags = URLEncoder.encode(queryTags.joinToString(" "), StandardCharsets.UTF_8.name())
    val safeLimit = limit.coerceIn(1, 200)
    val endpoint = "https://danbooru.donmai.us/posts.json?tags=$encodedTags&limit=$safeLimit"
    val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = if (lowBandwidthMode) 20_000 else 12_000
        readTimeout = if (lowBandwidthMode) 30_000 else 20_000
        setRequestProperty("User-Agent", USER_AGENT)
        setRequestProperty("Accept", "application/json")
    }

    return try {
        val code = conn.responseCode
        if (code !in 200..299) {
            error("HTTP $code")
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val arr = JSONArray(body)
        val out = ArrayList<DanbooruPost>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optLong("id", -1L)
            if (id <= 0L) continue
            val ext = obj.optString("file_ext", "jpg").lowercase().ifBlank { "jpg" }
            val fileUrl = obj.optString("file_url").takeIf { it.isNotBlank() && it != "null" }
                ?: obj.optString("large_file_url").takeIf { it.isNotBlank() && it != "null" }
            val isMediaOrZip = ext in MEDIA_OR_ZIP_EXTS
            out.add(DanbooruPost(id = id, ext = ext, fileUrl = fileUrl, isMediaOrZip = isMediaOrZip))
        }
        out
    } finally {
        conn.disconnect()
    }
}

private suspend fun downloadWithRetry(
    url: String,
    outFile: File,
    lowBandwidthMode: Boolean
): DownloadResult {
    if (outFile.exists() && outFile.length() > 0L) {
        return DownloadResult.SKIPPED
    }
    val maxAttempts = if (lowBandwidthMode) 3 else 2
    for (attempt in 1..maxAttempts) {
        val ok = withContext(Dispatchers.IO) {
            downloadOnce(url, outFile, lowBandwidthMode)
        }
        if (ok) return DownloadResult.SAVED
        if (attempt < maxAttempts) {
            delay(if (lowBandwidthMode) 1500L * attempt else 600L)
        }
    }
    return DownloadResult.FAILED
}

private fun downloadOnce(url: String, outFile: File, lowBandwidthMode: Boolean): Boolean {
    val tmpFile = File(outFile.parentFile, "${outFile.name}.part")
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        instanceFollowRedirects = true
        connectTimeout = if (lowBandwidthMode) 20_000 else 12_000
        readTimeout = if (lowBandwidthMode) 45_000 else 25_000
        setRequestProperty("User-Agent", USER_AGENT)
    }
    return try {
        val code = conn.responseCode
        if (code !in 200..299) return false
        val buffer = ByteArray(if (lowBandwidthMode) 8 * 1024 else 32 * 1024)
        conn.inputStream.use { input ->
            FileOutputStream(tmpFile).use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        }
        if (tmpFile.length() <= 0L) {
            tmpFile.delete()
            return false
        }
        if (outFile.exists()) outFile.delete()
        tmpFile.renameTo(outFile)
    } catch (_: Exception) {
        tmpFile.delete()
        false
    } finally {
        conn.disconnect()
    }
}

@Composable
private fun StatBox(title: String, value: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = MaterialTheme.shapes.small
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(title, style = MaterialTheme.typography.labelSmall)
        }
    }
}
