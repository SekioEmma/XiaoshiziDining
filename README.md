# 小石子食堂

独立安卓应用与后端。浏览校区、餐厅、楼层和窗口，注册后可提交窗口评分和点评。仓库中的 210 个窗口是联调演示数据，真实目录将根据后勤提供的台账导入。

- `xiaoshizi-app/` 是 Android 客户端。页面复用小石子的窗口浏览、详情、点评和账号界面。
- `xiaoshizi-backend/` 是食堂点评 API，支持社区账号和可配置的 UPC CAS 登录。服务端默认使用本机 H2。
- `core/`、`feature/foodreview/` 是独立客户端所需的共享模块。

## Android 手机联调

电脑需安装 JDK 21、Android SDK 36 和 Platform-Tools。通过 ANDROID_HOME 指定 SDK，或将 sdk.dir 写入 xiaoshizi-app/local.properties。先启动后端，再用 USB 连接 Android 12 或更新版本的手机，在手机上开启 USB 调试并允许这台电脑。

```powershell
# 终端一，从仓库根目录启动后端
.\xiaoshizi-backend\gradlew.bat -p xiaoshizi-backend bootRun
```

```powershell
# 终端二，使用手机的设备序列号
adb devices
adb -s <手机序列号> reverse tcp:8081 tcp:8081
.\gradlew.bat -p xiaoshizi-app assembleDebug '-PxiaoshiziBackendBaseUrl=http://127.0.0.1:8081' -PxiaoshiziShrinkDebug=true
```

安装 `xiaoshizi-app/build/outputs/apk/debug/XiaoshiziDining-debug.apk`。电脑后端保持运行即可用社区账号注册和评分。USB 断开后重新连接时，检查端口转发。Android 模拟器通常可直接使用默认地址 `http://10.0.2.2:8081`。

[后勤 CSV 模板、dry-run 与导入命令](xiaoshizi-backend/README.md#后勤目录导入)

[后端设计、接口与 CAS 配置](xiaoshizi-backend/README.md)

## 源码来源

基于 [Infinitemoonx/UPCPocketx 的小石子实现](https://github.com/Infinitemoonx/UPCPocketx/commit/e0c4a35684f035be829832ef14d65882a56e05f8)，其上游为 [UPC Pocket](https://github.com/dlam12138/UPCPocket)。保留复用源码中的版权声明，仓库采用 [GNU AGPL v3](LICENSE)。
