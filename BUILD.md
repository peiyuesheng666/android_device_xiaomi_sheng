# 构建 Xiaomi Pad 6S Pro（sheng）

## 环境

先拉齐 Android 17 ROM 源码及其 Qualcomm CAF / SELinux 公共依赖，使用 Linux 或 WSL
原生文件系统。当前验收基线为 PixelOS seventeen；精确提交见 `tools/patches/rom-manifest.xml`。
安装 ROM 所需主机依赖及 Python 3.11+、Git LFS、rsync、ccache、make、gcc、flex、bison、
bc、cpio、kmod、jq、zstd、libssl-dev、libelf-dev、zlib1g-dev。

## 拉取设备源码

在 ROM 源码根目录执行：

```sh
git lfs install
git clone -b seventeen https://github.com/peiyuesheng666/android_device_xiaomi_sheng.git device/xiaomi/sheng
git clone -b seventeen https://github.com/peiyuesheng666/android_vendor_xiaomi_sheng.git vendor/xiaomi/sheng
git clone -b 6.18 https://github.com/peiyuesheng666/android_kernel_xiaomi_sheng.git kernel/xiaomi/sheng-build
git -C device/xiaomi/sheng lfs pull
git -C vendor/xiaomi/sheng lfs pull
git -C kernel/xiaomi/sheng-build lfs pull
git -C device/xiaomi/sheng submodule update --init interfaces/compat/viper/driver
```

`hardware/xiaomi` 是公共依赖，未随设备仓库重复携带。若 ROM 尚未同步它：

```sh
git clone -b lineage-24.0 https://github.com/LineageOS/android_hardware_xiaomi.git hardware/xiaomi
git -C hardware/xiaomi checkout c3de4412ad6317b820c8cef7c5e80b7cceb4acda
```

同时确保 `hardware/qcom-caf/common`、SM8550 CAF、`device/qcom/sepolicy_vndr`、
`vendor/qcom/opensource` 及 `tools/extract-utils` 等 ROM 公共依赖已同步。
不需要独立的 5.15 内核和旧模块仓库。

## 内核工具链

固定版本及下载仓库见内核项目 `provenance/toolchains.json`，主机构建步骤见
`docs/BUILD.zh-CN.md`。准备以下布局，elfutils 0.193 启用 zstd：

```text
/path/to/kernel-deps/
├── prebuilts/
│   ├── clang/host/linux-x86/clang-r584948c/
│   ├── rust-toolchain/linux-x86/1.91.1.p3/
│   ├── clang-tools/linux-x86/
│   ├── kernel-build-tools/linux_musl-x86/
│   └── build-tools/linux-x86/
└── elfutils-0.193/{include,lib}/
```

## PixelOS 完整构建

统一入口在私有挂载命名空间中暂存公共补丁，公共 checkout 保持原样。
不要执行旧 prepare_sheng_rom.py 的写入模式或手动给公共仓库打补丁。
使用有 mount/unshare 权限的 Linux 账户，内核源码入口、工具链和原厂输入须已就绪。

运行 tools/build_full.sh，第一参数为全新的绝对 OUT 目录。
追加 --preflight 时仅验证隔离补丁接入，不启动 Android 编译。
不带该参数时固定使用 custom_sheng-cp2a-userdebug，并构建 pixelos 完整目标。
SHENG_BUILD_JOBS 默认 4；每次选择独立且不存在的 OUT。
旧入口 tools/build_hardware.sh --full 在 custom_sheng 下转发到此统一入口，要求显式 OUT_DIR。

旧版 vendor 输入缺少私有蓝牙 ABI 时，设置 SHENG_STOCK_QTI_AUDIO_ABI 为已核验的 sheng OS3 原厂文件。
身份和完整构建依赖不符时停止，不跳过错误、不替换成其它设备实现。
完整入口包含已有 vendor 提取钩子、蓝牙协商/PCM/私有 ABI、桌面与 Settings、HDR v6、
AON、内置光标及 SCO 音量补丁；其它设备模块、overlay、配置、内核通过产品规则构建。
末尾对 SELinux、蓝牙 ABI 和网络产物执行检查；这些检查不替代实机验收。
诊断程序、未验收试验和已撤回的 GPU/zram 改动不因存在于仓库就自动打进包。

LineageOS 保留 `lineage_sheng-cp2a-userdebug` 产品入口，使用独立源码和输出目录。
公共补丁可能需要适配；当前 PixelOS 的整包/实机验收不能代替 LineageOS 验收。

完整 OTA 包及 boot、init_boot、vendor_boot、recovery 位于
`$OUT_DIR/target/product/sheng/`。内核及外置驱动由正常 ROM 构建规则编译。


## 2026-11-23 发布状态

2026-11-22 完整构建成功；随后按原构建图定向编译传感器 HAL 和配件应用，
重建 vendor、product、vbmeta_system、vbmeta，AVB 链校验通过并刷入实机。
用户已确认四方向旋转和键盘开关配色均正常。完整发布包由这套镜像生成。
不修改 persist 或传感器校准；原厂备份保持只读。
USB、Magisk、KernelSU 保留此前已验收版本，不重复测试。
保留原生 pstore，debug 保留启动 rawdump 日志；无自定义 pystore 节点或自动重启超时。
DP 采用最高可用刷新率优先、同刷新率选最大分辨率的已验收策略；
不宣称任意分辨率切换绿色画面的底层问题已根治。手写笔掌拒仍待优化。
公共仓库版本见 tools/patches/rom-manifest.xml；设备专属修复保留在设备树及内核树。


### 完整依赖图检查

使用 tools/build_full.sh NEW_ABSOLUTE_OUT --graph-only，在相同的隔离源码视图和产品目标下执行 m nothing，只解析完整构建图、不生成刷机镜像。OUT 必须是全新目录。图检查通过不代表模块编译、整包打包或设备回归通过。可用 SHENG_BUILD_JOBS 控制并发；低内存主机可配置 Go 自身的 GOMEMLIMIT。公共源码保持只读策略。

产品全编或依赖图入口会检查可用内存与空闲交换之和至少 16 GiB（非充足保证）。若旧任务占用 /dev/shm，入口明确拒绝，不自动清理未知文件或终止其他任务。此分支 Soong 子命令使用 env -i，不能把父 shell 的 GOMEMLIMIT 当作已经生效的硬性内存限制。OUT 仍要求传入全新绝对路径，入口在调用环境工具前转换为相对源码根的等价拼写，以适应该分支的 Starlark 路径解析。


### 外置 ext4 输出和续编

默认仍使用全新、隔离的本机输出目录。显式授权的外置盘输出必须先在 WSL 中挂载 ext4 镜像，并将本轮隔离 OUT 绑定到原绝对路径。禁止直接使用 NTFS 作为 OUT。

`SHENG_EXTERNAL_OUT_RECEIPT` 指向 root 所有、其他用户不可写的挂载身份 JSON，包含 `out`、`device`、`backing_image`、`image_device`、`image_inode`；预检会核对实际 ext4 挂载、loop 后端和镜像身份。该运行时凭证在重新挂载后需要重新核验生成。

`SHENG_BUILD_RESUME=1` 只允许复用带有匹配 `sheng-full-build-origin.json` 和原完整构建暂存凭证的同一产品输出；不会清空它。迁移应在构建停止后完成最终同步及内容/元数据核对，再切换挂载。构建期间不得拔出或弹出外置盘。
