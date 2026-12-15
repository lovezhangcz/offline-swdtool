# SWD 烧录助手调试交接

更新于 2026-12-15，项目版本 1.0.1。**APK 已在 Pixel 10 真机上跑通主链路（USB 回读、导入、写入校验、切后台恢复、Boot 自动唤醒）。** 1.0.0 卡住的「命令 0x01 超时」已定位为烧录器停在 Boot，1.0.1 自动发 `RUN` 恢复，详见「Boot 假死定位与修复」。

## 当前进度

- 工程在 `D:\gitwork\swdtoolwork\offline-swdtool\appwork`（已并入 offline-swdtool 仓库）。用 `D:\soft\HBuilderX.5.38\HBuilderX\HBuilderX.exe` 打开这一层。技术栈为 uni-app Vue 3、UTS 和原生 Java，Android 最低 API 23，目标 API 35。
- 优先验收 USB 状态、当前镜像累计成功次数、微信接收固件、下载到烧录器。手动触发目标板烧录也已实现。PC 流水烧录、制作 AESBIN、升级烧录器自身固件未移植。
- 已通过 HBuilderX 5.38 的 App 资源和 H5 构建。交接前重跑了 Java 编译和协议测试，结果为 `javac exit 0` 和 `PASS - 155 checks`。编译有一条 ImportActivity 使用旧版 Android API 的弃用提示。155 是断言数量，测试只覆盖固件解析和模拟串口协议。
- 2026-12-15 补做了 APK 打包：账号 247490598@qq.com 下已分配 appid `__UNI__969D0F8`，云打包使用「Android 云端证书 + 包名 `com.swdtool.mobile` + 正式包 + 快速安心打包」，广告联盟全部未勾选。产物在 [unpackage/release/apk/__UNI__969D0F8__20261215153709.apk](unpackage/release/apk/__UNI__969D0F8__20261215153709.apk)，约 14.3 MB。已核对合并清单含 `com.swdtool.mobile`、`ImportActivity`、`PickActivity`、`android.hardware.usb.host`，`classes3.dex` 含 `uts/sdk/modules/swdUsb`。云端证书与该包名绑定，后续升级包必须沿用同一 DCloud 账号和包名，否则装不上、会变成两个应用。
- 2026-12-15 已在真机跑通：Pixel 10（Android 17 / API 37），无线 ADB 192.168.31.109，USB OTG 接烧录器（`0483:5740` v1.1.48）。已完成安装启动、USB 握手与状态回读、`content://` 导入解析、整包写入与回读校验、切后台恢复。**系统文件选择器那条入口未自动化验证**，只验证了微信式的 `VIEW + content://` 入口。
- **仍未验证**：目标板接入后的自动烧录与计数 +1、物理拔插烧录器后的重连（代码已按 Boot 恢复覆盖，待真机走一遍）、拒绝 USB 授权后的「授权」重试、真实微信冷/热启动。
- [README.md](README.md) 包含界面、打包步骤和验收表。所有源代码都在 `unpackage` 外，重新构建会覆盖生成文件。

## 2026-12-15 真机联调记录

环境：Pixel 10，Android 17（API 37），arm64-v8a。无线 ADB 先 `adb pair <IP>:<配对端口> <配对码>` 再 `adb connect <IP>:<连接端口>`，端口用 `adb mdns services` 里的 `_adb-tls-connect` 项。烧录器走 OTG，界面底部显示 `USB CDC · 0483:5740 · v1.1.48`。

| 步骤 | 做法 | 结果 |
| --- | --- | --- |
| 启动 | `am start -n com.swdtool.mobile/io.dcloud.PandoraEntry` | 首页正常渲染，没有「使用自定义基座」提示，crash 缓冲区为空。[截图](docs/debug-20261215-start.png) |
| USB 回读 | 不点任何按钮，等首页轮询 | 已装载 8272 B @0x08000000、CRC32 `B4A83841`、成功 2 次、待命、镜像区容量 31 KiB |
| 导入固件 | `adb push blink_test.bin /sdcard/Download/`，再用 `am start -a android.intent.action.VIEW -d content://media/external/downloads/47 -t application/octet-stream --grant-read-uri-permission -n com.swdtool.mobile/uts.sdk.modules.swdUsb.ImportActivity` 模拟微信打开 | 显示 812 B、@0x08000000、CRC32 `102544C4`，与 PC 侧独立算出的值一致；导入本身不发写命令。[截图](docs/debug-20261215-import.png) |
| 写入烧录器 | 确认弹窗后执行 | 提示「离线镜像已写入，设备回读校验通过」，设备变为 812 B / `102544C4`，成功次数清零。[截图](docs/debug-20261215-written.png) |
| 切后台 | Home 键停 6 秒后 `am start` 回前台 | 自动重新连接，镜像与次数与写入后一致 |

⚠️ 上表第 4 行把设备里原有的 8272 B 镜像和 2 次记录覆盖掉了，不可恢复。下次测写入前先确认烧录器里没有要保留的镜像。

## Boot 假死定位与修复（1.0.1）

现象：烧录器插回手机后，界面一直「未连接 / 命令 0x01 超时或 USB 已断开，正在重连」；同一只烧录器接电脑用 `boot_flash.py` 却能读到应用版本和镜像大小。

定位过程：`dumpsys usb` 显示 `host_connected=true`、设备在总线上（`0483:5740`、`OpenSWD`、`bcdDevice 1.00`）；logcat 里 App 每秒都能成功 `openDevice` 并 `claimInterface`（没有「无法打开 USB 设备」「接口被占用」），说明 USB 授权、线材、供电都正常，问题在协议层——写进去的 `0x01` 帧被设备收下（bulk 传输返回完整长度）却没有任何回显。

真因：烧录器执行 `RUN`/USB 复位后会回到 Boot，**Boot 同样枚举成 `0483:5740`**，只认 `INFO`/`RUN` 这套文本命令，不解析 `AA 55` 二进制帧。而 Boot 的逻辑是「收到任意字节就认为主机在线、不再自动跳回应用」，于是 App 每秒一次的 PING 反而把它永久钉在 Boot 里，形成自锁。电脑端看起来能用，是因为 `boot_flash.py` 的 `ensure_app` 会自动发 `RUN` 把设备拉回应用固件。

修复（`UsbPort.java` / `SwdHost.java`）：打开端口、配置线路后先等 250 ms，再在**同一个已打开的端口**上重试 PING 3 次；仍无应答就用文本协议探测 Boot（先发 `\n` 清半行，再发 `INFO`），回显以 `INFO` 开头就发 `RUN`，抛 `BootRecovered` 让 `SwdHost` 等 1.5 s 后重新枚举再连。全过程打 `SWDUSB` 日志。

1.0.1 实测（Pixel 10，`classes3.dex` 8249068 B，含 `BootRecovered`）：

```
17:23:29 open /dev/bus/usb/001/004 pid=5740 coding=7 dtr=0
17:23:31 pmg failed, attempt=1..3: 命令 0x01 超时或 USB 已断开
17:23:34 boot probe reply='INFO ver=1.0.0 app=1 len=17336 crc=59A9CE5B cap=22528 base=0x08002000'
17:23:34 device in boot, sending RUN
17:23:36 open /dev/bus/usb/001/005 pid=5740   ← RUN 后重新枚举
17:23:37 ping ok, attempt=1 cost=44ms
```

界面随即变为「USB 已连接 / 待命 / v1.1.48」，读回 812 B @0x08000000、CRC32 `102544C4`、容量 31 KiB。[截图](docs/debug-20261215-boot-fixed.png) 冷启动（force-stop 后重启）也是首次 PING 即成功（47 ms），crash 缓冲区为空。

⚠️ 打包踩坑：HBuilderX 的「快速安心打包」会复用云端已编译的基座，改了原生 Java 也**不会重新编译**——三个快速打包产物的 `classes.dex`/`classes3.dex` SHA 完全相同。改原生代码必须走「传统打包」，或至少提升 `versionName`/`versionCode`。1.0.1 用传统打包，产物为 [unpackage/release/apk/__UNI__969D0F8__20261215171755.apk](unpackage/release/apk/__UNI__969D0F8__20261215171755.apk)（14,898,968 B）。传统打包不会自动下载，控制台给出 5 次有效的临时下载地址。

## 建议按这个顺序调试

1. **先确认原生插件能运行。** 完整 APK 已打好，直接 `adb install -r` 上面那个包即可，不必再走自定义基座。若已有报错，记录手机型号、Android 版本、安装包来源、实际包名、完整错误和复现步骤。修改 Java、UTS 或原生清单后需要重新云打包。微信“用其他应用打开”优先用完整 APK 验证。标准基座和 H5 只能做有限的界面检查。
2. **不接烧录器先测文件。** 用系统选择器打开一份已知固件，再从微信分别在应用未运行和前台已运行时打开同一文件。对比 Windows 端显示的名称、镜像长度、加载地址、CRC32、芯片代码。只导入不应发写入命令。
3. **拔下目标板，只读检查 USB。** 先在 Windows 端记下已有镜像和成功次数，改接手机 OTG，授权后比对。再测拒绝授权、点「授权」重试、拔插重连和切到后台再返回。手机 USB 口接烧录器时可用无线 ADB 看日志。
4. **最后才测实际写入。** 使用允许覆盖的测试烧录器和与目标板匹配的已知测试镜像。先拔下目标板。设备执行 `IMG_BEGIN` 就会擦除原镜像区域并清空计数，中断也可能丢失原记录。写入成功应同时满足设备 `IMG_END` 校验通过和 `GET_INFO` 元数据相符。随后接入目标板，观察自动烧录成功、计数加一、拔板恢复待命、重连计数保持。

**不要把“写入烧录器”和“烧录目标板”混用。** 前者更新设备里的离线镜像。后者用设备现有镜像立即烧目标板。断线后先重新读取设备状态，避免自动重放写命令。原工程 `host_tool/out` 里的 boot 和 app 文件是烧录器自身固件，别随手当作目标板测试镜像。

## 源码入口

安卓插件目录为 [uni_modules/swd-usb/utssdk/app-android](uni_modules/swd-usb/utssdk/app-android/)，Java 包名为 `uts.sdk.modules.swdUsb`。

| 入口 | 作用与断点 |
| --- | --- |
| [pages/index/index.vue](pages/index/index.vue) | `onShow` 每 300 ms 调用 `call('read')` 读取缓存，`confirm` 捕获 revision 防止确认期间文件或设备变化 |
| `index.uts` → `SwdHost.java` | `swdCall` → `dispatch` → `snapshot` 返回 JSON。单线程 worker 串行执行 `poll`、`refresh`、`runCommand`。轮询间隔约 500 ms，页面停止读取约 3 秒后释放空闲连接 |
| `AndroidManifest.xml`、`ImportActivity.java`、`PickActivity.java` | 微信 VIEW/SEND 和系统 OPEN_DOCUMENT 汇入 `receive`。读取临时授权的 content URI，解析结果仅存于进程内的 `SwdHost.HOST` |
| `Firmware.java` | `read` 按后缀解析 BIN、HEX、IHX、AESBIN。HEX 要求结束记录，空隙填 FF。AESBIN 保留 68 字节尾部。源文件限 8 MiB，镜像跨度限 2 MiB |
| `UsbPort.java` | 查找 CDC 控制和数据接口，配置 115200 8N1、DTR，执行 PING，收发 bulk 数据 |
| `Protocol.java` | `request` 负责组帧、拆包和 CRC16 校验，`Info` 和 `Status` 解析应答，`upload` 下载镜像，`program` 手动触发烧录 |
| [tests/ProtocolTest.java](tests/ProtocolTest.java) | 模拟设备、固定 AESBIN 样本、异常应答与分包测试。协议修复后补对应回归用例 |

对照工程在 `..\Stm32F103_SWDTOOL\`（与 appwork 同级）。电脑端看 `host_tool/online_prog.py` 的 `poll_device`、`run_upload`、`run_offline`，以及 `boot_flash.py` 的 `AppLink` 和 `aesbin.py` 的 `parse_bytes`。设备端看 `app_offline_prog/source/proto.c`、`main.c`、`usb_cdc.c`、`usb_comp.c`。本轮未改动原工程。

## 按现象定位

以下是代码审查得到的排查方向，均待真机验证。

| 现象 | 优先检查 |
| --- | --- |
| 页面一直提示使用自定义基座 | `index.vue` 的 `call` 捕获了桥接和 JSON 解析的全部异常。临时输出异常原文，区分插件缺失、原生异常和 JSON 错误。`getUniActivity()` 为空时 UTS 会返回空对象字符串 |
| 微信里找不到应用，或打开后没有文件 | 检查 APK 合并清单、实际 Intent action 和 MIME。当前支持单文件 VIEW/SEND，匹配 application/*、text/plain、text/x-hex。检查 URI 读取授权、DISPLAY_NAME 后缀和启动主界面后的进程是否一致。先用系统选择器隔离问题 |
| 等待授权或持续重连 | `poll` 直接轮询 `hasPermission`，拒绝后同一路径需点「授权」重试。只接一台。VID 0483，PID 5740 或 5742。5741 只有 U 盘接口。Boot 也可能是 5740，必须收到 `SWDPROG1` 才算握手成功；1.0.1 起会自动探测 Boot 并发 `RUN`，看 `SWDUSB` 日志里的 `boot probe reply` 判断是 Boot 还是压根没回显 |
| 次数为空、成功后状态变化很快 | 成功次数取 GET_INFO 去掉应答状态字节后的偏移 23，小端 uint32。旧固件缺此字段时显示横线。GET_STATUS 偏移 22 的 burn_seq 是尝试序号。拔板后设备会回待命 |
| 卡在 100% 或提示写入未确认 | 100% 表示分包传完。分别记录最后一次 ACK、IMG_END、GET_INFO 和末尾 refresh 的结果。`runCommand` 中最后一次刷新超时也会进入同一 catch，先回读设备再判断是否需要重写 |
| 只在某些文件失败 | IMG_BEGIN 里的总长度包含尾部，CRC32 只覆盖镜像。IMG_DATA 每块最多 508 字节，前置 4 字节小端偏移，ACK 为累计接收字节数。老固件缺尾部信息时应用会拒绝 AESBIN |

## 本机复查命令

在 PowerShell 运行。第二组编译依赖本次留在生成目录的 Android 35 平台库，若清理过 `unpackage`，将 `$jar` 指向本机 SDK 的 `platforms\android-35\android.jar`。这些命令不会生成 APK。

```powershell
Set-Location 'D:\gitwork\swdtoolwork\offline-swdtool\appwork'
& .\tests\run.ps1

$hx = 'D:\soft\HBuilderX.5.38\HBuilderX'
$native = 'uni_modules\swd-usb\utssdk\app-android'
$jar = 'unpackage\verify\android.jar'
$out = 'unpackage\verify\compiled'
New-Item -ItemType Directory -Force -Path $out | Out-Null
& "$hx\plugins\amazon-corretto\bin\javac.exe" --release 8 -encoding UTF-8 -classpath $jar -d $out "$native\*.java"
```

已有 ADB 调试连接时，可用以下命令查看应用日志。将包名替换为实际值。若启动即崩溃导致进程不存在，可另看 `& $adb logcat -b crash -d`。应用重启后需重新获取 PID。

```powershell
$adb = 'D:\soft\HBuilderX.5.38\HBuilderX\plugins\launcher-tools\tools\adbs\adb.exe'
& $adb devices
$packageName = 'com.swdtool.mobile'
$appProcess = & $adb shell pidof -s $packageName
if ($appProcess) { & $adb logcat --pid=$appProcess -v threadtime }
```

目前没有专用 USB 详细日志。若遇到问题，建议只记录阶段、命令号、偏移、应答长度、状态码、耗时和异常堆栈。避免记录密钥、固件内容和完整微信 URI。下一轮交接请附复现步骤、首条异常、修改文件和真机复测结果。
