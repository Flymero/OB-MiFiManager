# SIM 卡管理 Bottom Sheet 改造

日期：2026-12-07。仅修改本地工作区，未提交或推送。

## 交互

- 设置页 SIM 卡片沿用下方“移动网络”卡片的结构。
- 外侧只保留“当前模式”、当前 SIM 槽位／运营商，以及“切换 SIM 卡”入口。
- 智能选网、eSIM1、eSIM2、USIM 等选项全部移入 Bottom Sheet；具体槽位来自设备返回的数据，不硬编码卡片数量。
- 整行点击即执行原有切换，不额外增加确认按钮。
- 智能模式只勾选“智能选网”。当前上网卡标记“使用中”，仍可点击以改为指定 SIM。
- 弹层在提交后保留，只有目标项显示加载；操作期间禁用所有选择，成功后跟随设备回读更新选中项。
- 已选中的指定 SIM 不重复提交；未插入／已禁用项不可选。“未插入”只显示一次。
- ICCID 放在弹层内，不再占据设置页卡片。
- 弹层可关闭、下滑关闭，并在空间不足时滚动。

## 布局稳定性

- 删除原 SIM 卡片内各行“切换按钮 ↔ 对勾”的 Crossfade。
- 弹层右侧始终预留 32 dp 正方形，加载图标和对勾均为 24 dp、居中绘制。
- 运营商标题字重保持 SemiBold，不因当前卡变化而重新排版。
- 副标题预留 20 sp 对应的字体缩放高度，避免英文槽位名与中文“使用中”标签的字体回退度量不同，导致切换完成后行高变化。
- 自动模式与手动模式使用互斥选中语义，提供禁用和等待状态。

## 实现文件

- `app/src/main/java/com/flymero/mifimanager/ui/device/DeviceScreen.kt`：摘要卡片及弹层状态接线。
- `app/src/main/java/com/flymero/mifimanager/ui/device/SimManagementSheet.kt`：底部弹层与固定布局的选择行。
- `app/src/main/java/com/flymero/mifimanager/ui/device/SimManagementPresentation.kt`：摘要、槽位／运营商和选择状态转换。
- `app/src/test/java/com/flymero/mifimanager/SimManagementPresentationTest.kt`：13 项新增回归测试。

不改变 `DeviceViewModel.switchSim`、运营商识别规则或路由器 API；智能选网仍使用已有的操作标识 `4`。

## 构建验证

```powershell
$env:JAVA_HOME = 'D:\Eclipse Adoptium\jdk-17.0.20.101-hotspot'
$env:GRADLE_USER_HOME = 'D:\Android\gradle-cache'
.\gradlew.bat --offline :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain
```

180 项单元测试通过，0 失败、0 错误、0 跳过。Lint 无错误，保留已有的 38 条警告及 2 条提示。正常调试 APK 为 `app/build/outputs/apk/debug/app-debug.apk`。

## 离线 UI 回归

`probe/` 使用真实卡片和弹层组件，但仅模拟切换、使用虚构 ICCID，不请求路由器。

- 独立应用 ID：`com.flymero.mifimanager.simpreview`。
- 清单移除 INTERNET 权限和正式 MainActivity。
- 构建输出隔离到 `probe-build/`（已忽略），正式 APK 不包含预览 Activity。
- `finalizeDsl` 在项目默认配置之后设置独立 ID，避免配置被覆盖。
- 安装脚本同时检查元数据、实际 APK 包名、网络权限及进程是否启动。
- 截图脚本检查控件树中确实存在预览应用，拒绝截取其他应用。
- 大字号仅覆盖预览 Activity 的 Resources，不改动手机系统设置。

复现：

```powershell
.\gradlew.bat --offline -I docs/sim-management-2026-12-07/preview.init.gradle :app:assembleDebug --console=plain
.\docs\sim-management-2026-12-07\capture-preview.ps1
python docs/sim-management-2026-12-07/verify.py
```

`validation.json` 保存单元测试统计与 UI 控件树断言：正常、等待及换卡完成状态的四个选项边界相同；等待期间禁用所有选项；自动模式下当前卡可改为指定 SIM；卡二可被选中。

截图为局部离线预览，不代表设置页其他区域改版：

- `compact-card.png`：外侧摘要卡片。
- `sheet-manual.png`：指定 SIM。
- `sheet-pending.png`：卡二切换等待。
- `sheet-switched.png`：卡二成为当前卡。
- `sheet-automatic.png` / `sheet-auto-to-manual.png`：智能模式及选择当前卡后的指定模式。
- `sheet-large-font.png`：1.5 倍字体、浅色主题，弹层内容可滚动。

真实路由器切换没有在本轮执行，网络重连仍沿用现有逻辑。

## 预览安装过程说明

第一版预览初始化脚本过早设置应用 ID，被项目默认配置覆盖，曾误替换手机上的正常调试应用。发现后已用 `adb install -r` 恢复正常包，保留应用数据；没有启动错误预览或执行 SIM／路由器操作。后续通过 `finalizeDsl` 和实际 APK 包名检查修复隔离。
最终清理：离线预览应用已卸载，其手机临时截图已删除；已安装通过本轮测试的正常调试 APK（保留数据）。正常应用 ID 为 `com.flymero.mifimanager`。
