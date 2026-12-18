package com.example.offlinetranslator

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {

    private lateinit var directionButton: Button
    private lateinit var inputText: EditText
    private lateinit var translateButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var outputText: TextView
    private lateinit var historyText: TextView

    // true: 한국어 → 영어, false: 영어 → 한국어
    private var koToEn = true
    private var translator: Translator? = null

    private val prefs by lazy { getSharedPreferences("translator", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        directionButton = findViewById(R.id.directionButton)
        inputText = findViewById(R.id.inputText)
        translateButton = findViewById(R.id.translateButton)
        progressBar = findViewById(R.id.progressBar)
        statusText = findViewById(R.id.statusText)
        outputText = findViewById(R.id.outputText)
        historyText = findViewById(R.id.historyText)

        directionButton.setOnClickListener { toggleDirection() }
        translateButton.setOnClickListener { doTranslate() }

        refreshDirectionLabel()
        refreshHistory()
        // 처음 실행 시 언어팩을 미리 받아 둡니다
        prepareModel {}
    }

    override fun onDestroy() {
        translator?.close()
        translator = null
        super.onDestroy()
    }

    private fun toggleDirection() {
        koToEn = !koToEn
        // 방향이 바뀌면 번역기를 새로 만들어야 합니다
        translator?.close()
        translator = null
        refreshDirectionLabel()
        outputText.text = ""
        prepareModel {}
    }

    private fun refreshDirectionLabel() {
        directionButton.text = if (koToEn) "한국어 → 영어" else "영어 → 한국어"
    }

    private fun buildTranslator(): Translator {
        val source = if (koToEn) TranslateLanguage.KOREAN else TranslateLanguage.ENGLISH
        val target = if (koToEn) TranslateLanguage.ENGLISH else TranslateLanguage.KOREAN
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(source)
            .setTargetLanguage(target)
            .build()
        return Translation.getClient(options)
    }

    // 언어팩이 없으면 받고, 있으면 바로 완료됩니다
    private fun prepareModel(onReady: () -> Unit) {
        if (translator == null) {
            translator = buildTranslator()
        }
        setBusy(true, "번역 준비 중 (처음에만 인터넷이 필요합니다)...")
        translator!!.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                setBusy(false, "준비 완료. 이제 인터넷 없이 번역할 수 있습니다.")
                onReady()
            }
            .addOnFailureListener { e ->
                setBusy(false, "언어팩 다운로드 실패. 인터넷 연결 후 다시 실행하세요. (${e.message})")
            }
    }

    private fun doTranslate() {
        val text = inputText.text.toString().trim()
        if (text.isEmpty()) {
            statusText.text = "번역할 글을 입력하세요."
            return
        }
        prepareModel {
            setBusy(true, "번역 중...")
            translator?.translate(text)
                ?.addOnSuccessListener { result ->
                    outputText.text = result
                    setBusy(false, "번역 완료")
                    saveHistory(text, result)
                }
                ?.addOnFailureListener { e ->
                    setBusy(false, "번역 실패: ${e.message}")
                }
        }
    }

    private fun setBusy(busy: Boolean, message: String) {
        progressBar.visibility = if (busy) View.VISIBLE else View.GONE
        statusText.text = message
        translateButton.isEnabled = !busy
    }

    // 최근 기록 20개를 기기 안에 저장합니다
    private fun saveHistory(source: String, result: String) {
        val array = JSONArray(prefs.getString("items", "[]"))
        val item = JSONObject()
            .put("ko", koToEn)
            .put("src", source)
            .put("dst", result)

        val newArray = JSONArray().put(item)
        for (i in 0 until minOf(array.length(), 19)) {
            newArray.put(array.getJSONObject(i))
        }
        prefs.edit().putString("items", newArray.toString()).apply()
        refreshHistory()
    }

    private fun refreshHistory() {
        val array = JSONArray(prefs.getString("items", "[]"))
        val builder = StringBuilder()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val label = if (item.getBoolean("ko")) "[한→영]" else "[영→한]"
            builder.append(label).append(' ').append(item.getString("src")).append('\n')
            builder.append("   → ").append(item.getString("dst")).append("\n\n")
        }
        historyText.text = if (builder.isEmpty()) "기록이 없습니다." else builder.toString().trim()
    }
}
