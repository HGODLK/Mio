package com.mio.ui.components

import android.graphics.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser
import com.mio.theme.LocalDeskPalette

private val families = buildMap {
    fun group(id: String, names: String) = names.split(" ").forEach { put(it, id) }
    group("word", "doc docx docm dot dotx dotm odt ott rtf")
    group("sheet", "xls xlsx xlsm xlsb xlt xltx xltm ods ots")
    group("slide", "ppt pptx pptm pps ppsx ppsm pot potx potm odp otp")
    group("csv", "csv tsv")
    group("md", "md mdx markdown")
    group("photo", "png jpg jpeg webp gif bmp tiff tif svg avif heic ico")
    group("video", "mp4 m4v webm mkv mov 3gp 3g2 m2ts avi flv wmv mpg mpeg ogv")
    group("music", "mp3 wav m4a aac ogg oga opus flac amr awb mid midi xmf mxmf rtttl rtx imy mka wma 3ga")
    group("zip", "zip tar bz2 gz xz 7z rar jar aar tgz")
    group("font", "ttf otf woff woff2 ttc")
    group("kt", "kt kts")
    group("py", "py pyw pyi ipynb")
    group("cpp", "cc cpp cxx hpp hxx")
    group("c", "c h")
    group("js", "js mjs cjs")
    group("react", "jsx tsx")
    group("git", "gitignore gitattributes gitmodules")
    group("sh", "sh zsh bash bat cmd")
    group("asm", "asm s nasm")
    group("clj", "clj cljs cljc edn")
    group("ex", "ex exs")
    group("erl", "erl hrl")
    group("hs", "hs lhs")
    group("m", "m mm")
    group("pl", "pl pm")
    group("makefile", "makefile gnumakefile mk")
    group("txt", "txt text log")
    group("scss", "scss sass")
    group("html", "html htm")
    group("yaml", "yml yaml")
    group("config", "properties ini conf")
    group("code", "xml")
    group("gradle", "gradle gradlew")
}

internal fun symbolKey(path: String, directory: Boolean = false): String {
    val name = path.substringAfterLast('/').lowercase()
    if (directory) return when (name) {
        ".git", "src", "res", "assets" -> "folder:$name"
        else -> "folder"
    }
    val ext = name.substringAfterLast('.')
    return if (name.endsWith(".gradle.kts")) "gradle" else families[ext] ?: ext
}

@Composable
internal fun FileSymbol(path: String, size: Dp = 16.dp, directory: Boolean = false) {
    val key = symbolKey(path, directory)
    val dark = LocalDeskPalette.current.base.luminance() < 0.4f
    val px = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(1) }
    val icon = remember(key, px, dark) { fileSymbolBitmap(key, px, dark) }
    Image(icon, null, Modifier.size(size))
}

internal fun fileSymbolBitmap(key: String, px: Int, dark: Boolean) =
    Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also {
        SymbolPainter(Canvas(it), dark).draw(key)
    }.asImageBitmap()

/** 在 24 单位的矢量坐标系中绘制，按显示密度生成图标。 */
internal class SymbolPainter(val c: Canvas, val dark: Boolean) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    init { c.scale(c.width / 24f, c.height / 24f) }
    fun ink(rgb: Int) {
        val raw = rgb or Color.BLACK
        p.color = if (dark && rgb != 0xffffff) androidx.core.graphics.ColorUtils.blendARGB(raw, Color.WHITE, .23f) else raw
    }
    fun path(color: Int, d: String) { ink(color); c.drawPath(PathParser.createPathFromPathData(d), p) }
    fun rect(color: Int, x: Int, y: Int, w: Int, h: Int, r: Float = 0f) {
        ink(color); c.drawRoundRect(x.toFloat(), y.toFloat(), (x+w).toFloat(), (y+h).toFloat(), r,r,p)
    }
    fun label(text: String, color: Int, size: Int, x: Float = 12f, y: Float = 12f) {
        ink(color); p.textSize = size.toFloat()
        c.drawText(text, x, y - (p.ascent()+p.descent())/2, p)
    }
    val white = 0xffffff
    fun document(key: String, color: Int, deep: Int, badge: String) {
        path(color,"M5,1 H15 L22,8 V21 Q22,23 20,23 H5 Q3,23 3,21 V3 Q3,1 5,1")
        path(androidx.core.graphics.ColorUtils.blendARGB(color or Color.BLACK,Color.WHITE,.48f),"M15,1 V7 Q15,8 16,8 H22 Z")
        when (key) {
            "sheet","csv" -> {
                rect(white,6,9,13,10)
                for (x in listOf(7,11,15)) for (y in listOf(10,13,16)) rect(color,x,y,3,2)
            }
            "slide" -> {
                path(deep,"M13,6 A6,6 0 1 0 19,12 H13 Z")
                path(white,"M14,6 A5,5 0 0 1 19,11 H14 Z")
            }
            else -> for (y in listOf(9,12,15)) rect(white,6,y,13,1)
        }
        if (badge.isNotEmpty()) {
            val w = if (badge.length > 1) 17 else 13
            rect(deep,0,12,w,11,2f)
            label(badge,white,if (w == 17) 7 else 10,w/2f,17.5f)
        }
    }
    fun draw(k: String) {
        if (drawLanguage(k)) return
        when (k) {
            "word" -> {
                p.shader = LinearGradient(5f,1f,21f,22f, intArrayOf(0xff56d6fb.toInt(),
                    0xff3886f5.toInt(),0xff1c38b6.toInt()), null, Shader.TileMode.CLAMP)
                rect(white,4,1,19,21,4f)
                p.shader = null
                rect(0x2861d9,5,9,18,5)
                rect(0x173fae,5,14,18,4)
                rect(0x163792,0,10,14,13,3f)
                label("W",white,11,7f,16.5f)
            }
            "sheet" -> document(k,0x79ac8d,0x387451,"X")
            "slide" -> document(k,0xe29674,0xb75430,"P")
            "pdf" -> document(k,0xcf6154,0xac4039,"PDF")
            "csv" -> document(k,0x64a3a2,0x327573,"CSV")
            "md" -> document(k,0x519aba,0x04395e,"MD")
            "kt" -> {
                path(0xb1a1c5,"M2,2 H22 L12,12 L22,22 H2 Z")
                path(0x9380ab,"M2,15 L15,2 H22 L2,22 Z")
                path(0x79668f,"M2,22 L12,12 L22,22 Z")
            }
            "py" -> repeat(2) {
                path(if(it == 0) 0x476d96 else 0x80a2c6,"M12,1 Q6,1 6,4 V7 H12 V8 H4 Q1,8 1,13 Q1,18 5,18 H6 V15 Q6,11 10,11 H15 Q18,11 18,8 V4 Q18,1 12,1")
                ink(white); c.drawCircle(9f,4f,1.1f,p); c.rotate(180f,12f,12f)
            }
            "java" -> {
                path(0xc05c35,"M2,12 H18 Q17,20 10,20 Q3,20 2,12 M17,13 Q26,12 18,18 L16,18 L17,16 Q22,14 17,15 M1,21 H21 Q11,25 1,21")
                path(0xdc8054,"M10,11 C1,7 15,4 11,0 C18,4 6,7 10,11 M14,11 Q10,8 18,5 Q14,8 14,11")
            }
            "go" -> { rect(0x7fbcbb,0,8,6,1); rect(0x7fbcbb,1,11,4,1); rect(0x7fbcbb,0,14,4,1); label("GO",0x288985,12,14f) }
            "vue" -> { path(0x83ba8d,"M0,3 H5 L12,15 L19,3 H24 L12,23 Z"); path(0x528f6c,"M5,3 H9 L12,8 L15,3 H19 L12,15 Z") }
            "react" -> {
                ink(0x398e91); c.drawCircle(12f,12f,2.4f,p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.3f
                repeat(3) { c.drawOval(1f,8f,23f,16f,p); c.rotate(60f,12f,12f) }
            }
            "git" -> { path(0xd46e52,"M0,12 L12,0 L24,12 L12,24 Z");path(white,"M7,5 L18,16 L19,14 L9,4 M11,9 V19 H13 V9");for ((x,y) in listOf(12 to 9,12 to 18,18 to 15)) c.drawCircle(x.toFloat(),y.toFloat(),2f,p) }
            "photo" -> { rect(0x9ec7bc,1,4,22,16,3f); ink(0xf3ce85); c.drawCircle(17f,9f,3f,p);path(0x55876f,"M1,19 L8,10 L14,16 L17,13 L23,19 L21,20 H3 Z") }
            "video" -> {rect(0x866e92,1,4,22,16,3f);path(white,"M9,8 V16 L16,12 Z");for(y in 6..18 step 4) for(x in listOf(2,20)) rect(white,x,y,2,2)}
            "music" -> path(0xcb6374,"M6,5 L21,2 V17 C21,22 12,22 13,17 Q14,14 18,15 V7 L9,9 V19 C9,24 0,24 1,19 Q2,16 6,17 Z")
            "zip" -> {rect(0x9686ae,2,2,20,20,3f);for(i in 0..6) rect(white,9+i%2*3,2+i*2,3,2);rect(white,10,16,5,4,1f)}
            "font" -> label("Aa",0x484b54,17)
            "js" -> label("JS",0xb87820,17)
            "ts" -> label("TS",0x4c83b7,17)
            "c" -> label("C",0x607fa6,23)
            "cpp" -> label("C++",0x4a7189,12)
            "cs" -> label("C#",0x786692,15)
            "json" -> label("{}",0xb98c42,19)
            "sh" -> label(">_",0x578775,15)
            "code" -> label("<>",0xbf7152,15)
            "apk" -> label("APK",0x528a69,10)
            "config" -> label("⚙",0x687788,19)
            "gradle" -> label("G",0x41827c,17)
            else -> if (k.startsWith("folder")) {
                path(0xd4a554,"M1,5 Q1,3 3,3 H9 L12,6 H21 Q23,6 23,8 V19 H1 Z")
                rect(0xf2d483,1,8,22,13,2f)
                if (k != "folder") label(when(k) { "folder:src" -> "<>"; "folder:.git" -> "git"; else -> "◆" },0x805c22,10,12f,14f)
            } else document(k,0x8998a9,0x627588,"")
        }
    }
}
