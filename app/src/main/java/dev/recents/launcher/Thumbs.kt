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
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

private const val THUMB_W = 480

internal object Thumbs {
    val cache = ConcurrentHashMap<String, Bitmap>()
    val exec = Executors.newSingleThreadExecutor()
    val main = Handler(Looper.getMainLooper())
    var svc: RecentsService? = null
    var target: String? = null
    var scheduled = false
    var extraShot = false
    var lastShot = 0L
    val run = Runnable { svc?.thumbShoot() }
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
    Thumbs.main.postDelayed(Thumbs.run, maxOf(1500L, 3500L - since))
}

internal fun RecentsService.thumbShoot() {
    Thumbs.scheduled = false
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
