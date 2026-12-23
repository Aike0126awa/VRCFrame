<div align="center">

<h1 style="font-size: 2.8em;">VRCFrame</h1>

<p>
  <a href="https://github.com/Aike0126awa/VRCFrame/releases/latest">
    <img src="https://img.shields.io/github/v/release/Aike0126awa/VRCFrame?style=flat-square&label=Latest&color=007ec6" alt="Latest Release" />
  </a>
  <a href="https://github.com/Aike0126awa/VRCFrame/releases/tag/v1.3.0-Pre">
    <img src="https://img.shields.io/github/v/release/Aike0126awa/VRCFrame?include_prereleases&style=flat-square&label=Pre-Release&color=8a2be2" alt="Pre-Release" />
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
  <a href="LICENSE">
    <img src="https://img.shields.io/github/license/Aike0126awa/VRCFrame?style=flat-square&label=License&color=007ec6" alt="License GPL-3.0" />
  </a>
</p>

一款免 Root 的 Android 原生伴生水印应用，用于为手机拍摄的**静态照片**与**实况照片（O Live Photo / Motion Photo）**添加 1:1 复刻 VRChat Prints 风格的拍立得纯白相框水印。

![VRCFrame Banner](docs/banner.png)

</div>

## v1.3.0-Pre 预发行版

[下载正式签名 APK](https://github.com/Aike0126awa/VRCFrame/releases/download/v1.3.0-Pre/VRCFrame-v1.3.0-Pre.apk) · [完整更新说明](https://github.com/Aike0126awa/VRCFrame/releases/tag/v1.3.0-Pre) · [与 v1.2.1-Pre 比较](https://github.com/Aike0126awa/VRCFrame/compare/v1.2.1-Pre...v1.3.0-Pre)

本版的 `versionCode` 为 `5`，最低支持 Android 8.0。希望使用稳定版本的用户可前往[最新正式版](https://github.com/Aike0126awa/VRCFrame/releases/latest)。

| 本版变化 | 使用说明 |
| --- | --- |
| Material 3 Expressive | 更新预览、相册、按钮与加载动画。设置首页顶部可直接开启自动加框，其余选项分为六个二级页面。 |
| 预测性返回 | 在支持的系统上，从设置二级页或内置相册左右侧滑动可预览上一页，松手前回拖可取消。根页面保留系统返回动画。 |
| 实况照片 | 修复荣耀 MagicOS 11 扩展头与长度，重建三星 One UI 9 的 SEF 主视频和独立预览，加入努比亚样张回归。 |
| Ultra HDR 与视频尺寸 | 普通照片和实况封面支持重建 JPEG/R 增益图。视频优先按原显示尺寸加框，编码能力不足时回退。 |
| 实况窗 | Android 16+ 的 One UI、Pixel 和 Nothing OS 等可在自动模式下尝试 Live Updates。在「设置 → 实况窗」查看最近一次检测结果。 |

**三星 Now Bar**：如果列表中找不到 VRCFrame，可查看「设置 → 实况窗」内的 One UI 专属引导。部分固件在开发者选项中提供 “Live notifications for all apps”。此开关会影响所有应用，无需开启 USB 调试。即使通知已获提升，系统也可能不显示胶囊。

> [!IMPORTANT]
> **系统兼容性说明**
>
> 既有实机验收以 ColorOS 17 为主。本版已用 ColorOS 17、HarmonyOS 4.2、HyperOS 3/4、MagicOS 11、One UI 9、MyOS 13 和 NebulaAIOS 1 样张验证文件解析和回封。新版本在各原厂相册中的播放、编辑和 HDR 显示仍需实机验证。
>
> **跨系统实况窗策略**：本项目**仅遵循 Android 16+ AOSP 标准 Live Updates 接口（不接入各厂商需白名单审核的闭源私有岛 SDK）**；Android 16+ 的 One UI、Pixel、Nothing OS 等在自动模式下会尝试申请提升通知。HyperOS、HarmonyOS 等默认使用经典通知，API 36+ 可手动尝试强制开启。系统是否提升通知可在「设置 → 实况窗」查看最近一次采样结果，实际展示位置由系统决定。
>
> 提交 Issue 时，建议附带以下信息以便快速定位：
> 1. **设备与系统信息**：手机型号、系统名称及版本号、Android 版本；
> 2. **应用版本**：VRCFrame 版本号（如 `v1.3.0-Pre`）；
> 3. **问题类型与复现步骤**：实况照片导出异常 / 实况窗不显示 / 后台监听失效 / GPS 读取异常等；
> 4. **现场截图或日志**：报错截图、相册异常截图，或 `adb logcat` 日志（可过滤 `VRCFrameWatch` 或崩溃堆栈）；
> 5. **脱敏测试样张（如涉及实况兼容）**：不含隐私信息且未经社交软件压缩的原图文件，建议打包为 `.zip` 上传，防止 GitHub 重压抹除实况数据。

---

## 效果展示

以下为 VRCFrame 实机成片效果展示（左图为**实况照片**提取内嵌动态画面的循环演示，原图在相册中支持长按播放并保留原音轨；右图为**原相机拍摄后后台自动加框**生成效果）：

<table>
  <tr>
    <th width="50%" align="center">实况照片动态效果</th>
    <th width="50%" align="center">原相机后台自动加框效果</th>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/showcase_1.webp" alt="VRCFrame Live Photo Showcase" width="100%" />
    </td>
    <td width="50%" align="center">
      <img src="docs/showcase_auto.jpg" alt="VRCFrame Auto-Processed Camera Showcase" width="100%" />
    </td>
  </tr>
</table>

---

## 核心特性

- **1:1 复刻 VRChat Prints 拍立得样式**：纯白 `#FFFFFF` 画布、直角无阴影原图内嵌、横竖图动态等比留白、纯矢量实心人像/日历/定位图标，以及右侧超长地点自动省略防重叠截断；同时支持可选的居中 Note 文字（默认关闭）。
- **实况照片与原始分辨率**：优先按原视频旋转后的显示宽高合成相框，保留主音轨。原编码器无法保持尺寸时，先尝试另一种编码（AVC 或 HEVC），再降级到适配硬件的对齐尺寸。视频需要重新编码，10-bit HDR 视频仍使用色调映射。
- **Ultra HDR 静态图与实况封面**：对识别到的 JPEG/R 增益图按相框位置重新绘制，保留增益参数，重建 MPF 索引和 XMP 目录。增益图缺失、无效或无法解码时保留 SDR 主图。
- **多厂商封装**：支持 ColorOS 的 `OpCamera:*` 字段、华为与荣耀的 `LIVE_` 尾部（含荣耀 `HiHonor_ExtInfo`）、三星 SEF 主视频与独立预览，以及小米、中兴、努比亚样张中的 MicroVideo / Motion Photo 格式。三星预览转码失败时仅写入主视频。样张回归覆盖文件结构，原厂相册的播放、编辑和 HDR 显示仍需对应机型实测。
- **应用内 MediaStore 选图与完整 GPS 读取**：内置轻量相册网格（支持按相册筛选、单选/多选、自动排除输出目录），配合 `MediaStore.setRequireOriginal` 避免系统选择器或系统分享抹除 GPS 隐私数据；保留系统相册 `ACTION_SEND` / `ACTION_SEND_MULTIPLE` 分享入口。
- **后台自动加框与快捷磁贴（按需开启）**：支持下拉控制中心「VRC 水印」快捷磁贴一键启停，由独立前台服务（`specialUse`）通过被动事件（`ContentObserver` + `FileObserver`）监听 `DCIM/Camera` 新增照片并串行导出副本至 `Pictures/VRCFrame/`，绝不修改原图。注：在 ColorOS 17 等启用严格系统墓碑冻结机制的系统上，退至后台后进程可能被系统自动冻结（此时几乎零耗电）；若拍照后未实时触发，拍完下拉点一下常驻通知或切回 VRCFrame，进程解冻后会自动批量补齐刚拍的照片。
- **静音实时进度通知与完整降级体验（Android 16+ Live Updates / ColorOS 流体云）**：后台自动加框时自动弹出静音进度条通知，原生适配 Android 16+ `ProgressStyle` 实时更新胶囊，全部完成后原地切换为 `✓` 胶囊（点击直达成品图），3 秒后自动消失不残留；不支持实况窗的设备自动降级为经典静音进度通知，同样支持实况两阶段文案、完成态 `✓`、点击直达相册与 3 秒自动消失。
- **跨系统实况窗分级策略与三档开关**：支持「自动（推荐）/ 强制开启（实验性）/ 经典通知」三档切换；原生支持但未实测的系统首次启动弹窗引导，并支持一键定位滚动与高亮聚焦设置项。
- **首次启动串行权限引导**：全新安装自动串行引导相册、GPS、通知、实况窗/横幅与可选悬浮窗权限，并按系统类型（Oplus / 鸿蒙 / 原生 AOSP 等）自动分流通知设置跳转路径。
- **Android 13+ 原生莫奈取色（Material You）**：应用图标完整提供 `<monochrome>` 单色图层，应用内 UI 跟随系统动态配色与浅色/深色模式。

---

## 实机截图（旧版界面）

| 实时预览与微调 | 应用内选图 | 设置与后台监听 |
| :---: | :---: | :---: |
| ![Preview](docs/preview.jpg) | ![Gallery Picker](docs/picker.jpg) | ![Settings](docs/settings.jpg) |

---

## 权限与隐私说明

VRCFrame 的所有图片渲染、EXIF/XMP 解析与实况视频合成均**完全在设备本地完成**，不会上传您的任何照片或视频。应用声明的权限仅用于以下明确用途：

| 权限 | 用途说明 |
| :--- | :--- |
| `READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE`（Android 12 及以下） | 应用内相册选图及后台监听 `DCIM/Camera` 新增照片 |
| `WRITE_EXTERNAL_STORAGE`（Android 9 及以下） | 在旧版 Android 上将生成的相框照片写入 `Pictures/VRCFrame/` 目录 |
| `ACCESS_MEDIA_LOCATION` | 读取相册原图中的原始 GPS EXIF 坐标（避免 Android 10+ 系统自动抹除位置） |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 后台相册监听前台服务：用户主动开启「后台自动加框」时维持前台监听服务运行 |
| `POST_NOTIFICATIONS` | 显示后台自动加框常驻状态通知及静音进度通知 |
| `POST_PROMOTED_NOTIFICATIONS` | Android 16+ 实时更新 / 流体云进度胶囊：将后台自动加框进度通知原生呈现为 Live Updates / ColorOS 流体云胶囊 |
| `SYSTEM_ALERT_WINDOW` | **可选悬浮窗权限**：用于开启后台自动监听时在屏幕边缘显示轻量状态浮标，防止 ColorOS 墓碑机制冻结进程 |
| `INTERNET` | **可选功能（默认关闭）**：开启「设置 → 水印默认信息 → 允许联网反查地名」后，系统地理编码失败时会将经纬度发送至 OpenStreetMap Nominatim，失败后尝试 BigDataCloud。关闭此选项可停用这两个额外服务。 |

导出文件统一保存至系统相册 `Pictures/VRCFrame/` 目录，原始照片保持只读不被覆盖。

---

## 构建与签名说明

### 环境要求
- JDK 17+（项目默认兼容 Gradle 9.x / AGP 9.x）
- Android SDK `compileSdk = 37.1`（`minSdk = 26`，`targetSdk = 36`）

### 编译命令
```bash
# 运行单元测试
./gradlew testDebugUnitTest

# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK（已开启 R8 代码混淆与资源缩减）
./gradlew assembleRelease
```

### Release 正式签名配置（可选）
若未配置签名信息，`assembleRelease` 将正常生成未签名的 Release APK，不会阻断本地编译。如需自动签名，可任选以下方式之一：

1. 在项目根目录新建 `keystore.properties`（已被 `.gitignore` 忽略，切勿提交）：
   ```properties
   storeFile=your-release-key.jks
   storePassword=your_store_password
   keyAlias=your_key_alias
   keyPassword=your_key_password
   ```
2. 或通过环境变量传入：`KEYSTORE_PATH`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`。

---

## 免责与版权声明

- 本项目为独立开源社区工具，与 **VRChat Inc.** 无任何隶属、合作或官方授权关系。
- 本项目源代码基于 **GNU General Public License v3.0（GPL-3.0）** 协议开源，详见 [LICENSE](LICENSE)。
- `README.md` 顶部头图（`docs/banner.png`）中的角色素材版权归原版权方所有，**不适用**本仓库的 GPL-3.0 开源协议，仅作非商业展示用途；如有侵权，请通过 Issue 联系删除。
- **地理数据来源署名**：
  - 全球国界与行政区轮廓数据来源于 [Natural Earth](https://www.naturalearthdata.com/)（Public Domain）；
  - 全球城市与区县三语离线地名库基于 [GeoNames](https://www.geonames.org/)（CC BY 4.0）构建；
  - 可选联网高精度逆地理反查基于 [OpenStreetMap Nominatim](https://nominatim.openstreetmap.org/)（© OpenStreetMap contributors, ODbL）。
