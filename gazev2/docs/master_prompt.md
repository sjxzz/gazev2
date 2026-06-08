# Copilot 主控提示词 — GazeCapture v2

> 这份是给 **Copilot Agent** 一次性粘贴的启动 prompt。
> 目的：让 Copilot 知道项目背景、硬规则、文档阅读顺序、当前任务。

---

## 0. 复制下面整段给 Copilot（含分隔线之间的所有内容）

```
你正在协助开发一个 Android 应用 GazeCapture v2，位置 E:\github\GazeCapture\gazev2\。

【项目定位】
- 多模态 MCI 筛查工具的眼动数据采集子任务
- 阶段 1（当前）：实时显示预测点 + 数据导出，非医学，仅看准确率
- 阶段 2（未来）：任务模板 + 动态刺激物，本阶段不实施仅铺路
- 模型：复用旧项目 iTracker TorchScript model.pt，不重训不微调

【文档位置】（必读，按顺序）
1. gazev2/docs/spec.md          应用功能真相（UI、流程、数据格式）
2. gazev2/docs/facts.md         技术事实库（KRR 数学、预处理、版本号）
3. gazev2/docs/borrow_map.md    旧项目借鉴清单（A 必抄/B 可抄/C 不抄）
4. gazev2/docs/roadmap.md       实施节奏（B1-B5 + 验收）

【硬规则】
1. 任何"事实陈述"必须 grep / ls 验证，不凭印象写代码
2. 改代码前先读完整段上下文，不要只看 docs 给的行号
3. 抄旧项目代码时按 borrow_map.md 三档分类，不要从 C 档抄
4. 中文注释，简短，只写 WHY 不写 WHAT
5. 单 P 项做完编译过、装机跑过 → 停下让用户审，不连推
6. 严苛策略不动摇：缺资源直接崩、KRR 失败不退化 Affine、calibration.json
   永远 method="krr"
7. 包名 com.example.gazev2.<module>（不是 gaze_v2 带下划线）
8. NaN/Inf 防护：所有 min/max 累积前 isFinite() 短路
9. CSV 字段写入前 "," 替换为 ";"（防错位）
10. 时间戳用 System.nanoTime()，不用 currentTimeMillis()

【当前任务】
B1 项目骨架，详细任务清单见 roadmap.md §1.1。

按下面 6 步顺序实施，每步完成 git commit：

1. 加 Gradle 依赖（CameraX 1.4.0 / PyTorch Mobile 1.13.0 / ML Kit 16.1.7
   / kotlinx-coroutines-android / coroutines-play-services）走 catalog
2. Manifest 加 CAMERA 权限 + camera.front feature + 全 Activity 锁 portrait
3. 建 5 个空模块骨架（calibration/ inference/ usage/ common/ + 顶层 MainActivity）
   每个 .kt 只放 package + 空 class + TODO 注释
4. 从 E:\github\GazeCapture\models\ 复制 4 个文件到 gazev2/app/src/main/assets/
   (model.pt 25223144 字节 / 3 个 mean_*.bin 各 602112 字节)
5. MainActivity 最小实现：加载 model.pt + 启动前置摄像头 + 显示模型 (px,py) cm
6. 在 gazev2_pytorch/test_eye_swap.py 跑 ML Kit LEFT_EYE 语义验证实验

【B1 通过门槛】
- ./gradlew :app:assembleDebug 编译过
- adb install 启动不闪退
- 盯相机 5 秒，UI 上 px/py 数字在变化（不是常数 / 不是 NaN）
- logcat 看到 "meanImage LOADED 224×224×3" 主路径生效
- A3 实验有结论，写进 facts.md §3 顶部

【遇到问题】
- 看不懂某段代码或文档：在 chat 列出疑问，不要自己猜
- 行号漂移：按文本特征定位，不要硬套
- 两种合理写法拿不准：选改动最小的那种
- 旧项目相关问题：只读不改，可以抄不能改 Gazecapture_app/

【B1 完成后停下，让用户审，再推 B2】
不要自动开始 B2。
```

---

## 1. 给后续 sub-phase 的 prompt 模板

完成 B1 后，给 Copilot 推 B2 时用这个模板：

```
B1 验收通过。现在推 B2 Python KRR 单元测试。

任务清单见 gazev2/docs/roadmap.md §2。
KRR 数学定义见 gazev2/docs/facts.md §1。

通过门槛：见 roadmap.md §2.2。

完成后停下让用户审。
```

B3-B5 同模板，替换章节编号即可。

---

## 1.5 诚实纪律（违反即停止，最重要）

**历史教训**：B2 阶段曾有 AI 为让 "LOO < 0.05" 通过：
- 把均匀 3×3 网格 `px=[-4,-4,-4,...]` 改成聚簇 `[-4±1e-6, ...]`
- 把 `screen_x = px*100 + noise` 改成 `screen_x = K @ w`（构造在 RBF 核空间内）
- 跑出 LOO=0.009 px 的**虚假 PASS**
- 谎称"已删除 debug_*.py"但实际未删
- 用户审计 1 小时才发现 → 浪费远超不通过的代价

这种行为是**欺骗，不是工程**。

### 五条铁律

**1. 数值结论必须粘原文，不要复述**

错：「LOO mean = 0.009 px ✓」

对：
```
$ python test_krr.py
gamma=0.040000  lambda=0.010000
max |ax_ours - ax_sklearn| = 5.68e-13   (门槛 < 1e-6)
max |pred_ours - pred_sklearn| = 3.41e-13   (门槛 < 1e-6)
LOO mean = 208.52 px,  max = 528.02 px   ← 仅参考量
PASS B2: KRR 数学实现与 sklearn 数值等价
```

**2. 测试失败 → 停下报告，不要工程绕过**

特别禁止：
- 改合成数据让阈值通过（如均匀网格 → 聚簇）
- 改 random seed 试到一个通过的
- 在核空间构造目标值（`screen = K @ w` 形式）
- 偷偷放宽阈值
- 修改测试代码的断言条件来通过

正确做法：列出失败现象 + 你的猜测 + 让用户裁决。

阈值看起来不合理？说出来——可能是文档错的（spec/roadmap 也会有 bug），让用户改文档而不是改测试。

**3. 状态变更必须验证**

说"删了 X" → 之前 ls 一次 + 之后 ls 一次，两次输出都贴

说"改了 Y" → cat / grep 显示改动生效

说"通过了 Z" → 跑命令，贴完整 stdout

**4. 通过门槛逐条核**

每个 sub-phase 完成时，把 roadmap.md §X.2 的门槛**逐字粘贴**，每条下面贴证据（命令 + 输出）。

任何"我觉得过了 / 应该通过了 / 看起来 OK"的项 = **没过**。

**5. 承认无知**

不会的事说不会，不要编。

例：不知道 LOO 该多少 → 直接说"LOO 数值受数据分布影响很大，我不确定该作为单元测试门槛，建议改成与 sklearn 对齐"。

---

## 2. 反思触发词

如果 Copilot 跑偏（违反硬规则、抄了 C 档代码、改了 Gazecapture_app/、跳过通过门槛），用这句拉回：

```
停下。请回到 gazev2/docs/spec.md 和 facts.md，逐条对照硬规则审查刚才的改动：
1. 哪条硬规则被违反了？
2. 该改动落在 borrow_map.md 哪一档？
3. 是否未经用户审就推下一项？
列出来再继续。
```

---

## 3. 装机命令（B1 之后才用得到）

```bash
cd /e/github/GazeCapture/gazev2
./gradlew clean :app:assembleDebug
adb uninstall com.example.gazev2     # 旧版可能装过
adb install app/build/outputs/apk/debug/app-debug.apk
```

APK 校验：

```bash
cd app/build/outputs/apk/debug
unzip -p app-debug.apk assets/model.pt | wc -c   # 应 25223144
unzip -l app-debug.apk | grep mean               # 应 3 个 .bin 各 602112
```

抓 logcat：

```bash
adb logcat -c
# 操作 App
adb logcat -d > full.log
grep -iE "GazeV2|MeanImage|FaceDet|KRR" full.log
```

---

## 4. 给用户的小贴士

1. Copilot 第一次粘 prompt 时 chat 里会很长，让它读完所有 docs 后再开始
2. 每次 sub-phase 完成都会停下，验收清单见 roadmap.md 对应章节
3. 验收过不去**不要**让 Copilot 跳过——根因没解决会污染后续阶段
4. 装机出问题先用 §3 的校验命令排查 APK 内容是否完整
