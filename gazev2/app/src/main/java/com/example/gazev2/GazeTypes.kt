package com.example.gazev2

import android.graphics.Rect

// 推理结果数据类
data class InferenceResult(
    val px: Float,
    val py: Float,
    val faceRect: Rect?,
    val parseOk: Boolean,
    val reason: String
)

// 模型输出解析结果
data class ParseResult(
    val px: Float,
    val py: Float,
    val parseOk: Boolean,
    val reason: String
)
