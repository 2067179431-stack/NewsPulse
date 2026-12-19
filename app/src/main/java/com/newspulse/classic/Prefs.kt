package com.newspulse.classic

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration

/**
 * 本地存储：只有 SharedPreferences，无数据库。
 * v3.8.29：在线服务登录态与令牌也放在这里，仍只存一份令牌，不存密码明文。
 */
object Prefs {
    const val DEFAULT_SIGN = "这个人很懒，什么都没留下～"
    const val DEFAULT_PASSWORD = "np@2019"

    private lateinit var sp: SharedPreferences
    private lateinit var appCtx: Context

    fun init(context: Context) {
        appCtx = context.applicationContext
        sp = appCtx
            .getSharedPreferences("newspulse_classic", Context.MODE_PRIVATE)
    }

    private fun str(key: String, fallback: String): String = sp.getString(key, fallback) ?: fallback
    private fun put(key: String, value: String) { sp.edit().putString(key, value).apply() }
    private fun bool(key: String, fallback: Boolean): Boolean = sp.getBoolean(key, fallback)
    private fun put(key: String, value: Boolean) { sp.edit().putBoolean(key, value).apply() }

    /** 资源包备份/回滚用：按原始 key 读写字符串，不经过业务默认值。 */
    fun raw(key: String): String = str(key, "")
    fun putRaw(key: String, value: String) = put(key, value)

    // 主题：4.0 默认深色（与设计稿一致），浅色 / 跟随系统可在「显示与朗读」切换
    fun themeMode(): String = str("v4_theme_mode", "dark")
    fun setThemeMode(v: String) = put("v4_theme_mode", if (v in listOf("auto", "light", "dark")) v else "dark")
    fun isNight(): Boolean = when (themeMode()) {
        "light" -> false
        "auto" -> try {
            (appCtx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        } catch (_: Exception) { true }
        else -> true
    }
    fun setNight(value: Boolean) {
        put("night", value)
        setThemeMode(if (value) "dark" else "light")
    }

    // 启动页
    fun splashEnabled(): Boolean = bool("splash", true)
    fun setSplash(value: Boolean) = put("splash", value)

    // 动画：老设备或手动关闭后，弹窗/边框/轮播降为静态显示
    fun animEnabled(): Boolean = bool("anim", true)
    fun setAnim(value: Boolean) = put("anim", value)

    // ---------- v2.8：界面形态（正常 / 长辈 / 无障碍） ----------
    // auto = 跟随系统：TalkBack 开启 → 无障碍；系统大字体 → 长辈；否则正常。
    // 用户在设置里选了具体模式就锁定，不再被系统状态覆盖。
    fun uiMode(): String = str("ui_mode", "auto")
    fun setUiMode(v: String) = put("ui_mode", v)

    /** 版本切换第一层：自适应版（跟随系统） / 手动（锁定某一个模式，重启也不变）。 */
    fun modeIsManual(): Boolean = uiMode() != "auto"
    fun modeAxisLabel(): String = if (modeIsManual()) "手动" else "自适应版"
    fun modeDetailLabel(): String = when (uiMode()) {
        "elder" -> "长辈模式"
        "blind" -> "盲人模式（TalkBack 语音）"
        "deafblind" -> "盲聋触觉模式"
        "normal" -> "标准模式"
        else -> "跟随系统自动判定"
    }
    fun detectedMode(): String = str("detected_mode", "normal")
    fun setDetectedMode(v: String) = put("detected_mode", v)

    /** TTS 朗读主动播报。TalkBack 自身的朗读不受此开关影响。 */
    fun ttsEnabled(): Boolean = bool("tts_enabled", true)

    /**
     * 写旧键的同时同步规范键 tts_global_enable。
     * v3.6 之前存在「旧页面只写 tts_enabled、新页面读 tts_global_enable」的
     * 分裂路径 —— 两边各写各的就会打架，这里统一成一次写两键。
     */
    fun setTtsEnabled(v: Boolean) {
        put("tts_enabled", v)
        put("tts_global_enable", v)
    }

    /** v2.9：盲聋触觉兜底模式。开启后全黑屏、关语音、只留手势与震动。 */
    fun deafBlindEnabled(): Boolean = bool("deafblind", false)
    fun setDeafBlind(v: Boolean) = put("deafblind", v)

    /** 摩斯码摘要播报：默认关闭，需在盲聋模式内三指轻点二次开启。 */
    fun morseEnabled(): Boolean = bool("morse", false)
    fun setMorseEnabled(v: Boolean) = put("morse", v)

    // 音频不中断：默认关闭，需用户手动开启。开启后切后台 / 锁屏 / 来通知都不打断直播
    fun audioKeepAlive(): Boolean = bool("audio_keep_alive", false)
    fun setAudioKeepAlive(v: Boolean) = put("audio_keep_alive", v)

    // 被其它音频打断时：0 继续播放 / 1 短暂降低音量 / 2 暂停并在结束后恢复（默认）
    fun audioFocusMode(): Int = sp.getInt("audio_focus_mode", 2)
    fun setAudioFocusMode(v: Int) { sp.edit().putInt("audio_focus_mode", v).apply() }

    // 新闻后台通知：默认关闭，用户自己在设置里开；听直播时静默只进通知栏
    fun newsNotify(): Boolean = bool("news_notify", false)
    fun setNewsNotify(v: Boolean) = put("news_notify", v)

    /** 后台播放询问弹窗只弹一次；用户点「不再提示」后不再出现。 */
    fun bgPromptShown(): Boolean = bool("bg_prompt_shown", false)
    fun setBgPromptShown(v: Boolean) = put("bg_prompt_shown", v)

    /** 后台播放前台服务状态：是否正在后台收听、通知栏按钮是暂停还是继续。 */
    fun bgPlaying(): Boolean = bool("bg_playing", false)
    fun setBgPlaying(v: Boolean) = put("bg_playing", v)
    fun bgPlayingPaused(): Boolean = bool("bg_paused", false)
    fun setBgPlayingPaused(v: Boolean) = put("bg_paused", v)

    // 系统识别不到 WAPI 认证时，允许测试模式手动标记
    fun wapiManual(): Boolean = bool("wapi_manual", false)
    fun setWapiManual(v: Boolean) = put("wapi_manual", v)

    // 离线账号
    private fun cleanName(raw: String): String {
        val t = raw.trim()
        // 旧安装包/系统自动填充会留下占位词 "user"，不能拿它冒充真实账号名
        return if (t.equals("user", ignoreCase = true)) "" else t
    }
    fun nickname(): String = cleanName(str("nick", ""))
    fun setNick(value: String) = put("nick", cleanName(value))
    /** v3.8.30 显示昵称与登录标识分离：改昵称不影响账号 / 用户名 / UUID 登录。 */
    fun displayNick(): String = cleanName(str("display_nick", ""))
    fun setDisplayNick(value: String) = put("display_nick", cleanName(value))
    fun signature(): String = str("sign", DEFAULT_SIGN)
    fun setSign(value: String) = put("sign", value)
    fun isOfflineLogin(): Boolean = nickname().isNotBlank()
    /**
     * v3.8.30 退出登录：会话显示态全部恢复默认（昵称/签名/头像/在线态），
     * 但保留 acc_* 注册资料，随时能用原账号密码再登。
     * 之前只清 nick/sign，acc_name 还在，displayName() 就一直显示上一个人的名字。
     */
    fun logout() {
        setNick(""); setDisplayNick(""); setSign(DEFAULT_SIGN); setLoggedIn(false)
        setOnlineLoggedIn(false); setOnlineToken(""); setOnlineAccount("")
        setAvatarPath("")
        setAvatarPreset(0)
    }

    // 测试模式密码（仅本地演示校验，不是安全机制）
    fun password(): String = str("test_pwd", DEFAULT_PASSWORD)
    fun setPassword(value: String) = put("test_pwd", value)

    // 在线服务器地址：默认回落到旧版内网地址（3.8.x 起就用它），留空也仍然连它。
    // 4.0.10 恢复：4.0.x 曾把默认值改成空串「预留位」，结果在线服务连不上、信号永远 0 格。
    // 只存地址，不存任何凭证；地址可在测试模式里改（例如换成 DDNS）。
    const val DEFAULT_SERVER_URL = "http://10.31.3.10:18080"
    fun serverUrl(): String = str("server_url", DEFAULT_SERVER_URL).ifBlank { DEFAULT_SERVER_URL }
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

    // ---------- 本地账号（只存摘要，不存明文密码；连上服务器可上传为在线账号） ----------
    fun accName(): String = cleanName(str("acc_name", ""))
    fun setAccName(value: String) = put("acc_name", cleanName(value))
    fun accAccount(): String = str("acc_account", "")
    fun setAccAccount(value: String) = put("acc_account", value.trim())
    fun accPassHash(): String = str("acc_pass_hash", "")
    fun setAccPassHash(value: String) = put("acc_pass_hash", value)
    fun accUuid(): String = str("acc_uuid", "")
    fun setAccUuid(value: String) = put("acc_uuid", value)
    /** 4.0.12：QR / NFC 继承账号后设置的 4~6 位数字快捷登录密码摘要。 */
    fun accPinHash(): String = str("acc_pin_hash", "")
    fun setAccPinHash(value: String) = put("acc_pin_hash", value)
    /** 4.0.12：本机账号是否已在在线服务绑定通行密钥（passkey）。 */
    fun passkeyBound(): Boolean = bool("passkey_bound", false)
    fun setPasskeyBound(value: Boolean) = put("passkey_bound", value)
    /**
     * 独立的登录态标志。账号资料（用户名/编号/密码摘要/UUID）始终保留，
     * 退出登录只把这个标志置 false，随时能用原账号密码再登。
     *
     * v3.3.1 修正：不再用「账号资料非空」当兜底。
     * 之前没登录过、但本地留着注册资料时会被误判为已登录，
     * 导致设置里凭空出现「退出登录 / 注销本地账号」。
     * 登录态只能来自明确的登录动作（注册 / 本地账号登录 / 在线账号登录都会写 true）。
     */
    fun isLoggedIn(): Boolean = bool("logged_in", false)
    fun setLoggedIn(value: Boolean) = put("logged_in", value)

    // v3.8.29 在线服务登录态：与本地账号分开，在线登录时账号信息页不再显示本地账号栏。
    fun onlineLoggedIn(): Boolean = bool("online_logged_in", false)
    fun setOnlineLoggedIn(value: Boolean) = put("online_logged_in", value)
    fun onlineToken(): String = str("online_token", "")
    fun setOnlineToken(value: String) = put("online_token", value)
    /** v3.8.30 在线账号名：与本地账号分开存，账户信息页两路都能读。 */
    fun onlineAccount(): String = cleanName(str("online_account", ""))
    fun setOnlineAccount(value: String) = put("online_account", cleanName(value))

    // v3.8.30 服务端下发策略：信号条实时采样周期、账号编号限次。
    fun signalIntervalMs(): Long = sp.getLong("signal_interval_ms", 8_000L)
    fun setSignalIntervalMs(v: Long) = sp.edit().putLong("signal_interval_ms", v.coerceIn(2_000L, 60_000L)).apply()
    fun renameDayLimit(): Int = sp.getInt("rename_day_limit", 1)
    fun setRenameDayLimit(v: Int) = sp.edit().putInt("rename_day_limit", v.coerceIn(1, 30)).apply()
    fun renameMonthLimit(): Int = sp.getInt("rename_month_limit", 3)
    fun setRenameMonthLimit(v: Int) = sp.edit().putInt("rename_month_limit", v.coerceIn(1, 90)).apply()
    /** 服务端权威记账的本地镜像，只用于离线时提示，不能当放行依据。 */
    fun renameDayKey(): String = str("rename_day_key", "")
    fun setRenameDayKey(v: String) = put("rename_day_key", v)
    fun renameDayCount(): Int = sp.getInt("rename_day_count", 0)
    fun setRenameDayCount(v: Int) = sp.edit().putInt("rename_day_count", v).apply()
    fun renameMonthKey(): String = str("rename_month_key", "")
    fun setRenameMonthKey(v: String) = put("rename_month_key", v)
    fun renameMonthCount(): Int = sp.getInt("rename_month_count", 0)
    fun setRenameMonthCount(v: Int) = sp.edit().putInt("rename_month_count", v).apply()

    /** 退出登录：只切登录态，保留账号资料，随时能用原账号密码再登录。 */
    fun clearAccount() { setLoggedIn(false) }

    /** 真正注销（清除本地账号资料），只在用户明确点「注销账号」时调用。 */
    fun eraseAccount() {
        setLoggedIn(false)
        setAccName(""); setAccAccount(""); setAccPassHash(""); setAccUuid("")
        setAccPinHash(""); setPasskeyBound(false)
    }

    // ---------- 头像：默认款索引 + 自定义图片（内部 filesDir 路径） ----------
    fun avatarPreset(): Int = sp.getInt("avatar_preset", 0)
    fun setAvatarPreset(value: Int) { sp.edit().putInt("avatar_preset", value).apply() }
    fun avatarPath(): String = str("avatar_path", "")
    fun setAvatarPath(value: String) = put("avatar_path", value)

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

    // ---------- v22：直播源测试（可添加，JSON 数组：id/name/kind/url/enabled） ----------
    fun liveSources(): String = str("live_sources", "[]")
    fun setLiveSources(value: String) = put("live_sources", value)

    // ---------- v22：登录接口 / 在线服务器预留位 ----------
    // 只存地址，不真调登录接口、不存任何凭证；接入服务端后替换 OnlineApi 占位即可。
    fun loginApiUrl(): String = str("login_api_url", "")
    fun setLoginApiUrl(value: String) = put("login_api_url", value.trim())

    /** 测试模式里「配置改动」计数：退出时据此决定要不要重跑初始化自检。 */
    fun configRevision(): Int = sp.getInt("config_revision", 0)
    fun bumpConfigRevision() {
        sp.edit().putInt("config_revision", configRevision() + 1).apply()
    }

    /**
     * v22：配置快照。测试模式进入时记一份，退出时比对 —— 只要任何一项配置改过，
     * 就重跑「初始化中」的完整启动自检，不在每个保存点手工打标记。
     */
    fun configFingerprint(): String = listOf(
        isNight(), animEnabled(), splashEnabled(), demoMode(), password(),
        uiMode(), ttsEnabled(), deafBlindEnabled(), morseEnabled(),
        serverUrl(), loginApiUrl(), sources(), videoSources(), liveSources(),
        portMaps(), totpEnabled(), totpSecret(), totpRecovery(),
        accName(), accAccount(), accUuid(), nickname(), signature(),
        resVersion(), resName(), epg(), stringsOverride(), themeOverride(),
        specFingerprint(), appMode()
    ).joinToString("|")

    // ================================================================
    // v3.3 资源包：以下键是「装完 APK 之后也能改」的配置，
    // 本地资源包更新就是覆盖它们，不需要重下安装包。
    // 原生代码 / 权限 / 组件仍改不了，那些必须走安装包更新。
    // ================================================================

    /** EPG 节目单：JSON，字段 now / next /全天列表 / channels，由资源包下发。 */
    fun epg(): String = str("epg", "")
    fun setEpg(v: String) = put("epg", v)

    /** 当前正在看的频道：无参 Epg.* 用它定位节目单，避免串到别的频道。 */
    fun lastChannelId(): String = str("last_channel_id", "")
    fun lastChannelName(): String = str("last_channel_name", "")
    fun setLastChannel(id: String, name: String) {
        put("last_channel_id", id)
        put("last_channel_name", name)
    }

    /** 文案覆盖：JSON 对象，key → 新文案。几处高频可见文案走 Res.s()。 */
    fun stringsOverride(): String = str("res_strings", "{}")
    fun setStringsOverride(v: String) = put("res_strings", v)

    /** 皮肤覆盖：JSON 对象，色键 → #AARRGGBB。Ui 的几个主色先查这里。 */
    fun themeOverride(): String = str("res_theme", "{}")
    fun setThemeOverride(v: String) = put("res_theme", v)

    /** 当前已应用的资源包版本；用于版本回退保护。 */
    fun resVersion(): String = str("res_version", "")
    fun setResVersion(v: String) = put("res_version", v)

    /** 资源包名称与来源，显示在「关于 / 测试模式」。 */
    fun resName(): String = str("res_name", "未应用资源包")
    fun setResName(v: String) = put("res_name", v)

    /**
     * 应用前把旧值整份存下来，任何一步失败都能一键回滚。
     * 存的是 JSON：key → 原值（全部字符串化）。
     */
    fun resBackup(): String = str("res_backup", "")
    fun setResBackup(v: String) = put("res_backup", v)
    fun hasResBackup(): Boolean = resBackup().isNotBlank()

    /** v3.8.4：可回退版本快照（最近三个历史版本 + 已标记的重要稳定版本）。 */
    fun resHistory(): String = str("res_history", "")
    fun setResHistory(v: String) = put("res_history", v)

    // ================================================================
    // 《拾闻 APP 制作规范 V1.11》第 13 章：持久化 Key 清单。
    // 规范写 DataStore，本工程沿用 SharedPreferences 等效落地：
    // 键名 / 默认值 / 语义一一对应，不引入新依赖、不破坏已有存档。
    // ================================================================

    /** app_mode：normal / elder / blind / deafblind。与 uiMode 同源，避免两份状态打架。 */
    fun appMode(): String = when (uiMode()) {
        A11y.CHOICE_ELDER -> "elder"
        A11y.CHOICE_BLIND -> "blind"
        A11y.CHOICE_DEAFBLIND -> "deafblind"
        else -> "normal"
    }

    fun setAppMode(v: String) = setUiMode(when (v) {
        "elder" -> A11y.CHOICE_ELDER
        "blind" -> A11y.CHOICE_BLIND
        "deafblind" -> A11y.CHOICE_DEAFBLIND
        else -> A11y.CHOICE_STANDARD
    })

    /** auto_switch_blind_mode：检测到 TalkBack 时自动切视障版的总开关，默认 true。 */
    fun autoSwitchBlindMode(): Boolean = bool("auto_switch_blind_mode", true)
    fun setAutoSwitchBlindMode(v: Boolean) = put("auto_switch_blind_mode", v)

    /**
     * tts_global_enable：长辈内置 TTS 总开关（V1.11 7.2 全局锁）。
     * 与旧键 tts_enabled 双向同步：老用户升级后保持原来的朗读状态，
     * 新装按旧键默认值 true —— 这是此前用户明确认可的默认开启口径。
     */
    fun ttsGlobalEnable(): Boolean {
        if (!sp.contains("tts_global_enable")) return ttsEnabled()
        return bool("tts_global_enable", ttsEnabled())
    }

    fun setTtsGlobalEnable(v: Boolean) = setTtsEnabled(v)

    /** v3.8 长辈文字大小 0~100，默认 30（基准，不放大也不缩小）；拖动当场生效。 */
    fun elderFontPercent(): Int = sp.getInt("elder_font_percent", 30)
    fun setElderFontPercent(v: Int) {
        sp.edit().putInt("elder_font_percent", v.coerceIn(0, 100)).apply()
    }

    /** v3.8 新闻推送：默认关，用户主动开启才推；听直播时静默由 Notify 处理。 */
    fun newsPushEnabled(): Boolean = bool("news_push_enabled", false)
    fun setNewsPushEnabled(v: Boolean) {
        sp.edit().putBoolean("news_push_enabled", v).apply()
    }


    /** tts_rate / tts_pitch：0.5~2.0，仅长辈模式生效。 */
    fun ttsRate(): Float = sp.getFloat("tts_rate", 1.0f)
    fun setTtsRate(v: Float) { sp.edit().putFloat("tts_rate", v.coerceIn(0.5f, 2.0f)).apply() }
    fun ttsPitch(): Float = sp.getFloat("tts_pitch", 1.0f)
    fun setTtsPitch(v: Float) { sp.edit().putFloat("tts_pitch", v.coerceIn(0.5f, 2.0f)).apply() }

    /** tts_auto_next：读完自动切下一条，默认 true，仅长辈模式生效。 */
    fun ttsAutoNext(): Boolean = bool("tts_auto_next", true)
    fun setTtsAutoNext(v: Boolean) = put("tts_auto_next", v)

    /** 5.2：长辈模式字号滑块倍率 0.9~1.6。 */
    fun elderFontScale(): Float = sp.getFloat("elder_font_scale", 1.0f)
    fun setElderFontScale(v: Float) {
        sp.edit().putFloat("elder_font_scale", v.coerceIn(0.9f, 1.6f)).apply()
    }

    /** braille_mac_addr / braille_code_type：盲文点显器 MAC 与编码（han / eng）。 */
    fun brailleMac(): String = str("braille_mac_addr", "")
    fun setBrailleMac(v: String) = put("braille_mac_addr", v.trim())
    fun brailleCodeType(): String = str("braille_code_type", "han")
    fun setBrailleCodeType(v: String) = put("braille_code_type", if (v == "eng") "eng" else "han")

    /** 6.7.7：摩斯四参数，默认 100 / 300 / 200 / 600 毫秒。 */
    fun morseDotMs(): Int = sp.getInt("morse_dot_ms", 100)
    fun setMorseDotMs(v: Int) { sp.edit().putInt("morse_dot_ms", v.coerceIn(40, 600)).apply() }
    fun morseDashMs(): Int = sp.getInt("morse_dash_ms", 300)
    fun setMorseDashMs(v: Int) { sp.edit().putInt("morse_dash_ms", v.coerceIn(80, 1200)).apply() }
    fun morseCharGap(): Int = sp.getInt("morse_char_gap", 200)
    fun setMorseCharGap(v: Int) { sp.edit().putInt("morse_char_gap", v.coerceIn(50, 1000)).apply() }
    fun morseWordGap(): Int = sp.getInt("morse_word_gap", 600)
    fun setMorseWordGap(v: Int) { sp.edit().putInt("morse_word_gap", v.coerceIn(100, 2000)).apply() }

    /** deafblind_output_mode：braille_auto / braille_only / morse_only。 */
    fun deafblindOutputMode(): String = str("deafblind_output_mode", "braille_auto")
    fun setDeafblindOutputMode(v: String) = put("deafblind_output_mode",
        if (v in listOf("braille_auto", "braille_only", "morse_only")) v else "braille_auto")

    /** 6.7.4：操作回执震动，默认开启。 */
    fun deafblindAck(): Boolean = bool("deafblind_ack", true)
    fun setDeafblindAck(v: Boolean) = put("deafblind_ack", v)

    /** 新增键纳入配置指纹：测试模式改过这些也会重跑自检。 */
    fun specFingerprint(): String = listOf(
        appMode(), autoSwitchBlindMode(), ttsGlobalEnable(), ttsRate(), ttsPitch(),
        ttsAutoNext(), elderFontScale(), brailleMac(), brailleCodeType(),
        morseDotMs(), morseDashMs(), morseCharGap(), morseWordGap(),
        deafblindOutputMode(), deafblindAck()
    ).joinToString("|")

    // ---------- v4.0 新增：显示与朗读 / 迈进2027 / 离线缓存 ----------

    /** 正文字号百分比：85 / 100 / 115 / 130，默认 100。 */
    fun fontPercent(): Int = sp.getInt("v4_font_percent", 100).coerceIn(80, 160)
    fun setFontPercent(v: Int) { sp.edit().putInt("v4_font_percent", v.coerceIn(80, 160)).apply() }

    /** 按钮文字百分比：90 / 100 / 115，默认 100。 */
    fun btnFontPercent(): Int = sp.getInt("v4_btn_font_percent", 100).coerceIn(80, 150)
    fun setBtnFontPercent(v: Int) { sp.edit().putInt("v4_btn_font_percent", v.coerceIn(80, 150)).apply() }

    /** 迈进2027：用户自建的新年愿望清单，一行一条，带 [x] 表示已完成。 */
    fun wishes(): String = str("v4_wishes", "")
    fun setWishes(v: String) = put("v4_wishes", v)

    /** 合集/专栏阅读进度与收藏的栏目。 */
    fun columnRead(): String = str("v4_column_read", "")
    fun setColumnRead(v: String) = put("v4_column_read", v)

    /** 聚合新闻缓存（JSON），离线时先展示上一次成功抓取的内容。 */
    fun feedCache(): String = str("v4_feed_cache", "")
    fun setFeedCache(v: String) = put("v4_feed_cache", v)
    fun feedCacheAt(): String = str("v4_feed_cache_at", "")
    fun setFeedCacheAt(v: String) = put("v4_feed_cache_at", v)



    /** 4.0.4 首页顶部栏目开关（逗号分隔的栏目 id；精选与虚拟固定开启）。 */
    fun homeTabs(): String {
        // 历史版本的默认值，装过旧版但从没动过栏目的，升级时统一换成新顺序
        val old405 = "featured,virtual,tech,finance,sports,world,video,2027"
        val old406 = "featured,virtual,tech,finance,society,sports,world,video,2027"
        val newDefault = "featured,virtual,video,2027,tech,finance,society,sports,world"
        val v = str("v5_home_tabs", newDefault)
        if (v == old405 || v == old406) { put("v5_home_tabs", newDefault); return newDefault }
        return v
    }
    fun setHomeTabs(v: String) = put("v5_home_tabs", v)

    /** 4.0 顶部滚动公告（JSON 字符串，空串表示当前没有公告）。 */
    fun announcements(): String = str("v4_announcements", "")
    fun setAnnouncements(v: String) = put("v4_announcements", v)

    /** 广播收藏频道 id。 */
    fun radioFav(): String = str("v4_radio_fav", "")
    fun setRadioFav(v: String) = put("v4_radio_fav", v)

    /** 4.0 搜索历史（换行分隔，最多 12 条）。 */
    fun v4SearchHistory(): String = str("v4_search_history", "")
    fun setV4SearchHistory(v: String) = put("v4_search_history", v)

    @Suppress("unused")
    private fun int(key: String, fallback: Int): Int = sp.getInt(key, fallback)

    fun clearAll() { sp.edit().clear().apply() }
}
