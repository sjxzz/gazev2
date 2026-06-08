# GazeCapture v2 — 旧项目借鉴清单 (borrow_map.md)

> 旧项目位置：`E:\github\GazeCapture\GazeCapture\Gazecapture_app\`
> 三档：**A 必须借**（不借重踩坑）/ **B 可以借**（省力）/ **C 不要借**（坏债）
> 行号基于 2026-06-02 快照，可能漂移；改完一处后续行号按实际查找。

## 0. 借鉴原则

1. 借代码前**必读** `facts.md` 对应章节
2. 改包名 `com.example.gaze.calib` → `com.example.gazev2.<module>`
3. 中文注释**保留风格**（旧项目约定，新项目沿用）
4. **不**抄 fallback / 诊断模式残留代码（旧项目 P0 期临时分支）
5. 抄完每条在 §4 勾选清单对应项

---

## 1. A 档：必须借鉴

### A1. mean image 主路径（数学 + 参数 + 资产）

| 项 | 内容 |
|---|---|
| 旧文件 | `CalibrationInferenceEngine.kt` line 130-200 |
| 新位置 | `gazev2/.../inference/InferenceEngine.kt` |
| 抄什么 | 函数 `loadMeanImageOrNull` (line 139-158)、`bitmapToTensorWithMeanImage` 主路径分支 (line 180-199) |
| **不抄** | line 33-36 fallback per-channel mean、line 56-57 `applyAnalyzerRotation` flag、line 169-173 `diagNoMean = true` 诊断分支 |
| 资产 | `mean_face_224.bin / mean_left_224.bin / mean_right_224.bin`（已在 `E:\github\GazeCapture\models\`，复制到 `gazev2/app/src/main/assets/`） |
| 改动 | A1 严苛策略：加载失败 throw `MeanImageMissingException` 让上层报错，**不**回退 |
| 依据 | `facts.md §2`（per-pixel mean image 数学不可改） |

### A2. NaN/Inf 防护（编程纪律）

| 项 | 内容 |
|---|---|
| 旧证据 | `01_facts.md §5` + `analysis_out.txt` 全 NaN 现象 |
| 新位置 | 全项目所有 min/max 累积、reduction、JSON 序列化 |
| 抄什么 | 模式："写 max 前 `if (val.isFinite())` 短路；写 JSON 前 `isFinite() ? val : null`" |
| 依据 | `facts.md §5` |

### A3. ML Kit `LEFT_EYE` 语义验证（一次性实验）

| 项 | 内容 |
|---|---|
| 旧文件 | `pytorch/eval_generate_predictions.py`（参考脚本） |
| 新位置 | `gazev2_pytorch/test_eye_swap.py`（新建在 gazev2 旁） |
| 抄什么 | 评估脚本框架（数据加载 + L2 计算） |
| 改动 | 加 `--swap-eyes` flag，比较两次 L2 |
| 通过条件 | B1 阶段必须有结论：哪个方向是对的 |
| 依据 | `facts.md §3`（语义可能反，但旧项目从未验证） |

### A4. faceGrid 原始全帧基准（设计模式）

| 项 | 内容 |
|---|---|
| 旧错误 | `CalibrationInferenceEngine.kt:196-204` 用 `frameBmp.width/height`（已 rotate 过的）算 grid |
| 新做法 | 在 `InferenceEngine` 里**保留** `rawFrameW / rawFrameH`，单独传给 `computeFaceGrid()` |
| 依据 | `facts.md §4` |

---

## 2. B 档：可以借鉴

### B1. AssetUtils.kt（直接抄）

| 项 | 内容 |
|---|---|
| 旧文件 | `AssetUtils.kt`（35 行，全文件） |
| 新位置 | `gazev2/.../common/AssetUtils.kt` |
| 抄多少 | 全部 |
| 改动 | 改 package；其它原样 |
| 风险 | 无（功能单一，已在旧项目跑通） |

### B2. YuvToRgbConverter.kt（直接抄）

| 项 | 内容 |
|---|---|
| 旧文件 | `YuvToRgbConverter.kt`（135 行） |
| 新位置 | `gazev2/.../inference/YuvToRgbConverter.kt` |
| 抄多少 | 全部 |
| 改动 | 改 package |
| 注意 | 主路径走 YUV_420_888（`ImageAnalysis` 输出），JPEG 分支基本不触发但保留兜底 |

### B3. FaceDetectorHelper.kt（70%，关键改造）

| 项 | 内容 |
|---|---|
| 旧文件 | `FaceDetectorHelper.kt`（128 行） |
| 新位置 | `gazev2/.../inference/FaceDetectorHelper.kt` |
| 抄什么 | options Builder 配置 (line 23-37)、双级回退结构 (line 70-87)、统计计数器 (line 42-67) |
| **不抄** | `Tasks.await()` 阻塞调用（line 80） |
| 改动 | **B3 严苛策略**：改成 `suspend fun` 用 `kotlinx.coroutines.tasks.await`：`val faces = detector.process(input).await()` |
| 依赖 | `kotlinx-coroutines-play-services` |
| 影响 | InferenceEngine 整体变 suspend 链路，调用方在协程作用域里 |
| 依据 | 旧代码注释自承"生产应使用异步回调或协程" |

### B4. GazeOverlayView.kt（借结构，重写细节）

| 项 | 内容 |
|---|---|
| 旧文件 | `GazeOverlayView.kt`（126 行） |
| 新位置 | `gazev2/.../usage/GazeOverlayView.kt` |
| 抄什么 | 自定义 View 框架、归一化坐标输入 (line 80-102)、`postInvalidate` 触发刷新、Paint 配置 (line 18-55) |
| **不抄** | line 60-63 + 89-95 的 EMA 平滑（违反 spec.md 解耦原则） |
| 改动 | EMA 独立成 `usage/EMASmoothing.kt`，View 只接收已平滑的坐标 |
| 依据 | `spec.md §4.1` 实时显示链路（EMA 与 View 分离） |

### B5. CameraX 启动模板（借模板）

| 项 | 内容 |
|---|---|
| 旧文件 | `PositioningActivity.kt:55-70`（30 行模板代码） |
| 新位置 | `gazev2/.../calibration/PositioningActivity.kt` 和 `usage/TestActivity.kt` |
| 抄什么 | `ProcessCameraProvider.getInstance` → `Preview.Builder` → `bindToLifecycle` 模板 |
| 改动 | TestActivity 加 `ImageAnalysis` use case 同时跑（PositioningActivity 仅 Preview 即可） |
| `CameraSelector` | `DEFAULT_FRONT_CAMERA` 固定 |

### B6. Gradle 版本组合（借版本）

| 项 | 内容 |
|---|---|
| 旧文件 | `Gazecapture_app/app/build.gradle.kts` + `gradle/libs.versions.toml` |
| 新位置 | `gazev2/app/build.gradle.kts` + `gazev2/gradle/libs.versions.toml` |
| 抄什么 | 见 `facts.md §8` 表格列出的 7 个库版本号 |
| 改动 | 全部走 catalog（`libs.xxx`），不直接写版本号 |

---

## 3. C 档：不要借鉴

### C1. CalibrationActivity.kt（2498 行）

| 项 | 内容 |
|---|---|
| 旧文件 | `CalibrationActivity.kt` |
| 借鉴度 | **0** |
| 原因 | 文件超大、状态机多重嵌套、MinMax/Affine 双策略 + 8 种轴向穷举 + 健康度门控全揉一起；`spec.md §3` 重新设计 |

### C2. CalibrationMappingEngine.kt + CalibrationMathUtils.kt（411 + 141 行）

| 项 | 内容 |
|---|---|
| 旧文件 | 两文件 |
| 借鉴度 | **5%** |
| 抄什么 | 仅最小二乘 ~10 行（用于 Affine 备用，`facts.md` 不写但保留作离线分析对比） |
| 不抄 | 8 种轴向穷举、健康度校验、预测域门控、复杂状态机 |
| 替代 | KRR 50 行新写在 `calibration/KernelRidgeRegression.kt`；Affine 50 行新写在 `calibration/AffineFit.kt`（仅 LOO 对比用，**不**进 calibration.json） |

### C3. CalibrationInferenceEngine.kt 的特定区段

| 项 | 内容 |
|---|---|
| line 33-36 | fallback per-channel mean → A1 严苛策略禁用 |
| line 56-57 | `applyAnalyzerRotation = true` flag → 不要这种"半失效"开关 |
| line 169-173 | `diagNoMean = true` 诊断模式 → 主路径不留诊断分支 |
| 借鉴度 | **0**（仅指这几段；引擎其它部分见 A1） |

### C4. mean_rgb.txt

| 项 | 内容 |
|---|---|
| 旧文件 | `Gazecapture_app/app/src/main/assets/mean_rgb.txt` |
| 内容 | ImageNet 默认值（0.485 0.456 0.406 / 0.229 0.224 0.225） |
| 现状 | dead asset（旧项目从未读过它，01 §6 已确认） |
| 借鉴度 | **负值**（抄过来还要再核一遍） |
| 处理 | **不复制**到 gazev2 assets |

### C5. PositioningActivity.kt（71 行）

| 项 | 内容 |
|---|---|
| 旧文件 | `PositioningActivity.kt` |
| 借鉴度 | 整文件结构**抄**（B5 模板用），但功能层重写 |
| 原因 | 旧版只做"按按钮就跳转"，没做距离/居中判定。spec.md §3.1 加了 ML Kit 实时检测 + 距离判定 + 居中判定 |

---

## 4. 抄写勾选清单（B1-B5 阶段勾选）

实施过程中每抄一段勾一次，便于审计。

### A 档（必须）
- [ ] A1.1 加载 mean_*.bin（loadMeanImageOrNull 改严苛）
- [ ] A1.2 bitmapToTensorWithMeanImage 主路径
- [ ] A1.3 复制 3 个 .bin 到 gazev2 assets
- [ ] A2 全项目 isFinite 短路纪律
- [ ] A3 ML Kit LEFT_EYE 语义验证实验
- [ ] A4 faceGrid 用原始 frame 维度

### B 档（可借）
- [ ] B1 AssetUtils.kt
- [ ] B2 YuvToRgbConverter.kt
- [ ] B3 FaceDetectorHelper.kt（改 suspend）
- [ ] B4 GazeOverlayView.kt 框架（EMA 拆出）
- [ ] B5 CameraX 启动模板
- [ ] B6 Gradle 版本组合

### C 档（明确不抄）
- [x] C1-C5 全部不抄（实施时遇到诱惑要克制）

---

## 5. 借鉴时的硬规则

1. 抄完一段，本文 §4 勾对应项
2. 抄之前先**完整读旧文件相关上下文**（不要只看本文给的行号）
3. 行号漂移时按文本特征定位，不要硬套
4. 包名替换：`com.example.gaze.calib` → `com.example.gazev2.<module>`
5. 任何"我以为"→ grep / ls 验证
6. 抄完编译过、装机跑过再提下一段

## 6. 与旧 docs 的对应关系

| 旧 doc 位置 | 本文对应章节 |
|---|---|
| 旧 `01_facts.md §1-7` | facts.md §2-7（不在本文） |
| 旧 `01_facts.md §8`（CalibrationActivity 变量速查） | C1 直接弃用 |
| 旧 `02_fix_plan.md` P3-P6 | 全部弃用（决策对话已废止） |
| 旧 `06_calibration_strategies.md` | facts.md §1（仅 KRR 章） |
| 旧 `09_calibration_research.md` | facts.md §1.5（论文实测参考） |
| 旧 `11_new_app_spec.md` | spec.md（重写不复制） |
| 旧 `12_mci_tool_roadmap.md` | roadmap.md（去掉旧系统部分） |

