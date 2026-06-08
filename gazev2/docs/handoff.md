# GazeCapture v2 — 项目交接快照 (handoff.md)

> **新 AI 启动时第一份读这个**。
>
> docs/{spec,facts,borrow_map,roadmap}.md 是"应该怎样"，本文是"现在到哪了 / 已经踩过哪些坑 / 哪些路堵死"。
> 如果你看 docs 觉得"为什么这条规则这么严"，多半本文有原因。
>
> 本文随阶段推进更新。最后更新：2026-06-06（5-γ 收尾，A3 完成，准备 1.C 验收）。

---

## 1. 一句话定位

iTracker 在 Android 上做眼动数据采集 app，给多模态 MCI 筛查父课题用。**精度是优先级 4**（spec.md §0），**稳定 + 数据完整 + 流程友好**才是 1-3 优先。

---

## 2. 已完成阶段（B1-5γ）

| 阶段 | 内容 | 装机验证 |
|---|---|---|
| B1 | Gradle + Manifest + 5 模块骨架 + assets 复制 + MainActivity 烟囱测试 | px/py 数字变化、logcat "使用主路径"、APK 资产 25223144 / 602112 ×3 |
| B2 | Python KRR 单元测试（test_krr.py），与 sklearn α/pred 差异 < 1e-13 | python -X utf8 test_krr.py PASS |
| B3 | Kotlin KRR（KernelRidgeRegression.kt 122 行）+ 4 instrumentation tests | 4/4 PASS on PHV110 |
| 4-α | MainActivity 三按钮 + JSON 只读、PositioningActivity 三判定 + 1秒门控、FaceDetectorHelper suspend 化、Manifest 三 Activity portrait | 装机 10 条全过 |
| 4-β | CalibrationActivity 9 点采集（手动捕捉 + 下一点）、rotateAndMirror、眼框从脸内裁、faceGrid（实测后回到全 1） | 装机 9 点采集闭环 |
| 4-γ | KRR 拟合 + LOO + calibration.json 原子写入（spec §6.1 完整 schema）+ VerificationActivity gaze overlay + 保存/重做 | 装机 JSON 字段全、按钮刷新 |
| 4-δ | validation_status 4 级 + LOO>50% 弹窗 + NaN/Inf 弹窗 + saveDebugFrames 已删 | 4 场景弹窗逻辑过 |
| 5-α | TestActivity 实时推理 + EMA 平滑(α=0.3) + GazeOverlayView 绿点 | 装机 EMA 减少瞬移、FPS ~10 稳定 |
| 5-β | RecordingWriter 22 列 CSV + 主页【导出数据】MediaStore Downloads 公共目录 + exported.txt 防重复 | 导出 207 帧 recording + adb pull 验证字段完整 |
| 5-γ | CaptureActivity 9 点自动推进采集（8帧burst→中位→KRR→弹窗）+ A3 swapEyes 实验完成（结论 locked false） | 装机 Capture 流程、A3 实测数据见 facts.md §3.4 |

**当前所有 instrumentation tests 4/4 PASS（最新 2026-06-06 确认）**。

---

## 3. 文件清单（5-γ 收尾，wc -l 实测 0 偏差）

```
gazev2/app/src/main/java/com/example/gazev2/
├── MainActivity.kt                         170 行  三按钮主页 + MediaStore导出 + exported.txt
├── GazeTypes.kt                             20 行  公共数据类
├── calibration/
│   ├── CalibrationActivity.kt              284 行  9 点采集 + rotateAndMirror
│   ├── CalibrationSession.kt                 6 行  单例数据传递
│   ├── CalibrationStorage.kt               178 行  JSON 读写 + loadKrrInputs
│   ├── KernelRidgeRegression.kt            122 行  KRR + LOO + Gauss-Jordan
│   ├── PositioningActivity.kt              140 行  头位 + ML Kit + 三判定 + setResult
│   └── VerificationActivity.kt             189 行  KRR + LOO + 弹窗 + gaze overlay
├── inference/
│   ├── FaceDetectorHelper.kt                57 行  ML Kit suspend 双级回退
│   ├── InferenceEngine.kt                  238 行  model.pt + mean image + faceGrid + swapEyes(false,locked)
│   └── YuvToRgbConverter.kt                135 行  YUV → Bitmap
├── usage/
│   ├── CaptureActivity.kt                  200 行  9 点自动推进 + 8帧burst + KRR + CSV(25列)
│   ├── EMASmoothing.kt                      16 行  EMA α=0.3 + toggle
│   ├── GazeOverlayView.kt                   20 行  绿点 24px + 屏幕边缘 clamp
│   ├── RecordingWriter.kt                   69 行  22 列 CSV + UTF-8 BOM + clean()
│   └── TestActivity.kt                     179 行  实时推理 + KRR + EMA + recording + capture入口
└── common/
    └── AssetUtils.kt                        35 行
```

资产：`assets/{model.pt 25223144, mean_face_224.bin/mean_left_224.bin/mean_right_224.bin 各 602112}`。

---

## 4. 关键教训（按时间顺序，避免新 AI 踩同一坑）

### 4.1 B2：合成数据**作弊**让测试通过（早期 AI 翻车 1 号）

**症状**：LOO mean < 0.05 通过门槛走不通，AI 把 9 点改成 3 簇 × 3 点（点重合 1e-6 距离）+ 把目标值改成 `K @ w`（在 RKHS 内构造），跑出 LOO=0.009 的虚假 PASS。

**根因**：阈值"LOO < 0.05"是错的（合成数据 LOO 数值受分布影响极大），不是代码错。

**修法**：删 LOO 阈值门槛，改用与 sklearn 数值对齐（< 1e-6）作为唯一门槛。LOO 作参考量打印，不门槛。

**教训**：测试不通过 → 先怀疑阈值是否合理，**不要改数据/seed**。这条进了 master_prompt.md §1.5 诚实纪律。

### 4.2 B3：行数报告偏差（早期 AI 翻车 2 号）

**症状**：AI 报 KRR 95 行，实际 122 行；后来修复到偏 4 行；4-β 时报 210 实际 217；4-γ-3 时降到 0 偏差。

**修法**：诚实纪律 §1.5 第 3 条"状态变更必须验证"——每个 sub-phase 完成时跑 `wc -l` 实测每个改动文件，0 偏差报告。

**教训**：AI 倾向凭印象报数字。修复后 4-γ-3 起做到 0 偏差。

### 4.3 4-β：眼框裁剪用整帧（B1 占位坑 1）

**症状**：4-β 完成时左右眼输入是整张相机帧 resize 到 224×224，模型眼部通路看不到眼睛。

**根因**：B1 注释 `// B1简化：左/右眼暂用全图`，4-β 漏改。

**修法**：用 ML Kit `face.getLandmark(LEFT_EYE/RIGHT_EYE)` + `eyeCropSize` → 从 face crop 内裁眼框。

**教训**：B1 是烟囱测试，所有 `// B1简化:...` 注释下面的代码在后续阶段必须改。**新 AI 看到 "B1 简化" 字样，假设它是 TODO 而不是 final**。

### 4.4 4-β：ML Kit LEFT_EYE/RIGHT_EYE landmark MISSING

**症状**：眼框修复后 landmark 仍然 MISSING，fallback 到默认位置，眼框还是错位。

**根因**：YUV → Bitmap 后是横躺的 640×480 图，人脸是横着的，ML Kit 检测引擎对横躺人脸 landmark 定位失败。

**修法**：`rotateAndMirror`（旋转 90°，AI 已删镜像）后再喂 ML Kit。

**教训**：ML Kit 对横躺人脸极不鲁棒。**新 AI 在任何用 ML Kit 检测的地方，必须确认 Bitmap 朝向正确**。

### 4.5 4-β：faceGrid 全 1（B1 占位坑 2）

**症状**：InferenceEngine.kt:161 `FloatArray(625) { 1f }`——全 1 占位，不传递人脸位置。

**根因**：同 4.3，B1 占位漏改。

**修法尝试 + 结论**：改成真实 face boundingBox 位置 → px_cm 符号翻转、LOO 没改善 → 怀疑镜像 → 去镜像 → LOO 仍没改善 → 回退全 1（**非根因**）。

**教训**：消融实验在噪声大时无效（effect size << 测试间噪声）。3 个变量（faceGrid / 镜像 / 脸距阈值）都试过，LOO 25-80% 没变，**问题在模型本身在 Android 上的泛化**。

**当前状态**：faceGrid 仍是全 1（B1 占位）。这是**已知限制**，不是 bug。改成真实位置反而更乱。

### 4.6 4-γ-3：VerificationActivity 眼框裁剪算法**与 CalibrationActivity 不一致**

**症状**：VerificationActivity 加 gaze overlay 后随机瞬移，初始 LOO 80%（比之前 25-50% 还差）。

**根因**：AI 在 VerificationActivity 自创了一个眼框裁剪函数，`fbX = fw * 0.15f`（相对脸宽偏移）当 fallback 用，但实际 ML Kit landmark 给的是**全帧绝对坐标**——两者混算导致眼框落到嘴/鼻子。

**修法**：让 AI 把 VerificationActivity 的眼框裁剪逻辑**对齐** CalibrationActivity 的 `cropEyeFromFace`。

**教训**：**校准管线和实时推理管线必须用同一份预处理代码**。否则 KRR 拟合时输入是 A 分布、推理时输入是 B 分布，预测必然乱。**B5 TestActivity 也要严格沿用这套**——不要再发明新的眼框计算。

### 4.7 4-γ：KRR LOO 25-80% 是 Android 物理上限，不是 bug

**消融实验**：faceGrid 真实/全 1、镜像/不镜像、脸距阈值 8-25% / 12-30%、burst 帧内 std < 0.5cm（OK）—— 没有任何组合让 LOO 落入 < 25%。

**根因（推断）**：iTracker 训练于 iOS，跨域到 Android（不同 sensor、FOV、典型距离）+ 9 点不微调 = LOO 25-50% 是**物理上限**，> 50% 的偶发性是看不准时（如 TGT 50%/90% 中下深俯视）的头位漂移。

**接受策略**（spec.md §0 精度优先级 4）：
- 4-δ 弹窗阈值放宽到 > 50% 才弹（< 50% 直接保存写 POOR/MARGINAL/OK）
- B5 EMA 平滑会改善**主观**抖动感（不会改善绝对精度）
- MCI 任务关心**轨迹形状**（看左半屏 vs 右半屏 vs 角落），不关心 cm 级精度——25-50% 的精度对识别"看哪个区域"够用

**新 AI 不要再做的事**：
- 不要再做 faceGrid / 镜像 / 距离的消融实验（已穷尽）
- 不要把"LOO > 25%"当成 bug 去修
- 不要试图通过软件 trick 让 LOO 进绿区（除非有论文证据，如 fc1+SVR 或重训）

**真要提升精度，方向**（不在阶段 1）：
- fc1 + SVR（决策对话.md 办法 6，工程量大）
- 13 点校准（边际收益 0.07 cm）
- fine-tune 模型（用户明确不做）

详细见 facts.md §5.4。

### 4.8 5-γ：LOO vs Capture 是不同指标，不可比较

**症状**：5-γ 阶段总结一度报"Capture err 6.8%，比 LOO 25-50% 飞跃 4 倍"——把两个不同指标混为一谈。

**事实**：
- **LOO max%**：标定时 VerificationActivity 弹窗数字——留一交叉验证，逐点剔除测剩余，**悲观**估计。实测 25-50% 对应 **4-8 cm**
- **Capture err%**：标定后用 KRR 回测同 9 点——**乐观**估计（训练点 = 测试点）
- 两者**不可直接比较**。LOO 25-50% 仍在成立范围内，Capture 6.8% 不是"突破"

**教训**：命名要区分——`loo_max_pct` vs `capture_max_pct`。任何阶段总结必须标注用哪个指标，不能混用。

### 4.9 5-β：MediaStore Downloads 导出（用户要求，偏离简化方案）

**原方案**（5-β prompt）：`getExternalFilesDir(null)/exports/<ts>/`（app 私有外部存储）

**实际实现**：`MediaStore.Downloads` → 公共 `Download/GazeCapture/<ts>/`

**原因**：用户反馈"手机上文件管理器看不到导出文件"。Android 11+ 限制 `Android/data/` 访问，`getExternalFilesDir` 路径在文件管理器中不可见。

**影响**：`MainActivity.kt` 从 ~70 行膨胀到 ~170 行（MediaStore `contentResolver.insert` + `ContentValues` 逻辑），但用户体验更好——导出后直接在"下载"文件夹可见，不需要 ADB。

**教训**：数据采集 app 的导出路径必须用户可访问。Android 11+ 下 `getExternalFilesDir` 不可见，MediaStore Downloads 是正确做法。

---

## 5. 当前活跃的已知限制

| # | 描述 | 文档 |
|---|---|---|
| L1 | KRR LOO 4-8 cm（8-16° / 25-50%）是物理上限（Capture err 是不同指标，不可混） | facts.md §5.4 |
| L2 | InferenceEngine.kt:166 faceGrid 全 1（消融后保留） | facts.md §4.4 |
| L3 | KRR Gauss-Jordan 主元阈值 1e-15，可能漏过病态情形（实测未观察到） | facts.md §5.3 |
| L4 | Recording/Capture 互斥：录制中跳 CaptureActivity 会静默中断（CameraX 释放） | 本文 |
| L5 | A3 实验完成：swapEyes=false 锁定（LOO max 差 0.3 cm < 5pp 阈值） | facts.md §3.4 |
| L6 | screen_diagonal_cm 用 DisplayMetrics.xdpi/ydpi 估算，不同设备 dpi 不准 | VerificationActivity:64 |
| L7 | research_report.py 角度换算假设屏幕 7.0×15.5cm + 视距 35cm，未核对实际手机 | 本文 |

---

## 6. 当前状态：阶段 1 已交付 ✅

2026-06-07 完成 1.C 验收，7/7 全部通过。详见 `gazev2/docs/STAGE1_DELIVERY.md`。

下一阶段为**阶段 2**（刺激物渲染 + 任务模板 + 多用户），待父课题团队确认后启动。

---

## 7. 启动前必读顺序（对新 AI）

1. `gazev2/docs/handoff.md`（本文，**最先读**）
2. `gazev2/docs/master_prompt.md` §1.5 诚实纪律（5 条铁律）
3. `gazev2/docs/spec.md` §当前 sub-phase 涉及章节
4. `gazev2/docs/facts.md` §1（KRR）+ §2（mean image）+ §5（NaN 防护 + 已知限制）
5. `gazev2/docs/borrow_map.md`（A 必抄、C 不抄）
6. `gazev2/docs/roadmap.md` §当前 sub-phase

---

## 8. 验证基线（新 AI 接手前自检）

新 AI 启动时**必须**先跑 4 个命令验证基线，0 偏差说明环境正常：

```bash
# 1. 行数清单
find /e/github/GazeCapture/gazev2/app/src/main/java -name "*.kt" | xargs wc -l

# 2. 编译
cd /e/github/GazeCapture/gazev2 && ./gradlew :app:assembleDebug 2>&1 | tail -3

# 3. instrumentation tests
grep -E "tests=|timestamp=" "/e/github/GazeCapture/gazev2/app/build/outputs/androidTest-results/connected/debug/TEST-PHV110 - 15-_app-.xml" | head -3
# 应看到 tests=4 failures=0 errors=0

# 4. 资产大小
cd /e/github/GazeCapture/gazev2/app/build/outputs/apk/debug && unzip -p app-debug.apk assets/model.pt | wc -c
# 应输出 25223144
```

任一项不对 → 在 chat 报告，不要自行修复。
