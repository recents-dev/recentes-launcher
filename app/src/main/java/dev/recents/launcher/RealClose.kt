package dev.recents.launcher

import android.app.ActivityManager
import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val LAUNCHER_PKG = "com.motorola.launcher3"
private const val CLEAR_NODE = "com.motorola.launcher3:id/action_clear_all"
private const val TASK_NODE = "com.motorola.launcher3:id/task"

internal fun RecentsService.dbg(body: String) {
    val prefs = getSharedPreferences("debug", Context.MODE_PRIVATE)
    val old = (prefs.getString("log", "") ?: "")
        .split("\n\n")
        .filter { it.isNotEmpty() }
    val t = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date())
    val list = (listOf("$t  $body") + old).take(60)
    prefs.edit().putString("log", list.joinToString("\n\n")).apply()
}

internal fun RecentsService.closeAllReal() {
    Thread {
        try {
            val root = rootInActiveWindow
            if (root == null || root.packageName?.toString() != LAUNCHER_PKG) {
                dbg("[fechar-tudo] sem janela do launcher")
                return@Thread
            }
            val nodes = root.findAccessibilityNodeInfosByViewId(CLEAR_NODE)
            val ok = nodes.firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
            dbg("[fechar-tudo] clique no original: $ok (nos=${nodes.size})")
        } catch (ex: Exception) {
            dbg("[fechar-tudo] erro: ${ex.javaClass.simpleName}")
        }
    }.start()
}

internal fun RecentsService.closeRealTask(pkg: String) {
    val label = labelOf(pkg)
    try {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        am.killBackgroundProcesses(pkg)
        dbg("[fechar] processo encerrado: $label")
    } catch (ex: Exception) {
        dbg("[fechar] erro ao encerrar $label: ${ex.javaClass.simpleName}")
    }
    Thread {
        try {
            val root = rootInActiveWindow
            if (root == null || root.packageName?.toString() != LAUNCHER_PKG) {
                dbg("[fechar] original: sem janela do launcher")
                return@Thread
            }
            val nodes = root.findAccessibilityNodeInfosByViewId(TASK_NODE)
            var done = false
            for (n in nodes) {
                val desc = n.contentDescription?.toString() ?: ""
                if (!desc.contains(label, ignoreCase = true)) continue
                val labels = n.actionList.joinToString { (it.label?.toString() ?: it.id.toString()) }
                for (act in n.actionList) {
                    val l = act.label?.toString() ?: ""
                    if (l.contains("fechar", true) || l.contains("close", true) ||
                        l.contains("dismiss", true) || l.contains("remover", true)
                    ) {
                        done = n.performAction(act.id)
                        break
                    }
                }
                if (!done) done = n.performAction(AccessibilityNodeInfo.ACTION_DISMISS)
                dbg("[fechar] original: $label ok=$done acoes=[$labels]")
                break
            }
            if (!done) {
                val descs = nodes.take(3).joinToString { it.contentDescription?.toString() ?: "?" }
                dbg("[fechar] original: nao tirei $label (nos=${nodes.size}) descs=[$descs]")
            }
        } catch (ex: Exception) {
            dbg("[fechar] original erro: ${ex.javaClass.simpleName}")
        }
    }.start()
}
