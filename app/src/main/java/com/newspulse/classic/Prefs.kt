package com.newspulse.classic

import android.content.Context
import android.content.SharedPreferences

/**
 * 全离线存储：只有 SharedPreferences，无数据库、无服务器、无账号体系。
 * 在线登录入口在 UI 里预留，这里不存任何远端凭证。
 */
object Prefs {
    const val DEFAULT_SIGN = "这个人很懒，什么都没留下～"
    const val DEFAULT_PASSWORD = "np@2019"

    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.applicationContext
            .getSharedPreferences("newspulse_classic", Context.MODE_PRIVATE)
    }

    private fun str(key: String, fallback: String): String = sp.getString(key, fallback) ?: fallback
    private fun put(key: String, value: String) { sp.edit().putString(key, value).apply() }
    private fun bool(key: String, fallback: Boolean): Boolean = sp.getBoolean(key, fallback)
    private fun put(key: String, value: Boolean) { sp.edit().putBoolean(key, value).apply() }

    // 主题
    fun isNight(): Boolean = bool("night", false)
    fun setNight(value: Boolean) = put("night", value)

    // 启动页
    fun splashEnabled(): Boolean = bool("splash", true)
    fun setSplash(value: Boolean) = put("splash", value)

    // 动画：老设备或手动关闭后，弹窗/边框/轮播降为静态显示
    fun animEnabled(): Boolean = bool("anim", true)
    fun setAnim(value: Boolean) = put("anim", value)

    // 离线账号
    fun nickname(): String = str("nick", "")
    fun setNick(value: String) = put("nick", value)
    fun signature(): String = str("sign", DEFAULT_SIGN)
    fun setSign(value: String) = put("sign", value)
    fun isOfflineLogin(): Boolean = nickname().isNotBlank()
    fun logout() { setNick(""); setSign(DEFAULT_SIGN) }

    // 测试模式密码（仅本地演示校验，不是安全机制）
    fun password(): String = str("test_pwd", DEFAULT_PASSWORD)
    fun setPassword(value: String) = put("test_pwd", value)

    // 在线服务器预留位：默认空 = 未配置。只存地址，不真连、不存任何凭证。
    // 自检据此判定「进入离线登录」是「未配置服务器」还是「服务器不可达」。
    fun serverUrl(): String = str("server_url", "")
    fun setServerUrl(value: String) = put("server_url", value.trim())
    fun serverConfigured(): Boolean = serverUrl().isNotBlank()

    // 收藏 / 订阅源 / 抓取缓存，均以 JSON 字符串保存
    fun favorites(): String = str("favs", "[]")
    fun setFavorites(value: String) = put("favs", value)
    fun sources(): String = str("sources", "[]")
    fun setSources(value: String) = put("sources", value)
    fun articles(): String = str("articles", "[]")
    fun setArticles(value: String) = put("articles", value)

    // 内网端口 → 外网端口映射（测试模式可编辑，JSON 字符串）
    fun portMaps(): String = str("port_maps", "")
    fun setPortMaps(value: String) = put("port_maps", value)

    // 测试模式里的演示数据开关
    fun demoMode(): Boolean = bool("demo", true)
    fun setDemo(value: Boolean) = put("demo", value)

    // ---------- 本地测试账号（只存摘要，不存明文密码、不存任何远端凭证） ----------
    fun accName(): String = str("acc_name", "")
    fun setAccName(value: String) = put("acc_name", value.trim())
    fun accAccount(): String = str("acc_account", "")
    fun setAccAccount(value: String) = put("acc_account", value.trim())
    fun accPassHash(): String = str("acc_pass_hash", "")
    fun setAccPassHash(value: String) = put("acc_pass_hash", value)
    fun accUuid(): String = str("acc_uuid", "")
    fun setAccUuid(value: String) = put("acc_uuid", value)
    /**
     * 独立的登录态标志。旧逻辑用 accName().isNotBlank() 代替登录态，
     * 一「退出登录」就把账号资料全清了，导致再用正确账号密码也登不进来。
     * 现在：登录态 = 这个标志；账号资料（用户名/账号编号/密码摘要/UUID）始终保留。
     * 兼容老数据：标志没写过时，若已有账号资料就视为已登录。
     */
    fun isLoggedIn(): Boolean = bool("logged_in", accName().isNotBlank())
    fun setLoggedIn(value: Boolean) = put("logged_in", value)

    /** 退出登录：只切登录态，保留账号资料，随时能用原账号密码再登录。 */
    fun clearAccount() { setLoggedIn(false) }

    /** 真正注销（清除本地账号资料），只在用户明确点「注销账号」时调用。 */
    fun eraseAccount() {
        setLoggedIn(false)
        setAccName(""); setAccAccount(""); setAccPassHash(""); setAccUuid("")
    }

    // ---------- 头像 / 墙纸：默认款索引 + 自定义图片（内部 filesDir 路径） ----------
    fun avatarPreset(): Int = sp.getInt("avatar_preset", 0)
    fun setAvatarPreset(value: Int) { sp.edit().putInt("avatar_preset", value).apply() }
    fun wallpaperPreset(): Int = sp.getInt("wallpaper_preset", 0)
    fun setWallpaperPreset(value: Int) { sp.edit().putInt("wallpaper_preset", value).apply() }
    fun avatarPath(): String = str("avatar_path", "")
    fun setAvatarPath(value: String) = put("avatar_path", value)
    fun wallpaperPath(): String = str("wallpaper_path", "")
    fun setWallpaperPath(value: String) = put("wallpaper_path", value)

    // ---------- TOTP 双重认证（在线模式才可用） ----------
    fun totpEnabled(): Boolean = bool("totp_enabled", false)
    fun setTotpEnabled(value: Boolean) = put("totp_enabled", value)
    fun totpSecret(): String = str("totp_secret", "")
    fun setTotpSecret(value: String) = put("totp_secret", value)
    fun totpRecovery(): String = str("totp_recovery", "[]")
    fun setTotpRecovery(value: String) = put("totp_recovery", value)

    // ---------- 下拉刷新：上次刷新时间（毫秒） ----------
    fun lastRefresh(): Long = sp.getLong("last_refresh", 0L)
    fun setLastRefresh(value: Long) { sp.edit().putLong("last_refresh", value).apply() }

    // ---------- 搜索历史（JSON 字符串数组） ----------
    fun searchHistory(): String = str("search_history", "[]")
    fun setSearchHistory(value: String) = put("search_history", value)

    // ---------- 视频源测试：可添加的视频源（JSON 数组，元素含 name / url） ----------
    fun videoSources(): String = str("video_sources", "[]")
    fun setVideoSources(value: String) = put("video_sources", value)

    fun clearAll() { sp.edit().clear().apply() }
}
