# 拾闻 Classic · Android 6.0+ 源码工程

一个**离线优先、传统 View + XML 界面**的新闻 App 完整源码工程。

这版是按要求重做的：上一版走的是 minSdk 26 + Jetpack Compose + Material3 的新版路线，安卓 6 装不上、UI 味儿也不对。这一版全部回退到 **Android 6~9 观感**，并把订阅式功能收进**需要密码的测试模式**。

> 交付物是可编译源码工程，不是 APK。本机没有 Android SDK，没有跑过 Gradle 构建；请在 Debian 上按下面步骤编译。

---

## 一、先说你最关心的两件事

### 1. 测试模式密码

```
np@2019
```

- 底部「测试」Tab 和抽屉里的「测试模式」都要输这个密码才能进
- 密码存在本机 SharedPreferences，**「设置 → 测试模式密码」里可以查看 / 修改**
- 改完会重新上锁（下次进入要再输一次）
- 这是本地演示校验，不是安全机制；密码明文写在 `Prefs.DEFAULT_PASSWORD` 和设置页里

### 2. 兼容范围

| 项 | 值 |
| --- | --- |
| minSdk | **23（Android 6.0）** |
| targetSdk | 34 |
| compileSdk | 34 |
| UI | 传统 View + XML + AppCompat DayNight |
| 无 | Compose / Material3 / Navigation / Room / Coil / Hilt / KSP |

**为什么这样就能覆盖到最新 Android**：能装的下限由 minSdk 决定；上限不靠 targetSdk 卡，而是靠「不调用任何 API 23 以上才有的必需方法」——夜间模式走 AppCompat、图标走 vector（API 21+）、存储走 SharedPreferences、网络走 OkHttp、抽屉走 androidx.drawerlayout。新系统上的新限制用 `values-v31` 单独适配（系统启动页配色），并显式声明 `android:exported`。Android 6.0 到当前最新系统都能安装运行。

> 没选 Android 2.x / 4.4 的 Holo 风：minSdk 23 下那套控件和 6.0+ 的系统组件混在一起反而别扭；6~9 区间的实色工具栏 + 抽屉 + 底部按键，是这套工程最协调的落点。

---

## 二、主界面长什么样

```
冷启动
└── 启动页（渐变背景 + 默认 Logo，淡入 → 2.4s 渐隐 → 3 秒退出）
    └── 主界面
        ├── 顶部三栏：夜间模式 / 搜索 / 三个横（抽屉）
        ├── 中间画面：8 个页面共用容器
        └── 底部四键：首页 / 最新 / 我的 / 测试
            └── 抽屉（点三个横打开）
                ├── 账号栏
                │   ├── 默认壁纸（渐变）
                │   ├── 默认头像
                │   ├── Guest（离线登录后变昵称）
                │   ├── 默认签名：这个人很懒，什么都没留下～
                │   └── 登录 / 注册
                └── 消息 / 收藏 / 更多 / 设置 / 测试模式
```

**账号与登录**
- 支持**离线登录**与**在线登录**两种入口
- 目前没有服务器 → **只有离线登录可用**：输入昵称，只存本机，不上传
- 点「在线登录」会提示「已预留：待服务器接入后启用」；代码里留了入口，接后端时把 `Dialogs.login()` 的在线分支换成接口调用即可
- 抽屉头下方固定写着「离线模式 · 在线登录已预留」

**订阅式去哪了**
- 不在主界面。RSS/Atom 订阅源、抓取、演示数据开关，全部只在**测试模式**里
- 抓取层带可识别 UA、仅 HTTPS、响应体 1MB 上限、最多 3 个源并发（实际按源数并发，示例源 3 个）、按链接去重后最多缓存 120 条
- 默认只保存标题、摘要、原文链接与元信息，不保存全文

---

## 三、打包与签名（重点）

先说清楚「为什么直接进那个应用打包不了」，再给出能出签名包的做法。

### 3.0 为什么 AIDE / 手机端直接打包会失败

不是工程缺东西，是**构建内核的代差**：

| | 本工程 | AIDE Pro 等手机 IDE |
| --- | --- | --- |
| Gradle | 8.7 | 内核锁在 5.6.4 左右 |
| AGP | 8.5.2 | 上限约 3.6.4 |
| 构建脚本 | Groovy DSL（已为兼容改成 `.gradle`） | 只吃很老的 Gradle 结构 |
| 语言 | Kotlin | 以 Java/XML 为主，无 Kotlin 编译器 |
| 依赖 | AndroidX 1.7 / core-ktx 1.13 / OkHttp 4.12 | 拉不动新坐标 |

所以 AIDE 里点「打包」会在 `Could not resolve com.android.tools.build:gradle:8.5.2` 或 Kotlin 编译那一步直接挂掉。这个没法靠改几行配置绕过，只能换构建环境。

另外**我这边有一个真实的坑**：源码包里没放二进制 `gradle-wrapper.jar`（不分发第三方二进制），所以直接跑 `./gradlew` 会被脚本拦下并提示缺失。下面的脚本会把这一步自动补上。

**结论**：要出签名 APK，走 Debian 本地（3.2）最省事；坚持只用手机就走云编译（3.5）。

### 3.1 环境准备（只需一次）

```bash
sudo apt update
sudo apt install -y openjdk-17-jdk unzip wget git
java -version        # 必须是 17
```

Android SDK（只需 Platform 34 + Build-Tools）：

```bash
mkdir -p ~/Android/Sdk/cmdline-tools && cd ~/Android/Sdk/cmdline-tools
wget https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -O c.zip
unzip -q c.zip && rm -rf latest && mv cmdline-tools latest && rm c.zip

cat >> ~/.bashrc <<'EOF'
export ANDROID_HOME=$HOME/Android/Sdk
export ANDROID_SDK_ROOT=$HOME/Android/Sdk
export PATH=$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH
EOF
source ~/.bashrc

yes | sdkmanager --licenses >/dev/null
sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"
```

Gradle 8.7（**别用 apt 的 gradle，太老**）：

```bash
cd ~
wget https://services.gradle.org/distributions/gradle-8.7-bin.zip
unzip -q gradle-8.7-bin.zip -d $HOME

cd ~/NewsPulse-v2.5
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
~/gradle-8.7/bin/gradle wrapper --gradle-version 8.7   # 补上包里没放的 wrapper jar
chmod +x gradlew
./gradlew assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

装到手机：开 USB 调试后 `adb install -r app/build/outputs/apk/debug/app-debug.apk`，或把 apk 传过去点安装（开「未知来源」）。

> 源码包不含二进制 `gradle-wrapper.jar`。`gradlew` 检测到缺失会给出提示；Android Studio `File → Open` 本目录也会自动补齐。

### 3.2 一条命令出签名包（推荐）

```bash
cd ~/NewsPulse-v2.5
bash setup-debian.sh
```

脚本按顺序做完：装 JDK 17 / Android SDK 34 / Build-Tools → 下载 Gradle 8.7 → **补齐 `gradle-wrapper.jar`** → 生成签名密钥 → `./gradlew assembleRelease` → `apksigner verify` 验证。

产物：`app/build/outputs/apk/release/app-release.apk`（**已签名，可直接安装**）

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

### 3.3 签名到底怎么配的

`app/build.gradle` 里加了 `signingConfigs.release`，密钥信息**只从 `local.properties` 或环境变量读**，不写进源码、不进仓库：

```properties
sdk.dir=/home/you/Android/Sdk
keystore.file=/home/you/NewsPulseClassic/keystore/newspulse-release.p12
keystore.password=你的密码
keystore.alias=newspulse
keystore.keyPassword=你的密码
```

- 配齐 → `assembleRelease` 直接产出**已签名** APK
- 没配 → 产出 `app-release-unsigned.apk`，用 3.4 补签
- `local.properties`、`*.p12`、`*.jks` 都已在 `.gitignore` 里

**一个容易踩的坑**：`minSdk 23`，所以签名必须是 **v1 + v2 双签**。Android 6.0 / 7.0 只认 v1（jar 签名），纯 v2 包在老机器上直接解析失败。AGP 会按 minSdk 自动处理；手动补签脚本里也显式写了 `--v1-signing-enabled true --v2-signing-enabled true --min-sdk-version 23`。

### 3.4 拆开手动做（想看清每一步）

```bash
# 1) 生成密钥（PKCS12，RSA 2048，有效期 10000 天）
bash scripts/generate-keystore.sh 你的密码 newspulse

# 2) 打包（已配密钥时直接出签名包）
./gradlew assembleRelease

# 3) 若只有 unsigned 包，补签：zipalign → apksigner sign → verify
bash scripts/sign-apk.sh \
  app/build/outputs/apk/release/app-release-unsigned.apk \
  NewsPulseClassic-signed.apk 你的密码 newspulse

# 4) 验证签名方案
$ANDROID_HOME/build-tools/34.0.0/apksigner verify --verbose \
  --min-sdk-version 23 NewsPulseClassic-signed.apk
```

顺序不能反：**先 zipalign 再签名**。签名后做对齐会破坏签名块。

### 3.5 手机上也能拿到签名包：云编译（v2.5 重新补齐）

部署文件 `.github/workflows/build.yml` 已随 v2.5 源码包补回并升级。推到 GitHub 后：
**Actions → 拾闻 Classic v2.5 · 云编译出包 → Run workflow**，选 `both / release / debug` 即可；
push 到 main/master 也会自动跑（只改 md 不触发）。产物在 Actions 的 artifact
`NewsPulse-v2.5-APKs` 里（保留 90 天），文件名带 `NewsPulse-v2.5-` 前缀。

工作流自己装 JDK 17 / SDK 34 / Build-Tools 34.0.0 / Gradle 8.7、补齐 `gradle-wrapper.jar`，
首次构建会自动拉 `com.google.zxing:core:3.5.3`（v2.5 真二维码依赖），不需要本地装任何环境。

正式发布前把密钥放进仓库 Secrets：

```bash
base64 -w0 keystore/newspulse-release.p12   # 输出填到 NP_KEYSTORE_BASE64
# 另外两个 Secret：
#   NP_KEYSTORE_PASSWORD / NP_KEY_ALIAS（默认 newspulse）
```

未配置 Secret 时 CI 会使用临时密钥出包，仅适用于自测，**不适用于发布或覆盖升级**。
`minSdk 23` 走 v1+v2 双签，产物会经 `apksigner verify` 校验。

> 本地出包仍以 3.7 的 Termux 一条命令为主；云编译只是补回的备用通道，不用也行。

### 3.6 关于密钥的硬规矩

- 密钥 = 应用身份。**丢了就没法给已装的用户做覆盖升级**，只能换包名重装
- 备份到离线介质，别只放工程目录里
- 默认密码 `newspulse123` 只是让脚本能跑通，发布前必须改
- 别把 keystore 提交到任何仓库（`.gitignore` 已挡住）

### 3.7 手机 Termux 一键（换源之后）

源换好、依赖装好之后，工程里已经固化了三处加速：

- `gradle/wrapper/gradle-wrapper.properties` → 华为云 Gradle 发行版（`./gradlew` 的兜底，脚本构建不走它）
- `settings.gradle` → 阿里云 public / google / gradle-plugin 优先，官方兜底
- `setup-termux.sh` → **Gradle 发行版多源自动切换**（华为云 → 华为云备用域 → 腾讯云 → 官方）、自动装 SDK、补 wrapper jar、写 `aapt2FromMavenOverride`（用 Termux 的 arm64 aapt2，避开 x86_64 的 `Exec format error`）、限制内存、出 debug 包

把 `NewsPulse-v2.5.zip` 放进 `/sdcard/Download/`，**就一条命令**（解压 + 出包一次做完）：

```bash
unzip -o /sdcard/Download/NewsPulse-v2.5.zip -d ~ && bash ~/NewsPulse-v2.5/setup-termux.sh
```

已经解压过工程的话更短：

```bash
cd ~/NewsPulse-v2.5 && bash setup-termux.sh
```

跑完去 `/sdcard/Download/NewsPulseClassic-debug.apk` 点安装，或 `termux-open /sdcard/Download/NewsPulseClassic-debug.apk`。
debug 包自带签名，不用碰密钥。

> **只用 zip，不用额外下任何 .sh，不用先敲三条命令**。脚本会自己 `pkg install` 缺的依赖、
> 自己 `termux-setup-storage`、自己 `termux-wake-lock`。
> 只有**全新 Termux 从没换过源**时，才需要先跑一次 `termux-change-repo`（这是一次性环境设置，不是部署步骤）。
> 手机上一条一行敲完回车，别把多行粘成一行。
> 正式 release 签名仍建议放 Debian / Actions 做 —— Termux 上的 `zipalign` 是 x86_64 二进制，跑不动。

**判断脚本有没有跑完**：看到 `✅ 完成！` 和 `已拷出` 才算完；只停在某一步就回 `$` 提示符 = 中途退出了，别以为好了。下载和 SDK 安装都显示进度、失败会给明确提示。

**`ERROR: JAVA_HOME is not set`**：Termux 里 `java -version` 能跑，但 Google 的 `sdkmanager` 只认 `JAVA_HOME` 环境变量。脚本已自动探测并导出；若用旧版脚本，先手动 `export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")"` 再重跑即可。这不是下载断了，别去折腾 zip。

**`Gradle 发行版下载失败 / 404`**：镜像站可能没同步某个版本，或只放了 zip 没放 `.sha256`。脚本会按顺序自动换源，每个源都重新下载（不做跨源续传，避免拼成坏包），并校验 zip 完整性。四个源全挂时，用手机浏览器下 `gradle-8.7-bin.zip` 丢进 `/sdcard/Download/`，重跑会自动复用。

**Google 源下 cmdline-tools 太慢/断了**：脚本会自动清掉半截包、支持续传。最省事的是手机浏览器打开 `https://developer.android.google.cn/studio#command-line-tools-only` 下好 zip，丢进 `/sdcard/Download/`，重跑 `bash setup-termux.sh` 会自动复用，不用在终端硬等。

---

## 四、目录结构

```
NewsPulseClassic/
├── settings.gradle / build.gradle / gradle.properties
├── gradle/wrapper/gradle-wrapper.properties
├── gradlew / gradlew.bat
├── setup-debian.sh                 # Debian 一键：环境 + 密钥 + 签名包
├── setup-termux.sh                 # Termux 一键：SDK + 加速源 + debug 包
├── go.sh                           # Termux 菜单总入口：纯英文名，按数字出包/提交
├── 一键出包.sh                     # 总入口：找 zip → 解压 → 补依赖 → 出 APK
├── 一键更新仓库.sh                 # 备份 → 覆盖 → commit → push 到 GitHub
├── 接下来怎么操作.md               # 两条命令走完全流程 + 验收清单
├── 本次改动说明.md                 # v2.5 逐条改动与默认口径
├── scripts/generate-keystore.sh    # keytool 生成 PKCS12 密钥
├── scripts/sign-apk.sh             # zipalign → apksigner sign → verify
├── .github/workflows/build.yml     # 部署文件：云编译 + 签名 + 上传 artifact
├── .gitignore                      # 密钥 / local.properties / 构建产物
├── app/build.gradle                # 含 signingConfigs.release + zxing core 3.5.3
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── java/com/newspulse/classic/
│   │   ├── App.kt                 # Application，初始化 Prefs 与夜间模式
│   │   ├── Prefs.kt               # 全离线 SharedPreferences 封装
│   │   ├── Models.kt              # Src / NewsItem
│   │   ├── Row.kt                 # 列表行 + BaseAdapter
│   │   ├── Dialogs.kt             # 登录 / 密码 / 输入 / 添加源 / 详情
│   │   ├── DemoData.kt            # 内置演示数据与示例源
│   │   ├── RssHub.kt              # 测试模式专用：抓取 + RSS/Atom 解析 + 本地缓存
│   │   ├── SplashActivity.kt      # 3 秒渐变启动页
│   │   └── MainActivity.kt        # 顶三键 / 底四键 / 抽屉 / 8 个页面 / 密码闸门
│   └── res/
│       ├── layout/                # 启动页、主界面、抽屉头、通用页、行、4 个对话框
│       ├── drawable/              # 渐变、卡片、Tab selector、默认头像/Logo、线性图标
│       ├── mipmap*/               # 启动器图标（含 API 23~25 的兜底 vector）
│       ├── values/ + values-night/ + values-v31/
│       └── xml/                   # 备份规则
├── README.md                     # 本文件
├── 设计说明.md                   # UI 结构、交互流程、取舍理由
└── 兼容与合规说明.md             # 版本边界、上线前 checklist
```

---

## 五、功能清单

**主界面**
- 启动页：渐变背景 + 默认 Logo，淡入 → 渐隐 → 3 秒退出（设置里可关）
- 顶部三键：夜间模式（AppCompat DayNight，重启Activity生效）、搜索（过滤当前页列表）、三个横（抽屉）
- 底部四键：首页 / 最新 / 我的 / 测试
- 抽屉账号栏：默认壁纸 + 默认头像 + Guest + 默认签名 + 登录或注册
- 抽屉菜单：消息 / 收藏 / 更多 / 设置 / 测试模式
- 离线登录 / 在线登录预留、编辑签名、退出登录

**页面**
- 首页：欢迎卡 + 5 个快捷入口
- 最新：演示数据 + 测试模式抓取缓存，点条目看摘要并可加入收藏
- 我的：昵称、签名、登录方式、收藏数、账号栏预览
- 消息：4 条本地说明消息
- 收藏：本地保存，可单条移除 / 清空
- 更多：版本、兼容范围、内容边界
- 设置：夜间模式、启动图开关、测试模式密码、编辑签名、清空本地数据
- 测试模式：订阅源增删、刷新抓取、演示数据开关、恢复示例源

**离线**
- 主界面完全不联网；内置 9 条演示数据，装上就能看
- 只有测试模式点「刷新」才会发网络请求
- 本地数据只有 SharedPreferences，卸载即清除

---

## 六、验收自查（编译通过后）

- [ ] 冷启动：渐变启动图 → 不可关初始化框（黑底 + 荧光绿渐变闪烁边框）→ 自检出结果才渐出
- [ ] 初始化框无关闭按钮、返回键拦住，含「预计需要等待 30 秒」「为什么要进行初始化」三行
- [ ] 无网时依次弹橙框 `8081`「进入离线模式」、黄框 `8082`「进入离线登录」；都无按钮、自动渐出
- [ ] 弹窗没有「注意:」行、没有「错误码」三个字，底部只有纯数字代号
- [ ] 主界面顶栏：三横 / 搜索（居中）/ 铃铛通知 / 夜间模式
- [ ] 橙色警示条由自检结果自动填状态并显示在搜索框下方
- [ ] 底四键：首页 / 直播 / 爆料 / 我的
- [ ] 首页三栏：精选（最新播报条渐变渐出 + 轮播 + 国内 5 条 + 国外 5 条）、虚拟（轮播 + 新闻）、视频（历史节目三排）
- [ ] 每栏底部左「刷新」右「查看更多」→ 完整列表页 → 点条目 → 详情正文页
> 旧 IMG 废案相关代码、数据与说明已整体移除（对方已作废、不再使用，继续保留属于违规使用）。
- [ ] 抽屉：账号栏（默认头像/壁纸/Guest/默认签名/登录或注册）+ 消息/收藏/更多/设置/测试模式
- [ ] 点「测试模式」输 `np@2019` → 整屏切到纯黑独立页（无靛蓝栏、无抽屉、无底栏）
- [ ] 测试模式 6 个一级菜单，01 网络测试含延迟/连接性子项，每层都有返回
- [ ] 测试模式「降级与自检测试」能预览橙 `8081` / 黄 `8082` / 红 `8083` 三色弹窗
- [ ] 夜间模式切换、离线登录、编辑签名、修改测试密码都生效
- [ ] 关掉网络，首页各栏仍能用本地快照/演示内容浏览
- [ ] `apksigner verify --min-sdk-version 23` 显示 v1 + v2 方案都通过
- [ ] 在 Android 6.0 设备上能安装（纯 v2 签名会在这里失败）

---

## 七、二次开发提示

| 想改什么 | 动哪里 |
| --- | --- |
| 接在线登录 | `Dialogs.login()` 的 `btn_online` 分支，加接口调用与 token 存储 |
| 换启动图 | `res/drawable/bg_splash_gradient.xml` + `logo_mark.xml` |
| 换默认头像 / 壁纸 | `avatar_default.xml` / `bg_header_gradient.xml` |
| 换默认签名 / 密码 | `Prefs.DEFAULT_SIGN` / `Prefs.DEFAULT_PASSWORD` |
| 换成自家新闻 API | `RssHub.refresh()` 换成接口请求，返回 `List<NewsItem>` 即可，UI 不用动 |
| 加后台定时抓取 | WorkManager，别在主线程做 |
| 恢复成 Compose 版 | 别在这个工程里改，用上一版 `NewsPulse` 源码包 |

---


### 8.1 抓到了什么

站点公开页面可读取，已把三条新闻的**标题 / 日期 / 全文段落 / 来源**逐字抓下来，固化在 `app/src/main/assets/virtual_news.json`（不改写、不编造）：

| id | 标题 | 日期 | 正文 |
| --- | --- | --- | --- |
| 7 | 临东市服务器发布2025年年度报告 | 2026-02-24 | 4 段 |
| 3 | ATCraft北湾站主体结构基本完工 | 2026-01-09 | 2 段 |
| 1 | 再续华章-戊城合作组织成立两周年 | 2025-10-19 | 2 段 |

页面结构（实测）：

- **有效 id 不连续**：只有 `7 / 3 / 1`，其他 id 会回落到列表页
- 首页 `?cat=1` 有导航：直播 / 新闻 / 往期 / 文创 / 关于我们，标语「看见世界」

> 「虚拟」= 架空世界观的新闻（临东市、ATCraft 北湾站、戊城合作组织），不是 VR/科技栏目。

### 8.2 一个关键区别：403 是「服务器 IP」的，不一定是「手机」的


所以先在你的真机上判一次：

```bash
```

- `200` → 实时抓取生效，虚拟栏自动更新
- `403` / `000` → 自动回退内置快照，3 篇全文照常能看，不白屏

把输出贴回来，适配器按真实状态码定稿。

### 8.3 代码怎么落


- `refresh(context, onDone)` —— 抓 `news.php` 抽 `article.php?id=N` → 并发抓详情 → 宽容解析 `<h1>/<p>/发布时间/来源` → 与快照按 id 去重合并
- `probe(onDone)` —— 给测试模式「新闻源测试」用，只报状态码与详情链接数
- `snapshot(context)` —— 读 assets 兜底

合规边界：只请求公开 https 页面、带可识别 UA、**不做 UA 伪装 / 不加 Referer 绕规则 / 不挂代理穿 WAF**；403 或超时一律回退，不硬闯。解析是宽容写法，站点改结构时优先保证不崩，抓不到就用快照。

### 8.4 「新闻」列表要 5 条怎么办

站点目前只有 3 篇真实文章。**不编假新闻**：列表先按真实数量渲染，剩下位置留「暂无更多内容」占位；等站方发新文章，运行时抓取会自动补上。轮播图取这 3 条的标题 + 配图占位。

---

## 九、v2.1 逻辑落地清单（本版新增）

预览图阶段结束，这一版把逻辑真正写进工程了。**没有新增任何依赖、没有新增布局 XML**（除主界面布局改造），全部页面用 Kotlin 代码搭 View，保证 Termux 增量编译仍然快。

### 9.1 启动自检 · `SelfCheck.kt`

- 三项检测：`ConnectivityManager` 判网络 / `Build.VERSION` + 通知权限判设备能力 / OkHttp 轻量 HEAD 判在线服务
- 30 秒硬上限；实际一般几秒出结果，卡住才按离线兜底，不会干等半分钟
- 不可关初始化框：`setCancelable(false)` + 拦返回键 + 点外面不关；黑底、荧光绿渐变边框、呼吸闪烁、荧光绿加载条
- 结果分派：无网 → 橙 `8081` → 黄 `8082` → 主界面；能力缺失 → 黄框降级提示；红 `8083` 只在 debug/崩溃时用
- 三色弹窗统一：渐变闪烁边框、淡入 → 停留 2.6s → 渐出、**无按钮**、底部只有纯数字代号
- 老设备或系统「减少动画」时 `Ui.Anim` 自动降级为静态显示；设置里也能手动关

### 9.2 权限 · `AndroidManifest.xml`

| 权限 | 用途 |
| --- | --- |
| `INTERNET` / `ACCESS_NETWORK_STATE` | 自检判连通、公开源抓取 |
| `ACCESS_WIFI_STATE` | 警示条状态位 |
| `POST_NOTIFICATIONS` | 铃铛通知，API 33+ 运行时申请；低版本跳过 |
| `VIBRATE` | 通知震动（可选） |

**明确不申请**：存储、定位、通讯录、相机、录音、电话、安装未知来源。无服务器、无账号体系，本地数据只有 `SharedPreferences`。

### 9.3 页面

- `MainActivity.kt`：顶栏（三横 / 搜索居中 / 铃铛 / 夜间）、橙警示条、首页三栏、底四键、抽屉
- `HomePages.kt`：精选 / 虚拟 / 视频 / 直播 / 爆料 / 我的 / 消息 / 收藏 / 设置 / 通知
- `ListActivity.kt`：完整列表页 + 跨源搜索
- `DetailActivity.kt`：详情正文页（全文段落、收藏、原文链接）
- `TestModeActivity.kt`：纯黑独立调试台，6 个一级菜单 + 子菜单 + 结果面板 + 返回栈


| 栏目 | 源 | 失败回退 |
| --- | --- | --- |
| 国内新闻 | 中新网即时 RSS | 演示占位（标注「拾闻演示源」） |
| 国外新闻 | CGTN World RSS | 演示占位 |
| 最新播报条 | 国内 + 国际前几条 | 静态提示 |

**不编造新闻**：站点只有 3 篇真文章时，列表按真实数量渲染，不足 5 条留「暂无更多内容」占位，等站方更新自动补上。

### 9.5 动画

渐变渐出贯穿：启动图、播报条、轮播切页、列表进入、三色弹窗、初始化框。边框闪烁用 `ObjectAnimator` alpha 呼吸；`Ui.Anim` 一处开关统一降级。

### 9.6 已知占位（下一轮接）

- 直播 / 爆料 / 视频三栏是结构完整的占位数据，等真实推流 / 节目单 / 爆料接口
- 轮播配图：RSS 带 `media:content` 时自动加载，否则用渐变色块占位（没引入图片库）
- 在线登录、服务器同步仍是预留位，自检里只做「未接入」判定，不假连

### 9.7 覆盖安装

解压覆盖后直接重编即可，SDK / Gradle / 依赖缓存都在：

```bash
cd ~ && unzip -q -o /sdcard/Download/NewsPulseClassic-logic-v7.zip
cd ~/NewsPulseClassic && bash setup-termux.sh
```

> `versionName` 升到 `2.1.0-logic`，`versionCode` 3；签名一致才能覆盖安装，别换密钥。

### 9.8 v8 编译修复记录

v7 在 Termux 真机编译报了 4 处 Kotlin 语法错误，已修：

| 文件 | 报错 | 修法 |
| --- | --- | --- |
| `SelfCheck.kt` 127/128 | `Returns are not allowed for functions with expression body` | `network()` 由 `= try {...}` 改成 block body，内部 `?: return false` 换成 `if (n == null) false else {...}` |
| `SelfCheck.kt` 361 | `Unresolved reference: gravity` | `FrameLayout` 没有 `gravity` 属性；删掉该行，居中已由 `FrameLayout.LayoutParams(..., Gravity.CENTER)` 承担 |
| `Ui.kt` 66 | `Val cannot be reassigned` | `Ui.text()` 的参数名 `gravity` 与 TextView 属性同名，`gravity = gravity` 被解析成给 val 赋值；改用 `setGravity(gravity)` |

并扫描了全工程同类隐患（表达式体含裸 `return`、`gravity = gravity`、FrameLayout.apply 里写 gravity），结果 0 处；全部 Kotlin 括号复核平衡。

---

## 十、v9 本轮六项调整（下拉刷新 / 抓图 / 自检 10 秒 / 服务器预留 / 纯深色）

### 10.1 提示改成下拉刷新

橙色状态提示**文案保留**，但不再常驻顶栏：

- 主界面每页用官方 `SwipeRefreshLayout` 包住 `ScrollView`（新增 `androidx.swiperefreshlayout:swiperefreshlayout:1.1.0`，约 40KB，走已换好的阿里云镜像）
- 下拉 → 重新走一遍数据源抓取 → 刷新完成后，橙条淡入显示状态文案，停留 2.6s 再渐出
- 状态文案由自检结果自动填：`离线模式` / `服务器未配置状态` / `降级模式` / `已刷新 · 当前功能完整可用`
- 首页三栏切换也重建刷新容器，不会出现「切完栏就没下拉」的情况
- 每栏底部的「刷新 / 查看更多」按钮仍保留，两条路都能用

### 10.2 抓得更完整：标题 + 正文 + 尽量带图

| 改动 | 落点 |
| --- | --- |
| RSS 补 `content:encoded`、`media:group` / `image` 标签 | `NewsSources.parseRss` |
| 描述 HTML 里抽 `<img src>` / `data-src` / `data-original` | `NewsSources.firstImage` |
| 协议相对 `//`、根相对 `/` 按原文域名补全，http 明文一律不加载 | `NewsSources.absUrl` |
| 摘要上限 160 → 300 字，并作为段落进详情页 | `parseRss` |
| 详情页真正用 `ImageView` 显示图，不再只写一行 URL 文字 | `DetailActivity` |
| 列表缩略图 / 轮播图有真图就加载，失败回退渐变色块 | `Ui.newsRow` / `Ui.carousel` |


### 10.3 自检不再一闪而过：最短 10 秒

- `SelfCheck.MIN_CHECK_MS = 10_000`：结果再快，初始化框也展示满 10 秒才渐出
- 加载条改成 10 秒确定性进度（`ValueAnimator` 线性走完），不再是无限来回滑
- 30 秒仍是硬上限（网络探测卡住时兜底），文案「预计需要等待 30 秒」照旧
- 三色弹窗停留由 2.6s 回到 3.4s，避免「弹一下就没」

### 10.4 「进入离线登录」看服务器配没配置

- `Prefs` 新增**在线服务器预留位**：`serverUrl()` / `setServerUrl()` / `serverConfigured()`，默认空 = 未配置，只存地址、不真连、不存凭证
- 自检 `check()` 先读这个预留位：未配置时只做一次公开端点探测确认「网是通的」，`onlineOk` 仍为 false，原因记为「在线服务器未配置（预留位）」
- 弹窗分派改为**两条独立判定**：橙色 `8081` 只看 `!networkOk`；黄色 `8082` 看 `!onlineOk`（服务器未配置 / 不可达）。所以「有网但没服务器」只弹黄框，不再误报离线
- 黄色框第三行显示原因；橙色警示条状态也能显示「服务器未配置状态」
- 测试模式「01 网络测试」新增 **「在线服务器预留配置」**子项：查看当前值、填写/清空地址；「在线服务连接性测试」结果里显示 `服务器 : 未配置（预留位）` 或已配置地址
- 接真服务端时，替换 `SelfCheck.check()` 末尾那段健康检查即可，其余不动

### 10.5 纯深色模式：所有界面都深

之前夜间只换了 XML 布局，程序化页面全是硬编码白/浅灰，切换后基本没变。这版：

- `Ui` 新增动态调色板 `night` + `TEXT / SUB / DIVIDER / WINDOW / surface / chip / shade`，程序化 View 全部走 getter
- 主界面、列表、详情、消息、收藏、设置、通知、抽屉、弹窗内页、启动页**全部跟随**
- `values-night/colors.xml` 改为纯深：`window_bg #08090C`、`card_bg #141821`、顶栏深靛蓝 `#232A4D`
- 新建 `drawable-night/`：搜索框、启动渐变、抽屉头部渐变都换成深色版
- 测试模式本来就是纯黑独立页，保持不变
- 品牌栏文字、轮播叠字、弹窗标题、荧光绿边框保持恒白/恒亮，保证可读

### 10.6 本轮唯一新增依赖

`androidx.swiperefreshlayout:swiperefreshlayout:1.1.0`（官方下拉刷新控件）。首次增量编译会多拉这一个包，阿里云镜像已配好，几十秒的事；**没引入** RecyclerView / ViewPager2 / Material / 图片库。

### 10.7 覆盖安装

```bash
cd ~ && unzip -q -o /sdcard/Download/NewsPulseClassic-dark-v9.zip
cd ~/NewsPulseClassic && bash setup-termux.sh
```

`versionName` 升到 `2.2.0-dark`，`versionCode` 4；签名一致才能覆盖安装。

---

## 十一、v10 本轮调整（预览图落地：动效 / 账号 / 2FA / 视频源 / 状态同步）

### 11.1 「最新」字幕条（抓错的那条改对了）

之前是滚动新闻列表，这版改成**电视新闻节目下面那种字幕条**：

- 左侧固定标签「最新」，只有命中突发信号时才切成橙红「突发」；平时不变字
- 判断规则集中在 `Breaking.classify()`（突发 / 紧急 / 快讯 / 速报 / 刚刚 / breaking / 重大 / 警报 / 地震 等），测试模式里能逐条预览判定结果
- 右侧文字**向上滚出、下一条从下方进入**（460ms 减速插值），不是硬切
- 标题过长用系统单行 marquee 平滑横向滚动，`setSingleLine + MARQUEE + 无限重复`，不磕巴
- 落在 `TickerWidget.kt`，精选页数据回来 `submit()` 灌入，attach/detach 自动停动画

### 11.2 轮播图：平滑 + 可手动滑

`Ui.carousel` 重写：两层 ImageView 交叉淡入淡出（420ms），不再换 background 硬切；`OnTouchListener` 检测横向位移 >36dp 翻上一张/下一张，纵向仍交给 `SwipeRefreshLayout` 下拉；手滑后重启自动轮播计时，避免刚滑完立刻自动跳。圆点指示器同步。

### 11.3 下拉刷新：圆形加载环 + 12 小时制时间

- `RefreshHeader.RingView`：SweepGradient 荧光绿渐变圆环，匀速旋转；关动画时静止
- 环下面一行「**上次刷新 2026年11月10日 晚8:00**」，`RefreshHeader.timeText()` 用 `Calendar` 自己拼「早/晚 + 12 小时制」，不依赖 Locale 的「上午/下午」
- 刷新开始淡入卡片，完成后写 `Prefs.lastRefresh`、更新时间文字、900ms 后渐出
- 系统 `SwipeRefreshLayout` 仍负责跟手下拉，这层只做圆环与时间

### 11.4 全站动画（不再硬切）

`Ui.stagger()` 让列表逐条错峰淡入（45~60ms 步长），已接到：精选国内/国外、虚拟、视频三排、直播/爆料、我的页、设置页、搜索结果、页面切换、状态条显隐（`slideDownIn` / `collapseOut`）、弹窗渐出。老设备或手动关动画时统一降为静态。

### 11.5 登录与注册重做（`AccountActivity`）

- 未登录 → 「登录与注册」入口 → 登录页：**账号 / 用户名 / UUID 三选一** + 密码，三个按钮「登录」「注册」「取消（返回菜单）」
- 注册页：用户名 + 设置密码 → 两步无按钮渐变边框弹窗：**「账户已注册成功，UUID 正在发行中」停留 3 秒** → 「UUID 已发行完成」→ 账户信息页；UUID 用 `UUID.randomUUID()`，在「我的」页可查看
- 已登录 → 账户信息卡（墙纸 + 头像 + 昵称 + 签名 + 账号编号 + UUID），不再出现登录/注册
- 密码只存 SHA-256 摘要，不存明文、不存任何远端凭证；纯本地测试账号

### 11.6 头像 / 墙纸 随时随地一键换

- 4 套默认款（`Account.presetDrawable`），点一下立刻换，不是「换一次就锁死」
- 支持系统文件选择器上传（`ACTION_OPEN_DOCUMENT`），等比压缩后只存内部 `filesDir/avatar.png`、`wallpaper.png`
- 账户页、我的页、抽屉头部读同一份 `Prefs`，`onResume` 同步，状态不会再各判各的

### 11.7 双重认证 TOTP：两套 UI

`Totp.kt` 用 Android/Java 标准库实现 RFC 6238（SHA1 / 6 位 / 30 秒 / ±1 步漂移），Base32 自写、`android.util.Base64` 路径规避 minSdk 23；不引 zxing / commons-codec。

| | 主菜单版 `TwoFactorActivity` | 测试模式黑页版 `TwoFactorTestActivity` |
| --- | --- | --- |
| 进入条件 | **仅在线模式**，离线整页置灰锁住 | 测试模式 04 项旁路，离线也能进 |
| 风格 | 深色卡片分组、靛蓝标题 | 纯黑底、等宽字体、荧光绿线、终端味 |
| 页面 | 总览 / 绑定 / 验证 / 恢复码 / 登录二次验证 / 关闭重绑 | 同全套 6 页 |

**边界**：二维码是**界面示意**（按密钥 hash 画确定性黑白格 + 定位角），不是可扫描真码；真绑定请用页面上的 Base32 密钥或 `otpauth://` 链接在验证器里手动添加。TOTP 码本地计算，不上传密钥。离线时主入口图标置灰，深色模式下用低饱和深灰。

### 11.8 视频源（测试项目）

`VideoSources`：默认 2 个源，测试模式「02 视频源测试」里可**列出 / 添加 / 删除 / 恢复默认**；视频页「历史节目三排」改用 `VideoSources.entries()` 生成占位，源变化刷新后生效。只本地存名称与地址，不真拉流。

### 11.9 搜索、设置、状态条

- `SearchActivity`：输入框实时过滤本地条目（DemoData + RSS 缓存 + 直播/爆料/视频演示），历史词 chips 存 Prefs，结果逐条错峰淡入
- 设置页改成分组圆角卡片（外观 / 账号与安全 / 内容 / 关于），双重认证行按在线状态显示「可设置 / 离线不可用」
- **状态条动态判定**：`NetworkWatcher` 动态注册 `CONNECTIVITY_ACTION`，断网立刻显示橙条、恢复联网 `collapseOut` 撤下并重建当前页；服务器未配置显示黄条；兼容问题（通知权限缺失/动画降级）有才显示、没有完全不显示；下拉刷新后也重判一次。所有显隐都走动画
- `AppState` 统一运行时状态，自检结果写进去，主界面/账户页/设置/2FA 入口读同一份

### 11.10 覆盖安装

```bash
cd ~ && unzip -q -o /sdcard/Download/NewsPulseClassic-account-v10.zip
cd ~/NewsPulseClassic && bash setup-termux.sh
```

`versionName` 升到 `2.3.0-account`，`versionCode` 5。**本轮没有新增任何依赖**，SDK / Gradle / 缓存都在，增量编译仍是几十秒到两分钟。

### 11.11 诚实边界

- 二维码示意、账号本地测试、在线服务器仍是预留位、直播/爆料/视频仍是占位数据 —— 都没有假装有真后端
- 这版**只做了静态校验**（XML / R 引用 / 括号 / Manifest / Host 实现 / object 方法交叉引用），没有真机编译；Termux 里若冒出语法或 API 报错，把那几行贴回来即可修

### 11.12 v11 编译修复

真机 `compileDebugKotlin` 报 `Compilation error`：`.gradle` 日志尾部没有 `e:` 行，自查定位到 `Ui.stagger()` 里 `i * step`——`i: Int` 与 `step: Long` 相乘，Kotlin 不做隐式数值加宽，该表达式无法通过编译。改为 `i.toLong() * step`。其余算术（Long/Long、Int/Float）与括号、方法交叉引用复核通过。若真机仍有其它 `e:` 行，用 `./gradlew assembleDebug --no-daemon 2>&1 | grep "^e: "` 精确捞取后按行号修。

### 11.13 v12 第二轮编译修复（把 Kotlin 严格写法全部保守化）

真机第二次 `compileDebugKotlin FAILED` 仍未提供 `e:` 行，先把新增代码里所有可能触发类型/解析歧义的写法逐处改保守：

- `RefreshHeader.RingView`：`ObjectAnimator.ofFloat(this, View.ROTATION, …)` → 字符串属性名重载 `ofFloat(this, "rotation", …)`；`ObjectAnimator.INFINITE` → `ValueAnimator.INFINITE`
- `Account.presetDrawable`：`if (round) setShape(...) else cornerRadius = 18f` → 两个分支都加 `{}`（赋值在 Kotlin 不是表达式）
- `HomePages.mine()`：`entries.add((if …) to { … })` 等 infix `to` + lambda → 显式 `Pair(label) { … }`，杜绝 infix/trailing-lambda 解析歧义
- `SearchActivity`：在 `Ui.horizontal(c).apply {}` 内直接给 lateinit 属性赋值 → 改局部变量 `val edit`，再 `input = edit; addView(edit)`
- `TwoFactorActivity.action()`：非黑版 `Ui.button(c, label, onClick)` → `Ui.button(c, label) { onClick() }`
- `TickerView`：`maxLines` / `ellipsize` / `isSelected` → 全部改 `setMaxLines` / `setEllipsize` / `setSelected`
- `Totp.verify`：`-STEP_SECONDS * 1000L` → `-(STEP_SECONDS * 1000L)`

静态校验复跑：27 个 Kotlin 文件 / 5869 行，XML、R 引用、括号、Manifest、Host 实现、方法交叉引用、shell 语法、JSON 全部通过。

**如果仍失败**，请务必用下面这条捞出 `e:` 行（当前目录就是工程根目录，不用 `cd`）：

```bash
./gradlew assembleDebug --no-daemon 2>&1 | grep "^e: " | head -n 40
```

`help.gradle.org` 是 Gradle 日志尾部自动带出的帮助页地址，与报错无关。

### 11.14 v13 编译修复（真机 e: 行精确修复）

真机捞出的两条 `e:` 行，逐行修：

1. `ListActivity.kt:13:1 Class 'ListActivity' is not abstract and does not implement abstract member public abstract fun openAccount(): Unit`
   —— v10 给 `HomePages.Host` 加了 `openAccount()`，只补了 `MainActivity`，漏了同样实现 Host 的 `ListActivity`。补 `override fun openAccount()` 跳 `AccountActivity`，并把旧的 `openLogin()` 也统一指向账号页（设置页里的「登录与注册 / 账户信息」行在列表页里走的就是这个入口）。
   **静态校验的漏检原因**：旧正则只认 `: HomePages.Host`，而 `ListActivity` 是 `class ListActivity : AppCompatActivity(), HomePages.Host`（逗号形式）。校验已改为宽匹配 `[,:]\s*HomePages\.Host`，确认全部实现者 = `MainActivity` + `ListActivity`，各自 9 个方法齐全。

2. `RefreshHeader.kt:84:27 Unresolved reference: c`
   —— `RingView(c: Context) : View(c)` 的主构造参数 `c` 只在属性初始化器里可见（第 71 行 `Ui.dp(c, 3)` 合法），成员方法 `onSizeChanged()` 里看不见它。构造参数改名 `ctx`，成员方法改用 `View.getContext()` 的 `context`。

同时补了对「View 子类成员方法误用构造参数」的专项扫描，0 处残留。27 个 Kotlin 文件 / 5872 行，XML、R 引用、括号、Manifest、shell、JSON 全通过。

> `help.gradle.org` 是 Gradle 日志尾部 `Get more help at ...` 自动带出的帮助页地址，与编译错误无关。

### 11.15 v14 修复「下拉刷新就没数据了」

用户实测：下拉刷新后列表空了。**这确实是漏做，不是错觉**，根因有两层：

1. **固定 650ms 就重建整页**：旧的 `setOnRefreshListener` 里 `postDelayed(650ms)` 后执行 `removeAllViews(); addView(buildPage())`，把已经渲染好数据的页面整个删掉，换成一个空骨架。而 `NewsSources.domestic/world/virtual` 都是 OkHttp `enqueue` 异步（connect 10s / read 16s，失败才回退本地），回调往往要几秒甚至十几秒才回来。于是「旧数据被清空 → 新页面是空 rows → 650ms 后刷新环收起 → 网络还没回来」，看起来就是没数据了。
2. **SwipeRefreshLayout 的 child 被换掉**：它内部缓存 `mTarget` 指向原 ScrollView，`removeAllViews` 后仍指向已 detach 的旧 view，后续下拉手势判断也会异常。

#### 修法：数据驱动，不重建 View 树

- `HomePages.Refresher`（挂在页面根 view 的 tag）：每个页面暴露 `reload(onDone)`，**只在数据回调里**才 `removeAllViews` + 重新填行 + `Ui.stagger` 动画，旧数据一直保留到新数据回来，中间没有空白窗口。
- `MainActivity.triggerRefresh()`：下拉时只调当前页的 Refresher，`onDone` 由数据回调触发，刷新环因此只在数据真正回来后才收；15 秒超时兜底（超时只收环，数据回调稍后仍会填充，不会丢内容）。恢复联网也改走这个柔和刷新，不再 `openPage()` 重建页面。
- refresher 存在 **SwipeRefreshLayout 自身的 tag**，不用 `getChildAt(0)` —— 它内部还有 `CircleView`，取 0 号 child 会拿到进度圈而不是页面。
- 静态页（我的/收藏/消息/设置/通知）用 `static()` 包装，下拉只重判状态与更新时间，不动内容。
- 骨架期加 `Ui.loadingRow("正在加载…")` 占位：精选两栏、虚拟、轮播盒、字幕条、完整列表页，数据回来前显示「正在加载」而不是空白。
- `ListActivity` 的「刷新」按钮同样改为 `load(soft=true)`：复用现有 rows 容器，新数据回来才清空重填，并带上错峰动画。

#### 刷新时序（修后）

```
下拉 → 系统圈 + 荧光绿圆环淡入（旧数据仍在屏幕上）
     → Refresher 重新请求公开源
     → 数据回调回来：原地替换行（错峰淡入）→ onDone
     → isRefreshing=false、写 lastRefresh、重判网络状态条、圆环渐出
```

不再有「清空 → 等网络」的窗口。失败回退本地快照也在同一次回调里完成，同样不会空白。

> 15 秒超时：OkHttp 最坏 26 秒，超时只收起刷新环，迟到的回调仍会填充列表；不会出现「刷新完了数据就没了」。

### 11.16 v15 六项实机反馈修复

1. **初始化：只闪边框，不闪弹窗**
   旧实现给 `LayerDrawable` 第 0 层做 alpha，真机上容易被当成整框在闪，且系统「动画缩放 0」会把 `ValueAnimator` 瞬间跑完（看起来就是没闪）。
   改成 `Ui.borderedBox()` 骨架：`FrameLayout` 里一层 **独立渐变 View**（唯一会呼吸的）+ 一层纯色内容容器（遮住中间，只露外圈 = 边框）。闪烁用主线程定时手动改这一层的 alpha，**不依赖系统动画缩放**；标题、正文、加载条、代号全部常亮。初始化框、橙/黄/红三色提醒框、UUID 发行两步弹窗统一换这套。

2. **登录：输入正确密码也登不进去**
   根因：`Prefs.isLoggedIn()` 直接用 `accName().isNotBlank()` 当登录态，而 `clearAccount()`（退出登录）会把用户名、账号编号、密码摘要、UUID 全部清空 —— 退出后账号资料没了，再输原账号密码永远匹配不上。且 `AccountActivity` 登录成功**从未写登录态**。
   修：独立 `logged_in` 布尔标志（兼容老数据：已有账号资料时默认视为已登录）；`logout()` 只切标志、保留账号资料，随时能用原账号密码再登录；注册 / 登录成功都写标志；另给「注销本地账号（清除资料）」做真正的清除。登录页在「本地还没账号」时明确提示先注册。抽屉头、我的页、账户页从此读同一标志，状态同步。

3. **编辑个性签名** 从「我的」页搬进 `AccountActivity` 账户信息，改完立即重绘同步。

4. **收藏按钮双态**：详情页未收藏显示「☆ 加入收藏」、已收藏显示「★ 取消收藏」，点击原地切换；「我的收藏」两处列表也各带「取消收藏」。

5. **安卓系统提示删掉 + 再滑一次退出**
   - 删掉 `POST_NOTIFICATIONS` 运行时权限申请与 Manifest 声明（铃铛只是占位，用不上），不再弹系统权限框。
   - 自检不再因「没给通知权限 / 服务器预留位为空」误判设备能力缺失、多弹一个「进入降级模式」黄框。
   - 首页返回改成 **2 秒内连续两次返回才退出**，全程不弹任何 Toast / 系统提示（非首页先回首页，抽屉先关抽屉）。

6. **下拉刷新只留三页**：`首页 / 直播 / 爆料` 才包 `SwipeRefreshLayout`；我的、收藏、消息、设置、通知等直接放内容，不再有下拉手势。首页三栏（精选/虚拟/视频）切换仍走 `openPage("home")`，都在刷新范围内。

静态校验：27 个 Kotlin 文件 / 6105 行，XML、R 引用、括号、Manifest、Host 实现、方法交叉引用、shell、JSON 全部通过。

### 11.17 v16 实机截图三张：弹窗位置 + 黑色字幕

真机截图反馈：
1. 「进入离线登录」黄框 / 「初始化中」框**贴在屏幕顶部**，下半屏铺满黄褐 / 绿紫渐变；
2. 详情页底部出现黑色圆角条「虚拟栏：200 · 抓到 0 篇，3 篇用快照补齐」。

#### ① 位置错误（同一个根因，不是 Gravity 写错）

v15 的 `Ui.borderedBox()` 把「独立渐变边框层」做成了 `MATCH_PARENT` 高 + `MATCH_PARENT` 宽的 View，塞进一个 `WRAP_CONTENT` 高的 FrameLayout。FrameLayout 测量 WRAP_CONTENT 时遇到 MATCH_PARENT 高的子 View，会把自身也撑成父容器全高 —— 于是：
- 卡片高度 = 整屏，Gravity.CENTER 失效，看起来贴顶；
- 渐变层不再只是 3dp 外圈，而是**整块下半屏背景**，呼吸时整片在闪（比 v14 更糟）。

修法：root 自身 `background = 渐变 GradientDrawable`（唯一会呼吸的对象），里面只放一个 **WRAP_CONTENT 高**的不透明纯色内容容器，四边留 `borderDp` 内边距把渐变中间遮住 → 只露外圈。骨架里**再没有任何 MATCH_PARENT 高的子 View**，卡片尺寸 = 内容 + 边框，自然居中。
`blinkBorder(root, grad, duration)` 定时只改 `grad.alpha` 并 `invalidate()`，root 和所有子 View 的 alpha 永远不变 → 只有边框闪，文字 / 加载条 / 代号常亮。`notice()` 同时改成 `addView(card, inner)` 显式传居中参数。初始化框、橙 8081 / 黄 8082 / 红 debug 框、UUID 发行两步弹窗统一受益。

#### ② 底部黑色字幕

那条是系统 Toast（该 ROM 把它渲染成带应用图标的黑色圆角块），来自 `h.note("虚拟栏：$note")` → `Dialogs.toast()`。上一轮把「安卓的那个提示」误判成权限申请框，删了权限但没删 Toast。

- `Dialogs.toast()` 改为**不显示**（不再调用 `Toast.makeText`），全工程所有状态类黑条一次性消失；
- 首页精选 / 虚拟两处刷新状态提示直接删调用，参数改 `_`；
- 登录失败、注册校验这些**必须有反馈**的，改成页面内橙色文字，不再依赖 Toast；
- `Dialogs.password` 的 `input.error`、`input` 弹窗、自定义渐出弹窗不受影响。

静态校验：27 个 Kotlin 文件 / 6104 行，XML、R 引用、括号、Manifest、Host 实现、方法交叉引用、blinkBorder 调用参数、shell 语法、JSON 全部通过。

### 11.18 v17 测试包（名义废案 · 私人自用版）

> 这版是**测试包**，不是定稿。专门用来在真机上验证：专网选路、直播源、
> 全文抓取、8084 弹窗、账户信息卡片。跑完把问题贴回来再收 v18。

#### 1) 换源 + 专网选路

  + **静听年华个人博客**（内网 `10.31.3.10:28090` / DDNS `fuxinnas.sytes.net:25564`），
  两源合并成一条列表、每条标来源。
- `Intranet.kt`：TCP 敲 `10.31.3.10:28090` 300ms。通 → 内网直连、DDNS 不碰；
  不通 → 按**可编辑端口映射**换 DDNS；没映射就显示「暂无外网入口」。
  不识别 VPN 名字、不做任何绕过 —— 专网不是梯子。
- 富士站没内网地址，固定走外网，不参与选路。
- `res/xml/network_security_config.xml`：base-config 关全局明文，
  只对 `10.31.3.10` / `fuxinnas.sytes.net` / `netfujidevpro.e.zwz.hk` 放行 http。
  `usesCleartextTraffic=true` 仅为兼容 API 23，7.0+ 一律以白名单为准。

#### 2) 8084 弹窗

> 未能连接至内网
> 当前无法连接至内网，您可以尝试使用富士专网
> `8084`

黄色渐变边框、只闪边框、无按钮、几秒渐出。只在**有网但内网敲不通**时弹；
断网归 8081 管，不重复打扰。测试模式「内网与专网选路测试」可手动预览。

#### 3) 删「预计需要等待 30 秒」

初始化框只删这一行显示文字；「为什么要进行初始化」、加载条、10 秒自检时长都在。
代码里的 30 秒**兜底上限**仍保留（防卡死），不是显示文案。

#### 4) 详情页全文抓取

`FullText.kt`：RSS 当索引，点进详情后按链接再抓一次详情页，
宽容抽 `<p>` 多段 + 配图，回来**原地替换**（带错峰淡入），不再只显示 RSS 摘要。
中新网 / 新华网详情页实测能拿到完整分段。富士站 / 博客结构公网读不到，
所以不写死选择器：先试常见正文容器，抓不到就按 `<p>` 顺序全收，再不行保留摘要 + 查看原文。

#### 5) 最新 / 突发语义

`Breaking` 不再用「快讯/速报/刚刚」这类泛时间词乱切。
默认「最新」= 外交部 / 国家发布 / 部委通报 / 地方事故；
命中**军事打击、国家领导人逝世、紧急暂停签证、政变、断交、撤侨、恐袭**等
强突发信号才切一次橙红「突发」。

#### 6) 账户信息 / 我的页重排

两页都照搬设置页那套**分组圆角卡片 + 细行 + 右箭头**，不再一排整块大按钮。
`AccountActivity` 把头像与墙纸并进**同一张卡**（默认款 + 上传 + 还原都在里面），
随时一键换；`HomePages.mine()` 变成账户信息页，资料 / 内容 / TOTP / 系统全收编。

#### 7) 直播页

`HomePages.liveChannels()`：音频 3 卡 + 视频 3 卡，同样式，**点卡片直接进详情页**，
没有「查看更多」链路；刷新只重判内网状态、不重建页面。
可用 3 个：富士广电音乐之声、富士高清测试频道、幻享视界 频道（全为内网 M3U8）；
另外 3 个置灰「暂未接入」，不编造频道名。
`LiveDetailActivity`：底部「连接服务器 xx ms」每秒实时刷新，>300ms 标黄、连不上显示 —，
退出页面即取消定时。播放器先用 **A 档**：M3U8 交外部播放器，零新增依赖。

#### 8) 测试模式新增

- `08 内网与专网选路测试`：敲门结果 / 6 个直播源状态 / 编辑端口映射 / 预览 8084
- `09 看原始页面`：对富士站、博客当前端点、两个 M3U8 抓前 14 行贴进结果框，
  用来把页面结构截图给我收紧解析规则 —— 让 App 自己当探针，比我在这头猜强

#### 静态校验

32 个 Kotlin 文件 / 7082 行，XML、R 引用、括号、Manifest、NSC、Host 实现、
方法交叉引用、shell、JSON 全部通过。**未真机编译**，若冒 `e:` 行照旧贴回。

### 11.19 v18 测试包（真机五张截图反馈修复）

#### ① 「查看原文」按钮不见了 —— 根因

`DetailActivity` 里写的是 `link.startsWith("https://")`，而富士站 / 静听年华 /
内网直播全是 **http**，所以按钮被条件直接吞掉。改成同时放行 `http://` 与 `https://`。
这正是图 85 / 86「甚至都没出现查看原文」的原因。

#### ② 虚拟栏正文抓不全

- `FullText`：新增 `isFooter()` 过滤版权、客服、邮箱、授权码、备案、用户条例等页脚噪声；
  `plain()` 清掉 `Html.fromHtml` 产生的 OBJ 控制字符（图 84 标题前那串乱码）；
  成功判定从「必须 ≥2 段」放宽为「有正文且总字数 ≥40」，短公告不再被误判失败。
- `HubSources.parseList`：用 `FullText.plain` 洗标题、切掉 `<a>` 里一起吞进来的尾部时间戳、
  过滤 `# Halo (0)` 这类标签归档；enrich 从「只补前 3 条」改成补前 8 条。
- `DetailActivity`：标题清洗；补抓成功时把真图插进正文；
  失败时只留一行明确提示（不再叠两行重复话）。
- 两个源全失败时给一条写明原因的占位行，不白屏、不编造新闻。

#### ③ 播放器内嵌 + 双选项

`PlayerActivity`：零新增依赖。音频用 `MediaPlayer`、视频用 `VideoView + MediaController`，
加载中 / 播放中 / 解码失败三态都明说，失败页仍挂「改用其他应用打开」。
直播详情页并排两个按钮：**在本应用内播放** / **用其他应用打开**，
只有检测到真实音视频流后才可点。系统 HLS 解码随机型而异，所以不假装在播。

#### ④ 延迟检测重做

之前用共享 OkHttpClient 发 HEAD，连接被池复用、CDN 秒回，稳定显示 7ms 假数字。
现在 `Intranet.measure()` 返回 `Rtt(connectMs, firstByteMs, ok)`：
两次**裸 Socket** 对 host:port 做 TCP 握手取较小值，再用禁用连接池的独立 client
GET 目标 URL 读首字节记 TTFB。详情页显示「TCP 握手 x ms · 首字节 y ms」，每 2 秒刷新。
实话：Android 普通应用发不了 ICMP，这不是 shell ping，但比复用连接的 HEAD 真实得多。

#### ⑤ 真开播检测

`LiveProbe`：GET m3u8 → 校验 `#EXTM3U` + 分片 → 再对第一个分片发 Range 请求确认能读到字节。
四态：直播中 / 未开播（服务器在但没流）/ 不可达 / 检测中。
幻享视界没开播时不再显示「可用」，明确标「未开播」，播放按钮置灰。
列表页 6 张卡、详情页、测试模式「直播源状态」共用同一探测。

#### ⑥ 状态条

删掉「服务器未配置」常驻黄条（预留位为空不算异常），改成只有离线、
内网未连、设备降级时才显示，仍走渐入/收起动画。

#### 静态校验

34 个 Kotlin 文件 / 7590 行，XML、R 引用、括号、Manifest、NSC、Host 实现、
方法交叉引用、shell、JSON 全部通过。**未真机编译**，冒 `e:` 行照旧贴回。

### 11.19 v19 落地版（设计稿全部进工程）

#### 真 bug 优先修
- **中新网/国内 RSS 详情正文**：`FullText.plain()` 在 v18 把空白正则修对后，`\s+` 把换行压成空格，
  而 fallback 还靠换行切段，于是切不出段落、退成「该页面未提供可解析的正文」。
  改为**按块级标签边界切段**（`</p> <br> </div> </li> </hN> → NPBRK 哨兵`），不依赖换行；
  `isFooter` 放宽，不再误杀以「登录/注册」开头的正文。
- **补抓失败不清空**：v18 失败时 `renderBody(emptyList(), …)` 把 RSS 摘要也清了，
  图 88 只剩一句话就是这个。现在保留原段落，只追加一行说明；「查看原文」http 已放行。

#### 减法语言（借鉴网易云设置页）
新增 `LeanUi.kt`：半透明分组块、偏大偏粗白字、右侧一个细箭头，无左图标、无成片副标题、
无行分隔线、无彩色大色块，靠留白和极小灰字分组。安卓 6~9 无系统实时模糊也不新增依赖，
用极淡半透明叠层模拟毛玻璃质感，底色仍是全站纯深色。

统一落地的页面：
- **设置页**：账号与安全 / 页面与开关八行 / 底部「退出登录」「注销本地账号」两块大按钮
- **账户信息页**：小圆头像账号区 + 外观（4 款默认头像、上传、还原）+ 资料 + 内容与安全 + 底部两块大按钮
- **抽屉**：矮渐变带 + 小圆头像 + 纯列表（常用 / 系统两组，16dp 细线性小图标，无卡片无副标题无右箭头）
  + 底部三个极小工具（夜间 / 返回主菜单 / 关于）+ 版本行
- **更多**：不再是错跳「消息」的空壳，改成「工具与状态」页 —— 当前端点 / 专网敲门 / 8084 /
  服务器预留位 / 端口映射 / 重跑自检 / 清空缓存 / 版本与数据源。图标为 1×1 单个细线性方框
- **关于我们**：独立 `AboutActivity`，文案逐字（感谢使用我司产品 / 腾讯元宝会员大模型开发，内容来自网络 /
  富士开发平台有限公司 · 富士金文发展有限公司 · 富士金文传播有限公司 / 对公业务位置 /
  商业咨询地址），底部「返回主菜单」回主界面

#### 「我的」页 = 旧版融合
图 89 的横幅墙纸 + 方头像 + 资料卡，下面接图 90 那种「左细线性图标 + 主标题 + 灰副标题 +
右细箭头」的大卡片列表。双重认证已移到账户信息页，底部「打开抽屉 / 切换夜间」调试按钮排已删除。

#### 图标与底栏
- 顶栏三横 → 细线性折叠菜单符号
- 底栏：细线性图标 + 小圆点选中态；直播 = 平顶摄像机（机身矩形 + 右侧圆镜头，无顶部凸起）；
  爆料 = 细线性盾三点；我的 = 人形；图标统一收小到 20dp
- 抽屉六行图标统一 16dp

#### 默认头像
4 款统一画风动漫头像（男 2 / 女 2：蓝发少年、暖棕短发少年、樱粉长发少女、银白短发少女）
已压成 256×256 内置到 `drawable-nodpi`，`Account.avatarRes()` 分配，
`Ui.avatarView` / 抽屉头 / 账户页 / 预设选择行读同一份；自定义上传优先，不被默认图覆盖。

#### 应用内播放页重做
频道卡（LIVE 标）/ 音频唱片、视频 16:9 区 / 细行控制条（暂停播放、音量、其他应用打开）/
状态收进卡片小字；零新增依赖，仍用系统 MediaPlayer / VideoView。

#### 静态校验
36 个 Kotlin 文件 / 7954 行，XML、R 引用、括号、Manifest、NSC、Host 实现、方法交叉引用、
shell、JSON 全部通过；19 项硬约束全绿。**未真机编译**，冒 `e:` 行照旧贴回。

### 11.19 v20 昼夜补齐（修 v19 漏做）

v19 的减法页面把底色写死成纯深（`LeanUi.page` 里 `0xFF08090C`），文字写死 `Ui.WHITE`，
抽屉 XML 的 `drawer_bg` 也只给了深色值 —— 切到浅色模式这几页仍是黑底白字，与全站割裂。
工程本来就有 `values-night/colors.xml` 完整昼夜色板，v19 没接上。

修法（全部接回动态色板，不新增依赖）：
- `LeanUi`：底色 `Ui.WINDOW`、分组块 `GLASS`（深=淡白叠层 / 浅=淡黑叠层）、
  主文字 `Ui.TEXT`、状态与箭头 `Ui.SUB`、分隔线 `Ui.DIVIDER`、融合卡 `Ui.surface`，
  全部 `get()` 跟随 `Ui.night`；新开 `actionGreen` / `glassFill()` 给状态色用。
- 抽屉 `values/colors.xml`（浅）与 `values-night/colors.xml`（深）各补一套
  `drawer_bg / glass_bg / drawer_text / drawer_sub / drawer_group / drawer_link / drawer_badge_text`；
  `activity_main.xml` 抽屉区与 `nav_header.xml` 的硬编码白字、灰字、蓝字全部换成这些引用，
  由 `AppCompatDelegate` 自动切 resources。
- 设置 / 账户信息 / 关于本应用 / 播放 / 工具与状态 五个减法页内容区的恒白字改 `Ui.TEXT`，
  靛蓝链接改 `Ui.BRAND`，LIVE 与状态字改 `actionGreen`；实色顶栏上的白字保留（两套都可读）。
- 顶栏底色从常量 `Ui.BRAND` 改读 `c.getColor(R.color.brand)`，与主界面昼夜完全一致。
- 底栏选中/未选中图标与文字由写死灰改 `Ui.BRAND / Ui.SUB`。

验证：切「夜间模式」开关 → `Prefs.setNight` + `MODE_NIGHT_YES/NO` + `recreate()`，
`Ui.applyNight()` 与 resources 两套同步；浅色下减法页是浅灰底 + 深字 + 淡灰分组块，
深色下回到纯深底 + 浅字 + 淡白分组块。36 文件 / 7956 行，静态校验与 15 项硬约束全绿。

### 11.19 v21 动效补齐 + 三条确定项

**动效层 `Motion.kt`（零新增依赖，minSdk 23 全用系统属性动画）**
`spin` 匀速旋转 / `breathe` alpha 呼吸 / `sway` 摆动 / `wave` 错峰波形 /
`bufferDots` 三点轮转 / `swap` 文字淡出→换字换色→淡入（可指定收尾 alpha）/
`pop` 点击回弹 / `reveal` 覆盖层淡入淡出 / `fadeTo` 平滑改 alpha /
`pauseAll` `resumeAll` `killAll` 统一登记回收，页面销毁不留泄漏。

**PlayerActivity（应用内播放）**
- 监听 `MEDIA_INFO_BUFFERING_START/END`：缓冲时三点轮转 + 覆盖层淡入、播放动效停住；
  缓冲结束恢复，状态字淡入切回「正在播放」；`VIDEO_RENDERING_START` 单独提示「画面已出」。
- 播放中：唱片带偏心点匀速旋转、20 条波形错峰起伏、LIVE 标呼吸。
- 暂停/播放：按钮文字淡入切换 + 点击回弹；唱片与波形 pause/resume；未 prepare 完成前不误触。
- 所有状态字与错误提示走 `Motion.swap`，不再硬跳。
- `onPause` 暂停 / `onResume` 恢复 / `onDestroy` killAll + 释放播放器与 VideoView。

**LiveDetailActivity**
延迟毫秒每 2 秒刷新改淡入；检测中状态字呼吸，检测完成 kill 后淡入结果；
按钮可用/置灰用平滑 alpha，换字与渐变合并为一次动画，避免两套动画抢 alpha。

**三条确定项**
- `LiveSources.VIDEO_HD_URL` 由误贴的 `:8099/hls/aac_hi.m3u8` 改为
  `http://10.31.3.10:28888/live/auto/index.m3u8`（不带 cookieCheck，与幻享视界同端口）。
- `AboutActivity` 按定稿逐字重写：删销售腔；制作=元宝（Yuanbao）AI 助手、
  使用模型=腾讯混元大模型；制作公司只留富士精文发展有限公司；
  对公位置=富士旧城区国会大厦6楼（靠近人力资源主管办公室）；
  办公位置·商业咨询=富士海淀区合胜汇办公 A 栋6楼。
- 抽屉头部恒亮紫蓝横幅新增 `header_*` 专用色（昼夜同值，不跟浅色板变），
  修掉图146 里签名/链接/徽章糊在亮紫底上的问题；徽章底改半透明白。

静态校验 37 文件 / 8239 行、19 项硬约束全绿；仍未在真机编译，冒 `e:` 行按行号贴回。

---

### 11.20 v22 网络环境判定 + 直播详情重做

本轮按「已知问题清单」落地，逐条对照见工程根目录 `本次改动说明.md`。

- **方向锁定**：Manifest 全部 Activity 固定 `portrait`，转屏不再重建页面。
- **网络判定**：新增 `NetEnv.kt` —— WiFi 内网 / WiFi 外网 / 移动数据 / VPN 专网 / 无网络；
  直播源未开放外网访问，**只有 WiFi 内网、VPN 专网允许播放**，播放地址只用 `lanUrl`，
  不再走 DDNS 外网兜底。专网仍按「内网端点可达」判定，不读 VPN 名字。
- **直播详情重做**：频道名 / 当前状态 / 连接方式 / 状态情况（直播中·未播出·停机检修）/
  连接状态（握手 ms · 首字节 ms）/ 三个按钮；「在本应用内打开」按广播流、视频流分两套 UI，
  `PlayerActivity` 同步分两套（标题、频道卡、控制条、页脚）。
- **首页正文**：新增 `BodyCache` 后台预取 + RSS 内嵌正文拆段 + `FullText` 相对 URL /
  JSON-LD / meta 兜底；详情页先读缓存，抓不到仍保留摘要与原文链接。
- **详情分享**：新增系统分享按钮，无接收应用时弹 8093。
- **UI / 动画**：`Ui.enterPage` 统一入场、全站按钮回弹、状态字淡入、老设备仍可静态降级。
- **身份验证器**：绑定页换成 ZXing 生成的**可扫描真二维码**（原示意矩阵扫不出来），
  otpauth URI 中文转义，新增纯 Java 依赖 `com.google.zxing:core:3.5.3`。
- **测试模式**：新闻源 / 视频源 / 直播源三类都可添加删除；登录接口与在线服务器地址留预留位与探测按钮；
  配置保存即应用且**不退出测试模式**；改过配置后点退出会重跑「初始化中」完整自检；
  新增 8091~8095 五个可交互报错弹窗。

版本 `versionCode 7 / 2.5.0-network-live`。源码包不含构建产物，按 `setup-debian.sh` 出包即可；
首次构建会多拉一个 zxing core。仍未真机编译，冒 `e:` 行按行号贴回。

---

### 11.20 补记：部署文件与一键脚本补齐

- **部署文件 `.github/workflows/build.yml` 补回并升级**：手动触发 / push 自动跑，自装 JDK 17 + SDK 34 + Gradle 8.7、
  补 wrapper jar、拉 zxing、按 Secrets 签名、`apksigner verify`、上传 `NewsPulse-v2.5-APKs` artifact（保留 90 天）。
- 补回 `.gitignore`（密钥 / `local.properties` / 构建产物），3.5 云编译章节与目录结构同步更新。
- 新增 `go.sh`（Termux 菜单总入口，纯英文文件名，手机上不用打中文）、`一键出包.sh`（本地出包）、
  `一键更新仓库.sh`（备份 → 覆盖 → commit → push，支持带 token 的 remote）、`接下来怎么操作.md`。
- 「一键更新仓库」已在模拟仓库完整跑通：134 文件入库、部署文件与 `.gitignore` 落地、`.git` 保留、无密钥产物。
- 源码包依旧不含 APK 与二进制 wrapper jar；本机没有 Android SDK，**未真机编译**，冒 `e:` 行按行号贴回。
