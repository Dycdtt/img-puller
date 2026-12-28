package com.example.danboorugrabber

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

private data class RatingOption(val code: String, val label: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DanbooruGrabberScreen() {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }

    var tag1 by remember { mutableStateOf("") }
    var tag2 by remember { mutableStateOf("") }
    var selectedRating by remember { mutableStateOf("s") }
    var limitText by remember { mutableStateOf("10") }
    var includeMediaAndZip by remember { mutableStateOf(false) }
    var autoNoMedia by remember { mutableStateOf(true) }
    var lowBandwidthMode by remember { mutableStateOf(true) }

    var doneCount by remember { mutableIntStateOf(0) }
    var skipCount by remember { mutableIntStateOf(0) }
    var failCount by remember { mutableIntStateOf(0) }
    var targetTotal by remember { mutableIntStateOf(0) }
    var currentStatus by remember { mutableStateOf("待機中（建議 3M 網路先用小批次）") }

    val logs = remember { mutableStateListOf<String>() }
    val ratings = listOf(
        RatingOption("g", "General"),
        RatingOption("s", "Sensitive"),
        RatingOption("q", "Questionable"),
        RatingOption("e", "Explicit")
    )
    val quickTags = listOf("1girl", "solo", "scenery", "cat_ears", "original")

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
                            text = if (lowBandwidthMode) "3M 節流模式：低併發 / 分流" else "標準模式",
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
                                    text = "rating/$selectedRating",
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
                                    val total = (limitText.toIntOrNull() ?: 10).coerceIn(1, 200)
                                    targetTotal = total
                                    doneCount = 0
                                    skipCount = 0
                                    failCount = 0
                                    val tagsQuery = listOf(tag1, tag2)
                                        .filter { it.isNotBlank() }
                                        .plus("rating:$selectedRating")
                                        .joinToString(" ")

                                    logs.add(0, "準備查詢: $tagsQuery | media=$includeMediaAndZip | nomedia=$autoNoMedia")
                                    currentStatus = "連線中（請在此接上你的 API 與下載函式）..."

                                    job = scope.launch {
                                        val stepDelay = if (lowBandwidthMode) 450L else 120L
                                        for (i in 1..total) {
                                            delay(stepDelay)
                                            doneCount++
                                            currentStatus = "處理第 $i / $total 筆"
                                            if (logs.size > 120) logs.removeAt(logs.lastIndex)
                                            logs.add(0, "[$i/$total] rating/$selectedRating -> 已排隊")
                                        }
                                        currentStatus = "已完成（示範佇列，請接回實際抓圖邏輯）"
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
                                    logs.add(0, "使用者停止任務")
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
                                "點上方快速標籤或輸入 1～2 個標籤後按「開始抓取」。目標資料夾會依分級建立子目錄，並視開關寫入 .nomedia。",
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
