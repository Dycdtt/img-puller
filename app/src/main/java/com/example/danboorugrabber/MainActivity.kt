package com.example.danboorugrabber

import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private data class GrabMode(
    val code: String,
    val label: String,
    val folder: String,
    val apiRatingTag: String?
)

private val GRAB_MODES = listOf(
    GrabMode("1", "一般向 (g)", "general", "rating:g"),
    GrabMode("2", "敏感 (s)", "sensitive", "rating:s"),
    GrabMode("3", "疑似 (q)", "questionable", "rating:q"),
    GrabMode("4", "R-18 (e)", "explicit", "rating:e"),
    GrabMode("5", "全部 (all)", "all", null)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    GrabberScreen()
                }
            }
        }
    }
}

@Composable
private fun GrabberScreen() {
    val scope = rememberCoroutineScope()
    val defaultDir = remember {
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "danbooru"
        ).absolutePath
    }

    var selectedMode by remember { mutableStateOf(GRAB_MODES[3]) }
    var modeExpanded by remember { mutableStateOf(false) }
    var tags by remember { mutableStateOf("genshin_impact") }
    var pagesText by remember { mutableStateOf("1") }
    var limitText by remember { mutableStateOf("20") }
    var baseDir by remember { mutableStateOf(defaultDir) }
    var createNomedia by remember { mutableStateOf(true) }
    var isRunning by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf("就緒。") }

    val scrollState = rememberScrollState()

    fun appendLog(line: String) {
        logs = if (logs == "就緒。") line else "$logs\n$line"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Danbooru Grabber", style = MaterialTheme.typography.headlineSmall)

        Box {
            OutlinedButton(
                onClick = { modeExpanded = true },
                enabled = !isRunning,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("模式：${selectedMode.label}")
            }
            DropdownMenu(
                expanded = modeExpanded,
                onDismissRequest = { modeExpanded = false }
            ) {
                GRAB_MODES.forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(mode.label) },
                        onClick = {
                            selectedMode = mode
                            modeExpanded = false
                        }
                    )
                }
            }
        }

        OutlinedTextField(
            value = tags,
            onValueChange = { tags = it },
            label = { Text("標籤（最多 2 個，空白分隔）") },
            enabled = !isRunning,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = pagesText,
                onValueChange = { pagesText = it.filter { ch -> ch.isDigit() } },
                label = { Text("頁數") },
                enabled = !isRunning,
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = limitText,
                onValueChange = { limitText = it.filter { ch -> ch.isDigit() } },
                label = { Text("每頁數 (1-200)") },
                enabled = !isRunning,
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }

        OutlinedTextField(
            value = baseDir,
            onValueChange = { baseDir = it },
            label = { Text("存檔根目錄") },
            enabled = !isRunning,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Checkbox(
                checked = createNomedia,
                onCheckedChange = { createNomedia = it },
                enabled = !isRunning
            )
            Text("自動建立 .nomedia（避免圖庫掃描）")
        }

        Button(
            onClick = {
                val pages = pagesText.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val limit = (limitText.toIntOrNull() ?: 20).coerceIn(1, 200)
                val cleanTags = tags.trim().ifEmpty { "genshin_impact" }
                val cleanDir = baseDir.trim().ifEmpty { defaultDir }

                isRunning = true
                logs = ""
                scope.launch {
                    runGrabJob(
                        mode = selectedMode,
                        rawTags = cleanTags,
                        pages = pages,
                        limit = limit,
                        baseDirPath = cleanDir,
                        createNomedia = createNomedia,
                        onLog = { msg -> appendLog(msg) }
                    )
                    isRunning = false
                }
            },
            enabled = !isRunning,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isRunning) "抓取中..." else "開始抓取")
        }

        Surface(
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 220.dp)
        ) {
            Text(
                text = logs,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp)
            )
        }
    }
}

private suspend fun runGrabJob(
    mode: GrabMode,
    rawTags: String,
    pages: Int,
    limit: Int,
    baseDirPath: String,
    createNomedia: Boolean,
    onLog: suspend (String) -> Unit
) = withContext(Dispatchers.IO) {
    val baseDir = File(baseDirPath)
    val saveDir = File(baseDir, mode.folder)
    if (!saveDir.exists()) saveDir.mkdirs()

    if (createNomedia) {
        ensureNomedia(baseDir)
        ensureNomedia(saveDir)
    }

    val tokens = rawTags.split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
    val hasUserRating = tokens.any { it.startsWith("rating:") || it.startsWith("-rating:") }
    val ratingTag = mode.apiRatingTag

    if (ratingTag != null && !hasUserRating) {
        if (tokens.size < 2) {
            tokens.add(ratingTag)
        } else {
            withContext(Dispatchers.Main) { onLog("! 匿名限2標籤，略過 API rating") }
        }
    }
    if (tokens.size > 2) {
        val trimmed = tokens.take(2).toMutableList()
        tokens.clear()
        tokens.addAll(trimmed)
    }

    val queryTags = tokens.joinToString(" ")
    var downloaded = 0

    withContext(Dispatchers.Main) {
        onLog("開始: ${mode.label} | '$queryTags' -> ${saveDir.absolutePath}")
    }

    for (page in 1..pages) {
        withContext(Dispatchers.Main) { onLog("第 $page/$pages 頁...") }

        val encodedTags = URLEncoder.encode(queryTags, "UTF-8")
        val apiUrl = "https://danbooru.donmai.us/posts.json?tags=$encodedTags&limit=$limit&page=$page"

        val body = try {
            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "AndroidGrabber/1.0")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code == 429) {
                conn.disconnect()
                withContext(Dispatchers.Main) { onLog("! 429 限流，等 5 秒") }
                delay(5_000)
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                withContext(Dispatchers.Main) { onLog("x HTTP $code") }
                break
            }
            conn.inputStream.bufferedReader().use { it.readText() }.also { conn.disconnect() }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) { onLog("x 列表失敗: ${e.message}") }
            break
        }

        val posts = try {
            JSONArray(body)
        } catch (_: Exception) {
            break
        }
        if (posts.length() == 0) break

        for (i in 0 until posts.length()) {
            val post = posts.optJSONObject(i) ?: continue
            val rating = post.optString("rating", "u").ifBlank { "u" }
            val postId = post.optLong("id", -1L)
            val fileUrl = post.optString("file_url").ifBlank {
                post.optString("large_file_url")
            }
            if (fileUrl.isBlank()) continue

            val cleanUrl = fileUrl.substringBefore("?")
            val ext = cleanUrl.substringAfterLast('.', missingDelimiterValue = "jpg")
                .lowercase()
                .takeIf { it.length in 2..5 } ?: "jpg"

            val fileName = if (postId > 0) "db_${rating}_$postId.$ext" else "db_${rating}_$i.$ext"
            val outFile = File(saveDir, fileName)
            if (outFile.exists() && outFile.length() > 0L) continue

            try {
                val imgConn = (URL(fileUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 30_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "AndroidGrabber/1.0")
                }
                if (imgConn.responseCode !in 200..299) {
                    imgConn.disconnect()
                    continue
                }
                imgConn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
                imgConn.disconnect()
                downloaded++
                withContext(Dispatchers.Main) { onLog("+ $fileName") }
                delay(600)
            } catch (e: Exception) {
                if (outFile.exists()) outFile.delete()
                withContext(Dispatchers.Main) { onLog("- 跳過 $postId: ${e.message}") }
            }
        }
    }

    withContext(Dispatchers.Main) {
        onLog("完成: $downloaded 個 -> ${saveDir.absolutePath}")
    }
}

private fun ensureNomedia(dir: File) {
    val nomedia = File(dir, ".nomedia")
    if (!nomedia.exists()) {
        runCatching { nomedia.createNewFile() }
    }
}
