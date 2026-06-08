# GazeCapture v2 — 技术事实库 (facts.md)

> 本文是**不可凭印象修改**的硬事实。任何"我以为"必须 grep / ls 验证后再写。
> 如发现某条与代码冲突，**停下**在 chat 列出冲突，由用户裁定，**不要**自己改本文件。
>
> 本文不依赖旧项目 `docs_for_copilot/`——已经把仍然成立的事实抄过来锁死，行号引用全部基于 gazev2 自己的代码（B1 起重新建立）。

---

## 1. KRR 校准（核心，不可改）

**来源**：iTracker 论文 (Krafka et al., CVPR 2016) Table 5 + Google Nature Communications 2020 (Park et al.) + 项目调研 (`E:\github\GazeCapture\决策对话.md` 行 162-198)。

### 1.1 数学定义

```
输入：模型输出 (px_cm, py_cm)，2 维（厘米，相机坐标系）
输出：屏幕坐标 (screen_x_px, screen_y_px)，2 维（像素）
拟合：x、y 两套独立 KRR（共 18 个 alpha 参数）

核函数 RBF：
  K[i,j] = exp(-γ · ((pxᵢ-pxⱼ)² + (pyᵢ-pyⱼ)²))

训练（9 点校准）：
  K 是 9×9 矩阵
  αx = (K + λI)⁻¹ · gt_screen_x_vec    # 9×1 列向量
  αy = (K + λI)⁻¹ · gt_screen_y_vec    # 9×1 列向量

推理：
  for i in 1..9:
    k_new[i] = exp(-γ · ((pxᵢ-px_new)² + (pyᵢ-py_new)²))
  screen_x_new = Σᵢ αx[i] · k_new[i]
  screen_y_new = Σᵢ αy[i] · k_new[i]
```

### 1.2 超参（路 A：启发式）

```
γ = 1 / median(pairwise distance²)
  pairwise distance² = (pxᵢ-pxⱼ)² + (pyᵢ-pyⱼ)² for all i<j
  共 C(9, 2) = 36 个距离值，取中位数

λ = 0.01 · trace(K) / 9
  trace(K) = 9（因为 K 对角线全是 exp(0) = 1）
  所以 λ = 0.01 · 9 / 9 = 0.01（实际会随 K 缩放，这里给的是简化形式）
```

**γ 和 λ 必须落盘到 `calibration.json.krr_params`**，用于离线复算 / 调参。

### 1.3 LOO 残差计算

```
for i in 0..8:
  K_-i = 8×8 矩阵（去掉第 i 行第 i 列）
  αx_-i = (K_-i + λI)⁻¹ · gt_screen_x_vec_-i
  αy_-i 同
  pred_x_i = Σⱼ≠i αx_-i[j] · K(pxⱼ, pyⱼ, pxᵢ, pyᵢ)
  pred_y_i 同
  error_i = sqrt((pred_x_i - gt_x_i)² + (pred_y_i - gt_y_i)²)   # 像素

mean_error_px = mean(error_0..error_8)
max_error_px = max(error_0..error_8)
diagonal_px = sqrt(screen_w² + screen_h²)
mean_pct = mean_error_px / diagonal_px × 100
max_pct = max_error_px / diagonal_px × 100

# 物理 cm（用屏幕对角线 cm 反推）
mean_cm = mean_pct / 100 × screen_diagonal_cm
max_cm 同

阈值（X 方案，4-δ 放宽版）。cm 假定屏幕对角线 17.0 cm（6.7 寸测试机）：

| max% | cm（17cm 对角线）| °（30cm 视距）| 验证页颜色 | 行为 |
|---|---|---|---|---|
| < 12% | < 2.0 cm | < 3.9° | 绿 OK | 正常保存 |
| 12-25% | 2.0-4.3 cm | 3.9-8.2° | 黄 MARGINAL | 正常保存 |
| 25-50% | 4.3-8.5 cm | 8.2-16.3° | 红 POOR | 警示，不弹窗 |
| > 50% | > 8.5 cm | > 16.3° | 红 VERY_POOR | 弹窗确认 |
| NaN/Inf | — | — | — | 弹窗"数值异常"，不允许保存 |

注：Android 跨域 + 9 点不微调下，LOO 4.3-8.5 cm（8.2-16.3° / 25-50%）是预期范围，> 8.5 cm（> 16.3° / > 50%）是真异常。换设备需按该设备对角线重算 cm。
```

### 1.4 失败判据

| 条件 | 处理 |
|---|---|
| KRR.fit 抛 NaN/Inf 异常 | AlertDialog "数值异常，校准失败" → 不写 JSON → 只能重做 |
| LOO max_pct > 50% | AlertDialog "残差过大 (XX%)，是否仍保存？" → 【保存】写 VERY_POOR / 【重做】 |
| LOO max_pct 25-50% | 验证页红色警示，**不弹窗**，可正常保存，validation_status="POOR" |
| 强制保留（max > 50%） | JSON 写入，validation_status="VERY_POOR" |

**铁律**：JSON 里 `method` 永远是 `"krr"`，不允许 `"affine_fallback"`。

### 1.5 论文实测参考（不是承诺，是参考线）

| 校准方式 | 论文报告残差（手机端） |
|---|---|
| 0 点（无校准） | 1.71 cm |
| 9 点 SVR | **1.41 cm** |
| 13 点 SVR | 1.34 cm |

我们用 KRR（数学等价于 SVR 的 ε=0 简化），9 点。**预期残差 1.3-1.5 cm**。

不用 13 点的理由：边际收益只 0.07 cm，多 4 个点对老人耐心代价高。

不用 fc1+SVR 的理由：工程复杂度高（需改 TorchScript 导出脚本），留作阶段 2 备选。

---

## 2. iTracker 模型预处理（不可改）

来源：旧项目 `pytorch/ITrackerData.py` (line 47-98)。

### 2.1 输入

| 输入 | 形状 | 来源 |
|---|---|---|
| `face` | (N, 3, 224, 224) | face crop |
| `eyesLeft` | (N, 3, 224, 224) | left eye crop（subject 物理左眼，**图像右侧**） |
| `eyesRight` | (N, 3, 224, 224) | right eye crop |
| `faceGrids` | (N, 625) | 25×25 二值 mask，基于**原始全帧**（未旋转/未镜像） |

### 2.2 预处理算式（**per-pixel mean image**，不是 per-channel 标量）

```python
# 训练端做法（ITrackerData.py:84-98）
transforms.Compose([
    transforms.Resize((224, 224)),       # PIL 双线性
    transforms.ToTensor(),                # PIL → CHW float[0,1]
    SubtractMean(meanImg=...),            # 减整张 224×224×3 mean image
])
```

**关键**：`mean_face_224.bin / mean_left_224.bin / mean_right_224.bin` 是 224×224×3 的 float32（little-endian），每像素 3 通道独立。每 .bin 大小**必须**等于 224×224×3×4 = **602112 字节**。

### 2.3 输出

```
模型输出 = (XCam, YCam) 厘米
- 相对相机镜头中心
- 竖屏（Orientation=1）时 y 通常为负
- 不是屏幕像素（必须经 KRR 才能转屏幕坐标）
```

### 2.4 左右眼方向敏感性

`xEyes = torch.cat((xEyeL, xEyeR), 1)` 拼接顺序固定。即使 eyeModel 共享权重，eyesFC 学到的偏置是按 "L 在前 R 在后" 训出来的，**反了会让最终 (x, y) 系统性偏移**。

---

## 3. ML Kit `LEFT_EYE` 语义警告（高风险）

来源：旧项目 `01_facts.md §4` + GazeCapture README.md:46。

### 3.1 命名冲突

GazeCapture 训练数据：

> "Left eye refers to the **subject's physical left eye**, which appears on the **right side of the image**."

ML Kit 文档没明确说，但常见关键点 SDK 里 `FaceLandmark.LEFT_EYE` 多半是**图像左侧**那只（即 subject 的右眼）。

### 3.2 风险

旧项目 `CalibrationInferenceEngine.kt:88-95` 直接把 ML Kit `LEFT_EYE` 当 left 用，**从未验证过**。

### 3.3 必做验证（**B4 后做，B1 不卡**）

**原方案废**：用 metadata.mat + Python 对比 L2。**死路**——用户无 metadata.mat，旧项目 P1-1 已确认。

**降级方案：运行时双向校准对比**（roadmap.md §4.4）：

1. B4 校准 UI 跑通后，在 `InferenceEngine` 加 debug flag `swapEyes`（默认 `false`）
2. 同被试同光线分别 swap=false / true 各跑一次 9 点校准
3. 比较两次 LOO max%
4. 哪个小用哪个，结论写到本节 §3.4

**B4 后通过门槛**：本节 §3.4 有一句结论。

### 3.4 实测结论（A3 完成）

实验日期：2026-06-06，同被试同光线，swap=false/true 各 2 次校准+Capture。

|              | swap=false R1 | swap=false R2 | swap=true R1 | swap=true R2 |
|--------------|---------------|---------------|--------------|--------------|
| LOO max      | 42.0% (7.1 cm) | 38.3% (6.5 cm) | 32.3% (5.5 cm) | 44.2% (7.5 cm) |
| LOO mean     | 20.8% (3.5 cm) | 22.8% (3.9 cm) | 18.2% (3.1 cm) | 22.2% (3.8 cm) |
| Capture max  | 69.4% (11.8 cm) | 46.4% (7.9 cm) | 41.3% (7.0 cm) | 29.4% (5.0 cm) |
| Capture mean | 27.4% (4.7 cm) | 25.8% (4.4 cm) | 18.6% (3.2 cm) | 16.3% (2.8 cm) |

**判定**：swap=true LOO max 均值 6.5 cm vs swap=false 6.8 cm，差 0.3 cm（< 5pp 阈值）。

**结论**：ML Kit LEFT_EYE 实测差异不显著，按协议锁定 swapEyes = false（不调换）。Capture 指标 swap=true 更好（avg 3.0 cm vs 4.5 cm）但 LOO max 是主判据，暂不采纳。后续增大样本量可重新评估。

**未来重审 trigger（重要）**：如果 1.C 验收 / 实地使用中观察到"跨会话稳定性差"
（同被试不同时段重测 KRR 预测漂移大），第一件事重做 A3 实验，扩大样本（至少 5 次/条件）。
当前 Capture 指标差 9.2pp 已经接近 spec.md §0 优先级 1（稳定性）的红线，只是 LOO 主判据不允许翻盘。
扩大样本后 LOO max 若稳定下降 ≥ 5pp → 立即切 swapEyes=true。

---

## 4. faceGrid 计算的"原始全帧"基准

来源：旧项目 `01_facts.md §3` + `prepareDataset.py:78,108`。

### 4.1 训练端口径

`labelFaceGrid` 是 25×25 mask，基于 iOS **原始全帧**（未经任何 rotate/mirror 的相机原始输出）。

### 4.2 安卓端易错点

如果安卓在送入模型前做了 rotate（如 90° 旋转让画面竖起来），W↔H 互换，`(faceX/W, faceY/H)` 与训练时的语义不一致。

### 4.3 必做做法

**保留原始 frame 的维度**（W, H）单独算 faceGrid，与"喂给模型的图"分两条路径。即：

```kotlin
// 假代码示意
val rawFrameW = image.width   // YUV 原始
val rawFrameH = image.height
val faceGridFromRawFrame = computeGrid(faceX, faceY, faceW, faceH, rawFrameW, rawFrameH)

val rotatedFaceBmp = rotate(faceCrop, 90)   // 喂给模型用
val faceTensor = bitmapToTensorWithMeanImage(rotatedFaceBmp, ...)
```

### 4.4 4-β 实际状态：faceGrid 当前实现错误（**严重**）

InferenceEngine.kt:161 当前：

```kotlin
val gridArr = FloatArray(25 * 25) { 1f }  // B1 简化：全 1
```

**全部填 1**，不传递人脸位置信息给模型。这是 B1 烟囱测试遗留，4-β 修了眼框但
漏改这条。

模型架构（§2.1）里 faceGrid 通路贡献 320 维特征中的 128 维（40% 信号），
全 1 让 FaceGridModel 学到的"人脸位置 → 视线偏置"完全失效。

**4-γ 跑 KRR LOO 时观察**：
- LOO max% < 12% 绿色 → faceGrid 失配影响有限（不太可能）
- LOO max% 15-25% 黄色 → 与全 1 假设吻合，4-δ 修
- LOO max% > 25% 红色 → 必修

**正确做法（4-δ 实施，不阻塞 4-γ）**：

ML Kit 检测在 `rotateAndMirror` 后的 480×640 portrait 帧上，face boundingBox
在该帧坐标系。faceGrid 直接用此坐标系计算，分母用旋后帧 W×H：

```kotlin
val gx = (faceX.toFloat() / rotW * 25).toInt().coerceIn(0, 24)
val gy = (faceY.toFloat() / rotH * 25).toInt().coerceIn(0, 24)
val gw = (faceW.toFloat() / rotW * 25).toInt().coerceIn(1, 25 - gx)
val gh = (faceH.toFloat() / rotH * 25).toInt().coerceIn(1, 25 - gy)
val gridArr = FloatArray(625) { 0f }
for (i in gy until gy + gh) for (j in gx until gx + gw) gridArr[i * 25 + j] = 1f
```

训练数据 iOS frame 也是 portrait，旋后维度与训练分布匹配——所以分母用旋后帧
W×H 是正确的，不是用旋前 ImageProxy 的 W×H。

**之前的过度警告已撤回**：旋后坐标系对 faceGrid 来说是对的，唯一问题是当前
全 1 占位。

---

## 5. NaN/Inf 防护（旧 P0-1 的教训）

`Float.NEGATIVE_INFINITY` 不算 finite。`Math.max(NEG_INFINITY, NaN) = NaN`。**只要某帧 y == NaN，从此 maxOf(rawMaxY, y) 永远是 NaN**。

### 5.1 强制规则

所有 min/max 累积 + reduction 前必须 `isFinite()` 短路：

```kotlin
if (y.isFinite()) {
    rawMaxY = maxOf(rawMaxY, y)
    rawMinY = minOf(rawMinY, y)
}
```

### 5.2 输出端也要防

写日志/JSON 时：

```kotlin
val outVal = if (rawMaxY.isFinite()) rawMaxY else null   // 写 null 不写 NaN
```

### 5.3 Known Limitation (B4)

`KernelRidgeRegression.kt` Gauss-Jordan 主元阈值 `abs(pv) > 1e-15`。
对于 9×9 RBF 核 + λ=0.01 正则化，当前未观察到漏过病态情形。
实际校准中若出现误判（应报奇异却未报），需收紧阈值。

### 5.4 Known Limitation (4-γ): KRR LOO 4-8 cm（8-16° / 25-50%）是 iTracker Android 域偏移上限

4-γ-2 装机实测 KRR LOO max 在 25-50%（4.3-8.5 cm / 8.2-16.3°）红色区间，做过以下消融**均无显著改善**：
- faceGrid 真实 / 全 1
- 镜像 / 不镜像
- 脸距阈值 12-30%
- burst 8 帧足够（帧内 std 0.25-0.5 cm，median 有效）

**根因不在管线 bug，是模型在 Android 跨域 + 9 点 + 不微调下的物理上限**：

- iTracker 训练数据是 iOS（不同摄像头光学参数、不同典型距离）
- 决策对话.md 论文报告 9 点 SVR 1.41 cm ≈ 8.3%（**iOS 同源 + 受控**）
- 跨域 + 9 点 + 不微调 → 4-5 cm（~25-30%）是接近物理上限

**TGT 7（屏幕 50%/90%，中下）是不稳定主导**：
- 跨 run 差 1.9 cm py（其它 target 大多 < 0.5 cm）
- 原因：往下看 pitch 深、头部自然俯仰、眼睑遮挡虹膜 → 模型敏感
- 用户老人测试时只会更不稳定，软件层修不动

**接受策略（spec.md §0 优先级 4 = 精度不追 SOTA）**：

- 4-γ-3 完成完整闭环（JSON 持久化 + B5 测试页）
- 阶段 1 验收看 B5 装机**实际 gaze overlay** 跟动主观感受，不卡 LOO 数字
- LOO 是悲观估计：删一点估其它，偏向看出"这点是离群"。实际使用时 KRR 吸收用户特定噪声模式，跟动可能比 LOO 数字暗示的好

**真要提升精度的方向**（B5 之后或阶段 2）：

- 13 点校准（论文 9→13 降 0.07 cm，边际收益）
- fc1 + SVR（决策对话.md 办法 6，工程量大）
- fine-tune 模型（用户明确不做）

---

## 6. CSV 字段防错位（旧 P0-3 的教训）

如果某个字段值含 `,`（如 `"shape=[1, 3, 224, 224]"`），CSV 解析会错位。

### 6.1 强制规则

写 CSV 前所有字段：

```kotlin
fun clean(s: String): String = s.replace(",", ";")
```

字符串字段统一过 `clean()`。bool / int / float 不需要（不会含逗号）。

---

## 7. 资产文件大小（APK 校验用）

| 文件 | 大小（字节） | 来源 |
|---|---|---|
| `model.pt` | 25223144 | TorchScript trace from `pytorch/best_checkpoint.pth.tar` |
| `mean_face_224.bin` | 602112 | 224×224×3×4 |
| `mean_left_224.bin` | 602112 | 同上 |
| `mean_right_224.bin` | 602112 | 同上 |

### 7.1 APK 校验命令

装机后用 `unzip -p app.apk assets/<file> | wc -c` 校验。任一不对 → `gradle clean` 没生效，重做。

### 7.2 启动时校验

App 启动加载 `.bin` 时**必须**校验大小 == 602112，否则按 §1.4 "缺资源即崩"处理。

---

## 8. Gradle 版本组合（已设备验证）

来源：旧项目 `Gazecapture_app/build.gradle.kts` + 项目运行验证。

| 库 | 版本 | 备注 |
|---|---|---|
| Kotlin | 与 Android Studio 默认（catalog 自动） | — |
| Java | 11 | source/target compatibility |
| Android Gradle Plugin | catalog 默认 | — |
| compileSdk / targetSdk | 36 | 当前 gazev2 默认 |
| minSdk | 24 | Android 7.0+ |
| CameraX | 1.4.0 | core / camera2 / lifecycle / view 四个 |
| PyTorch Mobile | 1.13.0 | `pytorch_android_lite` + `pytorch_android_torchvision_lite` |
| ML Kit face-detection | 16.1.7 | `com.google.mlkit:face-detection` |
| Kotlin coroutines | 1.7.3 或更高 | `kotlinx-coroutines-android` |
| coroutines-play-services | 1.7.3 或更高 | 用于 `Tasks.await()` 协程改写（B3 严苛策略） |

### 8.1 版本变更纪律

**不**升级到更新版本（如 PyTorch Mobile 2.x），除非有强烈理由——旧版组合是设备验证过的。

---

## 9. 屏幕坐标系约定

| 项 | 约定 |
|---|---|
| 原点 | 屏幕左上角 (0, 0) |
| X 轴 | 向右递增 |
| Y 轴 | 向下递增 |
| 单位 | 像素（不是 dp） |
| 屏幕尺寸来源 | `WindowManager.currentWindowMetrics.bounds`（API 30+）或 `DisplayMetrics`（兼容老版本） |

注意：CameraX 帧坐标系与屏幕坐标系**不同**，需经 rotation + mirror 变换。

---

## 10. 时间戳约定

```kotlin
val tStart = System.nanoTime()       // 应用启动时记录基准
val timestamp_ms = (System.nanoTime() - tStart) / 1_000_000L   // 写 CSV
```

**禁用** `System.currentTimeMillis()`：受系统时间调整（NTP / 用户改时间）影响，跨帧差不可靠。

---

## 11. 与旧项目 docs 的关系

| 旧文档 | 状态 | 说明 |
|---|---|---|
| `docs_for_copilot/01_facts.md` | 部分仍成立 | §1-7 已抄到本文 §2-7 |
| `docs_for_copilot/07_adb_cookbook.md` | 等 B1 装机时再迁 | adb 命令有时效性，先空着 |
| `docs_for_copilot/09_calibration_research.md` | 概要抄到本文 §1 | 详细论文证据保留在原文 |
| `docs_for_copilot/11_new_app_spec.md` | 内容并入 `spec.md` | 不直接复制，按本项目重写 |
| `docs_for_copilot/12_mci_tool_roadmap.md` | 概要抄到 `roadmap.md` | 旧系统部分丢弃 |
| 其它 | 不引用 | 与新项目无关 |

新项目独立 git，不读旧 docs，仅在本文留索引备查。
