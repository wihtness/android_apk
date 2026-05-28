package com.guupiao.huataitradeassistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import org.json.JSONObject

class TradeAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var markerView: View? = null
    private var lastCopiedText: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 当前版本主要依赖手势与文本填充，不在这里处理事件流。
    }

    override fun onInterrupt() {
        // 当前没有额外资源需要在中断时回收。
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        removeMarker()
    }

    /** 执行一次完整的华泰交易辅助流程。 */
    fun runTrade(config: JSONObject, startDelayMs: Long = 0L) {
        val action = config.optString("action", "buy")
        val stockCode = config.optString("stockCode", "")
        val price = config.optString("price", "")
        val quantity = config.optString("quantity", "")
        val dryRun = config.optBoolean("dryRun", true)
        val steps = config.getJSONObject("steps")
        val timings = config.optJSONObject("timings") ?: JSONObject()
        val afterTabTapMs = timings.optLong("afterTabTapMs", 320L)
        val afterCodeInputMs = timings.optLong("afterCodeInputMs", 280L)
        val afterPriceStepMs = timings.optLong("afterPriceStepMs", 240L)
        val afterQtyInputMs = timings.optLong("afterQtyInputMs", 220L)

        val actions = mutableListOf<TradeAction>()
        actions += TradeAction.Tap(
            point = resolvePoint(steps, if (action == "buy") "buyTab" else "sellTab"),
            previewKey = if (action == "buy") "buyTab" else "sellTab",
            delayAfterMs = afterTabTapMs
        )
        actions += TradeAction.InputByTap(
            point = resolvePoint(steps, "stockCode"),
            text = stockCode,
            previewKey = "stockCode",
            delayAfterMs = afterCodeInputMs
        )
        if (shouldUseMarketLock(price)) {
            actions += TradeAction.Tap(
                point = resolvePoint(steps, "lockButton"),
                previewKey = "lockButton",
                delayAfterMs = afterPriceStepMs
            )
            actions += TradeAction.Tap(
                point = resolvePoint(steps, if (action == "buy") "lockSellOne" else "lockBuyOne"),
                previewKey = if (action == "buy") "lockSellOne" else "lockBuyOne",
                delayAfterMs = afterPriceStepMs
            )
        } else {
            actions += TradeAction.InputByTap(
                point = resolvePoint(steps, "price"),
                text = price,
                previewKey = "price",
                delayAfterMs = afterPriceStepMs
            )
        }
        actions += TradeAction.InputByTap(
            point = resolvePoint(steps, "quantity"),
            text = quantity,
            previewKey = "quantity",
            delayAfterMs = afterQtyInputMs
        )
        actions += TradeAction.PreviewOnly(
            point = resolvePoint(steps, "submit"),
            previewKey = "submit",
            delayAfterMs = 0L
        )

        if (startDelayMs > 0L) {
            mainHandler.postDelayed({ executeActions(actions, dryRun) }, startDelayMs)
        } else {
            executeActions(actions, dryRun)
        }
    }

    /** 只预览某一个调试点位，用悬浮标记辅助定位。 */
    fun previewPoint(config: JSONObject, pointKey: String) {
        val point = if (config.has("steps")) {
            resolvePoint(config.getJSONObject("steps"), pointKey)
        } else {
            resolvePoint(config, pointKey)
        }
        showMarker(point.x, point.y)
    }

    /** 执行一次最小点击验证，用来确认无障碍手势是否可用。 */
    fun runBasicTap(config: JSONObject, startDelayMs: Long = 0L) {
        val point = resolvePoint(config, "tapPoint")
        val dryRun = config.optBoolean("dryRun", true)
        if (startDelayMs > 0L) {
            mainHandler.postDelayed({ executeBasicTap(point, dryRun) }, startDelayMs)
        } else {
            executeBasicTap(point, dryRun)
        }
    }

    /** 执行一次最小复制验证，尝试读取点位附近节点文本并写入剪贴板。 */
    fun runCopyProbe(config: JSONObject, startDelayMs: Long = 0L) {
        val point = resolvePoint(config, "textPoint")
        val dryRun = config.optBoolean("dryRun", true)
        val useLongPress = config.optBoolean("useLongPress", true)
        val longPressMs = config.optLong("longPressMs", 650L)
        if (startDelayMs > 0L) {
            mainHandler.postDelayed(
                { executeCopyProbe(point, dryRun, useLongPress, longPressMs) },
                startDelayMs
            )
        } else {
            executeCopyProbe(point, dryRun, useLongPress, longPressMs)
        }
    }

    /** 返回当前前台窗口包名，便于判断是否已经切到华泰。 */
    fun currentWindowPackageName(): String? {
        return rootInActiveWindow?.packageName?.toString()
    }

    /** 读取最近一次复制到系统剪贴板的文本。 */
    fun getLastCopiedText(): String = lastCopiedText

    /** 按顺序执行所有坐标动作。 */
    private fun executeActions(actions: List<TradeAction>, dryRun: Boolean) {
        fun runAt(index: Int) {
            if (index >= actions.size) {
                return
            }
            when (val action = actions[index]) {
                is TradeAction.Tap -> {
                    if (dryRun) {
                        showMarker(action.point.x, action.point.y)
                    } else {
                        performTap(action.point.x, action.point.y)
                    }
                }
                is TradeAction.InputByTap -> {
                    if (dryRun) {
                        showMarker(action.point.x, action.point.y)
                    } else {
                        performTap(action.point.x, action.point.y)
                        mainHandler.postDelayed(
                            { setFocusedText(action.text) },
                            180L
                        )
                    }
                }
                is TradeAction.PreviewOnly -> {
                    showMarker(action.point.x, action.point.y)
                }
            }
            mainHandler.postDelayed({ runAt(index + 1) }, actions[index].delayAfterMs)
        }

        runAt(0)
    }

    /** 执行一次基础点击或点位预览。 */
    private fun executeBasicTap(point: DebugPoint, dryRun: Boolean) {
        if (dryRun) {
            showMarker(point.x, point.y)
        } else {
            performTap(point.x, point.y)
        }
    }

    /** 执行一次基础复制或点位预览。 */
    private fun executeCopyProbe(
        point: DebugPoint,
        dryRun: Boolean,
        useLongPress: Boolean,
        longPressMs: Long
    ) {
        if (dryRun) {
            showMarker(point.x, point.y)
            return
        }
        if (useLongPress) {
            performLongPress(point.x, point.y, longPressMs)
            mainHandler.postDelayed({ copyTextNearPoint(point.x, point.y) }, longPressMs + 320L)
        } else {
            performTap(point.x, point.y)
            mainHandler.postDelayed({ copyTextNearPoint(point.x, point.y) }, 260L)
        }
    }

    /** 用无障碍手势派发一次点击。 */
    private fun performTap(x: Int, y: Int) {
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    /** 用无障碍手势派发一次长按，便于触发文本选择菜单。 */
    private fun performLongPress(x: Int, y: Int, pressDurationMs: Long) {
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, pressDurationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    /** 向当前已聚焦的输入框写入文本。 */
    private fun setFocusedText(value: String) {
        val root = rootInActiveWindow ?: return
        val focused = findFocusedEditable(root) ?: return
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                value
            )
        }
        focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        focused.recycle()
    }

    /** 读取点位附近的文本节点，并同步写入系统剪贴板。 */
    private fun copyTextNearPoint(x: Int, y: Int) {
        val root = rootInActiveWindow ?: return
        val target = findNodeAtPoint(root, x, y)
        val text = extractBestText(target ?: root)?.trim().orEmpty()
        if (text.isBlank()) {
            target?.recycle()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("copied_text", text))
        lastCopiedText = text
        target?.recycle()
    }

    /** 查找当前窗口里已经聚焦的可编辑控件。 */
    private fun findFocusedEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if ((node.isFocused || node.isAccessibilityFocused) && node.isEditable) {
            return AccessibilityNodeInfo.obtain(node)
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findFocusedEditable(child)
            child.recycle()
            if (found != null) {
                return found
            }
        }
        return null
    }

    /** 在节点树里递归查找包含指定坐标的最内层节点。 */
    private fun findNodeAtPoint(node: AccessibilityNodeInfo, x: Int, y: Int): AccessibilityNodeInfo? {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.contains(x, y)) {
            return null
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findNodeAtPoint(child, x, y)
            child.recycle()
            if (found != null) {
                return found
            }
        }
        return AccessibilityNodeInfo.obtain(node)
    }

    /** 尽量从当前节点或子节点里提取可见文本。 */
    private fun extractBestText(node: AccessibilityNodeInfo): String? {
        val selfText = node.text?.toString()?.takeIf { it.isNotBlank() }
            ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        if (selfText != null) {
            return selfText
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val text = extractBestText(child)
            child.recycle()
            if (!text.isNullOrBlank()) {
                return text
            }
        }
        return null
    }

    /** 在屏幕上显示一个短暂的悬浮定位点。 */
    private fun showMarker(x: Int, y: Int) {
        removeMarker()

        val marker = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF6B35"))
                setStroke(4, Color.WHITE)
            }
            alpha = 0.92f
        }

        val params = WindowManager.LayoutParams(
            48,
            48,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x - 24
            this.y = y - 24
        }

        markerView = marker
        windowManager?.addView(marker, params)
        mainHandler.postDelayed({ removeMarker() }, 1200L)
    }

    /** 清除当前悬浮定位点。 */
    private fun removeMarker() {
        val marker = markerView ?: return
        runCatching { windowManager?.removeView(marker) }
        markerView = null
    }

    /** 从 JSON 配置里取出一个点位。 */
    private fun resolvePoint(steps: JSONObject, key: String): DebugPoint {
        val point = steps.getJSONObject(key)
        return DebugPoint(
            x = point.optInt("x", 0),
            y = point.optInt("y", 0)
        )
    }

    /** 判断价格为空或为 0 时，是否走锁买一/锁卖一路径。 */
    private fun shouldUseMarketLock(price: String): Boolean {
        if (price.isBlank()) {
            return true
        }
        return runCatching { price.toDouble() == 0.0 }.getOrDefault(false)
    }

    companion object {
        @Volatile
        var instance: TradeAccessibilityService? = null

        /** 供前端桥接快速判断无障碍服务是否已连上。 */
        fun isServiceReady(): Boolean = instance != null
    }
}

data class DebugPoint(
    val x: Int,
    val y: Int
)

sealed class TradeAction {
    abstract val delayAfterMs: Long

    data class Tap(
        val point: DebugPoint,
        val previewKey: String,
        override val delayAfterMs: Long
    ) : TradeAction()

    data class InputByTap(
        val point: DebugPoint,
        val text: String,
        val previewKey: String,
        override val delayAfterMs: Long
    ) : TradeAction()

    data class PreviewOnly(
        val point: DebugPoint,
        val previewKey: String,
        override val delayAfterMs: Long
    ) : TradeAction()
}
