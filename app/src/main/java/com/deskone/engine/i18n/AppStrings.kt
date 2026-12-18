// Modified for DeskOne: 使用 DeskOne 自带的简体中文资源。

package com.deskone.engine.i18n

import android.content.Context
import androidx.annotation.StringRes

object AppStrings {
    const val APP_NAME = "DeskOne"

    fun context(ctx: Context): Context = ctx.applicationContext ?: ctx

    fun isEnglish(@Suppress("UNUSED_PARAMETER") ctx: Context): Boolean = false

    fun get(ctx: Context, @StringRes id: Int): String = context(ctx).getString(id)

    fun get(ctx: Context, @StringRes id: Int, vararg args: Any): String = context(ctx).getString(id, *args)
}
