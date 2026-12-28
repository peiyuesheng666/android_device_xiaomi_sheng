# sheng LHDCv5

`build.sh /absolute/path/to/new/out full` 在私有挂载命名空间内构建 `custom_sheng-cp2a-userdebug`。`modules` 模式构建 `com.android.bt`、`ShengDolby` 和 `vendorimage`。在 Linux 上使用具有挂载权限的账户，从具备完整 Android 构建依赖的源码树运行。为每次构建指定一个不存在的输出目录。

`pixelos-bt.patch` 对应 PixelOS Bluetooth 提交 `af925d08ea46426e27b1dc6f8d15e7a7f1b2f7ae`。构建入口只在隔离视图应用补丁并生成 QTI NDK 源码；三种主 A2DP 输出的 LHDC 格式由设备音频策略声明。发布时将蓝牙模块、设备音频策略和耳机音效应用配套使用。

`aidl/vendor/qti/hardware/bluetooth/audio` 保留 Qualcomm 声明和原始包名，取自 Onyx 接口参考补丁所在提交 `8f3e8423fe0ab3d4da4d649a7f7ae9574661c4f1`。接口补丁 SHA-256 为 `21a563e20c23986b9e4a739a06d182e7566e9579c54f1224fc3f8b0e31694064`。`os3-lhdc-capability.parcel` 是 sheng OS3.0.303.0 音频库序列化的厂商能力。`test-provider.sh EXISTING_SHENG_OUT os3-lhdc-capability.parcel` 使用本产品构建的工具、ARM64 运行库及 QEMU 验证该 Parcel 与协商测试向量。

V5 立体声按协商结果处理，不按耳机名称匹配。自适应码率与对端上下限独立解析；固定档仅映射原厂有相同码率的 256、400、500、900 kbps，且须在对端范围内。320 和 1000 kbps 固定档不冒充其他档位。最终仍需通过实际 QTI 能力检查。本机非 V2 控制器通过 QTI 多媒体启停命令传递协商 IE，输入不受支持时由蓝牙栈决定软件路径。哈曼应用按活动耳机地址和主 HAL 的 A2DP 输出路由选择音乐场景。

sheng OS3.0.303.0.WNXCNXM 的 `vendor/lib64/vendor.qti.hardware.bluetooth.audio-V1-ndk.so` 原件 SHA-256 为 `cb763c8d709d4d885916a158e2b18cac3e63776604757daa95c5e8b0f4901bdf`。提取清单为四个厂商调用方分配机型专属库名。

`build.sh` 在私有挂载视图中给 sheng 的 QTI AIDL provider 添加 `libsheng_bt_pcm` 依赖。仅重定向软件 PCM 能力查询和参数校验。192 kHz 双声道沿用 96 kHz 的位深约束，校验副本不改变实际会话采样率。其余软件配置由原库校验，硬件卸载入口保持原样。

单独增量构建使用 `pcm/stage.sh REFERENCE_OUT NEW_DIRECTORY PROVIDER_SO`。输入为同版 sheng 已构建的 OUT 和已经完成 QTI 私有 ABI 处理的 provider。将输出的 `libsheng_bt_pcm.so` 放到 `vendor/lib64`，配套 provider 放到 `vendor/lib64/hw`，同步目标文件的 vendor 文件权限清单后重建 vendor 和 AVB。

旧版 vendor 提取目录如果尚无 libsheng_qti_btaudio_v1.so，构建前设置 SHENG_STOCK_QTI_AUDIO_ABI，指向上文 SHA-256 对应的 sheng OS3 原厂 ABI 文件。构建入口只在私有 vendor overlay 中恢复四个调用方的依赖和独立库声明，然后执行 ELF 审计；不修改底层 vendor checkout。已包含完整私有 ABI 的新提取目录不需要额外输入。缺少输入或身份错误直接停止，不使用平台同名库替代。此检查不代表耳机播放验收通过。
