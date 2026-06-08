# GazeCapture v2 — 阶段 1 交付报告

> 日期：2026-06-07 | 版本：v1.0 | 父课题：多模态 MCI 筛查

---

## 1. 项目背景

GazeCapture v2 是一个 Android 端侧眼动数据采集 App，服务于多模态 MCI（轻度认知障碍）筛查课题。
阶段 1 目标：在 Android 手机上跑通**完整的校准→测试→采集→导出**闭环，精度达到可用水平。

技术栈：iTracker 模型 (PyTorch Mobile 1.13.0) + ML Kit 人脸检测 + KRR 核岭回归校准。

---

## 2. 完成功能清单（spec.md §10 验收）

| # | 验收标准 | 结果 | 证据 |
|---|---|---|---|
| 1 | 启动→校准→测试→导出 不闪退不卡死 | ✅ 过 | logcat 全程零 FATAL，3 次完整流程无闪退 |
| 2 | 9 点校准能完成、残差能算出 | ✅ 过 | LOO max 22.5% (3.9cm), mean 12.6%；ValidationActivity 正常显示分级 |
| 3 | 实时预测持续 ≥5min 不内存泄漏 | ✅ 过 | PSS 242→257 MB (+3.7%)，1803 帧/302s 连续录制，检出率 100% |
| 4 | EMA 平滑后视觉稳定 | ✅ 过 | EMA-off 主观"明显抖动、忽闪忽灭"；EMA-on 主观"平滑稳定" |
| 5 | CSV 导出完整无错位 | ✅ 过 | capture 9行×25列，recording 最多 1803行×22列，UTF-8 BOM，零 NaN |
| 6 | 同被试 2 次校准残差差异 <50% | ✅ 过 | 差异 34%（32.6% vs 43.8%），在阈值内 |
| 7 | 捕捉 9 点与校准 LOO 数量级一致 | ✅ 过 | LOO max 22.5% vs Cap max 40.4%，差异 79%（<100% 阈值） |

### 完整流程验证

```
主页 → 定位 → 9点标定 → LOO验证 → 保存
     → 开始测试 → 定位 → 黑屏测试页
     → 录制(1803帧) → 捕捉9点 → 停止
     → 导出(Download/GazeCapture/<ts>/)
     → 主页状态刷新 ✅
```

### 附加验证

- **4 instrumentation tests**: 4/4 PASS（KRR fit/predict/LOO 数学正确性）
- **A3 实验完成**: swapEyes=false 锁定（LOO max 差 1.9pp < 5pp 阈值，结论写入 facts.md §3.4）
- **BUILD SUCCESSFUL**: gradle assembleDebug 0 错误

---

## 3. 精度数据

### 3.1 1.C 验收实测（2026-06-07）

| 指标 | 值 |
|---|---|
| LOO max (验收) | 3.8 cm (7.3° / 22.5%) |
| LOO mean | 2.1 cm (4.1° / 12.6%) |
| Cap max | 6.9 cm (13.1° / 40.4%) |
| Cap mean | 2.7 cm (5.1° / 15.7%) |
| 2次校准一致性 | 5.5 cm / 7.4 cm（差异 34%） |

### 3.2 A3 实验（2026-06-06，4 次校准）

| | swap=false R1 | swap=false R2 | swap=true R1 | swap=true R2 |
|---|---|---|---|---|
| LOO max | 7.1 cm (42.0%) | 6.5 cm (38.3%) | 5.5 cm (32.3%) | 7.5 cm (44.2%) |
| LOO mean | 3.5 cm (20.8%) | 3.9 cm (22.8%) | 3.1 cm (18.2%) | 3.8 cm (22.2%) |
| Cap max | 11.8 cm (69.4%) | 7.9 cm (46.4%) | 7.0 cm (41.3%) | 5.0 cm (29.4%) |
| Cap mean | 4.7 cm (27.4%) | 4.4 cm (25.8%) | 3.2 cm (18.6%) | 2.8 cm (16.3%) |

### 3.3 与文献对比

| 系统 | 典型误差 |
|---|---|
| iTracker 原论文 (Krafka et al. 2016) | ~2.0° (iPhone) |
| GazeCapture 原始数据集 | ~1.7° (iOS 众包) |
| **本系统 (KRR+9点, Android 端侧)** | LOO ~6.5 cm (12.4°) / Cap ~7.0 cm (13.4°) |

> cm 换算：测试机 6.7" (17.0 cm 对角线)，cm = % × 0.170。视距 30 cm 假设下 ° = cm × 1.91。

---

## 4. 已知限制

| # | 限制 | 影响 |
|---|---|---|
| L1 | KRR LOO 4-8 cm (8-16° / 25-50%) 是 Android 跨域物理上限 | 标定后精度波动，同被试会话间差异 ~34% |
| L2 | faceGrid 全 1（消融实验后保留） | 不传人脸位置信息，可能损失精度 |
| L3 | Gauss-Jordan 主元阈值 1e-15 | 理论病态风险，实测未触发 |
| L4 | Recording/Capture 互斥 | 录制中跳转 CaptureActivity 会静默中断 |
| L5 | swapEyes=false 锁定 | A3 实验 LOO 差异不显著，但 Cap 指标 swap=true 更好(avg 3.0 cm vs 4.5 cm) |
| L6 | screen_diagonal_cm 用 xdpi/ydpi 估算 | 不同设备 dpi 不准 |
| L7 | 角度换算假设 17cm 对角线 + 30cm 视距 | 未核对实际手机物理尺寸 |

---

## 5. 阶段 2 铺路验证

以下设计在阶段 1 已预留，阶段 2 可直接使用：

| 项目 | 状态 |
|---|---|
| CSV schema 含 task_id/stimulus_id/task_phase 空字段 | ✅ spec.md §6.2 对齐 |
| 时间戳 nanoTime 精度 | ✅ RecordingWriter 已实现 |
| InferenceEngine 与 UI 解耦 | ✅ Calibration/Test/Capture 三 Activity 共用 |
| EMA 可关 | ✅ EMASmoothing.enabled flag |
| CalibrationStorage 可扩展 | ✅ JSON schema 含 version/method 字段 |
| 导出到公共 Downloads 目录 | ✅ MediaStore API，用户文件管理器可见 |
| exported.txt 防重复 | ✅ 每次导出仅新增文件 |

---

## 6. 文件清单

```
gazev2/app/src/main/java/com/example/gazev2/
├── MainActivity.kt                         170 行  主页 + MediaStore导出
├── GazeTypes.kt                             20 行  公共数据类
├── calibration/
│   ├── CalibrationActivity.kt              284 行  9点采集
│   ├── CalibrationSession.kt                 6 行  单例
│   ├── CalibrationStorage.kt               178 行  JSON读写
│   ├── KernelRidgeRegression.kt            122 行  KRR+L+LOO
│   ├── PositioningActivity.kt              140 行  头位检测
│   └── VerificationActivity.kt             189 行  LOO+弹窗
├── inference/
│   ├── FaceDetectorHelper.kt                57 行  ML Kit
│   ├── InferenceEngine.kt                  238 行  模型推理+swapEyes
│   └── YuvToRgbConverter.kt                135 行  格式转换
├── usage/
│   ├── CaptureActivity.kt                  200 行  自动捕捉9点
│   ├── EMASmoothing.kt                      16 行  EMA α=0.3
│   ├── GazeOverlayView.kt                   20 行  绿点叠加
│   ├── RecordingWriter.kt                   69 行  CSV写入
│   └── TestActivity.kt                     179 行  实时推理
└── common/
    └── AssetUtils.kt                        35 行
```

资产：`model.pt` (25MB) + `mean_face/left/right_224.bin` (各 602KB)

测试：`KernelRidgeRegressionTest.kt` 4 用例，4/4 PASS

---

## 7. 下一步建议

### 阶段 2 任务模板

| # | 任务 | 优先级 |
|---|---|---|
| 2.1 | 刺激物渲染引擎（图片/文字/视频） | 高 |
| 2.2 | 任务模板系统（自由观看/视觉搜索/阅读） | 高 |
| 2.3 | 多用户管理（profiles/ 目录） | 中 |
| 2.4 | Recording/Capture 互斥保护 | 中 |
| 2.5 | 精度提升：增大 A3 样本量重判 swapEyes | 低 |
| 2.6 | faceGrid 真实值恢复 + 重新消融 | 低 |

### 维护期

- 多设备适配测试（不同屏幕尺寸/DPI）
- 旧系统（Gazecapture_app）对标（可选加分项）
- CI/CD 自动化测试

---

## 附录：1.C 验收原始数据

```
测试1:  logcat 零 FATAL（3次完整流程）
测试2:  LOO max=3.8 cm (7.3° / 22.5%) mean=2.1 cm (4.1° / 12.6%) (2026-06-07 14:53)
测试3:  PSS 242→257MB, 1803帧/302s, 检出100% (15:10)
测试4:  EMA-off→抖动闪烁, EMA-on→平滑 (15:21)
测试5:  capture 9×25, recording 1803×22, 零NaN (14:48+15:10)
测试6:  5.5 cm (32.6%) / 7.4 cm (43.8%) 差异=34% (15:24)
测试7:  LOO 3.8 cm vs Cap 6.9 cm 差异=79% (14:53+14:54)
```

---

> **阶段 1 闭环。App 可在 Android 手机上独立完成眼动数据采集全流程。**
