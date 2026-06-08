# GazeCapture v2 — 精度诊断手册 (accuracy_diagnosis.md)

> 当**实时预测不准** / **校准残差大** / **测试 gaze overlay 抖** 时，按本文流程查。
> 本文是诊断手册（"如何分析"），不是修复方案（"如何改"）。
> 修复决策需要数据支持——本文先教你怎么拿数据、怎么读数据。

---

## 0. 谁该读这个文档

- 研究员：发现实时预测不准时，按 §3 流程拿数据
- AI 助手（Copilot / Claude）：被指派"分析为什么不准"任务时，按 §4 决策树
- 你（项目负责人）：把残差异常的报告交给 AI 之前，先按 §1 看数据有哪几层

---

## 1. 三层数据源（先理解再操作）

App 产生 4 种数据。**校准 JSON 不是分析准不准的主角**——它的 LOO 残差只是"自洽信号"，因为 KRR 在 9 点上数学上完美拟合，LOO 是唯一信号。**capture_*.csv 才是真正的泛化误差**——它是校准完之后**新采**的带 ground truth 数据，KRR 没见过这些数据。

| 数据 | 路径 | 含 ground truth | 回答什么问题 |
|---|---|---|---|
| `calibration.json` | 子目录里 `calibration_snapshot.json` | 有（9 点校准时盯了已知点） | KRR 拟合自洽吗？哪个校准点采集时被试不配合？ |
| `capture_*.csv` | 子目录里 | 有（9 点结构化捕捉时盯了已知点） | KRR 能泛化吗？校准完几分钟后还准吗？ |
| `recording_*.csv` | 子目录里 | **无**（自由测试） | 抖动、突跳、跨帧稳定性的定性观察 |
| `logcat` | 用 `adb logcat` 抓 | — | 工程问题（mean image 没加载？检测失败率高？） |

### 1.1 关键认识

- `calibration.json` 的 LOO 残差**只反映校准点本身的自洽性**，不反映模型泛化能力
- `capture_*.csv` 与 `calibration.json` 都是 9 点带 gt，但 capture 是**校准完之后**采的，没参与 KRR 拟合
- 比较两者残差量级：
  - capture 残差 ≈ calibration LOO → KRR 泛化正常
  - capture 残差 >> calibration LOO → KRR 不泛化（头位/光线漂了）
  - capture 残差 ≈ 0（极小概率）→ KRR 完美

---

## 2. 数据获取（adb 命令）

### 2.1 完整导出（推荐）

App 内点【导出数据】→ `/sdcard/Documents/GazeCapture_v2/<导出 ts>/` 子目录已建好。

```bash
cd /e/github/GazeCapture/gazev2
adb pull /sdcard/Documents/GazeCapture_v2/ ./adb_export/
```

会拿到所有历史导出，包括 calibration_snapshot.json + recording_*.csv + capture_*.csv。

### 2.2 临时直拉 internal storage（debug 包）

如果用户没点【导出】，但你急着要数据：

```bash
adb shell "run-as com.example.gazev2 ls files/"
adb shell "run-as com.example.gazev2 cat files/calibration.json" > calibration.json
adb shell "run-as com.example.gazev2 cat files/recording_<ts>.csv" > recording.csv
```

（仅 debug build 可用 `run-as`）

### 2.3 logcat 关键 tag

```bash
adb logcat -c                                     # 先清
# 在 App 里复现问题
adb logcat -d > full_logcat.log                   # dump 一次
grep -iE "GazeV2|MeanImage|FaceDet|KRR|InferEng" full_logcat.log > relevant.log
```

| Tag 关键词 | 说明 |
|---|---|
| `meanImage LOADED` | mean image 主路径生效 |
| `MeanImageMissing` | 资源缺失（A1 严苛崩溃路径） |
| `FaceDet detect failed` | ML Kit 检测失败 |
| `KrrFitException` | KRR 数值异常 |
| `parse_ok=false` | 模型输出 NaN/Inf |

---

## 3. 症状 → 优先看哪份数据

| 症状 | 第一查 | 第二查 |
|---|---|---|
| 启动闪退 | logcat（找 FATAL EXCEPTION） | — |
| 校准时无法【捕捉】成功（"采集失败：检测不稳定"） | logcat（FaceDet 失败率） | recording_*.csv（看 detect_source） |
| 校准 LOO 残差 max > 25% | calibration.json（看 9 点 raw_samples 哪个点散布大） | recording_*.csv（看模型 raw 输出抖不抖） |
| 校准 LOO 残差小但测试 overlay 不准 | capture_*.csv（与 calibration.json 对比） | — |
| 测试 overlay 抖动剧烈 | recording_*.csv（raw vs smoothed 对比） | — |
| 测试 overlay 突跳到屏幕边缘 | recording_*.csv（找 parse_ok=false 帧） | logcat（NaN 来源） |
| 测试 overlay 跟动有滞后 | recording_*.csv（看 EMA α 是否过低） | — |

---

## 4. 诊断决策树（详细版）

### 4.1 现象：测试时 gaze 红点跟得不准

```
第一查 calibration.json
  ├─ LOO max > 25% → 校准本身就废 → 重做校准
  │   └─ 重做后仍 > 25% → 看 raw_samples 9 个点：
  │       ├─ 某点 8 帧 px_cm 标准差 > 0.5 cm → 该点采集时被试没盯
  │       │   → 单独重采该点（spec.md 暂未支持，需扩展功能）
  │       │   或直接整个重做并叮嘱被试
  │       └─ 9 点都散布合理 → 模型本身在该被试上不稳
  │           → 检查光线 / 头位距离 / 是否戴眼镜遮挡
  │
  ├─ LOO mean < 10% 但 max 25% → 某个点偏离严重
  │   └─ 看 loo_residuals_px 找出哪一点
  │       → 该点位置在屏幕哪？（角点 vs 中心）
  │       → 角点偏大可能是模型 cm 输出在边缘视角不准
  │
  └─ LOO mean+max 都 OK（< 12%）→ 校准本身没问题，往下看

第二查 capture_*.csv
  ├─ capture 误差 ≈ calibration LOO（差异 < 50%）
  │   → KRR 泛化正常，但模型本身 cm 输出有问题
  │   → 看 recording 抖动（§4.2）+ logcat 检测成功率
  │
  ├─ capture 误差 >> calibration LOO（差异 > 100%）
  │   → KRR 不泛化（校准时和测试时模型输出漂了）
  │   → 几个可能：
  │       a. 被试头位变了 → 看 capture 的 face_x/y/w/h 与 calibration raw_samples 对比
  │       b. 光线变了 → 主观判断 + 重做 capture
  │       c. 检测反复抽风 → logcat detectExceptions 计数
  │   → 在测试中**多次**【捕捉 9 点】看时间趋势
  │
  └─ capture 误差 ≈ 0（< calibration LOO 一半）
      → KRR 看起来完美，但用户"觉得"不准
      → 主观感受问题：可能 EMA 滞后 → 调小 α 试试
      → 或显示的是平滑后坐标，与模型实时不一致

第三查 recording_*.csv
  ├─ raw px_cm 跨帧标准差 > 1 cm → 模型不稳定
  │   → 看 logcat 检测有没 miss
  │   → 看 face_x/y 跨帧抖不抖（应该 < 5 px 跨相邻帧）
  │
  ├─ smoothed_x 与 mapped_x 差距大但不滞后 → EMA α 太大（应该是滞后才对）
  ├─ smoothed_x 显著滞后于 mapped_x → α 太小
  └─ 突跳（一帧从屏幕一头到另一头）→ parse_ok=false 漏防
```

### 4.2 用 Python 快速分析（B5 后写一个标准脚本）

放在 `gazev2_pytorch/analyze.py`（或 `tools/analyze.py`），约 100 行。

```python
import json
import pandas as pd
import numpy as np

# 1. 校准自洽
cal = json.load(open('calibration_snapshot.json'))
print("LOO mean/max:", cal['validation']['loo_mean_pct'], cal['validation']['loo_max_pct'])

# 2. 校准 9 点散布
for tgt in cal['raw_samples']:
    pxs = [f['px_cm'] for f in tgt['frames']]
    pys = [f['py_cm'] for f in tgt['frames']]
    print(f"target {tgt['target_idx']}: px std={np.std(pxs):.3f}cm py std={np.std(pys):.3f}cm")

# 3. capture 泛化误差
cap = pd.read_csv('capture_<ts>.csv')
errors_px = []
for tgt_idx in range(9):
    sub = cap[cap['target_idx'] == tgt_idx]
    pred_x = sub['mapped_x_px'].median()
    pred_y = sub['mapped_y_px'].median()
    gt_x = sub['target_x_px'].iloc[0]
    gt_y = sub['target_y_px'].iloc[0]
    err = np.sqrt((pred_x - gt_x) ** 2 + (pred_y - gt_y) ** 2)
    errors_px.append(err)
diag = np.sqrt(cal['screen_size_px'][0] ** 2 + cal['screen_size_px'][1] ** 2)
print(f"capture max%: {max(errors_px) / diag * 100:.2f}")
print(f"capture mean%: {np.mean(errors_px) / diag * 100:.2f}")

# 4. recording 抖动
rec = pd.read_csv('recording_<ts>.csv')
print(f"raw px std: {rec['raw_px_cm'].std():.3f}cm")
print(f"smoothed std: {rec['smoothed_x_px'].std():.1f}px")
print(f"parse_ok rate: {rec['parse_ok'].mean():.3%}")
```

---

## 5. 与 calibration.json LOO 的关系（重要细节）

为什么 `calibration.json` 的 LOO 不能直接当"系统准确率"？

**LOO 是"留一交叉验证"——用 8 个点拟合，预测被留的第 9 个点**。这给的是"如果我没见过这个点，我能多准"的估计。但 LOO 有两个局限：

1. **它仍然是从校准时刻的 9 点估算**——校准过去了 5 分钟、被试动了头，模型 cm 输出已经漂了，LOO 完全不知道
2. **它对 9 点位置敏感**——9 点是 3×3 网格固定，LOO 测的是"网格内插值能力"，不测"网格外推"

**capture_*.csv 弥补这两点**：
- 时间维度上：capture 是校准之后采的，能看出漂移
- 空间维度上：capture 用同 9 点位置（spec 锁死），但**多帧**采集（每点 8 帧），残差是实采均值

所以**结论**：
- 校准合格信号 = LOO max < 12%（绿）
- 测试合格信号 = capture max% < 1.5 × calibration LOO max%
- 真实准确率 = capture 残差（不是 LOO 残差）

---

## 6. 阶段 2 增强建议（不在阶段 1 实施）

未来可加的诊断功能：

- 录制时实时显示"上次 capture 距今 N 分钟"
- 自动每 2 分钟弹一次"建议捕捉 9 点验证一下"
- recording 里加 `head_pose_pitch / yaw / roll` 字段（用 ML Kit Face 提供的 EulerAngles）—— 给后期分析"头位变化与精度"的相关性

不在阶段 1 做，仅记录在此供阶段 2 参考。

---

## 7. 给 AI 的硬规则

1. **先看 §1 三层数据，再下结论**——不要只看 LOO 就说"校准不行"
2. **对比要量化**——"capture 比 calibration 大很多" 不算分析，"capture max 18%、calibration LOO max 6%、差异 200%" 才算
3. **logcat 要抓**——纯看 CSV 数字看不出来工程问题
4. **症状 → 数据 → 假设 → 修复方案** 四步走，不能跳
5. **修复方案要回到 spec.md / facts.md 找依据**，不要凭印象

---

## 8. 与 spec.md 的对应

| 本文章节 | spec.md 章节 |
|---|---|
| §1 三层数据 | §6 数据格式 |
| §3 症状对照 | §3.4 严苛策略 + §4.3 捕捉 9 点 |
| §4 决策树 | §3.3 残差颜色阈值 |
| §5 LOO vs capture | §4.3 子流程设计意图 |
