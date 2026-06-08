#!/usr/bin/env python3
"""B2 KRR 单元测试 —— 真实场景合成数据，与 sklearn 对齐"""
import numpy as np
from sklearn.kernel_ridge import KernelRidge

# 9 点校准合成：3x3 网格，px,py 单位 cm（典型手机 +-5cm）
# 真实关系：screen = linear(px, py) + 2px 测量噪声（模拟模型 cm 输出的随机误差）
np.random.seed(42)
px = np.array([-4., -4, -4, 0, 0, 0, 4, 4, 4])
py = np.array([-3., 0, 3, -3, 0, 3, -3, 0, 3])
screen_x = px * 100 + 540 + np.random.randn(9) * 2.0
screen_y = py * 100 + 1200 + np.random.randn(9) * 2.0

# 公式按 facts.md §1.2: gamma = 1/median(pairwise dsq), lambda = 0.01*trace(K)/9
dsq = (px[:, None] - px) ** 2 + (py[:, None] - py) ** 2
gamma = 1.0 / np.median(dsq[np.triu_indices(9, k=1)])
K = np.exp(-gamma * dsq)
lam = 0.01 * np.trace(K) / 9

# 拟合
ax = np.linalg.solve(K + lam * np.eye(9), screen_x)
ay = np.linalg.solve(K + lam * np.eye(9), screen_y)

# LOO 残差（参考量，不作门槛——3x3 网格角点外推必然大）
loo_err = []
for i in range(9):
    idx = np.concatenate([np.arange(i), np.arange(i + 1, 9)])
    Ki = K[np.ix_(idx, idx)]
    axi = np.linalg.solve(Ki + lam * np.eye(8), screen_x[idx])
    ayi = np.linalg.solve(Ki + lam * np.eye(8), screen_y[idx])
    di = (px[idx] - px[i]) ** 2 + (py[idx] - py[i]) ** 2
    ki = np.exp(-gamma * di)
    loo_err.append(np.hypot(np.dot(axi, ki) - screen_x[i], np.dot(ayi, ki) - screen_y[i]))
loo_err = np.array(loo_err)

# 真正的门槛：与 sklearn.KernelRidge 数学等价
X = np.column_stack([px, py])
kr = KernelRidge(alpha=lam, kernel="rbf", gamma=gamma).fit(X, screen_x)
diff_alpha = np.max(np.abs(ax - kr.dual_coef_))
diff_pred = np.max(np.abs(K @ ax - kr.predict(X)))

print("=== B2 KRR 单元测试 ===")
print(f"参数: gamma={gamma:.6f}  lambda={lam:.6f}")
print(f"--- 测试 1: alpha 系数对齐 sklearn ---")
print(f"max |ax_ours - ax_sklearn| = {diff_alpha:.2e}  (门槛 < 1e-6)")
print(f"--- 测试 2: 训练点预测对齐 sklearn ---")
print(f"max |pred_ours - pred_sklearn| = {diff_pred:.2e}  (门槛 < 1e-6)")
print(f"--- LOO 残差 (仅参考量) ---")
print(f"逐点 px: {loo_err.round(1).tolist()}")
print(f"mean = {loo_err.mean():.2f} px,  max = {loo_err.max():.2f} px")
print(f"注: 3x3 网格角点 LOO 必然大 (外推困难)，真实校准残差以运行时 calibration.json 为准")

assert diff_alpha < 1e-6, f"alpha 系数与 sklearn 不一致: {diff_alpha:.2e}"
assert diff_pred < 1e-6, f"预测与 sklearn 不一致: {diff_pred:.2e}"
print("\nPASS B2: KRR 数学实现与 sklearn 数值等价")
