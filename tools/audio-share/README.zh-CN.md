# 小米平板 6S Pro 音质音效集成包 · 试听版 1

适用于 Xiaomi Pad 6S Pro 12.4（sheng）的 PixelOS Android 17 R2，产品名 custom_sheng。包内是音效运行文件、设置界面和相应的构建元数据，适合将音效集成到同一底包的 ROM 维护者。本 ZIP 不能在 Recovery 中刷入，也不能作为 Magisk 模块安装。日常刷机用户请使用经过验证的独立安装版。

| 项目 | 本版内容 |
| --- | --- |
| 杜比全景声 | 沿用 R2 自带 Dolby 引擎和本机标定，在统一设置中选择。 |
| 小米音效 | 包含 MiSound 库和系统设置入口。 |
| OPPO OReality | 包含平板外放插件、原厂算法库和五档扬声器音乐参数。 |
| Huawei Histen | 包含原厂扬声器音乐核心、适配库和系统混音插件。已在 sheng 上实际听到效果，持续回放稳定性仍在复测。 |
| 哈曼卡顿、Bose、OPPO 独立空间音频 | 尚在适配。这三项不计入本版可用音效。 |

## 集成

1. 准备原始 R2 的 `custom_sheng-target_files.zip`，其 SHA-256 为 `fd317a228441a44abc0bb434c4ffc01a5694717cd552859d73a1e9494c788826`。保留这份原件供恢复。
2. 从本包解出 `prepare.py`，使用 Python 3 执行下方命令。脚本校验父包与每个音效文件，将修改写入新目录，原始 R2 文件保持完整。

   ```sh
   python3 prepare.py sheng-audio-r2-preview1.zip custom_sheng-target_files.zip audio-overlay
   ```

3. 在 R2 target-files 的独立工作副本中覆盖 `audio-overlay` 的 `PRODUCT`、`VENDOR`、`ODM`、`META` 目录。按 `omit-from-parent.txt` 从副本排除旧 APK 的预编译文件和过期分区镜像。该清单仅供维护者操作工作副本，不能在设备上执行。
4. 用与 R2 匹配的 Android 17 releasetools、文件上下文、分区尺寸和签名密钥重建更改的分区与两级 vbmeta，验证 AVB 和 VINTF，再生成并验证签名 OTA。设备策略和分区布局沿用原父包。本预览仅验证到目标文件覆盖层，尚未验证从此包重建出的 OTA。
5. 安装已验证的 ROM 后，在「设置 → 提示音和振动 → 音质音效」中选择引擎，使用内置扬声器播放。恢复构建时，从保留的原始 R2 重新开始。已刷入设备请使用该 ROM 的配套恢复流程。

`manifest.json` 列出基线和目标文件 SHA-256。原厂算法和商标归各自权利人。本包只涉及音频，没有设备数据、个人播放记录或签名私钥。
