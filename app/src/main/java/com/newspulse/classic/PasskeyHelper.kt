package com.newspulse.classic

import android.app.Activity
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 4.0.12：通行密钥（Passkey / WebAuthn）登录与绑定。
 *
 * 接入方式按 Google 官方 Credential Manager：
 *   - 绑定：createPublicKeyCredential（服务端 /auth/passkey/register/options 下发 challenge）
 *   - 登录：getCredential(GetPublicKeyCredentialOption)（可发现凭据，无需先输账号）
 * 通行密钥由 Google Play 服务 / 系统凭据提供方保存，应用不接触私钥；
 * 服务端用纯 Python P-256 验签（见 remote-server/server.py）。
 */
object PasskeyHelper {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun failed(note: String): OnlineService.InheritResult =
        OnlineService.InheritResult(false, "", "", "", "", "", "", 0, "", 0, note)

    private fun friendly(t: Throwable): String {
        val raw = t.message?.trim().orEmpty()
        val name = t.javaClass.simpleName
        val hint = when {
            name.contains("NoCredential", true) -> "本机没有找到可用的通行密钥"
            name.contains("Unsupported", true) -> "当前设备系统不支持通行密钥"
            name.contains("NoCreateOption", true) -> "当前设备没有可创建通行密钥的凭据提供方"
            name.contains("ProviderConfiguration", true) -> "未找到可用的凭据提供方（需 Google Play 服务）"
            name.contains("Cancel", true) -> "已取消通行密钥操作"
            else -> "通行密钥服务不可用或操作失败"
        }
        return if (raw.isBlank()) "$hint（$name）" else "$hint（$name：${raw.take(100)}）"
    }

    /** 在当前已登录账号上绑定通行密钥（需已连接在线服务并拿到在线 token）。 */
    fun register(a: Activity, onDone: (Boolean, String) -> Unit) {
        OnlineService.passkeyRegisterOptions(a) { opt, note ->
            if (opt == null) {
                onDone(false, note.ifBlank { "无法获取通行密钥注册参数，请确认已连接在线服务" })
                return@passkeyRegisterOptions
            }
            scope.launch {
                try {
                    val cm = CredentialManager.create(a)
                    val resp = cm.createCredential(
                        context = a,
                        request = CreatePublicKeyCredentialRequest(requestJson = opt.toString())
                    )
                    val json = (resp as? CreatePublicKeyCredentialResponse)
                        ?.registrationResponseJson ?: resp.data.toString()
                    OnlineService.passkeyRegister(a, json) { ok, msg ->
                        if (ok) Prefs.setPasskeyBound(true)
                        onDone(ok, msg.ifBlank { if (ok) "通行密钥已绑定" else "绑定失败" })
                    }
                } catch (t: Throwable) {
                    onDone(false, friendly(t))
                }
            }
        }
    }

    /** 使用通行密钥登录：成功时返回完整账号资料，可直接 applyProfile。 */
    fun login(a: Activity, onDone: (OnlineService.InheritResult) -> Unit) {
        OnlineService.passkeyLoginOptions(a) { opt, note ->
            if (opt == null) {
                onDone(failed(note.ifBlank { "无法获取通行密钥登录参数，请确认已连接在线服务" }))
                return@passkeyLoginOptions
            }
            scope.launch {
                try {
                    val cm = CredentialManager.create(a)
                    val request = GetCredentialRequest(
                        listOf(GetPublicKeyCredentialOption(requestJson = opt.toString()))
                    )
                    val resp = cm.getCredential(context = a, request = request)
                    val cred = resp.credential
                    if (cred is PublicKeyCredential) {
                        OnlineService.passkeyLogin(a, cred.authenticationResponseJson) { r ->
                            onDone(r)
                        }
                    } else {
                        onDone(failed("返回的不是通行密钥凭据，请重试"))
                    }
                } catch (t: Throwable) {
                    onDone(failed(friendly(t)))
                }
            }
        }
    }
}
