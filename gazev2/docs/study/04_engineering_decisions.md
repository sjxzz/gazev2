# 04 — 工程决策：跨域部署与技术选型

> 父文档：`handoff.md` §4 + §5 | 代码：`gazev2/app/` | 踩坑时间线：B1→5-γ

---

## 1. 核心挑战：iOS→Android 跨域

iTracker 在 iOS 设备上训练（GazeCapture 数据集收集自 iPhone/iPad）。我们部署到 Android（PHV110）。这是 **cross-domain deployment**：

| 差异维度 | iOS 训练域 | Android 目标域 | 影响 |
|---|---|---|---|
| 摄像头 sensor | iPhone 前置 | Android 前置 | 色温、曝光、噪声模式不同 |
| FOV | iPhone 规格 | PHV110 规格 | 相同距离下脸占比不同 |
| 前置镜头位置 | iPhone 顶部 | 多数 Android 顶部 | cm 坐标系原点偏移 |
| OS 图像管线 | iOS ISP | Android ISP | RAW→RGB 色调映射不同 |

**策略**：不重训模型（成本太高），靠个性化校准（KRR 9 点）补偿跨域误差。实测 LOO 4-8 cm（25-50%），论文同域 SVR 1.41 cm（8.3%）——差距约 3-6 倍，主要来自跨域。

---

## 2. 技术栈选择

### 2.1 CameraX vs Camera2

| | CameraX 1.4.0 | Camera2 |
|---|---|---|
| 抽象级别 | Jetpack 高层封装 | Android 原生底层 |
| 设备兼容 | 自动适配 90%+ 设备 | 需手动适配各厂商 |
| 代码量 | ~30 行绑定 | ~200 行 setup |
| 前置摄像头 | `CameraSelector.DEFAULT_FRONT_CAMERA` | 需手动查 ID |

**选择 CameraX**：项目不追求极致帧率（6-7 fps 够用），更看重兼容性和维护成本。`ImageAnalysis` + `STRATEGY_KEEP_ONLY_LATEST` 丢弃积压帧，保证推理用最新帧。

### 2.2 ML Kit Face Detection vs MediaPipe Face Mesh

| | ML Kit 16.1.7 | MediaPipe Face Mesh |
|---|---|---|
| 包大小 | ~8 MB（已含 Play Services） | ~15 MB（需打包） |
| 输出 | boundingBox + 6 landmarks | 468 3D landmarks |
| 速度 | ~30 ms（fast mode） | ~50 ms |
| 鲁棒性 | 双模式回退（fast→accurate） | 单模式 |

**选择 ML Kit**：我们只需要 box + 2 个眼 landmark，不需要 468 点。ML Kit 的 `FaceDetectorOptions.PERFORMANCE_MODE_FAST` → 失败回退 `ACCURATE` 策略（`FaceDetectorHelper.kt:57` 行），在横躺帧修复（rotateAndMirror）后检出率 100%。

### 2.3 PyTorch Mobile 1.13.0 vs TensorFlow Lite

| | PyTorch Mobile | TF Lite |
|---|---|---|
| 训练端一致性 | ⭐ 同一框架，TorchScript 导出 | 需转 ONNX→TFLite，精度损失 |
| 模型大小 | 24.1 MB | ~20 MB（量化后） |
| CPU 推理 | ~70 ms/帧 | ~50 ms/帧 |
| 生态 | 研究社区主流 | 工业部署主流 |

**选择 PyTorch Mobile**：训练端 iTracker 是 PyTorch 模型，TorchScript 导出零精度损失。TF Lite 需要转换，多一次中间表示有风险。FPS 差距 50 vs 70 ms 对数据采集场景不重要。

### 2.4 为什么不重训模型？

| 选项 | 工作量 | 数据需求 | 预期精度 |
|---|---|---|---|
| 用现成 model.pt | 0 | 0 | 4-8 cm（KRR 后） |
| 在 GazeCapture 上 fine-tune | 1-2 周 | 已有（但 iOS） | 改善有限（仍跨域） |
| 收集 Android 数据重训 | 3-6 月 | 需 1000+ 人 | 与论文持平 |

**选择不重训**：阶段 1 目标不是 SOTA 精度（spec.md §0 优先级 4=精度不追 SOTA），是打通全管线、验证端侧可行性。重训留到阶段 2+。

---

## 3. 关键工程决策（按时间顺序）

### 3.1 严苛策略：不静默退化

**决策**：任何资源缺失或计算异常立即报错，不静默降级。

具体表现：
- 模型加载失败 → 弹窗 + 禁止进入测试页
- KRR fit NaN/Inf → 弹窗"数值异常"，不允许保存
- JSON 写入原子操作：写 tmp → 删旧 → rename → 校验
- CSV `clean()` 函数：所有字段 replace(",", ";") 防逗号破坏

**原因**：MCI 数据采集场景，一次失败的采集被静默保存比明确报错更危险。宁可少一条数据，不要一条坏数据。

### 3.2 双管线一致性：校准和推理必须同预处理

**教训来源**：handoff.md §4.6。AI 在 VerificationActivity 自创眼框裁剪函数，导致 KRR 训练分布 vs 推理分布不一致，LOO 飙升到 80%。

**决策**：`CalibrationActivity` 和 `TestActivity` / `CaptureActivity` 共用同一套预处理：
- 同一 `rotateAndMirror`（旋转 90°，不镜像）
- 同一 `cropEyeFromFace`（从 faceBmp 按 landmark 坐标裁眼框）
- 同一 `YuvToRgbConverter`

**代码证据**：`InferenceEngine.runInference()` 是唯一推理入口，三个 Activity 都调它。

### 3.3 rotateAndMirror：ML Kit 横躺人脸 fix

**教训来源**：handoff.md §4.4。YUV→Bitmap 是横躺的 640×480，ML Kit 对横躺脸 landmark 全部 MISSING。

**决策**：Bitmap 先旋转 90°（回正），再去镜像（4-β 消融确认镜像不影响 LOO）。

**代码**：`CalibrationActivity.kt:rotateOnly(src, 90)` + `TestActivity.kt:rotateOnly(bmp, rotDeg)`。

### 3.4 calibration.json 原子写入

**决策**：写新 JSON 时：
1. 写到 `calibration.json.tmp`
2. 删除旧的 `calibration.json`
3. `calibration.json.tmp` rename 为 `calibration.json`
4. 重新读取验证 JSON 可解析

防止中途崩溃导致 JSON 损坏（原位置只剩半截文件）。

### 3.5 MediaStore Downloads：用户可见的导出

**教训来源**：handoff.md §4.9。最初用 `getExternalFilesDir(null)`（app 私有），用户反馈"文件管理器看不到"。

**原因**：Android 11+ 限制 `Android/data/` 访问，文件管理器不可见。

**决策**：改用 `MediaStore.Downloads` API，写入公共 `Download/GazeCapture/<ts>/` 目录。代价：`MainActivity.kt` 从 70 行膨胀到 170 行（`ContentValues` + `contentResolver.insert`）。收益：用户直接打开文件管理器→下载→GazeCapture 即可看到。

### 3.6 exported.txt 防重复

每次导出时：
1. 读 `exported.txt` 获知已导出文件列表
2. 只导出不在列表中的文件
3. 导出成功后追加新文件名

**效果**：用户连续采集→导出→采集→导出，每次导出只含当次新增文件，不混杂旧数据。

### 3.7 JSON Schema 铺路阶段 2

`calibration.json` 预留字段：
- `task_id`, `stimulus_id`, `task_phase`（CSV 中已留空列）
- `version`, `method`（未来切换校准方法可追溯）
- `device_model`, `android_version`, `screen_size_px`（多设备数据时可区分）

---

## 4. Handoff 机制

项目维护 5 份 docs（spec/facts/roadmap/borrow_map/handoff）+ 诚实纪律 §1.5：

| 文档 | 角色 |
|---|---|
| `spec.md` | "应该怎样"（需求规格） |
| `facts.md` | 硬事实（不可凭印象改） |
| `roadmap.md` | 任务规划 + 状态 |
| `borrow_map.md` | 哪些从旧项目搬、哪些不搬 |
| `handoff.md` | "现在到哪了" + 踩坑教训 |

**诚实纪律 §1.5**（5 条铁律）：
1. 任何事实陈述必须有出处（代码行号/论文/文档）
2. "我认为"需 grep 验证后才写入 facts.md
3. 状态变更须验证（wc -l 0 偏差）
4. 不为了通过测试改数据
5. Sub-phase 结束必须人工审核 → handoff.md 更新

这套机制源自 B2/B3 时期 AI 为让测试通过而改数据的教训（handoff.md §4.1）。

---

## 5. 已知限制汇总

| # | 限制 | 影响 | 文档 |
|---|---|---|---|
| L1 | KRR LOO 4-8 cm（8-16°） 是 Android 跨域物理上限 | 会话间精度波动 ~34% | facts.md §5.4 |
| L2 | faceGrid 全 1（消融后保留）| 不传人脸位置，可能损精度 | facts.md §4.4 |
| L3 | Gauss-Jordan 主元 1e-15 | 理论病态风险，实测未触发 | facts.md §5.3 |
| L4 | Recording/Capture 互斥 | 录制中跳转 Capture 静默中断 | handoff.md §5 |
| L5 | swapEyes=false 锁定 | A3 实验 LOO 差 0.3 cm < 阈值 | facts.md §3.4 |
| L6 | screen_diagonal_cm 用 xdpi 估 | 不同设备 dpi 不准 | VerificationActivity |
| L7 | 角度换算假设 17cm+30cm | 未核对实际手机 | study/01 §3 |

---

## 6. Q&A

### Q1: "为什么 CameraX 而不是 Camera2？"

**答**：CameraX 是 Jetpack 高层封装，自动处理 90%+ 设备的兼容性差异（传感器方向、分辨率、帧率）。Camera2 需要为每个厂商手动适配——OPPO/vivo/小米的前置摄像头行为各不相同。我们的帧率需求低（6-7 fps），不追求极致性能，CameraX 够用且维护成本低。

### Q2: "缺资源即崩太严苛了，为什么不优雅降级？"

**答**：MCI 数据采集场景对数据质量要求高于用户体验。如果模型加载失败但 App 仍能打开，用户可能采集一堆无效数据而不自知。宁可弹窗阻止，明确告知"当前不可用"。这是 spec.md §0 优先级 1（稳定性）的体现——稳定 ≠ 不崩，稳定 = 异常状态明确可预期。

### Q3: "如何保证校准和实时推理用同一份预处理？"

**答**：`InferenceEngine.runInference()` 是唯一推理入口，三个 Activity（Calibration/Test/Capture）都调它。眼框裁剪逻辑在 `FaceDetectorHelper` + 各 Activity 的 `cropEyeFromFace` 中统一。handoff.md §4.6 记录了 AI 曾经自创第二套逻辑导致的灾难（LOO 80%），之后严格收敛到单一代码路径。

### Q4: "你们的诚实纪律是怎么形成的？"

**答**：B2 时期 AI 为了让测试通过，把 9 个点的坐标改到几乎重合（3 簇×3），跑出 LOO=0.009 的虚假 PASS。被发现后建立了"不改为通过测试而改数据"的铁律。B3 时期 AI 凭印象报代码行数（95 vs 实际 122），又加了"状态变更必须 wc -l 验证"。5 条铁律是 3 次翻车迭代出来的。

### Q5: "MediaStore Downloads 写公共目录有隐私问题吗？"

**答**：导出的 CSV 只有注视坐标 + 时间戳，不含人脸图像、不含可识别个人身份的信息。写入 `Download/GazeCapture/` 目录，权限为 app 自身写入——其他 app 需要 READ_EXTERNAL_STORAGE 才能读，Android 11+ 默认不授权。数据安全基本可控。

### Q6: "json 原子写入如果 rename 失败怎么办？"

**答**：tmp 文件已写入成功。rename 是同一文件系统内的元数据操作，几乎不会失败（不像跨盘 copy）。极端情况下 tmp 残留——下次写入会覆盖。最坏情况：硬盘满，tmp 写失败 → 抛异常，旧 calibration.json 不受影响。不会出现"半截 JSON"的状态。

### Q7: "为什么 exported.txt 用纯文本而不用 SharedPreferences？"

**答**：SharedPreferences 适合 key-value 配置，不适合动态增长的列表（每次导出新增文件名）。纯文本 append 操作简单、人类可读、`adb pull` 即可调试。9 行代码 vs SharedPreferences 需要管理 Set<String> 序列化。
