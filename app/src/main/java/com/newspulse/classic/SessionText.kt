package com.newspulse.classic

/**
 * v3.8.31 全套 UI 适配的统一真源。
 *
 * 之前只改了账户页，我的页 / 长辈 / 视障 / 深浅里还各写各的
 * 状态后缀与老账号叫法，同一个状态在不同页面长得不一样。
 * 现在所有页面只读这里：
 * 标准页、长辈页、视障页、盲聋读屏、深浅两套，全部取同一份字符串。
 */
object SessionText {
    const val LOCAL = "本地账号"
    const val ONLINE = "在线账号"
    const val NOT_LOGGED = "未登录"
    const val LOGGED = "已登录"

    /** 全部页面共用：不管本地还是在线，一律只显示「已登录」。 */
    fun status(): String = if (Account.isLoggedIn()) LOGGED else NOT_LOGGED

    const val LOGIN_INTRO =
        "登录会先检测在线服务：连上走在线，没连上走本地。" +
        "本地账号会在下一次连上服务器时自动上传为在线账号。"
    const val LOGIN_SUB = "之后可选择使用本地账号或在线账号登录。"
    const val ACCOUNT_INTRO =
        "本地账号是根，只有本地账号可登录至在线服务并上传。" +
        "连不上服务器时自动使用本地账号，下次连上会补传。"
    const val LOCAL_ACCOUNT_ROW = "本地账号"
    const val ONLINE_ACCOUNT_ROW = "在线账号"

    const val UPLOAD_TITLE = "是否登录在线服务"
    const val UPLOAD_BODY = "欢迎使用在线服务，在线服务登录后，您将可以使用更多的服务"
    const val UPLOAD_NOTE1 = "注意:在线服务不上传你的自定义头像图片"
    const val UPLOAD_NOTE2 = "会上传你的账户信息、收藏等"
    const val UPLOAD_OK = "登录"
    const val UPLOAD_CANCEL = "暂不登录"
}
