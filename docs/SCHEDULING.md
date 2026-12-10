# sheng 显示线程调度

设备的 `/vendor/etc/task_profiles.json` 只覆盖 `SFMainPolicy` 与
`SFRenderEnginePolicy`，将 SurfaceFlinger 主线程和 RenderEngine 线程放到
`cpuset/foreground`。HWC 服务使用 `ProcessCapacityHigh HighPerformance`，
分别选择 foreground cpuset 和 foreground CPU cgroup。

libprocessgroup 依次读取 system、首发 API 对应配置、vendor、system_ext。
同名 profile 覆盖原有 action 内容；未声明的 profiles 保留公共定义。
因此设备配置无需复制公共 task_profiles.json。若移植 ROM 在 system_ext
再次覆盖这两个名称，需要在该 ROM 核对最终合并结果。

普通后台与 system-background 的 CPU 范围仍按原厂初始化配置保留。
本配置不设置固定频率，不更改传感器校准、persist 或相机方向。

在 ROM 根执行静态检查：

```sh
python3 device/xiaomi/sheng/tools/verify_sheng_scheduler_profiles.py --rom .
python3 device/xiaomi/sheng/tools/verify_sheng_scheduler_profiles.py --rom .   --product "$OUT_DIR/target/product/sheng"
```

产物检查会验证 vendor 安装件和源码一致、没有同名 system_ext 覆盖。
静态通过不代表运行时已生效。启动新系统后，检查 SurfaceFlinger 主线程、
RenderEngine 线程及 HWC 的 `/proc/<pid>/task/<tid>/cpuset` 与
`/proc/<pid>/task/<tid>/cgroup`；显示主线程、RenderEngine 和 HWC 应在
foreground cpuset，HWC 的 cpu controller 应在 foreground。还需用帧时间与
功耗记录评价效果，不能仅用频率升高或 PR 作者的声明判定性能改善。
