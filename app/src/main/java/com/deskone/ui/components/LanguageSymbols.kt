package com.deskone.ui.components

/** 24 格小图形，保留标志性轮廓，用邻近明度区分折面。 */
internal fun SymbolPainter.drawLanguage(key: String): Boolean {
    fun dot(color: Int, x: Int, y: Int, radius: Float) {
        ink(color)
        c.drawCircle(x.toFloat(), y.toFloat(), radius, p)
    }
    when (key) {
        "txt" -> {
            rect(0x91a3b4, 3, 2, 18, 20, 2f)
            for (y in 6..16 step 5) rect(white, 6, y, if (y == 16) 7 else 12, 2)
        }
        "asm" -> {
            for (i in 5..19 step 5) {
                rect(0x8294a7, i, 1, 2, 22)
                rect(0x8294a7, 1, i, 22, 2)
            }
            rect(0x536f89, 4, 4, 16, 16, 3f)
            rect(0xa8bfd2, 8, 8, 8, 8, 1f)
        }
        "clj" -> {
            dot(0x699ba7, 12, 12, 10f)
            dot(white, 12, 12, 7f)
            path(0x579184, "M3,18 Q8,16 10,4 L13,5 Q15,18 21,17 L19,20 Q13,20 11,12 Q9,19 5,20 Z")
        }
        "dart" -> {
            path(0x76b4c5, "M2,7 L8,1 H15 L23,9 V17 H13 Z")
            path(0x44869d, "M2,7 L17,22 H9 L2,15 Z M9,7 H17 L23,13 V21 Z")
        }
        "erl" -> { dot(0xa8566d, 12, 12, 10f); label("e", white, 19, 12f, 11f) }
        "ex" -> {
            path(0x796492,"M14,1 C0,12 4,23 13,23 C24,21 15,10 14,1 Z")
            path(0xa392b7,"M14,1 Q6,15 17,20 Q21,18 16,10 Z")
        }
        "groovy" -> {
            path(0x61979e,"M12,1 L15,8 L23,9 L17,14 L19,22 L12,18 L5,22 L7,14 L1,9 L9,8 Z")
            label("G", white, 10)
        }
        "hs" -> {
            path(0x73648c,"M0,3 H4 L10,12 L4,21 H0 L6,12 Z M6,3 H10 L22,21 H18 L14,15 L10,21 H6 L12,12 Z")
            path(0xa293b4,"M15,7 H24 V10 H17 Z M18,12 H24 V15 H20 Z")
        }
        "jl" -> { dot(0x679377,12,6,4.6f); dot(0xbd776e,6,17,4.6f); dot(0x907ca4,18,17,4.6f) }
        "lua" -> {
            dot(0x536eaa,11,13,9.6f); dot(white,15,9,3f); dot(0x7695c1,21,3,2.5f)
        }
        "m" -> {
            path(0x577fa5,"M1,16 L8,9 L17,2 L13,18 L7,14 Z")
            path(0xc88856,"M8,12 L17,2 L23,19 L17,16 L12,22 Z")
        }
        "pl" -> {
            path(0x6788a1,"M1,17 L4,10 Q6,7 9,10 Q12,4 16,11 L18,4 L23,5 V8 H21 L19,15 L17,16 V22 H14 V16 H8 L6,22 H3 L5,14 Z")
        }
        "ps1" -> {
            path(0x527fa8,"M5,4 H24 L19,20 H0 Z")
            path(white,"M8,7 L14,12 L6,17 L5,15 L10,12 L7,9 Z M12,15 H17 V17 H12 Z")
        }
        "r" -> { rect(0x9fb3c3,1,4,22,14,7f); rect(white,5,7,15,8,4f); label("R",0x4c7199,18,14f,14f) }
        "rb" -> {
            path(0xb85958,"M1,9 L6,3 H18 L23,9 L12,22 Z")
            path(0xd48478,"M1,9 L6,3 H18 L23,9 Z")
            path(0xa34b4e,"M7,9 L12,3 L17,9 L12,22 Z")
        }
        "rs", "makefile" -> {
            val tone = if (key == "rs") 0x765d52 else 0x527e78
            repeat(8) { c.rotate(45f,12f,12f); rect(tone,10,1,4,6) }
            dot(tone,12,12,9f); dot(white,12,12,6.8f)
            label(if (key == "rs") "R" else "M",tone,11)
        }
        "scala" -> for (i in 0..2) {
            c.save(); c.translate(0f,i*7f)
            path(0xb55c59,"M5,4 Q15,4 19,1 V6 Q15,9 5,9 Z")
            c.restore()
        }
        "swift" -> {
            rect(0xd57a5c,1,1,22,22,5f)
            path(white,"M4,6 L12,12 L7,5 L16,12 Q18,9 15,5 Q20,9 19,15 L21,19 Q18,16 15,18 Q9,21 4,14 Q10,17 13,15 Z")
        }
        "sql" -> {
            rect(0x5383a0,4,4,16,18,4f)
            for (y in listOf(9,15)) path(white,"M4,$y q8,4 16,0 v2 q-8,4 -16,0 Z")
            rect(0x86aec0,4,2,16,6,3f)
        }
        "php" -> { rect(0x8076a1,0,5,24,14,7f); label("php",white,9) }
        "dockerfile" -> {
            for (i in 0..3) for (j in 0..minOf(i,2)) rect(0x6599bb,2+i*4,10-j*4,3,3)
            path(0x467fa6,"M1,14 H18 L19,9 L21,12 H24 L21,15 Q18,22 9,22 Q3,22 1,14 Z")
        }
        "html","css" -> {
            val tone = if (key == "css") 0x5685b3 else 0xc67851
            path(tone,"M3,2 H21 L19,20 L12,23 L5,20 Z")
            label(if (key == "css") "3" else "5",white,15)
        }
        "scss" -> { dot(0xbc7899,12,12,10f); label("S",white,16) }
        "yaml" -> { path(0x967089,"M2,3 H7 L12,10 L17,3 H22 L14,14 V21 H10 V14 Z"); dot(0xc393ab,12,20,3f) }
        "toml" -> { path(0x758699,"M2,3 H7 V5 H4 V19 H7 V21 H2 Z M22,3 H17 V5 H20 V19 H17 V21 H22 Z"); label("T",0x59768b,14) }
        else -> return false
    }
    return true
}
