# GazeCapture v2 — 基于智能手机的端侧眼动追踪

> 面向 MCI（轻度认知障碍）筛查的非侵入式眼动估计系统。只需一部 Android 手机，无需任何外设。

---

## 研究背景

**MCI（轻度认知障碍）** 是阿尔茨海默症的前驱阶段，患病率在 60 岁以上人群中约 15%。眼动模式异常（注视稳定性下降、扫视延迟等）是 MCI 的早期生物标志物之一。然而，现有眼动仪价格 $10k+，需专业操作，无法在社区医院或家庭场景大规模部署。

本项目探索的是一条低成本路径：**仅用手机前置摄像头 + 端侧神经网络推理，在普通 Android 手机上完成筛查级眼动数据采集**。它是多模态 MCI 筛查系统（眼动 + 语音 + 步态）中的眼动子模块。

核心技术基于 **iTracker**（Krafka et al., CVPR 2016）——一种 appearance-based 的 CNN 端到端回归模型，在 GazeCapture 数据集（1474 人、250 万帧）上训练。

---

## 系统架构

```
手机前置摄像头 (CameraX)
       │
       ▼
ML Kit 人脸检测 → face box + 左右眼 landmark
       │
       ▼
4 路图像裁剪（Face / LeftEye / RightEye / FaceGrid）
       │
       ▼
iTracker TorchScript 模型推理 (PyTorch Mobile) → (x_cm, y_cm)
       │
       ▼
KRR 9 点个性化校准 → 屏幕像素坐标
       │
       ▼
EMA 平滑 → CSV 输出
```

| 组件     | 技术选型                            |
| -------- | ----------------------------------- |
| 摄像头   | CameraX 1.4.0（Jetpack 高层封装）   |
| 人脸检测 | ML Kit Face Detection 16.1.7        |
| 模型推理 | PyTorch Mobile 1.13.0 + TorchScript |
| 校准方法 | KRR（核岭回归），9 点，闭式解       |
| 最低 SDK | Android 7.0 (API 24)                |

---

## 与原版 iTracker 论文的主要差异

| 维度         | 原版论文              | 本项目                                     |
| ------------ | --------------------- | ------------------------------------------ |
| 平台         | iOS                   | **Android**（zero-shot 跨域部署）    |
| 校准         | 13 点 SVR             | **9 点 KRR**（面向老人减负）         |
| 模型框架     | Caffe                 | **PyTorch → TorchScript**（自导出） |
| 重训         | 在 GazeCapture 上训练 | **不重训**，用现成 checkpoint        |
| 精度（同域） | 1.41 cm（iOS→iOS）   | —                                         |
| 精度（跨域） | —                    | mean 2.7 cm / max 5.7 cm（待重测）         |
| 应用场景     | 通用眼动追踪          | **MCI 老人筛查**                     |

---

## 性能指标

> 测试设备：PHV110 (Android 15)，数据来源：2026-06-07/08 实测

| 指标       | 值                                                                   |
| ---------- | -------------------------------------------------------------------- |
| 端到端 FPS | ~6 fps（实测 6.0-6.8 fps，全链路：取帧 + 检测 + 推理 + 校准 + 写入） |
| 模型加载   | ~1-3 秒（首次冷启动）                                                |
| 内存占用   | ~250 MB（PSS）                                                       |
| 人脸检出率 | 100%（ML Kit 双模式回退）                                            |
| 模型大小   | 24.1 MB（~8M 参数）                                                  |

---

## 构建与安装

### 环境要求

- Android Studio Hedgehog (2024.1+) 或更高
- JDK 11+
- Android SDK 36
- 一台开启 USB 调试的 Android 手机（API 24+）

### 构建 APK

```bash
cd gazev2
./gradlew assembleDebug
```

APK 输出路径：`app/build/outputs/apk/debug/app-debug.apk`

### 直接安装到手机

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

---

## 使用方法

### 1. 首次启动

打开 App 后会自动加载模型（~1-3 秒）。如加载失败会弹窗提示。

### 2. 校准（必须）

1. 进入校准页面，将脸对准屏幕中央
2. 系统会判定头位（距离 12-30% + 居中 <20% + 稳定 1 秒）
3. 判定通过后，屏幕上依次出现 **9 个绿点**（3×3 网格）
4. 依次注视每个点，系统自动采集 iTracker 原始输出
5. 9 点采集完成后，KRR 自动拟合，显示 LOO 验收结果：
   - 🟢 绿色（<12%）：优秀
   - 🟡 黄色（12-25%）：可用
   - 🔴 红色（25-50%）：偏差较大
   - 弹窗（>50%）：建议重做

### 3. 验证（可选）

校准完成后可进入验证页——再次注视 9 个点，屏幕实时显示注视点 overlay，确认校准效果。

### 4. 数据导出

点击导出按钮，CSV 数据自动保存到 `下载/GazeCapture/<时间戳>/` 目录，文件管理器中可见。

**导出文件**：

- `calibration.json`：校准参数（KRR 超参 + alpha 系数 + 屏幕信息）
- `capture_*.csv`：9 点回测数据（含 raw cm、mapped px、target px）
- `recording_*.csv`：实时推理数据

---

## 目录结构

```
gazev2/
├── app/
│   ├── build.gradle.kts          # 应用依赖配置
│   └── src/main/
│       ├── assets/                # model.pt + mean image .bin 文件
│       ├── java/com/example/gazev2/
│       │   ├── GazeTypes.kt          # 顶层公共数据类
│       │   ├── MainActivity.kt       # 顶层主页
│       │   ├── calibration/          # 校准 + KRR + LOO + Activity
│       │   ├── common/               # AssetUtils 等
│       │   ├── inference/            # 模型推理 + ML Kit + YUV 转换
│       │   └── usage/                # 测试页 + 录制 + Capture + EMA
│       └── res/                      # 布局 + 资源
├── docs/
│   ├── study/                        # 答辩技术文档（01-08）
│   ├── spec.md                       # 需求规格
│   ├── facts.md                      # 技术事实库（不可凭印象改）
│   ├── handoff.md                    # 阶段交接 + 踩坑记录
│   ├── roadmap.md                    # 路线图
│   ├── borrow_map.md                 # 借鉴决策
│   ├── master_prompt.md              # AI 协作模板
│   └── STAGE1_DELIVERY.md            # 阶段 1 交付报告
├── build.gradle.kts               # 顶层构建配置
├── gradlew / gradlew.bat          # Gradle Wrapper
└── settings.gradle.kts
```

---

## CSV 数据格式

### capture_*.csv

| 列名                                 | 含义                            | 示例         |
| ------------------------------------ | ------------------------------- | ------------ |
| `raw_px_cm`, `raw_py_cm`         | iTracker 原始输出（厘米）       | -0.32, -4.56 |
| `mapped_x_px`, `mapped_y_px`     | KRR 映射后的屏幕像素            | 473, 265     |
| `smoothed_x_px`, `smoothed_y_px` | EMA 平滑后（α=0.3）            | —           |
| `target_idx`                       | 9 点编号（0-8）                 | 0            |
| `target_x_px`, `target_y_px`     | 真实屏幕坐标                    | 124, 277     |
| `face_x/y/w/h`                     | 人脸检测框                      | —           |
| `left_eye_x/y`, `right_eye_x/y`  | 左右眼 landmark                 | —           |
| `detect_source`                    | 检测模式（mlkit fast/accurate） | mlkit        |

---

## 已知限制

| #  | 限制                                                                                        | 影响                                                                                  |
| -- | ------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------- |
| L1 | iOS→Android 跨域 + 不微调，6 轮实测 mean 2.7 cm / max 5.7 cm，单轮方差大（max 4.8-7.0 cm） | 对比论文 1.41 cm 差 ~2 倍。原因：训练分布偏 iOS、不微调、头位漂移。详见 docs/study/05 |
| L2 | faceGrid 全 1 占位（跨域后坐标系漂移）                                                      | 不传人脸位置先验                                                                      |
| L3 | KRR Gauss-Jordan 主元阈值 1e-15，极端病态可能漏过                                           | 实测未观察到                                                                          |
| L4 | Recording 与 Capture 互斥（录制中跳 Capture 会中断 CameraX）                                | 用户分时段使用                                                                        |
| L5 | swapEyes=false 锁定（A3 实验差 0.3 cm < 阈值）                                              | facts.md §3.4                                                                        |
| L6 | `screen_diagonal_cm` 用 xdpi 估算，非精确物理尺寸                                         | cm 值有 ~1% 偏差                                                                      |
| L7 | cm/° 假设视距 30cm + 屏幕对角线 17cm（测试机 6.7 寸）                                      | 换设备需重算                                                                          |

---

## 参考文献

- Krafka, K., Khosla, A., Kellnhofer, P., et al. **"Eye Tracking for Everyone."** CVPR 2016.
- Park, S., et al. **"Towards End-to-end Video-based Eye-tracking."** Nature Communications, 2020.
- GazeCapture Dataset: http://gazecapture.csail.mit.edu/

---

## 许可

本项目仅用于学术研究。iTracker 模型权重版权属原作者所有。
