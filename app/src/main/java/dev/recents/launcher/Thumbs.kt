package dev.recents.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import android.view.View
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

private const val THUMB_W = 480
private const val HOME_W = 96

internal object Thumbs {
    val cache = ConcurrentHashMap<String, Bitmap>()
    val exec = Executors.newSingleThreadExecutor()
    val main = Handler(Looper.getMainLooper())
    var svc: RecentsService? = null
    var target: String? = null
    var scheduled = false
    var extraShot = false
    var lastShot = 0L
    var pauseUntil = 0L
    @Volatile var home: Bitmap? = null
    var wall: ImageView? = null
    var wallGroup: View? = null
    var homePkg: String? = null
    val run = Runnable { svc?.thumbShoot() }
    val homeRun = Runnable { svc?.homeShoot() }
}

private fun RecentsService.thumbDir(): File {
    val d = File(filesDir, "thumbs")
    if (!d.exists()) d.mkdirs()
    return d
}

internal fun RecentsService.thumbInit() {
    Thumbs.svc = this
    Thumbs.exec.execute {
        try {
            val hf = File(filesDir, "home.jpg")
            if (hf.exists()) {
                val hb = BitmapFactory.decodeFile(hf.absolutePath)
                if (hb != null) Thumbs.home = hb
            }
            val keep = readList().toSet()
            val files = thumbDir().listFiles() ?: return@execute
            for (f in files) {
                val p = f.name.removeSuffix(".jpg")
                if (p !in keep) {
                    f.delete()
                    continue
                }
                val opts = BitmapFactory.Options()
                opts.inPreferredConfig = Bitmap.Config.RGB_565
                val bmp = BitmapFactory.decodeFile(f.absolutePath, opts)
                if (bmp != null) Thumbs.cache[p] = bmp
            }
        } catch (ex: Exception) {
        }
    }
}

internal fun RecentsService.thumbPurge(keep: List<String>) {
    val keepSet = keep.toSet()
    Thumbs.exec.execute {
        try {
            for (k in Thumbs.cache.keys.toList()) {
                if (k !in keepSet) Thumbs.cache.remove(k)
            }
            val files = thumbDir().listFiles() ?: return@execute
            for (f in files) {
                if (f.name.removeSuffix(".jpg") !in keepSet) f.delete()
            }
        } catch (ex: Exception) {
        }
    }
}

internal fun RecentsService.thumbTouch(pkg: String, opened: Boolean) {
    Thumbs.svc = this
    Thumbs.target = pkg
    if (opened) {
        Thumbs.extraShot = true
        Thumbs.main.removeCallbacks(Thumbs.run)
        Thumbs.scheduled = true
        Thumbs.main.postDelayed(Thumbs.run, 700)
        return
    }
    if (Thumbs.scheduled) return
    Thumbs.scheduled = true
    val since = System.currentTimeMillis() - Thumbs.lastShot
    Thumbs.main.postDelayed(Thumbs.run, maxOf(2500L, 5000L - since))
}

internal fun RecentsService.thumbShoot() {
    Thumbs.scheduled = false
    val now = System.currentTimeMillis()
    if (now < Thumbs.pauseUntil) {
        Thumbs.scheduled = true
        Thumbs.main.postDelayed(Thumbs.run, Thumbs.pauseUntil - now + 200)
        return
    }
    val target = Thumbs.target ?: return
    try {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != target) return
    } catch (ex: Exception) {
        return
    }
    Thumbs.lastShot = System.currentTimeMillis()
    takeScreenshot(
        Display.DEFAULT_DISPLAY,
        Thumbs.exec,
        object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                handleShot(target, result)
            }

            override fun onFailure(errorCode: Int) {
                dbg("[print] falhou codigo=$errorCode")
            }
        }
    )
    if (Thumbs.extraShot) {
        Thumbs.extraShot = false
        Thumbs.scheduled = true
        Thumbs.main.postDelayed(Thumbs.run, 3000)
    }
}

private fun isBlank(b: Bitmap): Boolean {
    val xs = intArrayOf(b.width / 5, b.width / 2, b.width * 4 / 5)
    val ys = intArrayOf(b.height / 5, b.height / 2, b.height * 4 / 5)
    for (x in xs) {
        for (y in ys) {
            if ((b.getPixel(x, y) and 0x00FFFFFF) != 0) return false
        }
    }
    return true
}

private fun RecentsService.handleShot(pkg: String, result: AccessibilityService.ScreenshotResult) {
    try {
        val buffer = result.hardwareBuffer
        val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
        if (hw == null) {
            buffer.close()
            return
        }
        val sw = hw.copy(Bitmap.Config.ARGB_8888, false)
        hw.recycle()
        buffer.close()
        if (sw == null) return

        val top = dp(24)
        val scale = THUMB_W.toFloat() / sw.width
        val m = Matrix()
        m.setScale(scale, scale)
        val small = Bitmap.createBitmap(sw, 0, top, sw.width, sw.height - top, m, true)
        sw.recycle()

        if (isBlank(small)) {
            small.recycle()
            return
        }

        try {
            val file = File(thumbDir(), "$pkg.jpg")
            FileOutputStream(file).use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        } catch (ex: Exception) {
        }

        val store = small.copy(Bitmap.Config.RGB_565, false) ?: small
        if (store !== small) small.recycle()
        val first = !Thumbs.cache.containsKey(pkg)
        Thumbs.cache[pkg] = store
        if (first) dbg("[print] primeiro de $pkg")
        Thumbs.main.post { thumbApply(pkg, store) }
    } catch (ex: Exception) {
        dbg("[print] erro: ${ex.javaClass.simpleName}")
    }
}

private fun RecentsService.thumbApply(pkg: String, bmp: Bitmap) {
    val row = rowRef ?: return
    for (i in 0 until row.childCount) {
        val parts = row.getChildAt(i).tag as? CardParts ?: continue
        if (parts.pkg == pkg) {
            parts.thumb.setImageBitmap(bmp)
            parts.thumb.visibility = View.VISIBLE
            parts.placeholder.visibility = View.GONE
        }
    }
}

internal fun RecentsService.homeTouch(pkg: String) {
    Thumbs.svc = this
    Thumbs.homePkg = pkg
    Thumbs.main.removeCallbacks(Thumbs.homeRun)
    Thumbs.main.postDelayed(Thumbs.homeRun, 900)
}

internal fun RecentsService.homeShoot() {
    val now = System.currentTimeMillis()
    if (now < Thumbs.pauseUntil) {
        Thumbs.main.postDelayed(Thumbs.homeRun, Thumbs.pauseUntil - now + 200)
        return
    }
    val hp = Thumbs.homePkg ?: return
    try {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != hp) return
    } catch (ex: Exception) {
        return
    }
    takeScreenshot(
        Display.DEFAULT_DISPLAY,
        Thumbs.exec,
        object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                handleHome(result)
            }

            override fun onFailure(errorCode: Int) {
                dbg("[fundo] falhou codigo=$errorCode")
            }
        }
    )
}

private fun RecentsService.handleHome(result: AccessibilityService.ScreenshotResult) {
    try {
        val buffer = result.hardwareBuffer
        val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
        if (hw == null) {
            buffer.close()
            return
        }
        val sw = hw.copy(Bitmap.Config.ARGB_8888, false)
        hw.recycle()
        buffer.close()
        if (sw == null) return

        val s1 = 270f / sw.width
        val m1 = Matrix()
        m1.setScale(s1, s1)
        val mid = Bitmap.createBitmap(sw, 0, 0, sw.width, sw.height, m1, true)
        sw.recycle()

        val s2 = HOME_W.toFloat() / mid.width
        val m2 = Matrix()
        m2.setScale(s2, s2)
        val small = Bitmap.createBitmap(mid, 0, 0, mid.width, mid.height, m2, true)
        mid.recycle()

        if (isBlank(small)) {
            small.recycle()
            return
        }

        val blurred = boxBlur(small, 3, 2)
        small.recycle()

        try {
            val file = File(filesDir, "home.jpg")
            FileOutputStream(file).use { blurred.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        } catch (ex: Exception) {
        }

        val first = Thumbs.home == null
        Thumbs.home = blurred
        if (first) dbg("[fundo] primeiro fundo capturado")
        Thumbs.main.post {
            Thumbs.wall?.setImageBitmap(blurred)
            Thumbs.wall?.visibility = View.VISIBLE
            Thumbs.wallGroup?.visibility = View.VISIBLE
        }
    } catch (ex: Exception) {
        dbg("[fundo] erro: ${ex.javaClass.simpleName}")
    }
}

private fun boxBlur(src: Bitmap, radius: Int, passes: Int): Bitmap {
    val w = src.width
    val h = src.height
    val a = IntArray(w * h)
    src.getPixels(a, 0, w, 0, 0, w, h)
    val b = IntArray(w * h)
    for (n in 0 until passes) {
        blurPass(a, b, w, h, radius, true)
        blurPass(b, a, w, h, radius, false)
    }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    out.setPixels(a, 0, w, 0, 0, w, h)
    return out
}

private fun blurPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
    val lines = if (horizontal) h else w
    val len = if (horizontal) w else h
    for (line in 0 until lines) {
        for (i in 0 until len) {
            var sr = 0
            var sg = 0
            var sb = 0
            var cnt = 0
            for (k in -r..r) {
                val j = i + k
                if (j < 0 || j >= len) continue
                val idx = if (horizontal) line * w + j else j * w + line
                val c = src[idx]
                sr += (c shr 16) and 0xFF
                sg += (c shr 8) and 0xFF
                sb += c and 0xFF
                cnt++
            }
            val di = if (horizontal) line * w + i else i * w + line
            dst[di] = (0xFF shl 24) or ((sr / cnt) shl 16) or ((sg / cnt) shl 8) or (sb / cnt)
        }
    }
}
