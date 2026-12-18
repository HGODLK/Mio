package com.deskone.core.model

data class WorkspaceFile(
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val editable: Boolean,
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
    val git: GitChangeSet = GitChangeSet(),
    val selectedPath: String? = null,
    val editorText: String = "",
    val editorOriginal: String = "",
    val editorDirty: Boolean = false,
    val editorEditable: Boolean = true,
    val selectedDiff: FileDiff? = null,
    val loading: Boolean = false,
    val statusMessage: String? = null,
)

sealed interface OfficeDocument {
    data class Markdown(val source: String) : OfficeDocument
    data class Csv(val rows: List<List<String>>) : OfficeDocument
    data class Spreadsheet(val sheets: List<SheetPreview>) : OfficeDocument
    data class Docx(val blocks: List<DocxBlock>) : OfficeDocument
    data class Unsupported(val fileName: String, val message: String) : OfficeDocument
}

data class SheetPreview(val name: String, val rows: List<List<String>>)

sealed interface DocxBlock {
    data class Paragraph(val text: String, val heading: Boolean = false) : DocxBlock
    data class Table(val rows: List<List<String>>) : DocxBlock
}