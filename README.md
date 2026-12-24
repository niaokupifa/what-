# What? 悬浮词灵（Android · v10.0.0 终极极光旗舰版）

一款为手机端打造的 **Aurora Glass 极光玻璃态全场景查词中枢**，历经 10 个独立备份版本持续进化，兼顾**毫秒级离线权威查词、长按右滑框选识屏、系统全局划词菜单与多模型 AI 深度解析**。

## 全版本演进与独立备份分支

| 版本 | 核心定位 | 备份分支 | 安装包 |
|---|---|---|---|
| **v1.0.0** | Siri 风格桌面悬浮球 + 右侧流式 AI 对话条 | `v1.0.0` | [WhatOrb-v1.0.0-debug.apk](releases/WhatOrb-v1.0.0-debug.apk) |
| **v1.1.0** | 双离线词典引擎（内置 ECDICT 考研/GRE + 自定义牛津 `.mdx`） | `v1.1.0` | [WhatOrb-v1.1.0-debug.apk](releases/WhatOrb-v1.1.0-debug.apk) |
| **v1.2.0** | 4 页底部导航正式界面 + 自定义定期清理 + **5.4 MB** R8 极速瘦身版 | `backup/v1.2.0` | [WhatOrb-v1.2.0.apk](releases/WhatOrb-v1.2.0.apk) |
| **v2.0.0** | **鹰眼长按右滑框选识屏版**：长按右滑召唤取词框 + 端侧离线 ML Kit OCR | `backup/v2.0.0` | [WhatOrb-v2.0.0.apk](releases/WhatOrb-v2.0.0.apk) |
| **v3.0.0** | **长难句 X-Ray 透视版**：离线整段考研/GRE 难词扫描 + 从句骨架 + AI 拆解 | `backup/v3.0.0` | [WhatOrb-v3.0.0.apk](releases/WhatOrb-v3.0.0.apk) |
| **v4.0.0** | **艾宾浩斯 SM-2 闪卡记忆版**：遗忘曲线调度 + 刷卡工坊 + 上滑微复习 + Anki 导出 | `backup/v4.0.0` | [WhatOrb-v4.0.0.apk](releases/WhatOrb-v4.0.0.apk) |
| **v5.0.0** | **词根星轨图谱 + 跟读口语教练版**：离线拉丁/希腊词根拆解 + 交互星轨 + 发音打分 | `backup/v5.0.0` | [WhatOrb-v5.0.0.apk](releases/WhatOrb-v5.0.0.apk) |
| **v6.0.0** | **HyperLookup 极速查词版**：模糊拼写纠错 + 1ms 前缀联想 + 4向查词手势 + 4套皮肤 | `backup/v6.0.0` | [WhatOrb-v6.0.0.apk](releases/WhatOrb-v6.0.0.apk) |
| **v7.0.0** | **系统全局划词直查版**：Android `PROCESS_TEXT` 系统选中菜单「What? 查词」浮窗 | `backup/v7.0.0` | [WhatOrb-v7.0.0.apk](releases/WhatOrb-v7.0.0.apk) |
| **v8.0.0** | **双向英汉互查版**：离线说中文反查考研/GRE 英文 + 高分同义词与学术搭配 | `backup/v8.0.0` | [WhatOrb-v8.0.0.apk](releases/WhatOrb-v8.0.0.apk) |
| **v9.0.0** | **悬浮连环跳查版**：释义内任意蓝词一点连查 + `←` 返回栈 + 最近 5 词胶囊 | `backup/v9.0.0` | [WhatOrb-v9.0.0.apk](releases/WhatOrb-v9.0.0.apk) |
| **v10.0.0** | **终极极光旗舰版**：Aurora Glass UI 无敌大蜕变 + 一框多词点选胶囊 + 控制中心磁贴 | `backup/v10.0.0` | [WhatOrb-v10.0.0.apk](releases/WhatOrb-v10.0.0.apk) |

## 构建命令

```bash
./gradlew testDebugUnitTest assembleRelease
```

## 开源致谢
- 内置离线考研/GRE 权威词库精选自 [skywind3000/ECDICT](https://github.com/skywind3000/ECDICT)（MIT License）。
