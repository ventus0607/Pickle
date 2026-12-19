package com.saebit.viewer

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions

/** v2.1.0 — 사진에서 글자를 읽어 [OcrPage]로 돌려주는 엔진. 테스트에서는 가짜 구현으로 바꿔 끼운다. */
interface OcrEngine {
    fun recognize(bitmap: Bitmap): OcrPage
    fun close() {}
}

/**
 * Google ML Kit Text Recognition **Korean (bundled)** — 한국어 모델이 앱 안에 들어 있어
 * 인터넷 연결 없이도 기기에서 바로 인식한다. 한국어 인식기는 한글·영문·숫자를 함께 읽는다.
 */
class MlKitOcrEngine : OcrEngine {

    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    override fun recognize(bitmap: Bitmap): OcrPage {
        val width = bitmap.width
        val height = bitmap.height
        val image = InputImage.fromBitmap(bitmap, 0)
        val task = recognizer.process(image)
        val text: Text = Tasks.await(task)
        val lines = ArrayList<OcrLineBox>()
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox
                val words = line.elements.mapNotNull { e ->
                    val eb: Rect? = e.boundingBox
                    if (eb == null) null
                    else OcrWord(e.text, eb.left, eb.top, eb.right, eb.bottom)
                }
                if (line.text.isBlank() && words.isEmpty()) continue
                lines.add(
                    OcrLineBox(
                        text = line.text,
                        words = words,
                        left = box?.left ?: words.minOfOrNull { it.left } ?: 0,
                        top = box?.top ?: words.minOfOrNull { it.top } ?: 0,
                        right = box?.right ?: words.maxOfOrNull { it.right } ?: 0,
                        bottom = box?.bottom ?: words.maxOfOrNull { it.bottom } ?: 0
                    )
                )
            }
        }
        return OcrPage(width = width, height = height, lines = lines)
    }

    override fun close() {
        try {
            recognizer.close()
        } catch (_: Exception) {
        }
    }
}
