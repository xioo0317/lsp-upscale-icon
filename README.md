# 剪贴桥 ClipBridge

一个极简的 Android 小应用：读写本机剪贴板，并对外提供一个通道，让脚本 / 第三方程序获取剪贴板内容用于转发。

- 界面使用 [COUI-Kit](https://github.com/ItosEO/COUI-Kit)（ColorOS 风格 Jetpack Compose 组件）做**权限引导**与设置列表
- 读取剪贴板（App 位于前台时）
- 写入剪贴板（任何时刻）
- 通道一：本机 HTTP 服务 `http://127.0.0.1:8737`（适合 shell / Termux / adb / 跨设备脚本）
- 通道二：ContentProvider `content://cn.hy.clipbridge.clip/clipboard`（适合其他 Android App）
- 通道访问带有随机令牌校验，HTTP 仅监听回环地址

> 编译通过（AGP 9.4.1 / Gradle 9.6 / Kotlin 2.4.20 / compileSdk 37.2 / minSdk 31），产物为 debug 签名，未在真机验证。

## 界面

首页是 COUI-Kit 的设置列表风格权限引导：

| 分组 | 条目 | 作用 |
| --- | --- | --- |
| 权限引导 | 通知权限 | 前台服务通知；Android 13+ 走运行时授权，之后跳系统设置 |
| 权限引导 | 悬浮窗权限 | 打开 `MANAGE_OVERLAY_PERMISSION`，用于后台实时读取 |
| 通道 | HTTP 服务 | 启动 / 停止 `127.0.0.1:8737` 服务 |
| 通道 | 访问令牌 | 点按复制令牌 |
| 剪贴板 | 最近快照 | 读取当前剪贴板到快照 |
| 剪贴板 | 写入剪贴板 | COUI 输入弹窗，写入系统剪贴板 |

## 关于「剪贴板权限」

Android **没有**面向普通 App 的 `READ_CLIPBOARD` / `WRITE_CLIPBOARD` 运行时权限：

- 读写的真正限制不是权限，而是 Android 10+ 的**前台限制**——只有持有焦点的 App（或默认输入法）才能读取剪贴板；
- 写入不受前台限制，后台也能写。

因此本项目：

| 权限 | 作用 |
| --- | --- |
| `INTERNET` | 绑定 127.0.0.1 监听（仅回环也需要） |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` | 让 HTTP 通道常驻 |
| `POST_NOTIFICATIONS` | 前台服务通知（Android 13+） |
| `SYSTEM_ALERT_WINDOW` | **可选**。授权后，后台可通过透明 Activity 抢一次焦点做实时读取 |
| `cn.hy.clipbridge.permission.READ_CLIP` | 自定义 normal 权限，第三方读取 Provider 用 |
| `cn.hy.clipbridge.permission.WRITE_CLIP` | 自定义 normal 权限，第三方写入 Provider 用 |

第三方 App 只需在自己的 `AndroidManifest.xml` 里声明，即可自动获得自定义权限：

```xml
<uses-permission android:name="cn.hy.clipbridge.permission.READ_CLIP" />
<uses-permission android:name="cn.hy.clipbridge.permission.WRITE_CLIP" />
```

> 注意：normal 权限会在安装时自动授予，所以它只是「显式声明」级别的门槛；HTTP 通道的令牌才是真正的访问控制。

## 构建

需要 JDK 25、Android SDK（compileSdk 37.2、build-tools 37.0.0）：

```bash
./gradlew :app:assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`（debug 证书签名，可直接安装；正式发布请换成自己的 keystore）。

> COUI-Kit 的要求：`minSdk 31`（Android 12+）、`compileSdk ≥ 37.1`、AGP ≥ 9.1.0。因此本项目最低支持 Android 12。

## 使用

1. 安装并打开「剪贴桥」；
2. 在「权限引导」里授予通知权限（Android 13+）；
3. 点「HTTP 服务」启动通道；
4. 需要后台实时读取时，再授予「悬浮窗权限」；
5. 「访问令牌」点按复制，脚本请求时携带。

### HTTP 通道

仅监听 `127.0.0.1:8737`，令牌可放在 `token` 查询参数、`X-Clip-Token` 头或 `Authorization: Bearer` 头。

| 请求 | 说明 |
| --- | --- |
| `GET /clip?token=…` | 读取最近快照，返回 JSON：`ok/text/timeText/source` |
| `GET /clip?raw=1&token=…` | 读取最近快照，直接返回纯文本 |
| `GET /clip?live=1&token=…` | 实时读取（拉起透明 Activity 抢焦点，需悬浮窗权限，最长等待约 2.5s） |
| `POST /clip?token=…` | 写入剪贴板，请求体为文本；`Content-Type: application/json` 时取 `{"text":"..."}` |
| `DELETE /clip?token=…` | 清空剪贴板 |
| `GET /health` | 健康检查，无需令牌 |

同一台手机上，Termux 等脚本直接访问：

```bash
TOKEN=在App里看到的令牌
curl "http://127.0.0.1:8737/clip?token=$TOKEN"
curl "http://127.0.0.1:8737/clip?raw=1&live=1&token=$TOKEN"
curl -X POST "http://127.0.0.1:8737/clip?token=$TOKEN" --data-binary @- <<'EOF'
要写入剪贴板的文本
EOF
```

电脑经 adb 转发：

```bash
adb forward tcp:8737 tcp:8737
curl "http://127.0.0.1:8737/clip?token=…"
```

### ContentProvider 通道

```bash
adb shell content query --uri content://cn.hy.clipbridge.clip/clipboard
```

> `adb shell` 不属于第三方 App、没有声明自定义权限，因此该命令会被权限拦截。shell / 脚本场景请使用上面的 HTTP 通道。

第三方 App 内（需声明 READ_CLIP / WRITE_CLIP）：

```java
// 读快照
Cursor c = getContentResolver().query(
        Uri.parse("content://cn.hy.clipbridge.clip/clipboard"),
        null, null, null, null);
// c 的列：_id, text, time, source

// 写剪贴板
ContentValues values = new ContentValues();
values.put("text", "hello");
getContentResolver().update(
        Uri.parse("content://cn.hy.clipbridge.clip/clipboard"), values, null, null);
```

## 为什么读取需要「快照」

Android 10+ 禁止后台应用读取剪贴板，前台服务也不行。所以：

- **快照**：App 在前台时（进入界面、剪贴板变化）自动记录最近内容；`GET /clip` 返回它；
- **实时读取**：`GET /clip?live=1` 会让服务拉起一个透明 Activity，短暂取得前台焦点后立即读取并退出。它需要悬浮窗权限（否则系统会拦截后台启动 Activity），期间屏幕可能闪一下；
- **写入**：随时可用，`POST /clip` 不受限制。

如果你的场景要求完全后台、无感地持续读取，Android 普通 App 做不到，需要输入法、无障碍方案之外的系统级权限（root / Shizuku / 厂商白名单）。

## 安全提示

- HTTP 只绑定 `127.0.0.1`，不对外网开放；但同机其他 App 也能访问本机端口，因此令牌必须保密；
- 令牌保存在应用私有 `SharedPreferences` 中，可在界面点按复制；
- 剪贴板快照只保存在内存，进程结束即丢失；
- Provider 的 `normal` 权限只能防止“完全不声明的 App”，不能阻止恶意应用主动声明。

## 目录

```
app/src/main/java/cn/hy/clipbridge/
  MainActivity.kt         COUI-Kit 权限引导界面（Compose）
  BridgeService.java      前台服务 + 极简 HTTP 服务器（127.0.0.1:8737）
  CaptureActivity.java    透明 Activity：抢一次焦点做实时读取
  ClipboardProvider.java  ContentProvider 通道
  ClipStore.java          进程内剪贴板快照
  BridgeSettings.java     端口与访问令牌
app/src/main/AndroidManifest.xml   权限、组件声明
```

## 许可

本项目自有代码仅供个人使用；界面组件 COUI-Kit 采用 MPL 2.0，参见其仓库 [NOTICE](https://github.com/ItosEO/COUI-Kit/blob/main/NOTICE)。
