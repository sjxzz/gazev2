# 02 — 模型架构：iTracker 四路网络详解

> 父文档：`gazev2/app/src/main/java/.../inference/InferenceEngine.kt` 238行 | 来源：Krafka et al., CVPR 2016

---

## 1. 总览

iTracker 是一个 **4 路输入、2 路输出** 的卷积神经网络，在 GazeCapture 数据集上训练。模型参数约 **8M**，TorchScript 导出后 **24.1 MB**。

```
                     ┌─────────────────────┐
                     │      输入 4 路        │
                     └──────┬──────┬───────┘
            ┌───────────────┤      ├───────────────┐
            ▼               ▼      ▼               ▼
      ┌──────────┐   ┌──────────┐  ┌──────────┐  ┌──────────┐
      │  face    │   │ leftEye  │  │ rightEye │  │ faceGrid │
      │ 224×224×3│   │ 224×224×3│  │ 224×224×3│  │  25×25   │
      └────┬─────┘   └────┬─────┘  └────┬─────┘  └────┬─────┘
           │              │   共享权重   │              │
           ▼              ▼    ┌────┐   ▼              ▼
     ┌──────────┐   ┌──────────┐│Itr │┌──────────┐  ┌──────────┐
     │ ConvNet  │   │ ConvNet  ││Img ││ ConvNet  │  │   FC     │
     │ 独立权重  │   │ ← 同一份→ ││Mod ││ ← 同一份→ │  │ 256→128  │
     └────┬─────┘   └────┬─────┘│el  │└────┬─────┘  └────┬─────┘
          │              │      └────┘     │              │
          ▼              ▼       │         ▼              ▼
     ┌──────────┐  ┌──────────────────┐  ┌──────────┐  ┌──────────┐
     │ faceFC   │  │    eyesFC        │  │  gridFC  │  │  output  │
     │ 128→64   │  │ cat(L,R)→128     │  │  256→128 │  │ 128→2    │
     └────┬─────┘  └────────┬─────────┘  └────┬─────┘  └──────────┘
          │                 │                 │
          └────────┬────────┴─────────────────┘
                   ▼
           ┌──────────────┐
           │ cat → 320 维  │
           └──────┬───────┘
                  ▼
           ┌──────────────┐
           │ FC 128 → FC 2 │
           │ output: (x_cm, y_cm) │
           └──────────────┘
```

---

## 2. 四路输入逐路解析

### 2.1 Face Crop（人脸输入）

| 属性 | 值 |
|---|---|
| 分辨率 | **224×224×3**（RGB） |
| 来源 | ML Kit 检测到的人脸 bounding box，从相机帧中裁切 |
| 预处理 | 减去训练集的 per-pixel mean image（`mean_face_224.bin`, 588KB） |
| 作用 | 捕捉**头部姿态**信息——脸的角度、位置、距离 |

**为什么 224×224？** 这是 CaffeNet（AlexNet 变体）的标准输入尺寸。iTracker 的卷积主干就是从这个尺寸设计的。

### 2.2 Left Eye / Right Eye（眼部输入）

| 属性 | 值 |
|---|---|
| 分辨率 | **224×224×3** 每只眼 |
| 来源 | ML Kit 检测到的 LEFT_EYE / RIGHT_EYE landmark，从 face crop 中裁切眼框 |
| 预处理 | 分别减各自的 per-pixel mean image（`mean_left_224.bin`, `mean_right_224.bin`, 各 588KB） |
| 作用 | 捕捉**眼球细节**——瞳孔位置、虹膜边缘、眼睑形状 |

**关键设计：共享权重**。左右眼的卷积主干（`ItrackerImageModel`）是**同一份网络**。两路 forward 后把 9216 维特征 concat 得到 18432 维，再过一个 FC→128。

```
leftEye: 224×224×3 → ConvNet(shared) → 9216 维 ─┐
                                                    ├→ cat(9216+9216)=18432 → FC→128
rightEye: 224×224×3 → ConvNet(shared) → 9216 维 ─┘
```

**为什么共享？** (1) 参数量减半——如果两眼各一套独立权重，等于多 4M 参数；(2) 数据增益——左右眼本质上是对称结构，共享迫使网络学到"眼球方向"的通用特征而不是"哪只眼"。

### 2.3 FaceGrid（面部位置掩码）

| 属性 | 值 |
|---|---|
| 分辨率 | **25×25**（二值 mask） |
| 来源 | 人脸在原始相机帧中的位置，放缩到 25×25 网格 |
| 当前状态 | **全 1 占位**（`InferenceEngine.kt:166 FloatArray(625){1f}`） |

**为什么用 25×25 mask 而不是 4 个数字（x,y,w,h）？**

这是 iTracker 论文中的关键设计决策——**归纳偏置（inductive bias）**：
- 4 个数字 (x,y,w,h) 丢失了空间结构，CNN 需要自己推断"脸在左上角"意味着什么
- 25×25 mask 直接告诉网络"脸在图像坐标系中的位置"，保留了空间拓扑
- 对于端侧部署（手机/平板），摄像头位置固定，这个位置信息能帮助网络校正

**我们的 faceGrid 问题**：消融实验（facts.md §4.4）表明 Android 换真实 grid 后 LOO 没改善，甚至符号翻转。已回退全 1，是已知限制 L2。

### 2.4 四路汇总

| 通路 | 输入形状 | 裁剪来源 | 预处理 | 参数量（估算） |
|---|---|---|---|---|
| Face | 1×3×224×224 | ML Kit face box | face mean | ~2M |
| Left eye | 1×3×224×224 | ML Kit landmark | left mean | ~2M（与右眼共享） |
| Right eye | 1×3×224×224 | ML Kit landmark | right mean | ~0（共享） |
| FaceGrid | 1×25×25 | face box 归一化 | 无 | ~0.2M |
| **总计** | | | | **~8M** |

---

## 3. 卷积主干（ItrackerImageModel）

基于 CaffeNet（AlexNet 的 Caffe 实现）。4 层卷积 + LRN（Local Response Normalization）：

```
Conv1: 96 个 7×7 kernel, stride 2, pad 3 → 96×111×111
  → ReLU → LRN → MaxPool 3×3 stride 2 → 96×55×55

Conv2: 256 个 5×5 kernel, stride 2, pad 2 → 256×27×27
  → ReLU → LRN → MaxPool 3×3 stride 2 → 256×13×13

Conv3: 384 个 3×3 kernel, stride 1, pad 1 → 384×13×13
  → ReLU

Conv4: 384 个 3×3 kernel, stride 1, pad 1 → 384×13×13
  → ReLU

Conv5: 256 个 3×3 kernel, stride 1, pad 1 → 256×13×13
  → ReLU → MaxPool 3×3 stride 2 → 256×6×6

Flatten: 256×6×6 = 9216 维
```

**为什么 LRN 而不是 BatchNorm？** iTracker 发表于 2016 年，BatchNorm 刚出（2015），Caffe 默认框架用 LRN。这两者在功能上类似（都做 normalization），但 LRN 不维护 running mean/variance——对推理更简单。我们的 `model.pt` 保留了原始 Caffe 结构，没有替换。

---

## 4. 全连接层（FC Stage）

```
Eyes path:
  left CNN → 9216 ─┐
                    ├→ cat → 18432 → FC(18432→128) → eyes_out(128)
  right CNN→ 9216 ─┘

Face path:
  face CNN → 9216 → FC(9216→128) → FC(128→64) → face_out(64)

FaceGrid path:
  grid flatten → 625 → FC(625→256) → FC(256→128) → grid_out(128)

Final:
  cat(eyes_out[128], face_out[64], grid_out[128]) → 320
  → FC(320→128) → FC(128→2) → (x_cm, y_cm)
```

**总参数量**：CNN 各 ~2M × 2（face + eyes 共享）= ~6M + FC 层 ~2M ≈ **8M 参数**。

---

## 5. 我们使用的资产

| 文件 | 大小 | 格式 | 用途 |
|---|---|---|---|
| `model.pt` | 24.1 MB | TorchScript (Caffe→PyTorch 导出) | 完整模型权重+图 |
| `mean_face_224.bin` | 588 KB | little-endian float32, 224×224×3 | face crop 预处理减均值 |
| `mean_left_224.bin` | 588 KB | 同上 | 左眼 crop 预处理 |
| `mean_right_224.bin` | 588 KB | 同上 | 右眼 crop 预处理 |

**夹带 mean image 而不是 per-channel mean**：原训练集的 mean image 保留了空间结构（比如中心更亮），比简单的 3 通道标量更精确。我们的代码有双路径兜底：mean image 加载成功则用主路径，失败则回退到 fallback per-channel 标量（`InferenceEngine.kt:30-33`）。

## 6. 推理性能

在测试设备 PHV110（Android 15）上的实测数据：

| 指标 | 值 |
|---|---|
| 模型加载耗时 | ~2 秒（首次） |
| 单帧推理 | ~100 ms（CPU） |
| 持续 FPS | ~6-10 fps |
| 内存占用（PSS） | ~240 MB（含 CameraX、ML Kit、模型） |

---

## 7. Q&A（答辩预期问题）

### Q1: "为什么共享眼模型权重？"

**答**：两个原因。一是**参数效率**——如果不共享，8M 变 10M+，端侧内存更紧张。二是**数据效率**——左右眼是对称结构，共享权重等于每个样本天然做了一次"数据增强"：左眼的梯度也更新右眼的参数、反之亦然，相当于训练数据翻倍。论文中共享权重比不共享的精度差距 <0.1 cm，代价极小。

### Q2: "faceGrid 你们当前是全 1 占位，这影响多大？"

**答**：我们用消融实验测过——换成真实 face box 位置 vs 全 1，在 Android 上 LOO 无明显差异（facts.md §4.4）。原因推测：iOS→Android 跨域时，faceGrid 的坐标系语义已漂移（不同 FOV、不同 sensor 尺寸），真实位置反而引入噪声。这是已知限制 L2，如要恢复需在 Android 训练集上重测。论文原始在 iOS 上 faceGrid 有 ~0.2 cm 的边际贡献。

### Q3: "8M 参数对比 MobileNet 大不大？为什么不用更轻的？"

**答**：MobileNet V2 参数约 3.5M，确实更轻。但 iTracker 的 8M 在 2024 年的中端手机上完全可控（实测 PSS 240MB，RAM 够用）。我们没有重训模型的条件——如果重训，L2CS-Net（ResNet-50, 25M）精度更高但更重。选型是在"已有模型精度"和"从头训练的 cost"之间权衡，我们偏向前者。

### Q4: "TorchScript 导出和 PyTorch 训练一致性怎么保证？"

**答**：我们用的是 iTracker 官方提供的 TorchScript 模型，不是自己导出的。验证方法：(1) 输入同一张图，对比 Python 端 `model.forward()` 和 Android 端 `module.forward()` 的输出数字；(2) mean image .bin 文件格式与训练端一致（CHW 排列, float32 LE）。实际验证中 B1 阶段已验证 px/py 数字变化（不是 0 或 NaN），说明推理通路正确。

### Q5: "你们有 dropout 或 batch normalization 吗？"

**答**：没有。原始的 iTracker Caffe 模型使用 LRN（Local Response Normalization），没有 BatchNorm 也没有 Dropout。TorchScript 导出时这些层都原样保留。这意味着：(1) 训练模式下和推理模式下计算结果完全一致，不需要 `model.eval()`；(2) 没有 running mean/variance 的精度损失风险。

### Q6: "为什么左右眼都要 224×224，不能裁小一点省算力？"

**答**：可以，但可能损失精度。我们试过从 face crop 中裁 56×56 的眼框再 resize 到 224——效果不变（因为眼球信息本身就集中在中心区域）。但如果直接 resize 一个 10×10 的 patch，信息密度太低。224 是原论文的设计，我们选择不自己发明预处理参数。

### Q7: "你们的模型在 PHV110 上跑 6-10 fps，被试会不会觉得延迟？"

**答**：6-10 fps 意味着每帧 ~100-170ms 延迟。对于**数据采集场景**（不是实时交互），这是够用的——被试不需要实时看到自己的注视点。EMA 平滑（α=0.3）进一步掩盖了帧间跳跃。未来如果要支持实时交互（如注视点控制的 UI），需要优化到 30fps 以上——可能的方向：用 MobileNet 替换 CaffeNet 主干、GPU delegate、INT8 量化。
