# NewsPulse 在线服务 · 服务器版部署指南

同一个 `server.py`，三个平台三套装法。零第三方 Python 依赖，只需要 Python 3.8+。

| 平台 | 安装方式 | 管理方式 |
| --- | --- | --- |
| 飞牛 NAS（fnOS） | 网页 Docker → Compose | 仅网页（管理面板 /admin/） |
| Ubuntu / Debian | SSH 一键脚本 | SSH（systemctl）+ 网页（/admin/） |
| 手机 Linux（Termux） | SSH/本机一键脚本 | SSH（./start.sh ./stop.sh）+ 网页（/admin/） |

默认端口 18080。数据全部落在 `data/` 目录，升级不丢数据。

---

## 一、飞牛 NAS（fnOS，仅网页操作）

1. 在飞牛网页：文件管理新建目录，例如 `/vol1/docker/newspulse`。
2. 上传这 4 个文件到该目录：`docker-compose.yml`、`server.py`、`admin.html`、`data/`（整个文件夹）。
3. 打开 飞牛「Docker → Compose → 新建项目」，选择该目录下的 `docker-compose.yml`，直接启动。
   - compose 里已写死演示密钥，**上公网前必须改掉** `NP_HMAC_KEY` 和 `NP_ADMIN_TOKEN`，并同步改手机端「测试模式 → 远端更新自检」里的同两项。
4. 启动后浏览器访问 `http://NAS内网IP:18080/health`，返回 JSON 即成功。
5. 管理面板：`http://NAS内网IP:18080/admin/`（页面右上角填 NP_ADMIN_TOKEN）。
6. 更新版本：在 `data/draft.json` 改草稿后，用面板「发布」按钮放量；也可以让局域网内任意电脑执行 `bash publish.sh http://NAS内网IP:18080`。

注意：飞牛仅提供网页；compose 起停、日志都在飞牛 Docker 网页里看。

---

## 二、Ubuntu / Debian（SSH + 网页）

SSH 进服务器，上传本目录后：

```bash
bash install-ubuntu.sh          # 默认端口 18080
# bash install-ubuntu.sh 8080   # 自定义端口
```

装完自动注册 systemd 服务 `newspulse-remote` 并开机自启。

- 启动/停止/重启/状态：`sudo systemctl {start|stop|restart|status} newspulse-remote`
- 看日志：`journalctl -u newspulse-remote -f`
- 管理面板：`http://服务器IP:18080/admin/`
- 发布新版：`bash publish.sh`
- 密钥在 `.env`（权限 600），与 systemd unit、手机端三处保持一致。

上公网：在 DDNS 域名后面用 Caddy/Nginx 反代 HTTPS 到 127.0.0.1:18080，不要把明文 HTTP 直接暴露公网。

## 三、手机 Linux（Termux，SSH + 网页）

Termux 里上传本目录（`scp -r` 或 Termux 自带文件管理）：

```bash
pkg update && pkg install -y python curl bash
bash install-termux.sh          # 默认端口 18080
```

- 日常控制：`./start.sh` 启动 · `./stop.sh` 停止 · `cat data/server.log` 看日志
- 管理面板：本机 `http://127.0.0.1:18080/admin/`，同局域网 `http://手机局域网IP:18080/admin/`
- 防杀后台：Termux 通知栏点「Acquire wakelock」，系统电池里允许 Termux 后台运行；关机/重启后再 `./start.sh`。

Termux 没有 systemd，靠 nohup 常驻；长时间跑建议搭配 `termux-wake-lock`。

---

## 四、手机端（拾闻 APP）要填的三栏

「测试模式 → 远端更新自检」：

- 引导地址：`http://服务器IP:18080`（或反代后的 https 域名）
- 验签密钥：部署时生成的 `NP_HMAC_KEY`
- 后台 Token：部署时生成的 `NP_ADMIN_TOKEN`

三栏填好点「跑完整链路」，服务灯亮绿即通。

## 五、常用接口（SSH 下可直接 curl）

```bash
curl http://127.0.0.1:18080/health                 # 健康检查 + 模块可用性
curl http://127.0.0.1:18080/config?app=54&uid=test # 配置下发
curl -X POST -H "X-Admin-Token: 你的Token" http://127.0.0.1:18080/admin/api/status  # 状态总览
curl -X POST -H "X-Admin-Token: 你的Token" -d '{}' http://127.0.0.1:18080/admin/rollback # 回滚上一版
```
