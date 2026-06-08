# GazeCapture v2 — 应用功能规格 (spec.md)

> 本文是 gazev2 的**功能真相**。所有 UI、流程、数据格式以本文为准。
> 数学/代码层事实见 `facts.md`，借鉴清单见 `borrow_map.md`，实施节奏见 `roadmap.md`。
> 拟合不行时怎么分析数据见 `analysis/accuracy_diagnosis.md`。

---

## 0. 项目定位

| 维度 | 内容 |
|---|---|
| 名称 | GazeCapture v2 |
| 包名 | `com.example.gazev2` |
| 目录 | `E:\github\GazeCapture\gazev2\`（独立 git 仓库） |
| 模型 | 复用旧项目 iTracker TorchScript `model.pt`（不重训） |
| 父课题 | 多模态 MCI 筛查工具的眼动数据采集子任务 |
| 当前阶段 | 阶段 1：实时显示预测点 + 数据导出（非医学，仅看系统准确率） |
| 阶段 2 | 任务模板 + 动态刺激物（不在本规格内，仅"铺路约束"） |

## 1. 角色与场景

| 项 | 内容 |
|---|---|
| 主操作者 | 研究员（熟悉手机） |
| 被试 | MCI 候选老人（对手机不熟，耐心短） |
| 设备 | 一台 Android 手机，前置摄像头 |
| 屏幕方向 | **强制竖屏**（所有 Activity 锁 `portrait`） |
| 单次会话 | 一个被试一次完整流程 ≈ 3-5 分钟 |
| 数据归属 | 每次导出建一个子目录，研究员自己管被试 ID（命名规则 spec 不强制） |

## 2. 主页（MainActivity）

### 2.1 布局

```
┌──────────────────────────┐
│  GazeCapture v2          │
│                          │
│   [开始测试]              │
│                          │
│   [校准  ✅ 6% (0.8cm)    │ ← 状态内嵌
│         · 3 分前]         │
│                          │
│   [导出数据 (2 份)]       │ ← 待导出文件数内嵌
│                          │
└──────────────────────────┘
```

### 2.2 三个按钮的状态机

| 按钮 | 未校准 | 已校准、未测试 | 已测试、有待导文件 |
|---|---|---|---|
| 开始测试 | **禁用**（灰） | 可点 | 可点（可再测） |
| 校准 | "校准 ⚠️ 未完成" | "校准 ✅ <max%> (<cm>) · <相对时间>" | 同左 |
| 导出数据 | **禁用** | **禁用**（无文件） | "导出数据 (N 份)" |

校准按钮的状态文字组成：
- `<max%>`：LOO 残差 max 占屏幕对角线百分比（颜色阈值见 §3.3）
- `<cm>`：上述 max 的物理距离（用屏幕对角线 cm 反推）
- `<相对时间>`：自上次校准以来的人类可读时间（"3 分前"、"1 小时前"、"昨天"）

### 2.3 启动副作用（每次进 MainActivity）

| 步骤 | 任务 | 失败处理 |
|---|---|---|
| 1 | 加载 `model.pt`（assets → internal storage 复制 + `Module.load()`） | 弹窗"模型加载失败"，**禁用**主功能 |
| 2 | 加载 3 个 `mean_*.bin`，校验大小 == 602112 字节 | **任一失败**弹窗"资源缺失"，**禁用**主功能（严苛策略，不静默回退） |
| 3 | 申请摄像头权限 | 拒绝则弹窗"无摄像头权限"，**禁用**主功能 |
| 4 | 读 `internal/files/calibration.json` | 不存在或解析失败 → 视为未校准（不报错） |
| 5 | 扫描 `internal/files/recording_*.csv` 和 `capture_*.csv` 计数 | 0 个 → 导出按钮禁用 |

## 3. 校准流程

入口：主页【校准】按钮 → PositioningActivity → CalibrationActivity → 验证页 → 主页

### 3.1 PositioningActivity（头位准备）

```
┌──────────────────────────┐
│  请把脸放到框内           │
│                          │
│   ┌────────┐              │
│   │   📷  │              │
│   │  预览 │              │ ← 全屏前置摄像头预览
│   │       │              │   叠加人脸检测框
│   └────────┘              │
│                          │
│  ✅ 检测到人脸 (距离合适)  │ ← 实时状态文字
│                          │
│  [确认位置 → 开始校准]     │
└──────────────────────────┘
```

每帧任务（~30fps，仅 ML Kit，**不**跑模型）：

| 任务 | 通过条件 |
|---|---|
| ML Kit 异步人脸检测 | 连续 30 帧检测到人脸 |
| 距离判定 | 人脸框面积占画面 8-25% 视为合适，否则提示"靠近/远离" |
| 居中判定 | 人脸框中心距画面中心偏离 < 20% 宽，否则提示方向 |

**【确认位置】可点条件**：3 项**全部**通过且持续 1 秒。研究员点 → 进 CalibrationActivity。

### 3.2 CalibrationActivity（9 点采集）

```
┌──────────────────────────┐
│  ●(目标 1, 高亮)          │ ← 当前点放大、闪烁红色
│                          │
│       (其它点暗灰)        │
│                          │
│                          │
│                          │
│                          │
│  目标 1 / 9              │
│  已采: 0 / 8 帧          │
│                          │
│  [捕捉]   [下一点]        │
│  [取消校准]              │
└──────────────────────────┘
```

**关键 UI 规则（D+E 策略）**：
- 校准采集中**不画 gaze overlay**（避免被试盯红点不盯目标污染采集）
- 屏幕只有当前目标点高亮 + 9 点位置占位（dim 灰）+ 进度文字 + 按钮
- 摄像头预览**不显示**（与 PositioningActivity 不同）

**9 点位置**：屏幕 `(10%, 10%) (50%, 10%) (90%, 10%) (10%, 50%) (50%, 50%) (90%, 50%) (10%, 90%) (50%, 90%) (90%, 90%)`

**用户流程（手动两按钮，模仿旧系统）**：

```
循环 9 次（i = 1..9）：
  1. 高亮目标 i
  2. 用户盯目标 i 1-2 秒
  3. 用户点【捕捉】→ 按钮变灰 + 文字"捕捉中 (k/8)" → 自动采 8 帧 → 文字"已采 8/8 ✅"
  4. 用户点【下一点】→ 高亮目标 i+1，回到步骤 1
9 点全部完成 → 自动跳转到验证页（§3.3）
```

**每帧采集任务**（点【捕捉】后 8 帧）：

| 任务 | 描述 |
|---|---|
| CameraX 取帧（YUV_420_888） | `ImageAnalysis` 回调 |
| YUV→RGB Bitmap | `YuvToRgbConverter` |
| ML Kit 人脸检测（协程） | 失败该帧丢弃，不计入 8 帧 |
| 裁剪 face / leftEye / rightEye → 224×224 | 见 facts.md §3 ML Kit 语义注意 |
| 减 mean image（per-pixel） | facts.md §2 锁死 |
| 模型 forward → (px_cm, py_cm) | parse_ok 检查（NaN/Inf 拒收） |
| 写入该点的 raw_samples 缓冲 | 8 帧每帧一行 |

**8 帧聚合**：取 8 帧 (px_cm, py_cm) 的 **median**（不是 mean，抗外点），作为该点的代表 (px_cm, py_cm)。同时**保留全 8 帧原始数据**写入 `calibration.json`（用于离线复算 KRR / 调 γ λ）。

**特殊情况**：
- 用户【捕捉】后 8 帧中 < 4 帧人脸检测成功 → 弹窗"采集失败：检测不稳定，请重采"，本点重置回 0 帧
- 用户重复点【捕捉】 → 第二次直接覆盖第一次的 8 帧（用最新一次）
- 用户点【下一点】但当前点未采 → 弹窗"请先捕捉本点"，不允许跳过
- 【取消校准】 → 弹确认框，确认后丢弃所有采集数据，回主页（旧 calibration.json 不动）

### 3.3 校准验证页

9 点采完后**立即拟合 KRR + 算 LOO 残差**，跳转此页。

```
┌──────────────────────────┐
│  ●←gaze 实时跟随          │ ← E 部分：本页起 gaze overlay 开始画
│                          │
│            (4 角验证点)   │
│                          │
│                          │
│                          │
│ 校准结果                  │
│ max 残差: 6.2% (0.82 cm) │ ← 颜色：绿/黄/红
│ mean 残差: 4.1% (0.54cm) │
│                          │
│ [保存并返回]  [重做校准]   │
└──────────────────────────┘
```

**残差颜色阈值（X 方案）**：
- max < 12% → **绿** "校准合格"
- 12% ≤ max ≤ 25% → **黄** "够用，可以接受"
- max > 25% → **红** "残差过大，建议重做"

**残差不强制门控**：用户可在任何颜色下点【保存并返回】。颜色仅作建议。

**用户主观验证（4 角）**：屏幕 4 角各画一个小灰圈。被试依次盯每个角，研究员观察 gaze overlay 是否大致对应。这一步**不**写数据，仅人工判断。

**【保存并返回】副作用**：
1. **删除**旧 `calibration.json`（如存在）
2. 写新 `calibration.json`（schema 见 §6.1）
3. 跳回主页，校准按钮状态文字刷新

**【重做校准】副作用**：
1. 丢弃当前 9 点采集数据 + 临时 KRR 参数
2. 旧 `calibration.json` **不动**
3. 跳回 PositioningActivity 重头来

### 3.4 KRR 拟合失败的严苛策略

KRR 数学细节见 `facts.md §1`。失败处理：

```
拟合期：(K + λI)⁻¹ 计算后任一 α 出现 NaN/Inf
  → 弹窗"校准失败：数值异常，请重做"
  → 不写 calibration.json
  → 回主页（旧 JSON 不动）

验证期：LOO max > 50%
  → 弹窗"校准残差过大 (XX%)，数据不可用，建议重做"
  → 用户可选【重做】或【强制保留】
  → 强制保留时仍写 KRR 参数到 JSON，validation_status="POOR"
```

**铁律**：JSON 里 `method` 字段**永远是 "krr"**，不存在 "affine_fallback"、"minmax_fallback" 等退化值。如果将来需要 Affine，那是新阶段决策。

## 4. 测试流程

入口：主页【开始测试】 → TestActivity → 主页

### 4.1 TestActivity（测试主页）

```
┌──────────────────────────┐
│        ●←gaze 实时跟随    │ ← 永远在画
│                          │
│                  ┌──┐    │
│                  │📷│    │ ← 右上角 80×80 摄像头预览
│                  └──┘    │   叠加人脸框（debug 用）
│                          │
│                          │
│ FPS:28 延迟:35ms 检测:✅  │
│ 状态：未录制               │ ← 或"录制中 · 1242 帧"
│                          │
│ [开始录制] [捕捉 9 点]    │
│ [完成]                    │
└──────────────────────────┘
```

**实时显示链路**（每帧）：

```
CameraX 帧 → ML Kit 检测 → 裁剪 → 模型 forward → (px_cm, py_cm)
  → KRR 映射 → (mapped_x, mapped_y) px
  → EMA 平滑 (α=0.3) → (smoothed_x, smoothed_y) px
  → GazeOverlayView 立即重绘红点
```

典型延迟 30-50 ms（与旧系统一致）。

### 4.2 录制行为（手动）

| 状态 | 触发 | 行为 |
|---|---|---|
| 未录制 | 进入页面默认 | 不写 CSV，仅画 overlay |
| 录制中 | 点【开始录制】 | 按钮变【停止录制】，开始每帧写一行到 internal `recording_<ts>.csv` |
| 停止 | 点【停止录制】 | 关闭文件，按钮变回【开始录制】，可再次开始（产生**新**文件，多段录制） |
| 退出 | 点【完成】 | 若正在录制先停止，再返回主页 |

**多段录制**：一次会话可产生多份 `recording_*.csv`，每份独立。

**注意**：录制时**不**做磁盘空间检查（阶段 1 简化）。理论上一份 5 分钟录制 ~1800 行 < 200 KB，不会爆。

### 4.3 捕捉 9 点子流程

入口：测试页【捕捉 9 点】按钮，**任何时候**可点（录制中也可，互不影响）。

**与校准的差异**：

| 项 | 校准 | 测试页捕捉 9 点 |
|---|---|---|
| 触发 | 主页【校准】 | 测试页【捕捉 9 点】 |
| 推进方式 | 手动【捕捉】+【下一点】 | **自动**：高亮→1.5 秒缓冲→自采 8 帧→自动跳下一点 |
| gaze overlay | 不画（D 部分） | 不画（同 D 逻辑） |
| 摄像头预览 | 不显示 | 不显示 |
| 写文件 | `calibration.json`（覆盖式） | `capture_<ts>.csv`（追加式，每次新文件） |
| 完成后 | 跳验证页 | 显示 5 秒提示 → 回测试页 |

```
┌──────────────────────────┐
│ ●(目标 i, 高亮)           │
│                          │
│       (其它点暗灰)        │
│                          │
│                          │
│  目标 i / 9              │
│  自动采集中 (k/8)         │
│                          │
│  [取消捕捉]              │
└──────────────────────────┘
```

**完成提示**（5 秒，可点击关闭）：
```
┌──────────────────────────┐
│   本次捕捉精度            │
│                          │
│   max: 8.4% (1.1 cm)     │ ← 用刚采的 9 点对照 KRR 算
│   mean: 5.2% (0.7 cm)    │
│                          │
│   [知道了]                │
└──────────────────────────┘
```

5 秒后或点【知道了】 → 回测试页，gaze overlay 恢复实时显示。

**【取消捕捉】**：丢弃当前部分采集数据（已采的点也不写文件），回测试页。

## 5. 导出流程

入口：主页【导出数据】按钮。

### 5.1 导出动作

```
点【导出数据】
  ↓
建子目录：/sdcard/Documents/GazeCapture_v2/<导出 ts>/
  ↓
复制以下文件到子目录：
  - 所有 internal/files/recording_*.csv
  - 所有 internal/files/capture_*.csv
  - internal/files/calibration.json → 重命名为 calibration_snapshot.json
  ↓
Toast 显示"已导出至 .../<导出 ts>/"
  ↓
internal storage **不清**（保留以便再次导出）
```

### 5.2 子目录结构示例

```
/sdcard/Documents/GazeCapture_v2/
├── 20260602_153012/                       ← 第一次导出
│   ├── recording_20260602_143012.csv
│   ├── recording_20260602_144530.csv
│   ├── capture_20260602_143345.csv
│   ├── capture_20260602_144812.csv
│   └── calibration_snapshot.json
└── 20260602_161045/                       ← 第二次导出（包含上面所有 + 新增）
    └── ...
```

每次导出**全量复制**，不增量。这样每个子目录都是自洽快照——分析时不依赖其它目录。

### 5.3 不导出的内容

- 设置项 / app preferences
- logcat（要专门用 `adb logcat` 抓）
- 模型 / mean image（assets 里）

### 5.4 失败处理

- 公共目录无写权限 → 弹窗"导出失败：无存储权限"，不破坏 internal
- 子目录已存在（极小概率，timestamp 撞到秒级） → 加 `_2` 后缀重试

## 6. 数据格式

### 6.1 calibration.json

唯一一份，路径 `internal/files/calibration.json`。

```json
{
  "version": "v1.0",
  "calibrated_at": "2026-06-02T15:30:12+08:00",
  "method": "krr",
  "screen_size_px": [1080, 2400],
  "screen_diagonal_px": 2632,
  "screen_diagonal_cm": 13.7,
  "device_orientation": "portrait",
  "device_model": "<Build.MODEL>",
  "android_version": "<Build.VERSION.RELEASE>",

  "krr_params": {
    "gamma": 0.0412,
    "lambda": 0.0089,
    "alpha_x": [9 个 float],
    "alpha_y": [9 个 float],
    "support_vectors_cm": [
      {"px_cm": -3.21, "py_cm": -1.85},
      "...共 9 个"
    ]
  },

  "calibration_targets_px": [
    {"target_idx": 0, "x": 108, "y": 240},
    "...共 9 个，按屏幕 10/50/90 × 10/50/90 顺序"
  ],

  "raw_samples": [
    {
      "target_idx": 0,
      "frames": [
        {"frame_id": 142, "px_cm": -3.18, "py_cm": -1.82, "face_x": 245, "face_y": 380, "face_w": 280, "face_h": 280, "parse_ok": true},
        "...共 8 帧"
      ]
    },
    "...共 9 个目标"
  ],

  "validation": {
    "loo_residuals_px": [9 个 float],
    "loo_mean_px": 108.5,
    "loo_max_px": 163.2,
    "loo_mean_pct": 4.12,
    "loo_max_pct": 6.20,
    "loo_mean_cm": 0.54,
    "loo_max_cm": 0.82,
    "validation_status": "OK"
  }
}
```

`validation_status` 三态：`OK`（max < 12%）/ `MARGINAL`（12-25%）/ `POOR`（强制保留时 max > 50%）。

### 6.2 recording_*.csv

文件名 `recording_<yyyyMMdd_HHmmss>.csv`，每帧一行。

| 列名 | 类型 | 说明 |
|---|---|---|
| timestamp_ms | long | `System.nanoTime() / 1_000_000`，单调递增 |
| frame_id | long | 应用启动后帧序号 |
| raw_px_cm | float | 模型输出 X（cm） |
| raw_py_cm | float | 模型输出 Y（cm） |
| mapped_x_px | int | KRR 映射后屏幕坐标 X |
| mapped_y_px | int | 同上 Y |
| smoothed_x_px | int | EMA 平滑后 X |
| smoothed_y_px | int | EMA 平滑后 Y |
| parse_ok | bool | 模型输出非 NaN/Inf |
| face_x | int | ML Kit 人脸框 left |
| face_y | int | top |
| face_w | int | width |
| face_h | int | height |
| left_eye_x | int | ML Kit `LEFT_EYE` landmark X |
| left_eye_y | int | 同上 Y |
| right_eye_x | int | `RIGHT_EYE` X |
| right_eye_y | int | 同上 Y |
| detect_source | string | "mlkit_media" / "mlkit_bitmap" / "reused" / "no_face" |
| smoothing_alpha | float | 当前 EMA α（默认 0.3） |
| task_id | string | **阶段 1 留空**，阶段 2 用 |
| stimulus_id | string | **阶段 1 留空** |
| task_phase | string | **阶段 1 留空** |

**CSV 写入规则**：
- 字段中**严禁逗号**，写入前 `,` 替换为 `;`（旧系统 P0-3 修过这个 bug，不要重蹈）
- 编码 UTF-8 with BOM（Excel 友好）
- 表头第一行
- `bool` 写 `true`/`false`，`null` 写空字符串

### 6.3 capture_*.csv

文件名 `capture_<yyyyMMdd_HHmmss>.csv`，每个目标 8 行，9 个目标共 72 行。

`recording_*.csv` 的全部字段 +：

| 列名 | 类型 | 说明 |
|---|---|---|
| target_idx | int 0-8 | 当前目标点编号（采集顺序） |
| target_x_px | int | 目标屏幕坐标（ground truth）X |
| target_y_px | int | 同上 Y |

## 7. 严苛策略汇总（不可改）

1. **缺资源即崩**：3 个 mean_*.bin 任一缺失或大小不对 → 主功能禁用，不静默回退到 per-channel mean。
2. **KRR 失败不静默**：拟合数值异常或 LOO max > 50% → 必须用户决策，不偷换 Affine。
3. **calibration.json 唯一**：覆盖式，先 delete 再 write。绝不允许两份并存。
4. **method 永远 "krr"**：JSON 里 method 字段不能出现 "affine_fallback" 等退化值。
5. **NaN/Inf 短路**：所有 min/max 累积 + reduction 前 `isFinite()` 检查（旧 P0-1 的教训）。
6. **CSV 字段无逗号**：写入前 `,` → `;`（旧 P0-3 的教训）。
7. **assets 双副本同步**：`models/` 是源，`gazev2/app/src/main/assets/` 是运行时副本，更新模型时两边都改，否则 APK 打包用旧版。
8. **录制必须用 `System.nanoTime()`**：不用 `currentTimeMillis()`（系统时间调整会破坏跨帧差）。

## 8. 阶段 1.5 延后扩展（不在当前实施范围）

记录在此占位，B5 完成后再启动。

### 8.1 轨迹回放

主页加按钮（或集成进【导出数据】侧栏）：

```
[查看历史录制]
  ↓
列出 internal storage 所有 recording_*.csv（按时间倒序）
  ↓
选其中一份 → 回放页：
  - 屏幕全黑/淡灰背景
  - 按 CSV timestamp_ms 顺序，每帧画一个 gaze 红点
  - 暂停/快进/慢放（1× / 2× / 4×）
  - 顶部进度条（当前帧 / 总帧数）
  - 可选：拖尾轨迹（最近 30 帧画线）
```

阶段 2 的"刺激物分析"会复用此回放器，是合理投资。

## 9. 阶段 2 边界（明确不做的事）

阶段 1 不实现下列功能，但**铺路约束**已写入数据/模块设计：

- 任务模板系统（task_id / stimulus_id / task_phase 字段已留空）
- 刺激物渲染（图片 / 视频按顺序播放）
- 离线轨迹分析工具（仅做轨迹回放，不做模式识别）
- 多用户/被试 ID 系统（研究员自己用文件夹命名管）
- 横屏（强制竖屏）
- 网络上传（仅本地导出）

## 10. 阶段 1 验收清单

按工具取向，不按论文：

| 项 | 标准 |
|---|---|
| 启动 → 校准 → 测试 → 导出 | 不闪退、不卡死 |
| 9 点校准能完成 | 残差能算出（不强求 < 12%） |
| 实时预测持续 ≥ 5 分钟 | 不内存泄漏 |
| EMA 平滑后视觉稳定 | 主观可读，不剧烈抖 |
| 录制 + 导出 | adb pull 拿到完整 CSV，无错位 |
| 同被试 2 次校准 | 残差差异 < 50%（重测一致性） |
| 捕捉 9 点 | 与校准 LOO 数量级一致（差异 < 100%） |

---

阅读顺序：本文 → `facts.md` → `borrow_map.md` → `roadmap.md` → 实施。
精度问题诊断：随时查 `analysis/accuracy_diagnosis.md`。




