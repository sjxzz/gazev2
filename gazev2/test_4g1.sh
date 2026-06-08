# 4-γ-1 测试指令
# === 安装 ===
cd /e/github/GazeCapture/gazev2
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk

# === 测试 ===
# 1. 清日志 + 启动
adb logcat -c
adb shell am start -n com.example.gazev2/.MainActivity

# 2. 走完整 9 点校准：主页→校准→确认位置→逐点捕捉→下一点
# 3. 第 9 点采完点【下一点】→ 跳到验证页，记下显示的数据

# 4. 查 range
adb logcat -d | grep "CALIB_RANGE"

# 5. 点【重做校准】→ 确认回主页
# 6. 重新走一遍校准 → 验证页点【保存并返回】→ 确认 Toast "待 4-γ-3 实现"
