# Device tree for Xiaomi Pad 6S Pro 12.4 (`sheng`)

小米平板 6S Pro 12.4 设备树，支持 PixelOS / LineageOS 产品入口。

## 硬件规格

| 项目 | 规格 |
| --- | --- |
| 设备代号 | `sheng` |
| 型号（国行） | `24018RPACC` |
| SoC | Qualcomm Snapdragon 8 Gen 2 |
| 内存 / 存储类型 | LPDDR5X / UFS 4.0 |
| 显示屏 | 12.4 英寸 LCD，3048 × 2032，3:2，最高 144 Hz |
| 屏幕亮度 | 700 nit（典型），900 nit（HBM） |
| 后置摄像头 | 50 MP 主摄 + 2 MP 景深 |
| 前置摄像头 | 32 MP |
| 电池 | 10000 mAh（典型） |
| 充电 | 120 W 小米澎湃秒充 |
| USB | USB Type-C，USB 3.2 Gen 1，最高 5 Gbps |
| 无线连接 | Wi-Fi 7，Bluetooth 5.3 |
| 指纹 | 支持指纹识别 |
| 传感器 | 加速度计、陀螺仪、光线、距离、电子罗盘、霍尔、频闪、色温 |
| 尺寸 | 278.70 × 191.58 × 6.26 mm |
| 重量 | 590 g |
| 出厂系统 | Xiaomi HyperOS，基于 Android 14 |

规格参考[小米官方参数](https://www.mi.com/global/product/xiaomi-pad-6s-pro-124/specs/)。
表中为硬件规格，不代表第三方 ROM 已实现全部原厂功能。

## 源码布局

设备树放在 `device/xiaomi/sheng`，厂商文件放在 `vendor/xiaomi/sheng`。
当前内核为 ACK 6.18.39-Android 17，源码项目放在 `kernel/xiaomi/sheng-build`；
`kernel/xiaomi/sheng` 链接到该项目的 `sources/k618/ws/common`。

| 目录 | 用途 |
| --- | --- |
| `configs` | 板级配置、分区属性（`properties`）和应用清单 |
| `interfaces` | 设备服务、HAL 和应用；传感器在 `sensors`，LHDC 在 `bluetooth`，音效应用在 `audio/ShengDolby` |
| `overlay` | Android 资源覆盖 |
| `prebuilts` | 设备专用预编译输入 |
| `recovery` | 恢复模式资源 |
| `rootdir` | init、挂载表与恢复脚本 |
| `sepolicy` | SELinux 策略 |
| `tools` | 构建、校验、测试脚本和 `patches` 补丁集 |
| `diagnostics` | 专项诊断及启动链源码检查 |
| `docs` | 功能说明、基线与历史报告 |

完整构建步骤见 [BUILD.md](BUILD.md)。
