# sheng 32 位应用兼容配置

产品使用 ARM64 主架构和 ARMv8-A ARM 次架构，由 64 位主 zygote 与 32 位次 zygote 运行相应应用。内核必须启用 `CONFIG_COMPAT`。产品不能继续继承 `core_64_bit_only.mk`。

SM8550 只有部分 CPU 核心支持 AArch32 EL0。6.18 板级内核命令行须保留 `allow_mismatched_32bit_el0`，使内核为 32 位进程选择可执行的 CPU 子集；单独启用 `CONFIG_COMPAT` 不能代替该启动参数。验收时核对最终启动镜像参数及系统启动后的 `/sys/devices/system/cpu/aarch32_el0`。

## Adreno 硬件图形支持

`interfaces/compat/adreno32/product.mk` 安装 ARM32 EGL、OpenGL ES、Vulkan、OpenCL 及运行时加载的私有支持库。模块采用 `sheng_adreno32_` 名称，安装文件保留原名和原厂字节。64 位组件继续使用现有 provider。

```make
$(call inherit-product, device/xiaomi/sheng/interfaces/compat/adreno32/product.mk)
```

32 位 gralloc 客户端复用 `vendor/xiaomi/sheng` 的 `libgralloc.qti`、`libgrallocutils`。QTI mapper HIDL 和 mapper 实现复用现有源码模块；不另外安装同名原厂 mapper 文件。所有新增预编译模块启用 ELF 检查，不能使用 `check_elf_files: false` 或 `allow_undefined_symbols` 绕过依赖验证。

`manifest.json` 固定原厂版本、来源绝对路径、SHA-256、ELF 类别和直接依赖。工具只复制匹配的文件，不修补 ELF。

```sh
python3 device/xiaomi/sheng/interfaces/compat/adreno32/extract.py --verify
python3 device/xiaomi/sheng/interfaces/compat/adreno32/extract.py --source-root /path/to/extracted/stock/root
```

源目录也可直接指向含 `lib/` 的 vendor 根目录。`--vendor-image` 可额外校验原厂 vendor 镜像。输出文件已存在但内容不符时，工具失败并保留文件。

原厂 `libkernelmanager.so` 还包含可选后端名 `libkcl-directml.so`、`libkcl-vulkanml.so`；本版本原厂 vendor 不提供这两个文件。随包保留原厂实际提供的 `libkcl.so`，不添加虚假后端。

## 验收

使用隔离且干净的 `OUT_DIR` 和 `custom_sheng-cp2a-userdebug` 完整目标生成构建图，确认 32 位 ART、bionic、EGL、mapper 与厂商依赖均有 ARM variant。核对最终 `ro.zygote=zygote64_32`、`ro.product.cpu.abilist32` 含 `armeabi-v7a,armeabi`，并检查镜像内 ARM32 linker、app_process32 和图形库。

静态检查通过后，仍需在该系统启动后使用仅含 `armeabi-v7a` 的应用验证安装、JNI、界面渲染、OpenGL ES、Vulkan 与音视频。静态产物不能代替实机运行验收。
