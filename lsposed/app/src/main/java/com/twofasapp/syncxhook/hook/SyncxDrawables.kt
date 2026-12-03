package com.twofasapp.syncxhook.hook

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

// 模块资源在宿主进程里不可解析（Resources 只认宿主自己的资源表），
// 所以这里把上游 MdtIcons 的 vector pathData（960 视口）直接解析成 Path 现画，
// 图形与 com.twofasapp.syncx 完全一致。
internal object SyncxDrawables {

    enum class Kind { ArrowBack, CloudUpload, CloudOff, Gear, LockOpen, Lock, Security, Visibility, VisibilityOff, Check, Error, Refresh, Delete, DeleteForever }

    // 与上游 core/designsystem 的 drawable 保持一致。
    private const val ArrowBackPath =
        "m313,520 l196,196q12,12 11.5,28T508,772q-12,11 -28,11.5T452,772L188,508q-6,-6 -8.5,-13t-2.5,-15" +
            "q0,-8 2.5,-15t8.5,-13l264,-264q11,-11 27.5,-11t28.5,11q12,12 12,28.5T508,245L313,440h447" +
            "q17,0 28.5,11.5T800,480q0,17 -11.5,28.5T760,520L313,520Z"

    private const val CloudUploadPath =
        "m440,514 l-36,35q-11,11 -27.5,11T348,548q-11,-11 -11,-28t11,-28l104,-104q12,-12 28,-12t28,12" +
            "l104,104q11,11 11.5,27.5T612,548q-11,11 -27.5,11.5T556,549l-36,-35v206h220q42,0 71,-29t29,-71" +
            "q0,-42 -29,-71t-71,-29h-60v-80q0,-83 -58.5,-141.5T480,240q-83,0 -141.5,58.5T280,440h-20" +
            "q-58,0 -99,41t-41,99q0,58 41,99t99,41h60q17,0 28.5,11.5T360,760q0,17 -11.5,28.5T320,800h-60" +
            "q-91,0 -155.5,-63T40,583q0,-78 47,-139t123,-78q25,-92 100,-149t170,-57q117,0 198.5,81.5T760,440" +
            "q69,8 114.5,59.5T920,620q0,75 -52.5,127.5T740,800L520,800q-33,0 -56.5,-23.5T440,720v-206ZM480,520Z"

    private const val CloudOffPath =
        "M260,800q-92,0 -156,-64T40,580q0,-77 47.5,-137T210,366q3,-8 6,-15.5t6,-16.5L84,196q-11,-11 -11,-28" +
            "t11,-28q11,-11 28,-11t28,11l680,680q11,11 11.5,27.5T820,876q-11,11 -27.5,11.5T764,877l-78,-77" +
            "L260,800ZM260,720h346L284,398q-2,11 -3,21t-1,21h-20q-58,0 -99,41t-41,99q0,58 41,99t99,41ZM445,559" +
            "ZM864,750L806,694q17,-14 25.5,-32.5T840,620q0,-42 -29,-71t-71,-29h-60v-80q0,-83 -58.5,-141.5" +
            "T480,240q-27,0 -52,6.5T380,267l-58,-58q35,-24 74.5,-36.5T480,160q117,0 198.5,81.5T760,440" +
            "q69,8 114.5,59.5T920,620q0,39 -15,72.5T864,750ZM593,481Z"

    private const val LockOpenPath =
        "M240,800h480v-400L240,400v400ZM536.5,656.5Q560,633 560,600t-23.5,-56.5Q513,520 480,520t-56.5,23.5" +
            "Q400,567 400,600t23.5,56.5Q447,680 480,680t56.5,-23.5ZM240,800v-400,400ZM240,880q-33,0 -56.5,-23.5" +
            "T160,800v-400q0,-33 23.5,-56.5T240,320h280v-80q0,-83 58.5,-141.5T720,40q71,0 124,43t70,108" +
            "q5,17 -6.5,33T880,240q-17,0 -28,-7t-16,-23q-11,-38 -42.5,-64T720,120q-50,0 -85,35t-35,85v80h120" +
            "q33,0 56.5,23.5T800,400v400q0,33 -23.5,56.5T720,880L240,880Z"

    private const val SettingsPath =
        "M433,880q-27,0 -46.5,-18T363,818l-9,-66q-13,-5 -24.5,-12T307,725l-62,26q-25,11 -50,2t-39,-32" +
            "l-47,-82q-14,-23 -8,-49t27,-43l53,-40q-1,-7 -1,-13.5v-27q0,-6.5 1,-13.5l-53,-40q-21,-17 -27,-43" +
            "t8,-49l47,-82q14,-23 39,-32t50,2l62,26q11,-8 23,-15t24,-12l9,-66q4,-26 23.5,-44t46.5,-18h94" +
            "q27,0 46.5,18t23.5,44l9,66q13,5 24.5,12t22.5,15l62,-26q25,-11 50,-2t39,32l47,82q14,23 8,49" +
            "t-27,43l-53,40q1,7 1,13.5v27q0,6.5 -2,13.5l53,40q21,17 27,43t-8,49l-48,82q-14,23 -39,32t-50,-2" +
            "l-60,-26q-11,8 -23,15t-24,12l-9,66q-4,26 -23.5,44T527,880h-94ZM440,800h79l14,-106q31,-8 57.5,-23.5" +
            "T639,633l99,41 39,-68 -86,-65q5,-14 7,-29.5t2,-31.5q0,-16 -2,-31.5t-7,-29.5l86,-65 -39,-68" +
            "l-99,42q-22,-23 -48.5,-38.5T533,266l-13,-106h-79l-14,106q-31,8 -57.5,23.5T321,327l-99,-41" +
            " -39,68 86,64q-5,15 -7,30t-2,32q0,16 2,31t7,30l-86,65 39,68 99,-42q22,23 48.5,38.5T427,694" +
            "l13,106ZM482,620q58,0 99,-41t41,-99q0,-58 -41,-99t-99,-41q-59,0 -99.5,41T342,480q0,58 40.5,99" +
            "t99.5,41ZM480,480Z"

    // 与 core/designsystem/src/main/res/drawable/ic_lock.xml 完全一致（闭合锁）。
    private const val LockPath =
        "M240,880q-33,0 -56.5,-23.5T160,800v-400q0,-33 23.5,-56.5T240,320h40v-80q0,-83 58.5,-141.5" +
            "T480,40q83,0 141.5,58.5T680,240v80h40q33,0 56.5,23.5T800,400v400q0,33 -23.5,56.5" +
            "T720,880L240,880ZM240,800h480v-400L240,400v400ZM536.5,656.5Q560,633 560,600t-23.5,-56.5" +
            "Q513,520 480,520t-56.5,23.5Q400,567 400,600t23.5,56.5Q447,680 480,680t56.5,-23.5" +
            "ZM360,320h240v-80q0,-50 -35,-85t-85,-35q-50,0 -85,35t-35,85v80Z"

    private const val SecurityPath =
        "M480,796q97,-30 162,-118.5T718,480L480,480v-315l-240,90v207q0,7 2,18h238v316ZM467,875q-6,-1 -12,-3" +
            " -135,-45 -215,-166.5T160,444v-189q0,-25 14.5,-45t37.5,-29l240,-90q14,-5 28,-5t28,5l240,90" +
            "q23,9 37.5,29t14.5,45v189q0,140 -80,261.5T505,872q-6,2 -12,3t-13,1q-7,0 -13,-1Z"

    private const val VisibilityPath =
        "M607.5,587.5Q660,535 660,460t-52.5,-127.5Q555,280 480,280t-127.5,52.5Q300,385 300,460t52.5,127.5" +
            "Q405,640 480,640t127.5,-52.5ZM403.5,536.5Q372,505 372,460t31.5,-76.5Q435,352 480,352t76.5,31.5" +
            "Q588,415 588,460t-31.5,76.5Q525,568 480,568t-76.5,-31.5ZM214,678.5Q94,597 40,460q54,-137 174,-218.5" +
            "T480,160q146,0 266,81.5T920,460q-54,137 -174,218.5T480,760q-146,0 -266,-81.5ZM480,460ZM687.5,620.5" +
            "Q782,561 832,460q-50,-101 -144.5,-160.5T480,240q-113,0 -207.5,59.5T128,460q50,101 144.5,160.5" +
            "T480,680q113,0 207.5,-59.5Z"

    private const val VisibilityOffPath =
        "m644,532 l-58,-58q9,-47 -27,-88t-93,-32l-58,-58q17,-8 34.5,-12t37.5,-4q75,0 127.5,52.5T660,460" +
            "q0,20 -4,37.5T644,532ZM772,658 L714,602q38,-29 67.5,-63.5T832,460q-50,-101 -143.5,-160.5T480,240" +
            "q-29,0 -57,4t-55,12l-62,-62q41,-17 84,-25.5t90,-8.5q151,0 269,83.5T920,460q-23,59 -60.5,109.5" +
            "T772,658ZM792,904L624,738q-35,11 -70.5,16.5T480,760q-151,0 -269,-83.5T40,460q21,-53 53,-98.5" +
            "t73,-81.5L56,168l56,-56 736,736 -56,56ZM222,336q-29,26 -53,57t-41,67q50,101 143.5,160.5T480,680" +
            "q20,0 39,-2.5t39,-5.5l-36,-38q-11,3 -21,4.5t-21,1.5q-75,0 -127.5,-52.5T300,460q0,-11 1.5,-21t4.5,-21" +
            "l-84,-82ZM541,429ZM390,504Z"

    private const val CheckPath =
        "m382,606 l339,-339q12,-12 28,-12t28,12q12,12 12,28.5T777,324L410,692q-12,12 -28,12t-28,-12L182,520" +
            "q-12,-12 -11.5,-28.5T183,463q12,-12 28.5,-12t28.5,12l142,143Z"

    private const val ErrorPath =
        "M508.5,668.5Q520,657 520,640t-11.5,-28.5Q497,600 480,600t-28.5,11.5Q440,623 440,640t11.5,28.5" +
            "Q463,680 480,680t28.5,-11.5ZM508.5,508.5Q520,497 520,480v-160q0,-17 -11.5,-28.5T480,280" +
            "q-17,0 -28.5,11.5T440,320v160q0,17 11.5,28.5T480,520q17,0 28.5,-11.5ZM480,880q-83,0 -156,-31.5" +
            "T197,763q-54,-54 -85.5,-127T80,480q0,-83 31.5,-156T197,197q54,-54 127,-85.5T480,80q83,0 156,31.5" +
            "T763,197q54,54 85.5,127T880,480q0,83 -31.5,156T763,763q-54,54 -127,85.5T480,880ZM480,800" +
            "q134,0 227,-93t93,-227q0,-134 -93,-227t-227,-93q-134,0 -227,93t-93,227q0,134 93,227t227,93" +
            "ZM480,480Z"

    private const val RefreshPath =
        "M480,800q-134,0 -227,-93t-93,-227q0,-134 93,-227t227,-93q69,0 132,28.5T720,270v-70q0,-17 11.5,-28.5" +
            "T760,160q17,0 28.5,11.5T800,200v200q0,17 -11.5,28.5T760,440L560,440q-17,0 -28.5,-11.5T520,400" +
            "q0,-17 11.5,-28.5T560,360h128q-32,-56 -87.5,-88T480,240q-100,0 -170,70t-70,170q0,100 70,170" +
            "t170,70q68,0 124.5,-34.5T692,593q8,-14 22.5,-19.5t29.5,-0.5q16,5 23,21t-1,30q-41,80 -117,128" +
            "t-169,48Z"

    private const val DeletePath =
        "M280,840q-33,0 -56.5,-23.5T200,760v-520q-17,0 -28.5,-11.5T160,200q0,-17 11.5,-28.5T200,160h160" +
            "q0,-17 11.5,-28.5T400,120h160q17,0 28.5,11.5T600,160h160q17,0 28.5,11.5T800,200q0,17 -11.5,28.5" +
            "T760,240v520q0,33 -23.5,56.5T680,840L280,840ZM680,240L280,240v520h400v-520ZM428.5,668.5" +
            "Q440,657 440,640v-280q0,-17 -11.5,-28.5T400,320q-17,0 -28.5,11.5T360,360v280q0,17 11.5,28.5" +
            "T400,680q17,0 28.5,-11.5ZM588.5,668.5Q600,657 600,640v-280q0,-17 -11.5,-28.5T560,320" +
            "q-17,0 -28.5,11.5T520,360v280q0,17 11.5,28.5T560,680q17,0 28.5,-11.5ZM280,240v520,-520Z"

    // ic_delete_forever.xml：垃圾桶 + 叉号。
    private const val DeleteForeverPath =
        "M280,840q-33,0 -56.5,-23.5T200,760v-520q-17,0 -28.5,-11.5T160,200q0,-17 11.5,-28.5T200,160h160" +
            "q0,-17 11.5,-28.5T400,120h160q17,0 28.5,11.5T600,160h160q17,0 28.5,11.5T800,200q0,17 -11.5,28.5" +
            "T760,240v520q0,33 -23.5,56.5T680,840L280,840ZM680,240L280,240v520h400v-520ZM280,240v520,-520" +
            "ZM480,556L556,632q11,11 28,11t28,-11q11,-11 11,-28t-11,-28l-76,-76 76,-76q11,-11 11,-28" +
            "t-11,-28q-11,-11 -28,-11t-28,11l-76,76 -76,-76q-11,-11 -28,-11t-28,11q-11,11 -11,28t11,28" +
            "l76,76 -76,76q-11,11 -11,28t11,28q11,11 28,11t28,-11l76,-76Z"

    fun create(kind: Kind, color: Int, sizePx: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val scale = sizePx / 960f

        val path = SvgPath(if (kind == Kind.ArrowBack) {
            ArrowBackPath
        } else {
            when (kind) {
                Kind.CloudUpload -> CloudUploadPath
                Kind.CloudOff -> CloudOffPath
                Kind.Gear -> SettingsPath
                Kind.LockOpen -> LockOpenPath
                Kind.Lock -> LockPath
                Kind.Security -> SecurityPath
                Kind.Visibility -> VisibilityPath
                Kind.VisibilityOff -> VisibilityOffPath
                Kind.Check -> CheckPath
                Kind.Error -> ErrorPath
                Kind.Refresh -> RefreshPath
                Kind.Delete -> DeletePath
                Kind.DeleteForever -> DeleteForeverPath
                Kind.ArrowBack -> ArrowBackPath
            }
        }).build()

        canvas.scale(scale, scale)
        canvas.drawPath(
            path,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.FILL
            },
        )
        return bitmap
    }

    fun pageBackground(): Int = Color.parseColor("#F4F4F4")
}

// 极简 SVG path 解析：覆盖上游图标用到的 M/L/H/V/C/S/Q/T/Z 及相对命令。
private class SvgPath(private val data: String) {

    private val path = Path()
    private var index = 0

    private var currentX = 0f
    private var currentY = 0f
    private var startX = 0f
    private var startY = 0f
    private var lastCubicX = 0f
    private var lastCubicY = 0f
    private var lastQuadX = 0f
    private var lastQuadY = 0f

    fun build(): Path {
        var command = ' '
        while (true) {
            skipSeparators()
            if (index >= data.length) {
                break
            }

            val ch = data[index]
            if (ch.isLetter()) {
                command = ch
                index++
            }

            when (command) {
                'M', 'm' -> {
                    moveTo(readNumber(), readNumber(), command == 'm')
                    command = if (command == 'm') 'l' else 'L'
                    while (hasNumber()) {
                        lineTo(readNumber(), readNumber(), command == 'l')
                    }
                }

                'L', 'l' -> while (hasNumber()) {
                    lineTo(readNumber(), readNumber(), command == 'l')
                }

                'H', 'h' -> while (hasNumber()) {
                    val x = readNumber().let { if (command == 'h') currentX + it else it }
                    path.lineTo(x, currentY)
                    currentX = x
                }

                'V', 'v' -> while (hasNumber()) {
                    val y = readNumber().let { if (command == 'v') currentY + it else it }
                    path.lineTo(currentX, y)
                    currentY = y
                }

                'C', 'c' -> while (hasNumber()) {
                    val relative = command == 'c'
                    val x1 = readNumber().let { if (relative) currentX + it else it }
                    val y1 = readNumber().let { if (relative) currentY + it else it }
                    val x2 = readNumber().let { if (relative) currentX + it else it }
                    val y2 = readNumber().let { if (relative) currentY + it else it }
                    val x = readNumber().let { if (relative) currentX + it else it }
                    val y = readNumber().let { if (relative) currentY + it else it }
                    path.cubicTo(x1, y1, x2, y2, x, y)
                    lastCubicX = x2
                    lastCubicY = y2
                    currentX = x
                    currentY = y
                }

                'S', 's' -> while (hasNumber()) {
                    val relative = command == 's'
                    val x2 = readNumber().let { if (relative) currentX + it else it }
                    val y2 = readNumber().let { if (relative) currentY + it else it }
                    val x = readNumber().let { if (relative) currentX + it else it }
                    val y = readNumber().let { if (relative) currentY + it else it }
                    val x1 = 2 * currentX - lastCubicX
                    val y1 = 2 * currentY - lastCubicY
                    path.cubicTo(x1, y1, x2, y2, x, y)
                    lastCubicX = x2
                    lastCubicY = y2
                    currentX = x
                    currentY = y
                }

                'Q', 'q' -> while (hasNumber()) {
                    val relative = command == 'q'
                    val x1 = readNumber().let { if (relative) currentX + it else it }
                    val y1 = readNumber().let { if (relative) currentY + it else it }
                    val x = readNumber().let { if (relative) currentX + it else it }
                    val y = readNumber().let { if (relative) currentY + it else it }
                    path.quadTo(x1, y1, x, y)
                    lastQuadX = x1
                    lastQuadY = y1
                    currentX = x
                    currentY = y
                }

                'T', 't' -> while (hasNumber()) {
                    val relative = command == 't'
                    val x = readNumber().let { if (relative) currentX + it else it }
                    val y = readNumber().let { if (relative) currentY + it else it }
                    val x1 = 2 * currentX - lastQuadX
                    val y1 = 2 * currentY - lastQuadY
                    path.quadTo(x1, y1, x, y)
                    lastQuadX = x1
                    lastQuadY = y1
                    currentX = x
                    currentY = y
                }

                'Z', 'z' -> {
                    path.close()
                    currentX = startX
                    currentY = startY
                }

                else -> {
                    // 未支持的命令直接跳过，避免死循环。
                    index++
                }
            }
        }
        return path
    }

    private fun moveTo(x: Float, y: Float, relative: Boolean) {
        val nextX = if (relative) currentX + x else x
        val nextY = if (relative) currentY + y else y
        path.moveTo(nextX, nextY)
        currentX = nextX
        currentY = nextY
        startX = nextX
        startY = nextY
    }

    private fun lineTo(x: Float, y: Float, relative: Boolean) {
        val nextX = if (relative) currentX + x else x
        val nextY = if (relative) currentY + y else y
        path.lineTo(nextX, nextY)
        currentX = nextX
        currentY = nextY
    }

    private fun skipSeparators() {
        while (index < data.length && (data[index] == ' ' || data[index] == ',' || data[index] == '\n')) {
            index++
        }
    }

    private fun hasNumber(): Boolean {
        skipSeparators()
        if (index >= data.length) {
            return false
        }
        val ch = data[index]
        return ch == '-' || ch == '+' || ch == '.' || ch.isDigit()
    }

    private fun readNumber(): Float {
        skipSeparators()
        val start = index
        if (index < data.length && (data[index] == '-' || data[index] == '+')) {
            index++
        }
        while (index < data.length && (data[index].isDigit() || data[index] == '.')) {
            index++
        }
        return data.substring(start, index).toFloatOrNull() ?: 0f
    }
}
