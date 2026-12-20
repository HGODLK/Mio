package com.mio.data.workspace

import com.mio.core.model.OfficeDocument
import java.io.File
import java.io.Reader
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset

internal object CsvReader {
    private const val PAGE = 500

    private fun encoding(file: File): Charset {
        val bytes = ByteArray(65536)
        val n = file.inputStream().use { it.read(bytes) }.coerceAtLeast(0)
        if (n >= 2) {
            val bom = (bytes[0].toInt() and 255) * 256 + (bytes[1].toInt() and 255)
            if (bom == 0xfffe || bom == 0xfeff) return Charsets.UTF_16
        }
        val result = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, n),
            CharBuffer.allocate(n), n < bytes.size)
        return if (result.isError) Charset.forName("GB18030") else Charsets.UTF_8
    }

    fun page(file: File, index: Int): OfficeDocument.Csv {
        val data = file.bufferedReader(encoding(file)).use { input ->
            input.mark(8193)
            val sample = CharArray(8192)
            val count = input.read(sample).coerceAtLeast(0)
            input.reset()
            if (sample.first() == '\uFEFF') input.read()
            val delimiter = if (file.extension.equals("tsv", true)) '\t' else
                listOf(',', ';', '\t', '|').maxBy { sep ->
                    rows(String(sample, 0, count).reader(), sep).firstOrNull()?.size ?: 0
                }
            var cells = 0
            var chars = 0
            rows(input, delimiter).drop(index * PAGE).take(PAGE + 1).onEach { row ->
                cells += row.size
                chars += row.sumOf { it.length }
                require(cells <= 250000 && chars <= 8000000) { "表格单页数据过大" }
            }.toList()
        }
        return OfficeDocument.Csv(data.take(PAGE), data.size > PAGE)
    }

    // 双引号内的换行与分隔符均属于单元格，连续双引号还原成一个引号。
    fun rows(reader: Reader, delimiter: Char): Sequence<List<String>> = sequence {
        val input = java.io.PushbackReader(reader)
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var length = 0
        while (true) {
            val raw = input.read()
            if (raw < 0) break
            require(++length < 2000000 && row.size < 16384) { "表格单行数据过大" }
            val ch = raw.toChar()
            when {
                ch == '"' && quoted -> {
                    val next = input.read()
                    if (next == '"'.code) cell.append('"') else {
                        quoted = false
                        if (next >= 0) input.unread(next)
                    }
                }
                ch == '"' && cell.isEmpty() -> quoted = true
                quoted -> cell.append(ch)
                ch == delimiter -> { row += cell.toString(); cell.clear() }
                ch == '\n' || ch == '\r' -> {
                    row += cell.toString()
                    if (row.any { it.isNotBlank() }) yield(row)
                    cell.clear()
                    row = mutableListOf()
                    length = 0
                }
                else -> cell.append(ch)
            }
        }
        row += cell.toString()
        if (row.any { it.isNotBlank() }) yield(row)
    }
}
