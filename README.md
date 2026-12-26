<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="portfolio/v1.2/title-dark.png">
    <img src="portfolio/v1.2/title-light.png" width="400" height="72" alt="旬食 · EzMenu">
  </picture>
</h1>

<div align="center">

<p>
  <picture>
    <source media="(max-width: 480px) and (prefers-color-scheme: dark)" srcset="portfolio/v1.2/intro-mobile-dark.png">
    <source media="(max-width: 480px)" srcset="portfolio/v1.2/intro-mobile-light.png">
    <source media="(prefers-color-scheme: dark)" srcset="portfolio/v1.2/intro-dark.png">
    <img src="portfolio/v1.2/intro-light.png" width="600" alt="把喜欢的菜写下来，把每次下厨的心得留下来。 一款中文 Android 离线食谱应用，陪你记录配方、按步骤下厨，再为下一餐留一笔。">
  </picture>
</p>

[![Version](https://img.shields.io/badge/version-1.4.0-98502F?style=flat-square)](https://github.com/FelixWeekly/EzMenu/releases/tag/v1.4.0)
![Android](https://img.shields.io/badge/Android-8.0%2B-687A58?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack_Compose-7B6254?style=flat-square&logo=kotlin&logoColor=white)

[下载安装](https://github.com/FelixWeekly/EzMenu/releases/tag/v1.4.0) · [功能](#能做些什么) · [界面](#从记录到下一餐) · [构建](#在本地运行) · [验收记录](VERIFICATION.md)

</div>

<table>
  <tr><th width="33%">记下配方</th><th width="33%">专心下厨</th><th width="33%">留下心得</th></tr>
  <tr>
    <td><img src="portfolio/v1.2/recipe.webp" width="300" alt="浅色主题食谱详情，展示番茄炖牛肉、上次下厨心得和开始烹饪入口"></td>
    <td><img src="portfolio/v1.2/cooking.webp" width="300" alt="深色主题烹饪页，展示当前步骤、独立计时和备料清单入口"></td>
    <td><img src="portfolio/v1.2/journal.webp" width="300" alt="料理手记，记录当餐心得、下次调整和当时的配方"></td>
  </tr>
</table>

## 能做些什么

| 场景 | 旬食里的做法 |
| --- | --- |
| 写一道自己的菜 | 分组录入食材、用量、标签和步骤图，自动保留编辑草稿，支持批量解析食材。 |
| 用手头食材找灵感 | 从 16 道内置食谱开始，按缺少的食材种类推荐，展开清单并复制缺料去采购。收录后拥有可修改的个人版本。 |
| 按人数备菜 | 调整份量自动换算用量，分享卡、PDF 和 Markdown 沿用当前选择。编辑原方支持 1–20 人份。 |
| 一步一步做完 | 勾选备料，分别设置各步骤计时。离开后继续，点击到时通知回到对应步骤。 |
| 记住这次的味道 | 每餐保存当时的配方、实际份量、最多三张成品照、心得和下次调整。之后修改原菜，仍能回看这一餐。 |
| 收藏、整理与找回 | 搜索菜名、食材或标签，分类、排序、收藏，随时返回草稿箱与回收站。 |
| 留存自己的档案 | 导出含照片的完整备份，校验后恢复。选错有效档案时，可以导出恢复前副本再找回原内容。 |

### 1.4.0 拍照、编辑与搜索

- 食谱封面、步骤配图和手记成品照都能直接打开系统相机，也能从相册选择。拍摄前会先保存当前食谱草稿。取消或导入失败时保留原图。手记仍需点击「保存手记」。
- 点照片可看大图。点「编辑」可旋转、选比例、双指缩放或拖动构图。点「应用」后另存照片，其他步骤和历史手记引用的原图保持不变。
- 编辑页顶栏的锅形按钮可跳到烹饪步骤。批量录入时每行写一种食材，例如「番茄2个」「牛奶 80 ml」「盐：少许」。确认前可逐行修改或返回原文。
- 食谱、灵感、草稿箱和手记支持本地搜索。用空格分隔多个条件，例如「牛肉 晚餐」。每个词都要匹配，可以分布在不同字段。个人食谱页还可带着关键词去「灵感」里查找内置食谱。
- 拼音搜索支持全拼、首字母和大小写混输，输入至少两个字母即可匹配。输入 `fanqiechaodan`、`fqcd` 或 `fq 炒蛋` 都能查找「番茄炒蛋」。用 `lv` 或 `lü` 都能查找「绿」。拼音转换在本机完成，已有食谱无需重新保存。
- 支持常用别名，如「西红柿」和「番茄」。3–32 个汉字或字母组成的词可以容忍一处错字、漏字或相邻换位。短词、数字和符号不做错字纠正。食谱优先展示直接命中的结果，同级结果沿用所选排序，手记保持时间顺序。

## 从记录到下一餐

暖纸白与陶土色组成浅色界面，深色以暖炭色呈现。中文标题和正文使用完整常用字库，适配大字号与宽屏，动效跟随系统设置。

<table>
  <tr><th width="50%">写进自己的做法</th><th width="50%">把缺少的食材带去采购</th></tr>
  <tr>
    <td align="center"><img src="portfolio/v1.2/editor.webp" width="300" alt="食谱编辑器，展示封面、分类、标签、时长和份量输入"></td>
    <td align="center"><img src="portfolio/v1.2/pantry.webp" width="300" alt="按白玉菇和冬笋推荐食谱，展示缺少的食材和复制清单反馈"></td>
  </tr>
</table>

<details>
<summary>查看宽屏布局与导出卡片</summary>

宽屏将食谱封面、介绍和备料并排呈现。导出支持分享图片、完整分页 PDF，以及包含步骤图的 Markdown 图片包。

![宽屏食谱详情](portfolio/v1.2/recipe-wide.webp)

<p align="center"><img src="portfolio/v1.2/share.webp" width="360" alt="实际导出的四人份分享卡片，封面按比例裁切，展示食材牛肉 1200 克"></p>

</details>

页面截图来自 1.2 的模拟器验收，使用测试食谱和演示手记。新安装的个人食谱、手记与食材清单从空白开始。

## 下载安装

当前版本为 **1.4.0 · versionCode 8**，支持 **Android 8.0 及以上**。

| 文件 | 用途 |
| --- | --- |
| [EzMenu-1.4.0-preview.apk](https://github.com/FelixWeekly/EzMenu/releases/download/v1.4.0/EzMenu-1.4.0-preview.apk) | 可直接安装的 Debug 签名预览版，支持从 1.3.2 预览版覆盖升级。 |
| [EzMenu-1.4.0-unsigned.apk](https://github.com/FelixWeekly/EzMenu/releases/download/v1.4.0/EzMenu-1.4.0-unsigned.apk) | 启用 R8 的 Release 产物，需要所有者使用发布密钥签名后安装分发。 |
| [SHA256SUMS.txt](https://github.com/FelixWeekly/EzMenu/releases/download/v1.4.0/SHA256SUMS.txt) | 两个 APK 的 SHA-256 校验值。 |
| [构建清单](https://github.com/FelixWeekly/EzMenu/releases/download/v1.4.0/manifest.json) · [验收摘要](https://github.com/FelixWeekly/EzMenu/releases/download/v1.4.0/verification.json) | 包内版本、签名、对应源码及本轮验证结果。 |

更早的安装包可在 [Releases](https://github.com/FelixWeekly/EzMenu/releases) 中找到。

### 1.3.2 新增分类时提示相似名称

在首页「所有分类」或食谱编辑页「分类」中点「新增分类」，输入名称后，应用在本地找出最多 3 个相似分类。已有「元气早餐」时输入「早餐」，有三种选择。

- 点「沿用」直接选中「元气早餐」。
- 点「替换」并确认，把「元气早餐」改名为「早餐」。确认前可以返回，输入的名称会保留。
- 不选提示，直接点「创建」，两个分类都会保留。

去掉首尾空格后完全同名时只能沿用。其他名称依次比较格式、常用别称、名称包含关系、单字改动或相邻换位、共同词组。同一规则下，字数差小的排在前面，仍相同时按创建先后排列。

### 分类与草稿管理

在首页「所有分类」或编辑页「分类」里，点分类名右边的铅笔改名，点垃圾桶并确认即可删除分类。删除后，关联的食谱和草稿都保留，可从「所有分类 → 未分类」找到。回收站里的食谱恢复后也归入「未分类」。改名会保留分类的查看次数。已经保存的料理手记仍显示当时的配方。

每次新建都可以独立编写。首页「草稿」支持按最新的自动保存内容筛选，草稿箱可继续编写或删除。删除已发布食谱的编辑草稿只会放弃本次修改，单独暂存的草稿可从回收站恢复。

在「灵感」中可以修改手头的食材。编辑食谱时可以移除封面、步骤配图和多余分组，组内食材会移到保留的分组。删除料理手记需要确认，原食谱会保留，下厨次数随之更新。

## 数据与隐私

应用无需账号，可离线使用。食谱、照片、草稿和手记保存在应用本地，手动导出会写入你选择的位置。根据设备与系统设置，Android 系统备份和换机迁移也可能包含数据库、照片与偏好。详细配置见 [系统备份规则](app/src/main/res/xml/data_extraction_rules.xml)。

完整备份包含正式食谱、回收站、编辑草稿、照片、手记快照和设置。恢复会替换本机档案，并保留上一次恢复前副本，可从“我的 → 备份与恢复”导出取回。数据库提供显式的 1→2 迁移，旧记录按原有内容保留。

后台计时按需申请通知与准确闹钟权限。切换应用后可以继续下厨，设备重启后会提示会话中断。系统强制停止应用期间的提醒受 Android 限制。

## 在本地运行

使用 Android Studio 打开项目，准备 **JDK 21、Android SDK 36、Build Tools 36.0.0**。在本机 `local.properties` 配置 SDK 路径，Gradle Wrapper 随仓库提供。

```powershell
# JAVA_HOME 指向本机 JDK 21
.\gradlew.bat :app:assembleDebug

# 单元测试、Lint、Debug 与 Release 构建
.\tools\verify.ps1 -JavaHome $env:JAVA_HOME

# 连接专用测试设备或模拟器后，追加设备回归
.\tools\verify.ps1 -JavaHome $env:JAVA_HOME -Device
```

Debug APK 生成于 `app/build/outputs/apk/debug/`。Release 生成于 `app/build/outputs/apk/release/`，使用自己的发布密钥完成签名。

<details>
<summary>交付打包与设备验收脚本</summary>

打包工具会核对 APK 内的版本和签名，为产物生成清单与 SHA-256。将参数换成自己的 SDK、JDK 路径。

```powershell
python tools/package_release.py --sdk E:/sdk_AS --java-home E:/jdk21

# 安装应用和测试 APK 后，采集多尺寸、深浅主题与大字体截图
python tools/visual_matrix.py --adb E:/sdk_AS/platform-tools/adb.exe --serial emulator-5554

# 分阶段核对真正的进程重启
python tools/restart_probe.py --adb E:/sdk_AS/platform-tools/adb.exe --serial emulator-5554

# 在专用模拟器上从食谱首页开始，先完成系统相机的首次设置。
# 脚本会在拍照期间结束应用进程，检查重建后只有第 2 步收到一张照片。
python tools/picker_restart_probe.py --adb E:/sdk_AS/platform-tools/adb.exe --serial emulator-5554 --camera --output build/camera-probe.json

# 将 --camera 换成 --image 后跟本地 PNG 路径，可验证系统选图回传。
```

恢复和容量测试应使用隔离测试数据。各探针的设备与输入参数可通过 `--help` 查看。

</details>

## 验证与工程

搜索、拍照编辑、覆盖升级和构建验证结果见 [1.4.0 验收摘要](https://github.com/FelixWeekly/EzMenu/releases/download/v1.4.0/verification.json)。

| 检查 | 1.2 验收结果 |
| --- | --- |
| JVM 单测 | 26 项通过 |
| 设备回归 | Android 8 与 Android 17 模拟器各 51 项通过 |
| Lint | 0 错误，2 条既有目标 SDK 提示 |
| 界面 | 360 / 412 / 840dp、深浅主题和窄屏 200% 字体，共 112 张截图 |
| 档案 | 跨设备恢复 400 篇手记、403 个媒体文件，另验证误恢复后取回原档案 |
| 交互 | 实际系统选图期间进程重建、息屏通知、通知点击、权限拒绝与重启恢复 |

1.2 的完整数据与测量边界见 [验收记录](VERIFICATION.md)。可下载 [1.2 验收证据](https://github.com/FelixWeekly/EzMenu/releases/download/v1.2/EzMenu-1.2-validation.zip)。

技术栈采用 Kotlin、Jetpack Compose、Room、DataStore 与 Coroutines。界面位于 `ui/studio/`，编辑器位于 `ui/screens/editor/`，持久化会话和备份逻辑位于 `data/repository/`，历史配方保存在独立快照中。

[设计规范](DESIGN.md) · [作品案例与演示](PORTFOLIO.md) · [第三方素材与许可](THIRD_PARTY_NOTICES.md)
