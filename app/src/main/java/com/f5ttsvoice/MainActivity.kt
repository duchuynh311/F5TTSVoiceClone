package com.f5ttsvoice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var tvModelBadge: TextView
    private lateinit var tvModelStatus: TextView
    private lateinit var pbDownload: ProgressBar
    private lateinit var btnDownloadModel: Button
    private lateinit var btnPickRef: Button
    private lateinit var btnRecordRef: Button
    private lateinit var tvRefInfo: TextView
    private lateinit var etRefText: EditText
    private lateinit var etGenText: EditText
    private lateinit var tvNfeVal: TextView
    private lateinit var sbNfe: SeekBar
    private lateinit var tvSpeedVal: TextView
    private lateinit var sbSpeed: SeekBar
    private lateinit var btnGenerate: Button
    private lateinit var layoutRenderStatus: LinearLayout
    private lateinit var tvRenderStatus: TextView
    private lateinit var pbRender: ProgressBar
    private lateinit var cardOutput: LinearLayout
    private lateinit var tvOutputInfo: TextView
    private lateinit var btnPlay: Button
    private lateinit var btnSaveWav: Button

    private lateinit var engine: F5OnnxEngine
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var refWavFile: File? = null
    private var outputWavFile: File? = null
    private var mediaPlayer: MediaPlayer? = null

    private var isRecording = false
    private var audioRecord: AudioRecord? = null
    private var nfeStep = 16
    private var speed = 1.0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        engine = F5OnnxEngine(this)

        tvModelBadge = findViewById(R.id.tvModelBadge)
        tvModelStatus = findViewById(R.id.tvModelStatus)
        pbDownload = findViewById(R.id.pbDownload)
        btnDownloadModel = findViewById(R.id.btnDownloadModel)
        btnPickRef = findViewById(R.id.btnPickRef)
        btnRecordRef = findViewById(R.id.btnRecordRef)
        tvRefInfo = findViewById(R.id.tvRefInfo)
        etRefText = findViewById(R.id.etRefText)
        etGenText = findViewById(R.id.etGenText)
        tvNfeVal = findViewById(R.id.tvNfeVal)
        sbNfe = findViewById(R.id.sbNfe)
        tvSpeedVal = findViewById(R.id.tvSpeedVal)
        sbSpeed = findViewById(R.id.sbSpeed)
        btnGenerate = findViewById(R.id.btnGenerate)
        layoutRenderStatus = findViewById(R.id.layoutRenderStatus)
        tvRenderStatus = findViewById(R.id.tvRenderStatus)
        pbRender = findViewById(R.id.pbRender)
        cardOutput = findViewById(R.id.cardOutput)
        tvOutputInfo = findViewById(R.id.tvOutputInfo)
        btnPlay = findViewById(R.id.btnPlay)
        btnSaveWav = findViewById(R.id.btnSaveWav)

        updateModelUi()

        btnDownloadModel.setOnClickListener { startDownloadModels() }
        btnDownloadModel.setOnLongClickListener {
            showCustomRepoDialog()
            true
        }
        btnPickRef.setOnClickListener { pickRefWav() }
        btnRecordRef.setOnClickListener { toggleRecording() }
        btnGenerate.setOnClickListener { startGenerate() }
        btnPlay.setOnClickListener { togglePlay() }
        btnSaveWav.setOnClickListener { saveOutputToDownloads() }

        sbNfe.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                nfeStep = 4 + progress
                tvNfeVal.text = nfeStep.toString()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        sbSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                speed = 0.5f + progress * 0.1f
                tvSpeedVal.text = String.format(Locale.US, "%.1fx", speed)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    override fun onDestroy() {
        super.onDestroy()
        stopPlay()
        isRecording = false
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {
        }
        engine.close()
        executor.shutdownNow()
    }

    private fun updateModelUi() {
        if (engine.isModelReady()) {
            val mb = engine.getTotalSizeMb()
            tvModelBadge.text = "Sẵn sàng ($mb MB)"
            tvModelBadge.setTextColor(getColor(R.color.accent))
            tvModelStatus.text = "Model F5-TTS-Vietnamese (ONNX) đã sẵn sàng offline ($mb MB)"
            btnDownloadModel.text = "Tải lại model"
            btnDownloadModel.setBackgroundResource(R.drawable.bg_btn_secondary)
            btnDownloadModel.setTextColor(getColor(R.color.text_secondary))
        } else {
            tvModelBadge.text = "Chưa có model"
            tvModelBadge.setTextColor(getColor(R.color.text_secondary))
            tvModelStatus.text = "Chưa tải model F5-TTS-Vietnamese (ONNX) về bộ nhớ trong"
            btnDownloadModel.text = "Tải model F5-TTS từ HuggingFace"
            btnDownloadModel.setBackgroundResource(R.drawable.bg_btn_primary)
            btnDownloadModel.setTextColor(getColor(R.color.bg))
        }
    }

    private fun showCustomRepoDialog() {
        val input = EditText(this).apply {
            setText(F5OnnxEngine.DEFAULT_HF_BASE)
            setTextColor(getColor(R.color.text_primary))
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(this)
            .setTitle("URL HuggingFace chứa file ONNX")
            .setView(input)
            .setPositiveButton("Tải") { _, _ ->
                startDownloadModels(input.text.toString().trim())
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun startDownloadModels(baseUrl: String = F5OnnxEngine.DEFAULT_HF_BASE) {
        btnDownloadModel.isEnabled = false
        pbDownload.visibility = View.VISIBLE
        pbDownload.progress = 0
        tvModelStatus.text = "Đang kết nối HuggingFace..."

        executor.execute {
            try {
                engine.downloadModels(baseUrl) { label, pct, doneMb, totalMb ->
                    mainHandler.post {
                        pbDownload.progress = pct
                        tvModelStatus.text = if (totalMb > 0) {
                            "Đang tải $label: $pct% ($doneMb/$totalMb MB)"
                        } else {
                            "Đang tải $label: $doneMb MB"
                        }
                    }
                }
                mainHandler.post {
                    btnDownloadModel.isEnabled = true
                    pbDownload.visibility = View.GONE
                    updateModelUi()
                    Toast.makeText(this, "Đã tải xong model F5-TTS!", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    btnDownloadModel.isEnabled = true
                    pbDownload.visibility = View.GONE
                    tvModelStatus.text = "Lỗi tải model: ${e.message}"
                    Toast.makeText(this, "Lỗi tải model: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun pickRefWav() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(intent, REQ_PICK_AUDIO)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_AUDIO && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            try {
                val dest = File(cacheDir, "ref_audio.wav")
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
                refWavFile = dest
                val (samples, sr) = WavHelper.readWavToFloat(dest)
                val sec = if (sr > 0) samples.size.toFloat() / sr else 0f
                tvRefInfo.text = String.format(Locale.US, "Đã chọn giọng mẫu · %.1fs (%d Hz)", sec, sr)
            } catch (e: Exception) {
                Toast.makeText(this, "Không đọc được file audio", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleRecording() {
        if (isRecording) {
            isRecording = false
            btnRecordRef.text = "Thu âm mẫu"
            btnRecordRef.setBackgroundResource(R.drawable.bg_btn_secondary)
            btnRecordRef.setTextColor(getColor(R.color.accent))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_PERM)
            return
        }
        startRecording()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC_PERM && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startRecording()
        } else {
            Toast.makeText(this, "Cần quyền Micro để thu âm giọng mẫu", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startRecording() {
        val sr = WavHelper.SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(
            sr,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sr,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            Toast.makeText(this, "Không khởi tạo được Micro", Toast.LENGTH_SHORT).show()
            return
        }

        audioRecord = recorder
        isRecording = true
        btnRecordRef.text = "Dừng thu âm"
        btnRecordRef.setBackgroundResource(R.drawable.bg_btn_danger)
        btnRecordRef.setTextColor(getColor(R.color.text_primary))
        tvRefInfo.text = "Đang thu âm... (nên đọc rõ 5–10 giây)"

        executor.execute {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(minBuf)
            recorder.startRecording()
            while (isRecording) {
                val read = recorder.read(buf, 0, buf.size)
                if (read > 0) out.write(buf, 0, read)
            }
            recorder.stop()
            recorder.release()
            audioRecord = null

            val pcm = out.toByteArray()
            val dest = File(cacheDir, "ref_audio.wav")
            WavHelper.writeRawPcm16Wav(dest, pcm, sr)
            refWavFile = dest
            val sec = pcm.size.toFloat() / (sr * 2)
            mainHandler.post {
                tvRefInfo.text = String.format(Locale.US, "Đã thu giọng mẫu · %.1fs (24kHz)", sec)
            }
        }
    }

    private fun startGenerate() {
        if (!engine.isModelReady()) {
            Toast.makeText(this, "Hãy tải model F5-TTS từ HuggingFace trước", Toast.LENGTH_SHORT).show()
            return
        }
        val refFile = refWavFile
        if (refFile == null || !refFile.exists()) {
            Toast.makeText(this, "Hãy chọn hoặc thu âm giọng mẫu", Toast.LENGTH_SHORT).show()
            return
        }
        val refText = etRefText.text.toString().trim()
        val genText = etGenText.text.toString().trim()
        if (genText.isEmpty()) {
            Toast.makeText(this, "Hãy nhập kịch bản cần đọc", Toast.LENGTH_SHORT).show()
            return
        }

        val chunks = TextChunker.splitSentences(genText)
        btnGenerate.isEnabled = false
        layoutRenderStatus.visibility = View.VISIBLE
        cardOutput.visibility = View.GONE
        pbRender.progress = 0
        stopPlay()

        val startMs = System.currentTimeMillis()
        tvRenderStatus.text = "Đang chuẩn bị (${chunks.size} câu)..."

        executor.execute {
            try {
                val (refSamples, _) = WavHelper.readWavToFloat(refFile)
                val outChunks = mutableListOf<FloatArray>()
                chunks.forEachIndexed { idx, sentence ->
                    val elapsed = (System.currentTimeMillis() - startMs) / 1000f
                    mainHandler.post {
                        val pct = (idx * 100) / chunks.size.coerceAtLeast(1)
                        pbRender.progress = pct
                        tvRenderStatus.text = String.format(
                            Locale.US,
                            "Đang tạo câu %d/%d · %.1fs",
                            idx + 1,
                            chunks.size,
                            elapsed
                        )
                    }
                    val wavChunk = engine.synthesizeChunk(
                        refAudio = refSamples,
                        refText = refText.ifEmpty { " " },
                        genText = sentence,
                        nfeStep = nfeStep,
                        speed = speed
                    )
                    outChunks.add(wavChunk)
                }

                val merged = WavHelper.concatFloats(outChunks)
                val outFile = File(cacheDir, "f5tts_output.wav")
                WavHelper.writePcm16Wav(outFile, merged, WavHelper.SAMPLE_RATE)
                outputWavFile = outFile

                val totalSec = (System.currentTimeMillis() - startMs) / 1000f
                val audioSec = merged.size.toFloat() / WavHelper.SAMPLE_RATE
                mainHandler.post {
                    btnGenerate.isEnabled = true
                    pbRender.progress = 100
                    tvRenderStatus.text = String.format(
                        Locale.US,
                        "Hoàn tất %d câu trong %.1fs!",
                        chunks.size,
                        totalSec
                    )
                    tvOutputInfo.text = String.format(
                        Locale.US,
                        "Audio sẵn sàng · %.1fs (render %.1fs)",
                        audioSec,
                        totalSec
                    )
                    cardOutput.visibility = View.VISIBLE
                }
            } catch (e: Exception) {
                mainHandler.post {
                    btnGenerate.isEnabled = true
                    tvRenderStatus.text = "Lỗi render: ${e.message}"
                    Toast.makeText(this, "Lỗi: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun togglePlay() {
        if (mediaPlayer != null) {
            stopPlay()
            return
        }
        val file = outputWavFile ?: return
        if (!file.exists()) return
        try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { stopPlay() }
                prepare()
                start()
            }
            mediaPlayer = mp
            btnPlay.text = "Dừng"
        } catch (_: Exception) {
            Toast.makeText(this, "Không phát được file audio", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopPlay() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        btnPlay.text = "Nghe thử"
    }

    private fun saveOutputToDownloads() {
        val src = outputWavFile ?: return
        if (!src.exists()) return
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val name = "f5tts_$ts.wav"

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Audio")
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw RuntimeException("Không tạo được file đích")
                contentResolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { input -> input.copyTo(out) }
                }
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "Audio"
                )
                if (!dir.exists()) dir.mkdirs()
                val dest = File(dir, name)
                src.copyTo(dest, overwrite = true)
            }
            Toast.makeText(this, "Đã lưu Download/Audio/$name", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Lỗi lưu file: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val REQ_PICK_AUDIO = 1001
        private const val REQ_MIC_PERM = 1002
    }
}
