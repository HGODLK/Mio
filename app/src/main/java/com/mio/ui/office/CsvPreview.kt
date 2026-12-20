package com.mio.ui.office

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mio.core.model.OfficeDocument
import com.mio.data.workspace.CsvReader
import com.mio.state.OfficeController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CsvPreview(controller: OfficeController, path: String, first: OfficeDocument.Csv, modifier: Modifier) {
    var page by remember(path, first) { mutableIntStateOf(0) }
    val result by produceState<Result<OfficeDocument.Csv>?>(Result.success(first), path, first, page) {
        value = if (page == 0) Result.success(first) else {
            value = null
            withContext(Dispatchers.IO) { runCatching { CsvReader.page(requireNotNull(controller.absoluteFile(path)), page) } }
        }
    }
    val data = result?.getOrNull()
    Column(modifier) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            if (data == null) Text(if (result == null) "正在读取…" else "无法读取本页")
            else if (data.rows.isEmpty()) Text("没有数据")
            else key(page) {
                SpreadsheetPreview(rows = data.rows, columnWidths = emptyList(), mergedCells = emptyList(),
                    modifier = Modifier.fillMaxSize(), headerRow = page == 0)
            }
        }
        if (first.more) Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ page-- }, enabled = page > 0 && result != null) { Text("上一页") }
            Text("第 ${page + 1} 页")
            TextButton({ page++ }, enabled = data?.more == true) { Text("下一页") }
        }
    }
}
