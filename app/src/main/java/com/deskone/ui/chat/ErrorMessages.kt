package com.deskone.ui.chat

import com.deskone.core.model.ErrorAction
import com.deskone.core.model.ErrorCategory
import com.deskone.core.model.ErrorClassifier

/** 把常见的原始错误收成可读中文；原文仍保留在可展开详情里。分类与处理入口由 [ErrorClassifier] 统一给出。 */
object ErrorMessages {
    data class Friendly(
        val title: String,
        val detail: String,
        val category: ErrorCategory = ErrorCategory.UNKNOWN,
        val actions: List<ErrorAction> = emptyList(),
    )

    fun explain(raw: String): Friendly {
        val guidance = ErrorClassifier.guidance(raw)
        return Friendly(
            title = guidance.title,
            detail = guidance.detail,
            category = guidance.category,
            actions = guidance.actions,
        )
    }
}