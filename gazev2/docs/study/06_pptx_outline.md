# 06 — 答辩 PPT Outline（三版本）

> 基于 `gazev2/docs/study/01-05` 五份文档（~1080 行，37 个 Q&A）生成。
> 本文是 outline，不是最终 PPT——确认结构后再用 pptx skill 实现。

---

## 图清单（需提前准备 / 截屏）

| 编号 | 图描述 | 来源 |
|---|---|---|
| fig_01 | 系统整体架构图（手机→CameraX→ML Kit→iTracker→KRR→屏幕坐标） | 自绘（draw.io / Mermaid） |
| fig_02 | GazeCapture 数据采集示意（13 点 + 前置摄像头） | 论文 Fig.2 或自绘 |
| fig_03 | iTracker 四路网络拓扑图（ASCII 转正式图） | study/02 §1 |
| fig_04 | 卷积主干层明细表（11×11→5×5→3×3→1×1） | study/02 §3 |
| fig_05 | 9 点校准界面截图（含 LOO 颜色分级） | 真机截屏 |
| fig_06 | KRR vs Affine LOO 对比柱状图 | 实测数据（facts.md §5） |
| fig_07 | 精度对比表（iTracker 论文 vs Google 2020 vs 本系统） | study/03 §4 |
| fig_08 | 跨域误差来源分解饼图（跨域 80% + 校准 20%） | 自绘 |
| fig_09 | 技术栈选择对比表（CameraX/ML Kit/PyTorch Mobile） | study/04 §2 |
| fig_10 | 实测 FPS 时间线（1.C 测试 302s → 6.0 fps） | 1.C 实测 |
| fig_11 | 未来工作路线图（短期→中期→长期） | study/05 §3 |
| fig_12 | LOO 验收颜色分级界面 | 真机截屏 |
| fig_13 | PositioningActivity 头位判定界面 | 真机截屏 |
| fig_14 | 眼动筛查 MCI 的临床逻辑链 | 自绘 |

---

## 版本 A：10 分钟（核心答辩）

> 共 10 页（含标题 + Q&A），必讲页 8 页，backup 2 页

### Slide 1 — 标题页 ⭐必讲
**标题**：基于智能手机前置摄像头的非侵入式眼动估计系统——面向 MCI 筛查的端侧部署

- 姓名 / 导师 / 日期
- 关键词：Gaze Estimation · iTracker · Android · KRR · MCI
- [fig_01 占位：系统整体架构缩略图]

### Slide 2 — 问题动机 ⭐必讲
**标题**：为什么用手机摄像头做眼动追踪？

- MCI（轻度认知障碍）是阿尔茨海默症前驱阶段，眼动异常是早期生物标志物
- 现有眼动仪 $10k+ 且需专业操作，无法在社区医院 / 家庭部署
- 目标：一部普通 Android 手机，5 分钟完成筛查级眼动采集
- 技术路线：前置摄像头 + CNN 端到端回归（appearance-based）
- [fig_14 占位：MCI→眼动→手机筛查逻辑链]

### Slide 3 — 数据集与问题定义 ⭐必讲
**标题**：GazeCapture：1450 人的众包眼动数据

- 1474 人、250 万帧、iOS 设备众包采集
- 13 点校准协议：屏幕出现点 → 用户注视 → 记录 RGB 帧 + GT 坐标
- GT 语义：(XCam, YCam) 厘米——相机坐标系，不是屏幕像素
- 评价指标：主报 cm + °，辅以 %（跨设备可比）
- [fig_02 占位：数据采集示意图]

### Slide 4 — 模型架构 ⭐必讲
**标题**：iTracker：4 路输入 CNN（8M 参数）

- 4 路输入：Face(224²×3) + LeftEye(224²×3) + RightEye(224²×3) + FaceGrid(25²)
- 左右眼共享权重（参数量减半 + 数据增益）
- 卷积主干：11×11→5×5→3×3→1×1，4 层，输出 9216 维
- FC 融合：cat(eyes 128, face 64, grid 128) → 320 → 128 → 2
- [fig_03 占位：四路网络拓扑图]

### Slide 5 — 校准方案 ⭐必讲
**标题**：KRR 9 点个性化校准

- iTracker 输出 cm，需映射到屏幕像素 → 校准就是学这个映射
- 为什么 KRR？闭式解（50 行 Kotlin）、2 超参、9 点稳定
- γ = 1/median(pairwise distances²)，λ = 0.01（防奇异）
- LOO 残差：留一交叉验证，4 级颜色反馈（绿/黄/红/弹窗）
- [fig_05 占位：9 点校准界面截图]

### Slide 6 — 工程亮点 ⭐必讲
**标题**：iOS→Android 跨域部署的关键决策

- 跨域挑战：不同 camera sensor、FOV、ISP 管线
- 技术栈：CameraX + ML Kit + PyTorch Mobile 1.13.0
- 关键决策：不静默退化（异常立即报错）、双管线一致性、原子写入
- mean image 预处理：per-pixel 减均值（3 个 .bin, 588KB each），非 per-channel 标量
- [fig_09 占位：技术栈对比表]

### Slide 7 — 实测结果 ⭐必讲
**标题**：PHV110 (Android 15) 实测性能

- 端到端 FPS：6-7（1803 帧 / 302s = 6.0）
- 模型加载：~1-3 秒（首次冷启动）
- 内存：242 → 257 MB（+3.7%）
- LOO 精度：4-8 cm（25-50%）——Android 跨域 + 9 点 KRR
- [fig_10 占位：FPS 时间线 + fig_07 精度对比表]

### Slide 8 — 创新点总结 ⭐必讲
**标题**：三层创新

- 工程层：首次 iTracker iOS→Android zero-shot 完整管线
- 方法层：面向 MCI 老人的 9 点校准 UI（定位辅助 + 颜色分级 + 原子写入）
- 流程层：多 AI 协作的诚实纪律 + Handoff 机制
- 学术定位：Applied Engineering Research（Ubicomp / CHI / IEEE JBHI）
- [fig_01 占位：系统全貌]

### Slide 9 — Q&A 弹药（backup）
**标题**：预期问题

- Q: "和 SOTA 差 3-10 倍，能毕业吗？" → 工程贡献 > 精度贡献
- Q: "最大创新点？" → 三层创新（背熟 study/05 Q1）
- Q: "为什么不重训模型？" → 数据 + 时间成本，KRR 补偿 ~50%
- Q: "精度对 MCI 够用吗？" → 4-8 cm 能区分左/中/右，需临床验证
- [fig_07 占位：精度对比表]

### Slide 10 — 致谢（backup）
**标题**：谢谢！欢迎提问

- 联系方式
- 代码仓库（如有）
- [fig_01 占位：系统架构图]

---

## 版本 B：15 分钟（标准答辩）

> 共 14 页（含标题 + Q&A），必讲页 11 页，backup 3 页

### Slide 1 — 标题页 ⭐必讲
同 A1

### Slide 2 — 问题动机 ⭐必讲
同 A2

### Slide 3 — 眼动估计分类 ⭐必讲
**标题**：眼动估计技术全景

- 侵入式（头戴，~0.5°）→ 半侵入式（桌面红外，~1°）→ 非侵入式（手机摄像头，~2°）
- 方法学：feature-based → model-based → appearance-based（CNN 端到端）
- iTracker 是 appearance-based 里程碑（CVPR 2016）——证明众包数据 + CNN 可替代手工特征
- 个性化 vs 跨人：跨人模型 + KRR 校准 = 混合策略
- [fig_02 占位：三类设备对比图]

### Slide 4 — 数据集与问题定义 ⭐必讲
**标题**：GazeCapture 数据集深度

- 1474 人、250 万帧、iOS 众包
- 13 点采集协议 → (XCam, YCam) 厘米坐标
- 数据多样性：光线/头位/外观/设备——天然强泛化能力
- 3 种评价指标：cm（主）、°（跨设备）、%（内部）
- [fig_02 占位]

### Slide 5 — 模型架构（详）⭐必讲
**标题**：iTracker 四路网络详解

- 四路输入 + 共享权重设计
- Face path: ConvNet → FC 128 → FC 64
- Eyes path: ConvNet(shared) ×2 → cat 18432 → FC 128
- FaceGrid path: 25² → FC 256 → FC 128（当前全 1 占位）
- Conv 主干：11×11(s4)→MaxPool→5×5(s1,g2)→MaxPool→3×3→1×1，输出 9216 维
- [fig_03 + fig_04 占位：网络拓扑 + 层明细]

### Slide 6 — 校准全景 ⭐必讲
**标题**：6 种校准方案 → 为什么选 KRR

- MinMax（旧系统，已废弃）→ Affine（纯线性）→ Quadratic（欠定）→ SVR → KRR ✅ → fc1+SVR（未来）
- KRR 关键公式（不展开，说"闭式解 + RBF 核 + 2 超参"即可）
- 超参选择：γ = 1/median, λ = 0.01（防共线）
- LOO 残差：删一点测其余 → 检测离群点
- [fig_06 占位：KRR vs Affine LOO 对比]

### Slide 7 — 工程决策线 ⭐必讲
**标题**：7 个关键工程决策

- CameraX（兼容性 > 极致性能）+ ML Kit（~30ms）+ PyTorch Mobile（零精度损失）
- 严苛策略：任何异常立即报错，不静默降级（MCI 数据质量第一）
- 双管线一致性：校准和推理共用 `runInference()` 唯一入口
- rotateAndMirror：ML Kit 横躺脸 fix + 原子写入 JSON + MediaStore 导出
- [fig_09 占位：技术栈对比]

### Slide 8 — 实测性能 ⭐必讲
同 A7，加内存细节

### Slide 9 — 精度分析 ⭐必讲
**标题**：4-8 cm 误差从哪来？

- 论文 iTracker 同域 SVR：1.41 cm（8.3%）
- 我们跨域 KRR：4-8 cm（25-50%）
- 差距分解：跨域 ~80%（sensor/FOV/ISP）+ 校准方法 ~20%（KRR vs SVR）
- Google 2020 重训 + KRR：0.46 cm——说明重训是最大杠杆
- [fig_08 占位：误差来源分解]

### Slide 10 — 创新点总结 ⭐必讲
同 A8，扩展三层创新的细节

### Slide 11 — 未来工作 ⭐必讲
**标题**：精度提升路线图

- 短期（2-4 周）：fc1+SVR（预期 2-3 cm，改善 30-50%）+ 13 点
- 中期（3-6 月）：Android 端重训模型（预期 ~1.5 cm）+ 刺激物引擎
- 长期：MobileNet 轻量化（FPS 30+）+ 临床验证 + 多模态融合
- [fig_11 占位：路线图]

### Slide 12-14 — 同 A9-A10（backup）

---

## 版本 C：20 分钟（详细答辩）

> 共 18 页（含标题 + Q&A），必讲页 14 页，backup 4 页

### Slide 1 — 标题页 ⭐必讲
同 A1

### Slide 2 — 父课题背景 ⭐必讲
**标题**：MCI 筛查：为什么眼动是突破口

- MCI = 阿尔茨海默症前驱，患病率 ~15%（中国 60+ 人口 2.8 亿）
- 现有诊断：专科评估 + 影像 + 生物标志物，覆盖 <5%
- 眼动作为生物标志物：注视稳定性↓、扫视延迟↑、区域注视时长异常
- 我们的位置：多模态筛查系统（眼动 + 语音 + 步态）中的眼动子模块
- [fig_14 占位：MCI 临床逻辑链]

### Slide 3 — 眼动估计分类 ⭐必讲
同 B3，扩展方法学对比表

### Slide 4 — GazeCapture 数据集 ⭐必讲
同 B4

### Slide 5 — 模型架构（完整）⭐必讲
**标题**：iTracker 四路网络——逐路解析

- 展开四路预处理细节：Face 减 face mean、Eyes 减 eye mean（左右独立）、Grid 25²
- 共享权重的双重理由：参数效率 + 数据增益（每样本天然 augmentation）
- Conv 主干完整维度追踪：224→54→26→12→12 → flatten 9216
- LRN vs BatchNorm：2016 年历史原因 + 推理无状态 + 不能替换（权重已训练）
- FC 融合完整维度：eyes(128) + face(64) + grid(128) = 320 → 128 → 2
- [fig_03 + fig_04 占位]

### Slide 6 — 模型资产 ⭐必讲
**标题**：我们使用的 4 个文件

- model.pt：24.1 MB，TorchScript（export_torchscript.py 自导出）
- 3 个 mean image .bin：per-pixel 减均值（非 per-channel 标量）
- 兜底机制：mean image 加载失败 → fallback per-channel 标量
- 导出验证：device_consistency_reference.py（桌面端 vs 设备端，差异 <1e-4）
- [fig_01 占位：资产流向图]

### Slide 7 — 校准全景（完整）⭐必讲
**标题**：从纯几何到 fc1+SVR——6 种方案递进

- 展开 6 种方案：纯几何 → MinMax → Affine → Quadratic → KRR → fc1+SVR
- 每种方案的公式（简化）+ 校准点数 + 典型误差
- KRR 数学核心（1 页内讲清）：RBF 核 + 闭式解 + γ/λ 启发式
- 9 点 vs 13 点：边际 ~0.07 cm，老人负担 > 精度收益
- [fig_06 占位：6 方案对比表 + KRR 公式]

### Slide 8 — 工程决策（完整）⭐必讲
同 B7，扩展每条决策的"翻车教训"

### Slide 9 — Handoff 机制 ⭐必讲
**标题**：多 AI 协作的项目管理纪律

- 5 份 docs：spec / facts / roadmap / borrow_map / handoff
- 诚实纪律 §1.5：5 条铁律（事实有出处、状态须验证、不改为测试改数据…）
- 教训：B2 改数据跑出 LOO=0.009 假 PASS → 建立铁律
- 为什么答辩要提这个？——证明工程严谨性，不只是"AI 写了个 App"
- [fig_01 占位：docs 体系图]

### Slide 10 — 实测性能（完整）⭐必讲
同 A7，展开 1.C 三组测试数据对比

### Slide 11 — 精度分析（完整）⭐必讲
同 B9，展开每个差距来源的定量分析

### Slide 12 — 创新点总结 ⭐必讲
同 A8，扩展为三层创新的完整论述

### Slide 13 — 与 SOTA 对比 ⭐必讲
**标题**：我们不追 SOTA，追可用性

- 精度对比表（iTracker 1.41 / Google 0.46 / 我们 4-8 cm）
- 但我们的差异化：跨域可行性 + 老人可用性 + 完全端侧 + 零外设
- 学术定位：Applied Engineering Research，适合 Ubicomp / CHI / IEEE JBHI
- 答辩类比："把 CVPR 2016 模型在 2024 Android 上跑起来，用于真实医疗场景"
- [fig_07 占位]

### Slide 14 — 未来工作 ⭐必讲
同 B11，扩展临床验证路径

### Slide 15 — MCI 精度充分性讨论（backup）
**标题**：4-8 cm 对 MCI 筛查够用吗？

- 屏幕三等分一区 ~5.7 cm，误差 <5 cm 可靠区分左中右
- 我们 4-8 cm 在边缘可用范围
- fc1+SVR → 2-3 cm → 可靠区分
- 最终须临床验证（阶段 4+）
- [fig_14 占位]

### Slide 16-18 — Q&A + 致谢（backup）

---

## 三版本对照表

| 维度 | 10 min (A) | 15 min (B) | 20 min (C) |
|---|---|---|---|
| 总页数 | 10 | 14 | 18 |
| 必讲页 | 8 | 11 | 14 |
| 模型深度 | 1 页概览 | 1 页详图 | 2 页（架构+资产） |
| 校准深度 | 1 页 KRR | 1 页全景 | 2 页（全景+数学） |
| 工程深度 | 1 页亮点 | 1 页决策线 | 2 页（决策+Handoff） |
| 精度分析 | 归入结果页 | 独立 1 页 | 独立 1 页 + backup MCI 讨论 |
| 未来工作 | 归入创新页 | 独立 1 页 | 独立 1 页 |
| Handoff 机制 | 不提 | 归入工程页 | 独立 1 页 |
| SOTA 对比 | 不提 | 归入精度页 | 独立 1 页 |

---

## 给 AI 的下一步指令（等用户确认后执行）

1. 用户选择版本（A/B/C）
2. 准备图清单中的实际截图 / 图表
3. 用 pptx skill 生成 .pptx 文件
4. 每页按 outline 填标题 + bullet + 图占位标记
5. 标注 speaker notes（基于 study Q&A 的关键答辩词）

---

> 生成时间：2026-06-08 | 基于 study/01-05（~1080 行，37 Q&A）
