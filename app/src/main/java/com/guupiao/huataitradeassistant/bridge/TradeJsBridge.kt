package com.guupiao.huataitradeassistant.bridge

import android.content.ComponentName
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.guupiao.huataitradeassistant.service.TradeAccessibilityService
import com.guupiao.huataitradeassistant.store.TradeConfigStore
import org.json.JSONObject

class TradeJsBridge(
    private val activity: AppCompatActivity
) {

    private val configStore = TradeConfigStore(activity)
    private val serviceComponentName = ComponentName(
        activity,
        TradeAccessibilityService::class.java
    ).flattenToString()

    /** 返回默认配置和最近保存的配置，方便调试页初始化。 */
    @JavascriptInterface
    fun getBootstrapConfig(): String {
        val data = JSONObject()
        data.put("defaults", TradeConfigStore.defaultConfig())
        data.put("saved", configStore.loadConfig())
        data.put("accessibilityEnabled", TradeAccessibilityService.isServiceReady())
        data.put("deviceInfo", buildDeviceInfo())
        data.put("currentPackage", TradeAccessibilityService.instance?.currentWindowPackageName() ?: "")
        return data.toString()
    }

    /** 保存调试页当前配置，方便同一台手机反复微调。 */
    @JavascriptInterface
    fun saveConfig(configJson: String): String {
        return runCatching {
            configStore.saveConfig(JSONObject(configJson))
            success("配置已保存")
        }.getOrElse { error(it.message ?: "保存配置失败") }
    }

    /** 读取最近保存的配置。 */
    @JavascriptInterface
    fun loadSavedConfig(): String {
        return configStore.loadConfig().toString()
    }

    /** 跳转到安卓系统的无障碍设置页，便于打开辅助服务。 */
    @JavascriptInterface
    fun openAccessibilitySettings(): String {
        return runCatching {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(intent)
            success("已打开无障碍设置")
        }.getOrElse { error(it.message ?: "无法打开无障碍设置") }
    }

    /** 根据包名拉起华泰交易 APP。 */
    @JavascriptInterface
    fun openTargetApp(packageName: String): String {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) {
            return error("请先填写华泰 APP 包名")
        }
        return runCatching {
            launchTargetAppInternal(pkg)
            success("已尝试打开华泰 APP")
        }.getOrElse { error(it.message ?: "打开华泰 APP 失败") }
    }

    /** 预览单个点位，用悬浮标记帮助调试坐标。 */
    @JavascriptInterface
    fun previewPoint(configJson: String, pointKey: String): String {
        val service = requireActiveService() ?: return buildAccessibilityUnavailableMessage()
        return runCatching {
            service.previewPoint(JSONObject(configJson), pointKey)
            success("已预览点位: $pointKey")
        }.getOrElse { error(it.message ?: "预览点位失败") }
    }

    /** 执行最小点击验证，用来确认真机手势派发是否正常。 */
    @JavascriptInterface
    fun runBasicTap(configJson: String): String {
        val service = requireActiveService() ?: return buildAccessibilityUnavailableMessage()
        return runCatching {
            val config = JSONObject(configJson)
            val packageName = config.optString("packageName", "").trim()
            if (packageName.isNotEmpty()) {
                launchTargetAppInternal(packageName)
            }
            val startDelayMs = config.optLong("startDelayMs", 800L)
            service.runBasicTap(config, startDelayMs)
            success("已开始执行基础点击验证")
        }.getOrElse { error(it.message ?: "执行基础点击验证失败") }
    }

    /** 执行最小复制验证，尝试把点位附近文本复制到系统剪贴板。 */
    @JavascriptInterface
    fun runCopyProbe(configJson: String): String {
        val service = requireActiveService() ?: return buildAccessibilityUnavailableMessage()
        return runCatching {
            val config = JSONObject(configJson)
            val packageName = config.optString("packageName", "").trim()
            if (packageName.isNotEmpty()) {
                launchTargetAppInternal(packageName)
            }
            val startDelayMs = config.optLong("startDelayMs", 800L)
            service.runCopyProbe(config, startDelayMs)
            success("已开始执行复制验证")
        }.getOrElse { error(it.message ?: "执行复制验证失败") }
    }

    /** 执行一次完整的华泰填单测试流程。 */
    @JavascriptInterface
    fun runTradeFill(configJson: String): String {
        val service = requireActiveService() ?: return buildAccessibilityUnavailableMessage()
        return runCatching {
            val config = JSONObject(configJson)
            val packageName = config.optString("packageName", "").trim()
            if (packageName.isNotEmpty()) {
                launchTargetAppInternal(packageName)
            }
            val startDelayMs = config.optJSONObject("timings")?.optLong("afterOpenAppMs", 900L) ?: 900L
            service.runTrade(config, startDelayMs)
            success("已开始跳转华泰并执行填单流程")
        }.getOrElse { error(it.message ?: "执行填单失败") }
    }

    /** 返回当前无障碍服务状态。 */
    @JavascriptInterface
    fun getAccessibilityStatus(): String {
        val data = JSONObject()
        data.put("ok", true)
        data.put(
            "message",
            when {
                TradeAccessibilityService.isServiceReady() -> "无障碍服务已连接"
                isAccessibilityServiceEnabledInSystem() -> "系统里已开启无障碍服务，但当前服务进程还未连上"
                else -> "无障碍服务未开启"
            }
        )
        data.put("deviceInfo", buildDeviceInfo())
        data.put("currentPackage", TradeAccessibilityService.instance?.currentWindowPackageName() ?: "")
        data.put("lastCopiedText", TradeAccessibilityService.instance?.getLastCopiedText() ?: "")
        data.put("serviceEnabledInSystem", isAccessibilityServiceEnabledInSystem())
        data.put("serviceInstanceReady", TradeAccessibilityService.isServiceReady())
        return data.toString()
    }

    /** 返回最近一次由无障碍测试复制到剪贴板的文本。 */
    @JavascriptInterface
    fun getLastCopiedText(): String {
        return JSONObject()
            .put("ok", true)
            .put("text", TradeAccessibilityService.instance?.getLastCopiedText() ?: "")
            .toString()
    }

    /** 原生 Toast，方便网页端在关键步骤给出即时反馈。 */
    @JavascriptInterface
    fun toast(message: String) {
        activity.runOnUiThread {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun success(message: String): String {
        return JSONObject().put("ok", true).put("message", message).toString()
    }

    private fun error(message: String): String {
        return JSONObject().put("ok", false).put("message", message).toString()
    }

    /** 只有服务真实连上后，才允许执行点击和复制动作。 */
    private fun requireActiveService(): TradeAccessibilityService? {
        return TradeAccessibilityService.instance
    }

    /** 构造更具体的无障碍不可用提示，区分未开启和未连上。 */
    private fun buildAccessibilityUnavailableMessage(): String {
        return if (isAccessibilityServiceEnabledInSystem()) {
            error("系统里已勾选无障碍服务，但服务进程还没连上。请把“Huatai Trade Helper”先关闭再重新打开一次，然后回到页面点“刷新状态”。如果刚安装或刚更新 App，这种情况比较常见。")
        } else {
            error("无障碍服务未开启，请先到系统设置里打开“Huatai Trade Helper”。")
        }
    }

    /** 真正执行包名拉起，供多个按钮复用。 */
    private fun launchTargetAppInternal(packageName: String) {
        val launchIntent = activity.packageManager.getLaunchIntentForPackage(packageName)
            ?: throw ActivityNotFoundException("未找到包名对应的启动入口: $packageName")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity.startActivity(launchIntent)
    }

    /** 返回当前手机屏幕信息，方便按像素调试坐标。 */
    private fun buildDeviceInfo(): JSONObject {
        val metrics = activity.resources.displayMetrics
        return JSONObject()
            .put("widthPx", metrics.widthPixels)
            .put("heightPx", metrics.heightPixels)
            .put("density", metrics.density)
            .put("packageName", activity.packageName)
    }

    /** 判断系统设置里是否已经勾选了当前无障碍服务。 */
    private fun isAccessibilityServiceEnabledInSystem(): Boolean {
        val enabledServices = Settings.Secure.getString(
            activity.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabledServices
            .split(':')
            .any { it.equals(serviceComponentName, ignoreCase = true) }
    }
}
