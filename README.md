# 云字幕 SubtitleCloud

安卓 App：云端搜索全网电影、电视剧的中文字幕，搜到就下载，搜不到就自动生成一个中文字幕模板。不在手机里存字幕库，不用 VPN，国内直连就能用。

## 下载安装（推荐，完整版）

直接用 Release 里发布的 APK，不用自己编译，Key 已经内置好了：

1. 打开 [Releases](../../releases)，下载最新版的 `subtitle-cloud-1.2.apk`（约 25 KB）。
2. 本仓库是私有的，只有仓库主人能看到和下载：用自己的 GitHub 账号登录后打开 Releases 页面下载 APK。
3. 在安卓手机上点开 APK 安装，提示“允许安装未知应用”时点允许。
4. 要求安卓 8.0 及以上。

> 注意：Release 的 APK 是已内置 Key 的完整版，开箱即用。仓库里的源码为了安全没有放真实 Key，自己编译前要按下面“源码版”说的填 Key。

## 怎么使用

1. 打开 App，在搜索框输入电影或剧名，比如“权力的游戏”，点「云端搜索」。
2. 搜到结果后点每条后面的「下载字幕」，App 自己把字幕文件直接存到手机系统「下载」文件夹，并提示文件名和大小；下载失败会在页面上显示具体原因（比如网络问题、HTTP 状态码、免费下载次数用完）。
3. 云端没搜到时，点「搜不到？生成字幕模板（.srt）」，会生成一个带时间轴占位的中文字幕模板文件（12 段、每段 5 秒），同样直接存到「下载」文件夹；生成失败也会显示具体原因。
4. 模板不是翻译好的字幕：每段都标注了“待翻译 / 待校对”，要按实际对白自行填词，时间轴按实际片长调整。

## 免费额度说明

- 字幕搜索走 OpenSubtitles 官方免费 API 和字幕库（zimuku.cn）公开搜索页，搜索本身不花钱。
- 按 OpenSubtitles 官网套餐表，免费版每 24 小时可下载 5 次，每秒每 IP 最多 5 次 API 请求。下载次数用完要等第二天。
- 没有破解任何付费字幕源，不调用任何付费翻译 API。

## 文件说明（每个文件是干什么用的）

| 文件 | 干什么用的 |
| --- | --- |
| `README.md` | 本文件：项目介绍、使用说明和更新日志 |
| `app/src/main/java/com/xiaobanjiu/subtitle/MainActivity.java` | App 的全部功能代码：云端搜索、下载字幕、生成字幕模板、API Key 说明；下载和生成都直接写文件到系统“下载”文件夹，不走系统下载器 |
| `app/src/main/AndroidManifest.xml` | App 的清单文件：包名、版本号、安卓版本要求、联网权限、主界面入口 |
| `app/src/main/res/layout/activity_main.xml` | 主界面的排版：标题、搜索框、搜索按钮、生成模板按钮、结果列表 |
| `app/src/main/res/layout/item_subtitle.xml` | 每条搜索结果的排版：字幕标题、来源说明、下载按钮 |
| `app/build.gradle` | App 模块的构建配置：版本号、最低安卓版本、依赖库 |
| `build.gradle` | 整个工程的构建配置：Android 插件版本、仓库地址 |
| `settings.gradle` | 工程设置：工程名、包含哪些模块 |
| `gradle.properties` | Gradle 运行参数：内存上限、启用 AndroidX |
| `gradle/wrapper/gradle-wrapper.properties` | Gradle 版本配置：用哪个版本的 Gradle 来构建 |
| `build.sh` | 手动编译打包脚本（不用 Gradle）：aapt2 编译资源 + javac 编译代码 + d8 转 dex + 对齐签名，一步出 APK |
| `local.properties.example` | 本地配置示例：告诉构建工具 Android SDK 装在哪，照着改成自己的路径后改名为 `local.properties` 再用 |
| `.gitignore` | 忽略规则：编译产物、APK、本地配置不上传到仓库 |

APK 本身不放进仓库根目录，只放在 Release 里下载，仓库只保留源码和说明。

## 源码版（自己编译）

1. 把 `local.properties.example` 复制一份改名为 `local.properties`，把里面的 SDK 路径改成自己电脑上 Android SDK 的实际路径。
2. 打开 `app/src/main/java/com/xiaobanjiu/subtitle/MainActivity.java`，把 `BUILTIN_API_KEY` 的值 `YOUR_API_KEY` 换成自己的 Key：去 [opensubtitles.com](https://www.opensubtitles.com/) 免费注册账号，在账号设置里新建一个 API consumer 就能拿到免费 Key。
3. 在仓库根目录运行 `./build.sh`，编译好的 APK 在 `build-out/subtitle-cloud-1.2.apk`。
4. 编译需要 Android SDK（build-tools 34.0.0、platforms android-34）和 JDK 17。Gradle 方式也可以用，但本机实测 Gradle 守护进程起不来，所以默认用 `build.sh` 手动编译。

## 更新日志

### v1.2（2026-12-30）

- 修好了 v1.1 下载不了字幕、生成不了模板的问题：
  - v1.1 生成模板是把本地文件交给系统下载器去“下载”，系统下载器只接受 http/https 链接，本地文件一定会失败；v1.2 改成 App 自己把模板直接写进系统“下载”文件夹。
  - v1.1 下载字幕也全靠系统下载器，失败时没有任何提示；v1.2 改成 App 自己拿换到的链接下载字幕内容再直接保存，失败时显示具体原因（HTTP 状态码、服务器返回的错误、网络异常等），换取下载链接遇到服务器 5xx 会自动重试一次。
  - 文件名会清洗掉 `/ \ : * ? " < > |` 等非法字符，过长会截断；没有可下载文件编号的字幕会提示换一条。
  - 搜索失败也不再静默：页面上会显示失败原因（如 OpenSubtitles 返回的 HTTP 状态码、字幕库站点打不开）。
  - 写文件用 MediaStore（安卓 10+，不用额外存储权限）；安卓 10 以下写公开下载目录。
- 实测：用内置 Key 搜“权力的游戏”返回 4517 条，换链成功并下载到 48 KB 的 .srt 字幕文本；模板生成逻辑同步验证通过。
- 仓库改成私有，只有仓库主人能看到和使用；Release 下载改为登录 GitHub 后在 Releases 页面下载，公开加速直链不再可用。
- 版本号升到 1.2（versionCode 3）。

### v1.1（2026-12-30）

- 把 OpenSubtitles 免费 Key 内置进 App，Release 的 APK 不用再手动填 Key，打开直接搜。
- 主界面“设置 API Key”入口改成“关于 API Key”说明页，只显示免费额度说明，不再让用户填 Key。
- 免费额度口径按官网套餐表更正：每 24 小时可下载 5 次（之前说的“每天 200 次”不准，以官网为准）。
- 搜索实测：搜“权力的游戏”返回 50 条结果、总数 2739 条，内置 Key 可用。

### v1.0（2026-12-30）

- 第一版：一个搜索框 + 搜索按钮 + 结果列表，界面简洁，中文界面。
- 云端搜索中文字幕：先走 OpenSubtitles 官方免费 API（需在 App 里填免费 Key），搜不到再走字幕库公开搜索页（免 Key）。
- 搜不到自动生成字幕模板：点“生成字幕模板”，得到带时间轴占位的中文字幕模板文件（.srt，12 段、每段 5 秒），标注“待翻译 / 待校对”。
- 点“下载字幕”直接存到手机系统“下载”文件夹，不在 App 内本地储存字幕库。

> 以后每次改进都会同步更新这里的更新日志和上面的使用说明。
