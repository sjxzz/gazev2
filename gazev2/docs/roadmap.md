# GazeCapture v2 — 实施路线图 (roadmap.md)

> 本文是**实施节奏**。每阶段一项，**做完停下让用户审，不连推**（继承旧项目硬规则）。
> 功能定义见 `spec.md`，技术事实见 `facts.md`，借鉴清单见 `borrow_map.md`。

---

## 0. 目标与约束

| 项 | 内容 |
|---|---|
| 阶段 1 总目标 | 完成 `spec.md` 描述的全部功能（校准 + 测试 + 录制 + 捕捉 + 导出） |
| 时间预算 | 5-7 个工作日（B1-B5 共 5 个 sub-phase + 验收 1.C） |
| 不重训模型 | 直接用 `model.pt` |
| 不动旧项目 | `Gazecapture_app/` 只读，可抄不可改 |
| 单 P 项 | 一项做完编译过、装机跑过、用户审 → 才推下一项 |

---

## 1. B1 — 项目骨架（约 1 天）

### 1.1 任务

| # | 任务 | 来源 |
|---|---|---|
| 1.1 | 加 Gradle 依赖（CameraX 1.4.0 / PyTorch Mobile 1.13.0 / ML Kit face-detection 16.1.7 / kotlinx-coroutines-android / coroutines-play-services）走 catalog | facts.md §8 |
| 1.2 | Manifest 权限：CAMERA + camera.front feature；所有 Activity `screenOrientation="portrait"` | spec.md §1 |
| 1.3 | 5 个空模块骨架：`calibration/ inference/ usage/ common/`（package 化空 class + TODO） | spec.md §11 |
| 1.4 | assets 复制：从 `E:\github\GazeCapture\models\` 复制 4 个文件到 `gazev2/app/src/main/assets/` | spec.md §0 |
| 1.5 | MainActivity 最小实现：加载 model.pt + 启动前置摄像头 + tvStats 显示 (px, py) cm 数字 | borrow_map.md A1 + B5 |
| ~~1.6~~ | ~~A3 ML Kit LEFT_EYE 验证实验~~ → **改为 B4 后做**（见 §4.4 延后任务） | facts.md §3 |

### 1.2 通过门槛

- [ ] `./gradlew :app:assembleDebug` 编译过
- [ ] APK 内 `model.pt` 大小 25223144、3 个 `mean_*.bin` 各 602112（unzip -p 校验）
- [ ] adb install 后启动不闪退
- [ ] 盯相机 5 秒，tvStats 上 px/py 数字在变化（不是常数 / 不是 NaN）
- [ ] logcat 看到 "meanImage LOADED 224×224×3" 主路径生效
- [x] ~~A3 实验~~ → 移到 B4 后做（条件不具备，无 metadata.mat）

### 1.3 用户审一次再推 B2

---

## 2. B2 — Python KRR 单元测试（约 1 天）

### 2.1 任务

| # | 任务 |
|---|---|
| 2.1 | 在 `gazev2_pytorch/test_krr.py` 用 9 点合成数据（gt 已知，pred 加噪声）实现 KRR |
| 2.2 | γ = 1/median(pairwise²)、λ = 0.01·trace(K)/9（按 facts.md §1.2） |
| 2.3 | 拟合 + LOO 残差 + mean/max 计算 |
| 2.4 | 与 `sklearn.kernel_ridge.KernelRidge` 对比（核参数手动对齐） |

### 2.2 通过门槛

- [ ] 与 sklearn `KernelRidge(kernel="rbf")` α 系数差异 < 1e-6
- [ ] 与 sklearn 训练点预测差异 < 1e-6
- [ ] LOO 残差**作为参考量打印**（不作通过门槛 —— 3×3 网格角点外推必然大，约 100-500 px，受数据分布影响）
- [ ] 50 行 Python 内（含注释）

**注**：之前版本曾要求"LOO mean < 0.05"，那是**错的阈值**——LOO 是外推/内插能力测试，对均匀 3×3 网格 + 真实噪声必然有大值。真实校准的"残差小不小"靠运行时 `calibration.json` 评估，不靠 B2 合成数据。

### 2.3 用户审一次再推 B3

---

## 3. B3 — Kotlin KRR 实现（约 1 天）

### 3.1 任务

| # | 任务 |
|---|---|
| 3.1 | 在 `gazev2/.../calibration/KernelRidgeRegression.kt` 实现训练 + 推理 + LOO |
| 3.2 | 矩阵求逆：用 `org.jetbrains.kotlinx:multik` 或自己写 Gauss-Jordan（9×9 不大） |
| 3.3 | NaN/Inf 检查（facts.md §5） |
| 3.4 | 写一个 instrumentation test（设备上跑），用 B2 同一组合成数据 |

### 3.2 通过门槛

- [ ] Kotlin 实现与 B2 Python 同输入下输出差异 < 1e-6
- [ ] LOO mean/max 与 Python 一致
- [ ] 数值异常（人造病态矩阵）能正确 throw `KrrFitException`
- [ ] 文件 < 120 行（不含 test）—— 之前 80 行太紧，AI 会压到一行多语句反而难读

### 3.3 用户审一次再推 B4

---

## 4. B4 — 校准 UI + JSON 持久化（约 2 天）

### 4.1 任务

| # | 任务 | 引用 |
|---|---|---|
| 4.1 | PositioningActivity 实现（前置预览 + ML Kit 检测 + 距离/居中判定） | spec.md §3.1 |
| 4.2 | CalibrationActivity 实现（9 点 UI + 手动【捕捉】+【下一点】+ 8 帧采集 + median 聚合） | spec.md §3.2 |
| 4.3 | 校准验证页（残差颜色 + 4 角主观验证 + gaze overlay） | spec.md §3.3 |
| 4.4 | `CalibrationStorage.kt` 写 calibration.json（完整 schema 见 spec.md §6.1） | spec.md §6.1 |
| 4.5 | KRR 失败处理（弹窗 + 严苛策略） | spec.md §3.4 |
| 4.6 | MainActivity 启动时读 calibration.json 决定按钮状态 | spec.md §2.3 |

### 4.2 通过门槛

- [ ] 完成 9 点采集 → 自动跳验证页
- [ ] 验证页显示 LOO max/mean（% + cm）和颜色
- [ ] 点【保存】 → calibration.json 写入 internal storage
- [ ] adb pull 出 JSON，手动检查所有字段
- [ ] 重启 App → 主页校准按钮显示状态文字
- [ ] 重新校准 → 旧 JSON 被删，新 JSON 写入（adb 验证）
- [ ] KRR 数值异常用户能看到弹窗

### 4.3 用户审一次再推 B5

### 4.4 B4 后延后任务（A3 降级方案）

| # | 任务 |
|---|---|
| A3' | 在 InferenceEngine 加 debug flag `swapEyes`（默认 false） |
| A3'' | 用同被试同光线，分别 swap=false / true 各跑一次 9 点校准 |
| A3''' | 比较两次 LOO max%；哪个小用哪个，结论写进 facts.md §3 顶部 |

**为什么不在 Python 做**：旧项目调研已确认无 metadata.mat，Python 静态对比是死路。

**通过门槛**：facts.md §3 顶部有一句结论："ML Kit LEFT_EYE 实测 = subject's <左/右> eye, 与训练端 <一致/不一致>，因此安卓端 <直接用 / 调换 L↔R>"。

---

## 5. B5 — 测试页 + EMA + 录制 + 捕捉 9 点（约 2 天）

### 5.1 任务

| # | 任务 | 引用 |
|---|---|---|
| 5.1 | TestActivity 实现（实时推理 + KRR 映射 + EMA + GazeOverlayView） | spec.md §4.1 |
| 5.2 | EMASmoothing.kt（α=0.3，可关用于 raw 数据分析） | spec.md §4.1 |
| 5.3 | RecordingWriter.kt（开始/停止 + CSV 写入 + clean 函数） | spec.md §4.2 + §6.2 |
| 5.4 | 捕捉 9 点子流程（自动推进 + 5 秒精度提示） | spec.md §4.3 |
| 5.5 | 导出按钮（建子目录 + 复制 + Toast） | spec.md §5 |
| 5.6 | 主页【导出数据】按钮状态（计数 internal/files/*.csv） | spec.md §2.2 |

### 5.2 通过门槛

- [ ] 测试页 gaze overlay 流畅跟随（FPS ≥ 25）
- [ ] 【开始录制】写 CSV，【停止录制】关闭文件，可多次录制
- [ ] 5 分钟连续录制不内存泄漏（adb shell `dumpsys meminfo` 监测）
- [ ] 录制 1 分钟 ~1800 行 CSV，无错位
- [ ] 【捕捉 9 点】完成后弹精度提示 5 秒
- [ ] capture_*.csv 包含 target_x/y 字段
- [ ] 【导出数据】建对子目录，calibration_snapshot.json 同步导出
- [ ] internal storage 不被清

### 5.3 用户审一次再推 1.C

---

## 6. 1.C — 验收测试（约 1.5 天）

### 6.1 验收清单（spec.md §10）

| 项 | 标准 |
|---|---|
| 启动 → 校准 → 测试 → 导出 | 不闪退、不卡死 |
| 9 点校准能完成 | 残差能算出 |
| 实时预测持续 ≥ 5 分钟 | 不内存泄漏 |
| EMA 后视觉稳定 | 主观可读 |
| CSV 导出 | adb pull 完整无错位 |
| 同被试 2 次校准 | 残差差异 < 50%（重测一致性） |
| 捕捉 9 点 | 与校准 LOO 数量级一致 |

### 6.2 对照旧系统 E1

按 `analysis/accuracy_diagnosis.md` 的方法对照旧系统采的 E1 baseline：

- 同人同设备同光线
- 旧系统 + 新 App 各采 1 轮 9 点校准 + 1 次捕捉 9 点
- 比较 max% / mean% 残差

### 6.3 输出

- `experiments/B5_acceptance/` 含全套录制 + 校准 + 捕捉数据
- `gazev2/docs/STAGE1_DELIVERY.md`（验收报告，最终交付时写）

---

## 7. 阶段 1.5 延后扩展（B5 之后启动，spec.md §8）

仅占位，**不在 B1-B5 范围**：

- [ ] 主页加【查看历史录制】按钮
- [ ] PlaybackActivity 实现轨迹回放（按 timestamp 顺序画 gaze）
- [ ] 速度控制 + 进度条 + 拖尾轨迹

启动条件：B5 + 1.C 全部通过 + 用户确认。

---

## 8. 阶段 2 边界（明确不做的事）

阶段 1 不实现下列功能（spec.md §9）：

- ❌ 任务模板系统（task_id 等字段已留空铺路）
- ❌ 刺激物渲染（图片/视频按顺序播放）
- ❌ 离线轨迹分析工具（仅做回放，不做模式识别）
- ❌ 多用户/被试 ID 系统
- ❌ 横屏（强制竖屏）
- ❌ 网络上传

---

## 9. 阶段铺路约束（阶段 1 必须满足才算对阶段 2 铺好路）

| # | 约束 | 落实位置 |
|---|---|---|
| 1 | CSV schema 含 task_id / stimulus_id / task_phase（留空） | spec.md §6.2-6.3 |
| 2 | 时间戳 ms 精度（nanoTime） | facts.md §10 |
| 3 | InferenceEngine 与 UI 解耦（阶段 2 加任务页时不动引擎） | spec.md §11 + borrow_map B4 |
| 4 | EMA 可关（阶段 2 分析可能要 raw 数据） | spec.md §4.1 |
| 5 | CalibrationStorage 可扩展（阶段 2 可能加被试 ID） | spec.md §6.1 version 字段 |

---

## 10. 风险与备选

| 风险 | 概率 | 影响 | 应对 |
|---|---|---|---|
| KRR 残差 ≈ Affine | 中 | 中 | 严苛策略不退化，仍用 KRR；EMA 是用户主观稳定的核心 |
| Kotlin KRR 数值精度 | 低 | 中 | B2/B3 严格做对齐 unit test |
| EMA α=0.3 不合适 | 中 | 低 | 设置页可调 |
| 老人不会按按钮 | 中 | 中 | 加大字号；研究员陪同操作 |
| ML Kit `LEFT_EYE` 反了 | 中 | 高 | A3 实验前置必做 |
| .bin 大小不对（gradle clean 没生效） | 低 | 高 | facts.md §7 启动校验 |
| 时间不够阶段 2 | 高 | 高 | 阶段 1 必须铺路（§9 必做） |

---

## 11. 时间预算

| Phase | 工作日 |
|---|---|
| B1 项目骨架 | 1 |
| B2 Python KRR | 1 |
| B3 Kotlin KRR | 1 |
| B4 校准 UI + JSON | 2 |
| B5 测试页 + EMA + 录制 + 捕捉 + 导出 | 2 |
| 1.C 验收 | 1.5 |
| 合计 | **8.5 天** |

约 1.5-2 周（含周末）。Copilot 加速能压到 1 周。
