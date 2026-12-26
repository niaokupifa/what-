# What? 悬浮词灵

在 Android 上读英文论文、网页或 PDF 时，选中一个词就能看释义。文字选不中时，可以用悬浮球框选图片里的英文。只想查词，打开首页直接输入即可。

**Android 8.0 及以上 · ARM 32/64 位 · Kotlin · 内置离线词库 · AI 可选**

本分支是查词和生词本的改进预览。仓库里 [以前的安装包](releases/) 对应旧代码。要试用这里的改动，请按下方说明构建预览版。

## 一分钟试用

首次打开时，应用会在本机解压内置词库。首页查词无需悬浮窗、通知或麦克风权限，也无需填写 API Key。

| 输入或操作 | 应看到的结果 |
| --- | --- |
| `What does entropy mean?` | 直接显示 `entropy` 和“熵”，收藏后卡片正面是 `entropy` |
| `thermodynamcs` | 显示拼写纠正建议 `thermodynamics` |
| `convetion` | 拼写有歧义，点候选 `convection` 可切换到“对流” |
| `缓解用英文怎么说` | 显示汉英反查候选，卡片正面保留“缓解” |
| 点星标，进入「生词本」 | 选「已收藏」再点「开始复习」，翻面后按记忆情况评分 |

在支持 Android 文本选择或分享菜单的应用中，选中文字后点击「What? 查词」。预览版菜单会标明“预览”。菜单是否出现取决于当前应用。

## 悬浮球怎么用

在首页点「开启悬浮球」，按系统提示允许在其他应用上层显示，再回到首页开启。轻触进行语音查词，长按约 0.32 秒后向对应方向滑动并松开。

| 上滑 | 右滑 | 下滑 | 左滑 |
| --- | --- | --- | --- |
| 复习到期卡片 | 框选英文并在本机识别 | 键盘输入 | 查询剪贴板文本 |

- **复习**　打开、翻面或关闭都不会计分，选择难度后才改变下次复习时间。
- **框选**　确认选区后获取屏幕图像，在本机裁剪并识别。可逐个点击识别出的单词。系统可能要求授权截屏，受保护的页面可能无法截取。Android 11 及以上也可选择开启「框选识屏」无障碍服务，随时可在系统设置中停用。
- **语音**　需麦克风权限和可用的系统语音服务。跟读仅比较识别出的文本与目标词，无法判断音素或重音。
- **剪贴板**　如果系统限制读取，可下滑打开输入框手动粘贴，或用系统划词菜单。

## 查词模式和隐私

在「词典」页选择查词模式。内置词库基于 [ECDICT](https://github.com/skywind3000/ECDICT)（MIT），当前 SQLite 数据库含 770,611 条记录，涵盖单词、短语和词形。也可以导入自己有权使用的 `.mdx` 词典。

| 模式 | 主动输入或语音查词时的处理顺序 |
| --- | --- |
| 本地优先（默认） | 先查已导入的 MDX，再查内置词库。可在本机拆解英文长句。若仍未命中，且已配置 Key，会自动请求 AI |
| 仅内置词库 | 使用内置词库和离线长句分析，不自动请求 AI |
| 仅 MDX 词典 | 只查导入的 MDX，不自动改用其他词库或 AI |
| 仅 AI | 直接向已配置的服务商发送查询文本，可能产生费用 |

系统划词、分享、框选和剪贴板查询不会自动发给 AI。点击「AI 详解」才会发送查询文本。截图不会作为 AI 请求内容。系统语音识别和朗读服务可能单独联网。

Key 保存在应用私有偏好设置中，未另行加密。应用已关闭系统自动备份。自定义接口须使用 HTTPS，切换服务商请重新填写对应 Key。只需离线词典时可以留空。

## 生词本和换机

查询记录保存在本机。未收藏的词最多保留最近 120 条，默认 7 天后清理。**需要长期复习的词请点星标。** 收藏不占这 120 个名额，也不会自动过期。

复习范围跟随当前筛选。可以只看收藏，也可以先搜索英文或释义，例如输入「传热」，再复习匹配的到期卡片。长释义可上下滚动，评分按钮留在底部。选「忘记」后 10 分钟再次到期，退出本轮再开始复习即可查看新到期的词。

要换手机或卸载应用，先打开「生词本 → 备份与管理」。导出包含全部词条，不受筛选影响。

| 选择 | 保存的内容 | 如何使用 |
| --- | --- | --- |
| 完整备份（JSONL） | 单词、释义、星标、查询时间、复习次数、间隔和下次复习时间等 | 在新设备上点「从备份或旧版 TSV 恢复」，选文件，预览后点「合并导入」 |
| 导出全部到 Anki（TSV） | 正面、背面和星标标签，不含复习进度 | 导入 Anki 时选择制表符分隔，允许字段使用 HTML，第三列对应标签 |

两个文件都是明文，不含接口密钥和设置。请保存在可信位置。完整备份和导入的上限为 50,000 条、约 2,500 万个字符。导入只补充本机缺少的词，忽略词条首尾空格和大小写。同名词沿用本机进度，未收藏的词超出剩余名额会跳过，导入后仍按本机保留期限清理。

**从旧预览版迁移**　如果新旧应用并排安装，先在旧版「生词本 → 导出 Anki」中复制分享的文本。然后在新版「备份与管理 → 粘贴旧版导出文本」里预览并合并导入。旧版导出未包含复习进度。核对数据前请保留原应用。同包名、同签名直接升级时，应用会在首次打开生词本数据库时自动迁移原有记录和进度。

## 从源码构建

使用 JDK 17 或 21，安装 Android SDK Platform 35 和 Build Tools 34.0.0，配置 `ANDROID_HOME` 或 `local.properties`。仓库包含 Gradle 8.8 Wrapper。历史 APK 体积较大，可只检出构建需要的文件。

```sh
git clone --filter=blob:none --sparse --branch codex/whatorb-lookup https://github.com/niaokupifa/what-.git WhatOrb
cd WhatOrb
git sparse-checkout set app gradle
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

预览版默认使用 `com.whatorb.app.preview` 和本机调试签名。若设备上已有使用其他签名的预览版，可运行 `./gradlew -PsideBySide assembleDebug` 生成 `com.whatorb.app.preview2`。两个预览版均可与正式版 `com.whatorb.app` 并排安装。各包的词库配置、生词本和权限相互独立。`./gradlew assembleRelease` 生成未签名的正式版，发布前需使用维护者自己的签名密钥。

## 开发与回归检查

```sh
# 常规单元测试、真实词库查询和静态检查
./gradlew testDebugUnitTest lintDebug

# 可选的 Android 15 界面和 SQLite 测试。首次运行会下载 Robolectric 运行环境。
./gradlew -PuiSmoke testDebugUnitTest --tests '*SmokeTest'
```

| 维护位置 | 覆盖内容 |
| --- | --- |
| [LookupRouter](app/src/main/java/com/whatorb/app/dict/LookupRouter.kt) | 首页、悬浮球、系统划词共用的查词顺序 |
| [BundledDictionaryTest](app/src/test/java/com/whatorb/app/dict/BundledDictionaryTest.kt) | 并发解压、写入失败保护、实际 SQLite 纠错查询 |
| [HistoryArchiveTest](app/src/test/java/com/whatorb/app/data/HistoryArchiveTest.kt) | 2,000 条词的备份读写、旧版 TSV 和损坏文件 |
| [HistorySmokeTest](app/src/uiSmoke/java/com/whatorb/app/HistorySmokeTest.kt) | 数据库迁移、重复评分、导入中断回滚，以及 2,000 个收藏后连查 300 个词 |
| [PreviewSmokeTest](app/src/uiSmoke/java/com/whatorb/app/PreviewSmokeTest.kt) | 查词、收藏、筛选复习、长释义、旧版导入确认、外部文本确认和截图裁剪 |

纠错先查一次增删、替换或相邻字母交换能得到的词条，按词库中的排名返回最多 4 个建议。未命中时再按前缀和编辑距离筛选。精确命中的词不会被强行改写。

[词库回归测试](app/src/test/java/com/whatorb/app/dict/BundledDictionaryTest.kt) 另选了 20 个工程词，分别删除下标为 `length / 2` 的一个字母。当前词库中，17 个词排第一，另 3 个词（`conduction`、`convection`、`radiation`）出现在备选中。这个小样本只用于复现问题，无法代表所有拼写错误。

发布前仍需在真机检查悬浮窗、系统语音服务、截屏授权与撤销，以及目标设备的后台限制。常规网络测试使用本机模拟服务，无需真实 Key。
