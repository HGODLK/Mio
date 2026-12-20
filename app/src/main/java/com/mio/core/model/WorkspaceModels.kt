package com.mio.core.model

data class WorkspaceFile(
    val relativePath: String = "",
    val isDirectory: Boolean = false,
    val sizeBytes: Long = 0L,
    val editable: Boolean = false,
    val lastModifiedMs: Long = 0L,
    /** 目录子项数量；-1 表示尚未按需加载。 */
    val childCount: Int = -1,
)

data class GitFileChange(
    val path: String,
    val status: Char,
    val added: Int,
    val deleted: Int,
    val diff: FileDiff,
)

data class GitChangeSet(
    val branch: String = "main",
    val headShort: String = "",
    val headSubject: String = "",
    val files: List<GitFileChange> = emptyList(),
    val isRepository: Boolean = false,
) {
    val isClean: Boolean get() = files.isEmpty()
    val totalAdded: Int get() = files.sumOf { it.added }
    val totalDeleted: Int get() = files.sumOf { it.deleted }
}

data class WorkspaceUiState(
    val projectId: String = "",
    val projectName: String = "",
    val rootPath: String = "",
    val files: List<WorkspaceFile> = emptyList(),
    /** 按目录相对路径缓存的单层子项；空字符串代表工作区根目录。 */
    val directoryChildren: Map<String, List<WorkspaceFile>> = emptyMap(),
    val treeVersion: Int = 0,
    val git: GitChangeSet = GitChangeSet(),
    val selectedPath: String? = null,
    val openPaths: List<String> = emptyList(),
    val dirtyPaths: Set<String> = emptySet(),
    val editorText: String = "",
    val editorOriginal: String = "",
    val editorDirty: Boolean = false,
    val editorEditable: Boolean = true,
    val editorExternalConflict: Boolean = false,
    val selectedDiff: FileDiff? = null,
    val loading: Boolean = false,
    val treeError: String? = null,
    val statusMessage: String? = null,
)

sealed interface OfficeDocument {
    data class Markdown(val source: String) : OfficeDocument
    data class Text(val source: String) : OfficeDocument
    data class Csv(val rows: List<List<String>>, val more: Boolean = false) : OfficeDocument
    data class Spreadsheet(val sheets: List<SheetPreview>) : OfficeDocument
    data class Docx(val blocks: List<DocxBlock>) : OfficeDocument
    data class Pptx(val presentation: PptxPresentation) : OfficeDocument
    data class Pdf(val fileName: String, val pageCount: Int) : OfficeDocument
    data class Image(val fileName: String, val bytes: ByteArray) : OfficeDocument
    /** 音频文件：只保存本地绝对路径与元信息，由系统 MediaPlayer 直接读取，不把整个文件载入内存。 */
    data class Audio(
        val fileName: String,
        val absolutePath: String,
        val mimeType: String,
        val sizeBytes: Long = 0L,
    ) : OfficeDocument
    /** 视频文件：只保存本地绝对路径与元信息，由系统 VideoView/MediaPlayer 解码，不把整个文件载入内存。 */
    data class Video(
        val fileName: String,
        val absolutePath: String,
        val mimeType: String,
        val sizeBytes: Long = 0L,
    ) : OfficeDocument
    data class Unsupported(val fileName: String, val message: String) : OfficeDocument
}

data class SheetPreview(
    val name: String,
    val rows: List<List<String>>,
    /** Excel 字符列宽，单位约为默认字体字符数。 */
    val columnWidths: List<Float> = emptyList(),
    /** 合并区域，格式如 A1:C1。 */
    val mergedCells: List<String> = emptyList(),
)

sealed interface DocxBlock {
    data class Paragraph(val text: String, val heading: Boolean = false, val bold: Boolean = false, val italic: Boolean = false, val font: String? = null, val sizePt: Float? = null, val align: String? = null, val color: Int? = null) : DocxBlock
    data class Table(val rows: List<List<String>>) : DocxBlock
    data class Image(val bytes: ByteArray, val alt: String = "") : DocxBlock
}

enum class PptxAlign { LEFT, CENTER, RIGHT }

data class PptxRun(
    val text: String,
    val fontSizePt: Float = 18f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val colorArgb: Int? = null,
    val fontFamily: String? = null,
)

data class PptxParagraph(
    val runs: List<PptxRun>,
    val align: PptxAlign = PptxAlign.LEFT,
    val bullet: Boolean = false,
)

sealed interface PptxElement {
    val id: String
    val x: Float
    val y: Float
    val width: Float
    val height: Float
    val rotation: Float

    data class Shape(
        override val id: String,
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        override val rotation: Float,
        val preset: String,
        val fillArgb: Int?,
        val lineArgb: Int?,
        val paragraphs: List<PptxParagraph>,
    ) : PptxElement

    data class Picture(
        override val id: String,
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        override val rotation: Float,
        val bytes: ByteArray,
        val alt: String,
    ) : PptxElement
}

data class PptxSlide(
    val index: Int,
    val backgroundArgb: Int?,
    val elements: List<PptxElement>,
    val notes: String = "",
    val entranceOrder: List<String> = emptyList(),
)

data class PptxPresentation(
    val widthEmu: Long,
    val heightEmu: Long,
    val slides: List<PptxSlide>,
    val warnings: List<String> = emptyList(),
)
