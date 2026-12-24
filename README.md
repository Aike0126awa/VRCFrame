<div align="center">

<h1 style="font-size: 2.8em;">VRCFrame</h1>

<p>
  <a href="https://github.com/Aike0126awa/VRCFrame/releases/latest">
    <img src="https://img.shields.io/github/v/release/Aike0126awa/VRCFrame?style=flat-square&label=Latest&color=007ec6" alt="Latest Release" />
  </a>
  <a href="https://github.com/Aike0126awa/VRCFrame/tree/v1.4.0">
    <img src="https://img.shields.io/badge/source-v1.4.0-8a2be2?style=flat-square" alt="Source v1.4.0" />
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
  <a href="LICENSE">
    <img src="https://img.shields.io/github/license/Aike0126awa/VRCFrame?style=flat-square&label=License&color=007ec6" alt="License GPL-3.0" />
  </a>
</p>

一款免 Root 的 Android 原生伴生水印应用，用于为手机拍摄的**静态照片**与**实况照片（O Live Photo / Motion Photo）**添加 1:1 复刻 VRChat Prints 风格的拍立得纯白相框水印。

![VRCFrame Banner](docs/banner.png)

</div>

## v1.4.0 · 修复 1.3.0 实况照片相框回归

最低支持 Android 8.0（API 26），`versionCode = 7`。[查看与 v1.3.0 的代码差异](https://github.com/Aike0126awa/VRCFrame/compare/v1.3.0...v1.4.0)

> [!WARNING]
> **从 1.3.0-Pre 开始，包含 1.3.0，实况照片长按播放时可能出现主体缩小、白边变宽和水印位置跳变。**
> 这些版本将完整相框缩放到原视频画布内，导致视频和静态封面的布局不同。1.4.0 恢复了 1.2.1-Pre 的相框比例，所有厂商统一按封面边距合成视频。
>
> **已导出的照片不会自动修复。** 请保留相机原图，升级后从原图重新加框。直接选择旧成品会叠加第二层相框。

例如，3072×4096 的竖拍照片搭配显示尺寸为 1296×1728 的实况视频，按旧版布局生成 3348×5002 封面和 1408×2112 视频。视频编码尺寸会因相框比例和 16 像素对齐而改变。

| 1.4.0 更新 | 变化 |
| --- | --- |
| vivo OriginOS 7 | 加入 X500 Pro Max 的 8K、4K、2K 实况样张回归，保留 VCamera 字段、私有数据及样张中的定时元数据轨道。 |
| 小米 HyperOS 4 | 修复 Xiaomi 18 静态 JPEG/R 中的 HEIC 编辑数据被误判成视频，保留 Xiaomi 18 Pro Max 实况描述。 |
| ColorOS 17 | 识别以 common 开头、jxrs 结尾的私有尾块，避免把它计入 MP4。保留两阶段监听和流体云进度。 |
| 大图与 Ultra HDR | 大封面分条解码，减少 8K 叠加层和解封装缓冲占用。有效的 JPEG/R 增益图与封面使用相同布局。 |
| 经典通知 | 相机被占用时提示就绪。同一批次仅首次请求横幅，后续原位更新步骤，完成通知保留至点击或清除。 |
| 三星 One UI | 使用经典通知，移除无效的 Now Bar 开发者选项引导。实况照片的三星 SEF 支持不受影响。 |

> [!IMPORTANT]
> **系统兼容性说明**
>
> 既有实机验收以 ColorOS 17 为主。本版已用 ColorOS 17、HarmonyOS 4.2、HyperOS 3/4、OriginOS 7、MagicOS 11、One UI 9、MyOS 13 和 NebulaAIOS 1 样张验证文件解析和回封。新版本在各原厂相册中的播放、编辑和 HDR 显示仍需实机验证。
>
> **跨系统实况窗策略**：本项目**仅遵循 Android 16+ AOSP 标准 Live Updates 接口（不接入各厂商需白名单审核的闭源私有岛 SDK）**；Android 16+ 的 Pixel、Nothing OS 等在自动模式下会尝试申请提升通知。HyperOS、HarmonyOS 等默认使用经典通知，API 36+ 可手动尝试强制开启。系统是否提升通知可在「设置 → 实况窗」查看最近一次采样结果，实际展示位置由系统决定。
>
> 提交 Issue 时，建议附带以下信息以便快速定位：
> 1. **设备与系统信息**：手机型号、系统名称及版本号、Android 版本；
> 2. **应用版本**：VRCFrame 版本号（如 `v1.4.0`）；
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
- **实况照片画幅** 所有机型的预览、静态封面、增益图和动态相框统一使用 1.2.1-Pre 的相框布局。视频画布按相框比例计算，宽高按 16 像素对齐。原视频长边超过 2160 像素时保留长边分辨率，短边随相框比例调整。保留主音轨，10-bit HDR 视频仍使用色调映射。
- **Ultra HDR 静态图与实况封面**：对识别到的 JPEG/R 增益图按相框位置重新绘制，保留增益参数，重建 MPF 索引和 XMP 目录。增益图缺失、无效或无法解码时保留 SDR 主图。
- **OriginOS 7 与 HyperOS 4** 保留 vivo 样张的 VCamera、私有 UUID、8K 主图后附加数据及 4K/2K 的 mett 轨道。大封面分条解码，8K 视频仅缩小叠加层纹理。小米 18 静态 JPEG/R 内嵌 HEIC 编辑数据不会触发实况导出，导出图不保留原厂可撤销编辑工程。
- **多厂商封装**：支持 ColorOS 的 `OpCamera:*` 字段、华为与荣耀的 `LIVE_` 尾部（含荣耀 `HiHonor_ExtInfo`）、三星 SEF 主视频与独立预览，以及小米、中兴、努比亚样张中的 MicroVideo / Motion Photo 格式。三星预览转码失败时仅写入主视频。样张回归覆盖文件结构，原厂相册的播放、编辑和 HDR 显示仍需对应机型实测。
- **应用内 MediaStore 选图与完整 GPS 读取**：内置轻量相册网格（支持按相册筛选、单选/多选、自动排除输出目录），配合 `MediaStore.setRequireOriginal` 避免系统选择器或系统分享抹除 GPS 隐私数据；保留系统相册 `ACTION_SEND` / `ACTION_SEND_MULTIPLE` 分享入口。
- **后台自动加框与快捷磁贴（按需开启）**：支持下拉控制中心「VRC 水印」快捷磁贴一键启停，由独立前台服务（`specialUse`）通过被动事件（`ContentObserver` + `FileObserver`）监听 `DCIM/Camera` 新增照片并串行导出副本至 `Pictures/VRCFrame/`，绝不修改原图。注：在 ColorOS 17 等启用严格系统墓碑冻结机制的系统上，退至后台后进程可能被系统自动冻结（此时几乎零耗电）；若拍照后未实时触发，拍完下拉点一下常驻通知或切回 VRCFrame，进程解冻后会自动批量补齐刚拍的照片。
- **自动加框通知** 开启监听后，标准通知会在相机从可用变为占用时提示就绪。扫码、视频通话也可能触发，横幅由系统和通知渠道控制。完成通知保留至点击或手动清除。ColorOS 流体云仍显示两阶段进度，完成后 3 秒收起。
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
