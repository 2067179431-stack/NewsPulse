package com.newspulse.classic

/**
 * 《无障碍制作规范 v1.0》第三章：TalkBack 逐页播报文案，全部写死。
 *
 * 不是「给控件加个描述」，而是每个页面「读出来是什么」逐条定稿。
 * 页面只负责把数据填进来，文案不散落在各处。
 */
object Talk {

    // ---------- 3.2 首页 ----------
    fun homeEnter(count: Int, netLabel: String, connected: Boolean): String =
        "拾闻首页，共 $count 条新闻，当前网络${if (connected) "已连接" else "未连接"}，$netLabel。"

    fun newsItem(index: Int, total: Int, title: String, source: String, time: String): String =
        (if (total > 0) "第 $index 条新闻，共 $total 条。" else "新闻。") +
        "标题：$title。来源：$source，发布时间 $time。双击打开。"

    fun carousel(index: Int, total: Int, caption: String): String =
        "轮播图，第 $index 张共 $total 张，内容：$caption。双击查看详情。"

    fun bottomTab(label: String, selected: Boolean, hint: String = ""): String =
        "$label，${if (selected) "当前选中" else "未选中"}${if (hint.isBlank()) "。" else "，$hint。"}"

    // ---------- 3.3 直播详情页 ----------
    fun liveEnter(channel: String, state: String, connect: String, latencyMs: Int): String =
        "直播详情，频道：$channel。当前状态：$state。连接方式：$connect。连接延迟：$latencyMs 毫秒。"

    fun liveDisconnected(): String = "频道已断开，正在重连。"
    fun liveReconnected(latencyMs: Int): String = "重连成功，延迟 $latencyMs 毫秒。"

    fun liveState(state: String): String = "当前状态：$state。不要只看颜色圆点，以这行文字为准。"

    fun btnInApp(stream: String, playing: Boolean): String =
        "在本应用内播放，$stream。${if (playing) "当前频道正在播出，可点击。" else "当前未开播，暂不可点击。"}"

    fun btnExternal(): String = "用其他应用打开。双击后由系统选择外部播放器。"
    fun btnRecheck(ok: Boolean): String =
        "重新检测，当前检测状态${if (ok) "正常" else "异常"}。双击重新判定网络与播出状态。"
    fun audioNoVideo(): String = "本频道为音频广播，无视频画面。只输出声音，屏幕不会显示视频。"

    fun latency(ms: Int): String = "连接延迟，$ms 毫秒。数值越小越流畅。"

    // ---------- 3.4 详情正文页 ----------
    fun articleTitle(t: String): String = "新闻标题：$t。"
    fun articlePara(index: Int, total: Int, text: String): String =
        "正文第 $index 段，共 $total 段。$text"
    fun share(): String = "分享本文，双击打开分享选项。"
    fun image(caption: String?): String =
        if (caption.isNullOrBlank()) "配图，无文字说明。" else "配图，说明文字：$caption。"
    fun prevNext(): String = "底部导航，上一条与下一条新闻，两个大按钮。"

    // ---------- 3.5 我的 / 设置 ----------
    fun settingRow(label: String, state: String): String = "$label，当前$state，双击进入。"
    fun switchRow(label: String, on: Boolean): String =
        "$label，当前${if (on) "开启" else "关闭"}，双击切换。"
    fun version(v: String): String = "版本号 $v，无需更新。"
    fun dangerConfirm(action: String): String =
        "危险操作二次确认：$action。确认后不可撤销，请双击「确认」继续，或双击「取消」返回。"

    // ---------- 3.6 测试模式 ----------
    fun testButton(what: String, state: String): String =
        "测试按钮：$what。当前$state。双击执行该测试。"
    fun errorFull(code: String, reason: String, action: String): String =
        "报错弹窗，编号 $code。原因：$reason。建议操作：$action。"

    // ---------- 3.7 身份验证器 TOTP ----------
    fun totpQr(account: String): String =
        "扫码添加密钥二维码，当前账号：$account。双击可放大二维码。若无法扫码，下方有手动输入入口。"
    fun totpDigits(digits: String, seconds: Int): String =
        "当前验证码：${digits.toCharArray().joinToString(" ")}，$seconds 秒后刷新。每一位都可单独聚焦读取。"
    fun totpManual(): String =
        "手动输入密钥入口。无法扫码时，双击这里用键盘输入 Base32 密钥，TalkBack 可读到输入框。"

    // ---------- 长辈模式切换提示 ----------
    fun elderSwitched(on: Boolean): String =
        if (on) "已切换到长辈模式，如需切回请在设置中关闭。"
        else "已关闭长辈模式，返回标准界面。"

    // ---------- 盲聋模式帮助 ----------
    fun deafBlindHelp(): String =
        "盲聋兜底模式。不依赖听觉、不依赖视觉，信息只靠盲文点阵与震动摩斯码。" +
        "所有语音链路已关闭，包括系统读屏语音与长辈内置朗读。" +
        "盲文点显器在线时优先输出盲文，设备断开自动降级为震动摩斯；" +
        "点时长、划时长、字符间隔、单词间隔都可在陪护设置里调整。" +
        "盲文点显器按键支持上一条、下一条、确认输出、标记收藏、搜索、返回组首；" +
        "触屏作为陪护调试备用：单指上滑下一条、下滑上一条、轻点确认、长按返回组首、" +
        "双指长按退出本模式回到视障读屏版。禁止三指及以上复杂手势。" +
        "长按顶部标题进陪护设置，所有改动必须点确认保存才生效。" +
        "本模式不适合阅读长文，只用于翻新闻列表、启停与切频道。" +
        "本机没有汉字拼音转写库，现行汉语盲文为码位降级映射，英文与数字走标准六点盲文。" +
        "老旧手机马达震感弱时，建议使用蓝牙盲文点显器。"
}
