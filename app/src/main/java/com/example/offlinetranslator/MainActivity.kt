package com.example.offlinetranslator

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var sourceSpinner: Spinner
    private lateinit var targetSpinner: Spinner
    private lateinit var swapButton: Button
    private lateinit var inputText: EditText
    private lateinit var translateButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var outputText: TextView
    private lateinit var historyText: TextView

    // ML Kit이 지원하는 전체 언어 코드 (표시 이름 기준 정렬)
    private val langCodes: List<String> =
        TranslateLanguage.getAllLanguages().sortedBy { displayName(it) }

    // 언어 쌍별 번역기 (예: "ko>en") 를 재사용합니다
    private val translators = HashMap<String, Translator>()

    private val handler = Handler(Looper.getMainLooper())

    // 이미 언어팩을 받은 언어 코드 모음 (다시 확인하지 않고 바로 사용하기 위해)
    private val readyLangs = HashSet<String>()

    // 전체 언어팩 다운로드가 진행 중인지 여부
    private var bulkDownloadRunning = false
    // 자동 재시도 횟수 (최대 3번)
    private var retryRound = 0
    private val maxRetryRounds = 3
    private val retryDelayMs = 30_000L

    private val prefs by lazy { getSharedPreferences("translator", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        sourceSpinner = findViewById(R.id.sourceSpinner)
        targetSpinner = findViewById(R.id.targetSpinner)
        swapButton = findViewById(R.id.swapButton)
        inputText = findViewById(R.id.inputText)
        translateButton = findViewById(R.id.translateButton)
        progressBar = findViewById(R.id.progressBar)
        statusText = findViewById(R.id.statusText)
        outputText = findViewById(R.id.outputText)
        historyText = findViewById(R.id.historyText)

        val names = langCodes.map { displayName(it) }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        sourceSpinner.adapter = adapter
        targetSpinner.adapter = adapter
        sourceSpinner.setSelection(langCodes.indexOf("ko").coerceAtLeast(0))
        targetSpinner.setSelection(langCodes.indexOf("en").coerceAtLeast(0))

        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                outputText.text = ""
                prepareModel {}
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        sourceSpinner.onItemSelectedListener = listener
        targetSpinner.onItemSelectedListener = listener

        swapButton.setOnClickListener {
            val s = sourceSpinner.selectedItemPosition
            sourceSpinner.setSelection(targetSpinner.selectedItemPosition)
            targetSpinner.setSelection(s)
        }
        translateButton.setOnClickListener { doTranslate() }

        refreshHistory()
        // 앱을 열면 모든 언어팩을 자동으로 받습니다 (이미 받은 언어는 건너뜀)
        downloadAllLanguages()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        translators.values.forEach { it.close() }
        translators.clear()
        super.onDestroy()
    }

    // 영어↔각 언어 쌍을 하나씩 받습니다. 쌍을 받으면 그 언어의 언어팩도 함께 받아집니다.
    // 실패한 언어는 멈추지 않고 건너뛰며, 끝난 뒤 자동으로 다시 받습니다.
    private fun downloadAllLanguages(
        codes: List<String> = langCodes.filter { it != TranslateLanguage.ENGLISH }
    ) {
        if (bulkDownloadRunning) return
        bulkDownloadRunning = true
        val total = codes.size
        val failed = mutableListOf<String>()
        var lastError: String? = null

        fun step(i: Int) {
            if (i >= total) {
                finishBulkDownload(failed, lastError, codes)
                return
            }
            val code = codes[i]
            // 번역 버튼은 잠그지 않고 진행 상황만 보여 줍니다
            progressBar.visibility = View.VISIBLE
            val round = if (retryRound == 0) "" else " (자동 재시도 ${retryRound}회차)"
            statusText.text = "언어팩 받는 중 ${i + 1} / $total (${displayName(code)})$round"
            val translator = Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.ENGLISH)
                    .setTargetLanguage(code)
                    .build()
            )
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener {
                    translator.close()
                    readyLangs.add(code)
                    readyLangs.add(TranslateLanguage.ENGLISH)
                    step(i + 1)
                }
                .addOnFailureListener { e ->
                    translator.close()
                    Log.w("Translator", "언어팩 실패: $code", e)
                    failed.add(code)
                    lastError = e.message
                    step(i + 1)
                }
        }
        step(0)
    }

    private fun finishBulkDownload(failed: List<String>, lastError: String?, tried: List<String>) {
        bulkDownloadRunning = false
        progressBar.visibility = View.GONE

        if (failed.isEmpty()) {
            retryRound = 0
            statusText.text = "모든 언어팩 준비 완료. 이제 인터넷 없이 번역할 수 있습니다."
            return
        }

        val names = failed.joinToString(", ") { displayName(it) }
        if (retryRound < maxRetryRounds) {
            retryRound++
            statusText.text = "받지 못한 언어 ${failed.size}개: $names\n" +
                "마지막 오류: $lastError\n" +
                "${retryDelayMs / 1000}초 후 자동으로 다시 받습니다. (${retryRound}/${maxRetryRounds}회)"
            handler.postDelayed({ downloadAllLanguages(failed.toList()) }, retryDelayMs)
        } else {
            retryRound = 0
            statusText.text = "받지 못한 언어 ${failed.size}개: $names\n" +
                "마지막 오류: $lastError\n" +
                "인터넷 연결과 저장 공간을 확인한 뒤 앱을 다시 열어 주세요."
        }
    }

    private fun displayName(code: String): String =
        Locale(code).getDisplayLanguage(Locale.KOREAN).ifEmpty { code }

    private fun currentPair(): Pair<String, String> =
        langCodes[sourceSpinner.selectedItemPosition] to langCodes[targetSpinner.selectedItemPosition]

    private fun getTranslator(src: String, tgt: String): Translator =
        translators.getOrPut("$src>$tgt") {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(src)
                .setTargetLanguage(tgt)
                .build()
            Translation.getClient(options)
        }

    // 선택한 언어 쌍의 언어팩을 확인하고, 없으면 받습니다 (처음 한 번만 인터넷 필요)
    private fun prepareModel(onReady: () -> Unit) {
        val (src, tgt) = currentPair()
        if (src == tgt) {
            setBusy(false, "원래 언어와 번역할 언어가 같습니다. 언어를 다르게 골라 주세요.")
            return
        }
        // 이미 받은 언어끼리의 조합이면 다시 확인하지 않고 바로 준비 완료
        if (src in readyLangs && tgt in readyLangs) {
            setBusy(false, "준비 완료. 이제 인터넷 없이 번역할 수 있습니다.")
            onReady()
            return
        }
        setBusy(true, "언어팩 확인 중... (처음에만 인터넷이 필요합니다)")
        getTranslator(src, tgt).downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                readyLangs.add(src)
                readyLangs.add(tgt)
                setBusy(false, "준비 완료. 이제 인터넷 없이 번역할 수 있습니다.")
                onReady()
            }
            .addOnFailureListener { e ->
                setBusy(false, "언어팩 다운로드 실패. 인터넷 연결 후 다시 시도하세요. (${e.message})")
            }
    }

    private fun doTranslate() {
        val text = inputText.text.toString().trim()
        if (text.isEmpty()) {
            statusText.text = "번역할 글을 입력하세요."
            return
        }
        val (src, tgt) = currentPair()
        if (src == tgt) {
            statusText.text = "원래 언어와 번역할 언어가 같습니다. 언어를 다르게 골라 주세요."
            return
        }
        prepareModel {
            val chunks = splitIntoChunks(text)
            translateChunks(chunks, getTranslator(src, tgt)) { result ->
                outputText.text = result
                setBusy(false, "번역 완료 (${chunks.count { it.isNotEmpty() }}개 문단)")
                saveHistory(text, result, src, tgt)
            }
        }
    }

    // 긴 글은 줄 단위로, 그래도 긴 줄은 문장 단위로 나눠서 번역합니다
    private fun splitIntoChunks(text: String): List<String> {
        val result = mutableListOf<String>()
        for (line in text.split("\n")) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                result.add("")
            } else if (trimmed.length <= 300) {
                result.add(trimmed)
            } else {
                trimmed.split(Regex("(?<=[.!?。])\\s+"))
                    .filter { it.isNotBlank() }
                    .forEach { result.add(it.trim()) }
            }
        }
        return result
    }

    // 문단을 하나씩 순서대로 번역하고, 끝나면 합쳐서 돌려줍니다
    private fun translateChunks(
        chunks: List<String>,
        translator: Translator,
        done: (String) -> Unit
    ) {
        val out = ArrayList<String>(chunks.size)
        fun step(i: Int) {
            if (i >= chunks.size) {
                done(out.joinToString("\n"))
                return
            }
            val chunk = chunks[i]
            if (chunk.isEmpty()) {
                out.add("")
                step(i + 1)
                return
            }
            setBusy(true, "번역 중... ${i + 1} / ${chunks.size}")
            translator.translate(chunk)
                .addOnSuccessListener { out.add(it); step(i + 1) }
                .addOnFailureListener { e -> setBusy(false, "번역 실패: ${e.message}") }
        }
        step(0)
    }

    private fun setBusy(busy: Boolean, message: String) {
        progressBar.visibility = if (busy) View.VISIBLE else View.GONE
        statusText.text = message
        translateButton.isEnabled = !busy
    }

    // 최근 기록 20개를 기기 안에 저장합니다
    private fun saveHistory(source: String, result: String, from: String, to: String) {
        val array = JSONArray(prefs.getString("items", "[]"))
        val item = JSONObject()
            .put("from", from)
            .put("to", to)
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
            // 예전 버전 기록(한↔영만 저장됨)도 함께 보여줍니다
            val label = if (item.has("from")) {
                "[${displayName(item.getString("from"))}→${displayName(item.getString("to"))}]"
            } else {
                if (item.optBoolean("ko", true)) "[한→영]" else "[영→한]"
            }
            builder.append(label).append(' ').append(item.getString("src")).append('\n')
            builder.append("   → ").append(item.getString("dst")).append("\n\n")
        }
        historyText.text = if (builder.isEmpty()) "기록이 없습니다." else builder.toString().trim()
    }
}
