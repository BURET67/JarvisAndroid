package com.jarvis.assistant

import android.view.View
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.*
import kotlin.concurrent.thread
import kotlin.math.sin

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var reactorView: ReactorHudView
    private lateinit var statusLabel: TextView
    private lateinit var replyLabel: TextView
    private lateinit var inputBox: EditText
    private lateinit var bottomSheet: LinearLayout

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var hudState = "idle"
    private var flashOn = false
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        // Прозрачный фон поверх текущего экрана (по нажатию выше плашки — закрывает Джарвиса)
        val overlayRoot = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { finish() }
        }

        // Неоновая скруглённая плашка снизу
        val sheetBg = GradientDrawable().apply {
            setColor(Color.parseColor("#041224"))
            cornerRadii = floatArrayOf(56f, 56f, 56f, 56f, 0f, 0f, 0f, 0f)
            setStroke(3, Color.parseColor("#38BDF8"))
        }

        bottomSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = sheetBg
            setPadding(44, 32, 44, 48)
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        // Компактный реактор внутри плашки
        reactorView = ReactorHudView(this).apply {
            layoutParams = LinearLayout.LayoutParams(280, 280).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            setOnClickListener {
                if (hudState == "listening") stopListening() else startListening()
            }
        }

        statusLabel = TextView(this).apply {
            text = "J.A.R.V.I.S. • НАЖМИ НА РЕАКТОР"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 6)
        }

        replyLabel = TextView(this).apply {
            text = "Системы в норме, сэр. Готов к работе."
            setTextColor(Color.parseColor("#E0F2FE"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(12, 6, 12, 20)
        }

        val inputBg = GradientDrawable().apply {
            setColor(Color.parseColor("#082F49"))
            cornerRadius = 28f
            setStroke(2, Color.parseColor("#0284C7"))
        }

        inputBox = EditText(this).apply {
            hint = "Или введи команду текстом..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            background = inputBg
            setPadding(32, 20, 32, 20)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setSingleLine(true)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    val cmd = text.toString().trim()
                    setText("")
                    if (cmd.isNotEmpty()) executeCommand(cmd)
                    true
                } else false
            }
        }

        bottomSheet.addView(reactorView)
        bottomSheet.addView(statusLabel)
        bottomSheet.addView(replyLabel)
        bottomSheet.addView(inputBox)
        overlayRoot.addView(bottomSheet)
        setContentView(overlayRoot)

        animateSheetIn()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
        }

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()
    }

    private fun animateSheetIn() {
        bottomSheet.translationY = 700f
        bottomSheet.animate().translationY(0f).setDuration(240).start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        animateSheetIn()
        mainHandler.postDelayed({ startListening() }, 250)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ru", "RU")
            tts?.setPitch(0.78f)
            tts?.setSpeechRate(1.08f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {
                    mainHandler.post { setJarvisState("speaking", "ОТВЕЧАЮ...") }
                }
                override fun onDone(id: String?) {
                    mainHandler.post { setJarvisState("idle", "НАЖМИ НА РЕАКТОР") }
                }
                @Deprecated("Deprecated")
                override fun onError(id: String?) {
                    mainHandler.post { setJarvisState("idle", "ОЖИДАНИЕ") }
                }
            })

            val act = intent?.action
            if (act == Intent.ACTION_ASSIST || act == Intent.ACTION_VOICE_COMMAND) {
                mainHandler.postDelayed({ startListening() }, 200)
            } else {
                speak("Системы в норме, сэр. Джарвис к вашим услугам.")
            }
        }
    }

    private fun setJarvisState(state: String, label: String) {
        hudState = state
        reactorView.state = state
        statusLabel.text = label
    }

    private fun speak(text: String) {
        replyLabel.text = text
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "JARVIS_MSG")
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    setJarvisState("listening", "СЛУШАЮ ВАС, СЭР...")
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    setJarvisState("idle", "ОБРАБОТКА...")
                }
                override fun onError(error: Int) {
                    setJarvisState("idle", "НАЖМИ НА РЕАКТОР")
                }
                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.lowercase(Locale.getDefault()) ?: return
                    replyLabel.text = "Вы: $spoken"
                    val clean = spoken.replace("джарвис", "").replace("jarvis", "").trim(' ', ',', '.', '!')
                    if (clean.isEmpty()) {
                        speak("Да, сэр, я на связи. Какая задача?")
                    } else {
                        executeCommand(clean)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startListening() {
        tts?.stop()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
        }
        speechRecognizer?.startListening(intent)
    }

    private fun stopListening() {
        speechRecognizer?.stopListening()
        setJarvisState("idle", "НАЖМИ НА РЕАКТОР")
    }

    private fun toggleFlashlight(turnOn: Boolean) {
        try {
            val camManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val camId = camManager.cameraIdList[0]
            camManager.setTorchMode(camId, turnOn)
            flashOn = turnOn
            speak(if (turnOn) "Фонарик включён, сэр." else "Фонарик выключен.")
        } catch (e: Exception) {
            speak("Не удалось управлять вспышкой.")
        }
    }

    private fun launchInstalledApp(appName: String): Boolean {
        val pm = packageManager
        val packages = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        val q = appName.lowercase(Locale.getDefault())

        val aliases = mapOf(
            "телеграм" to "telegram", "телеграмм" to "telegram",
            "вк" to "vkontakte", "вконтакте" to "vkontakte",
            "ютуб" to "youtube", "браузер" to "chrome",
            "камера" to "camera", "настройки" to "settings",
            "ватсап" to "whatsapp", "тинькофф" to "tinkoff", "сбер" to "sberbank"
        )
        val searchKey = aliases[q] ?: q

        for (appInfo in packages) {
            val label = pm.getApplicationLabel(appInfo).toString().lowercase(Locale.getDefault())
            val pkg = appInfo.packageName.lowercase(Locale.getDefault())
            if (label.contains(searchKey) || pkg.contains(searchKey)) {
                val launchIntent = pm.getLaunchIntentForPackage(appInfo.packageName)
                if (launchIntent != null) {
                    startActivity(launchIntent)
                    speak("Запускаю $appName.")
                    return true
                }
            }
        }
        return false
    }

    private fun executeCommand(cmd: String) {
        if (cmd.contains("выключи фонарик")) {
            toggleFlashlight(false)
            return
        }
        if (cmd.contains("включи фонарик") || cmd.contains("фонарик")) {
            toggleFlashlight(!flashOn)
            return
        }

        val timerRegex = Regex("""таймер\s*(?:на\s*)?(\d+)\s*(секунд\w*|минут\w*)""")
        val tMatch = timerRegex.find(cmd)
        if (tMatch != null) {
            val num = tMatch.groupValues[1].toIntOrNull() ?: 1
            val unit = tMatch.groupValues[2]
            val sec = if (unit.startsWith("сек")) num else num * 60
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, sec)
                putExtra(AlarmClock.EXTRA_MESSAGE, "Таймер Джарвиса")
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
            startActivity(intent)
            speak("Запускаю таймер на $num $unit.")
            return
        }

        val ytRegex = Regex("""(?:найди|включи|покажи)\s+(?:в|на)\s+(?:ютубе|youtube)\s+(.+)""")
        val ytMatch = ytRegex.find(cmd)
        if (ytMatch != null) {
            val q = ytMatch.groupValues[1]
            val encoded = URLEncoder.encode(q, "UTF-8")
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://youtube.com")))
            speak("Ищу в ютубе $q.")
            return
        }

        val ggRegex = Regex("""(?:загугли|погугли|найди в гугле)\s+(.+)""")
        val ggMatch = ggRegex.find(cmd)
        if (ggMatch != null) {
            val q = ggMatch.groupValues[1]
            val encoded = URLEncoder.encode(q, "UTF-8")
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://google.com")))
            speak("Ищу в гугле $q.")
            return
        }

        for (prefix in listOf("открой ", "запусти ", "включи ")) {
            if (cmd.startsWith(prefix)) {
                val target = cmd.removePrefix(prefix).trim()
                if (launchInstalledApp(target)) return
            }
        }

        setJarvisState("idle", "ДУМАЮ...")
        askAiAsync(cmd)
    }

    private fun askAiAsync(prompt: String) {
        thread {
            try {
                val url = URL("https://pollinations.ai")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val body = JSONObject().apply {
                    put("model", "openai")
                    put("messages", JSONArray().apply {
                        put(JSONObject().apply {
                            put("role", "system")
                            put("content", "Ты — Джарвис, голосовой ИИ-помощник в смартфоне. Отвечай по-братски, чётко и коротко (1-3 предложения) на русском языке, без звёздочек и смайликов.")
                        })
                        put(JSONObject().apply {
                            put("role", "user")
                            put("content", prompt)
                        })
                    })
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val answer = conn.inputStream.bufferedReader().readText().trim()
                mainHandler.post { speak(if (answer.isNotEmpty()) answer else "Сервер вернул пустой ответ.") }
            } catch (e: Exception) {
                mainHandler.post { speak("Не удалось связаться с нейросетью, проверь интернет.") }
            }
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        speechRecognizer?.destroy()
        super.onDestroy()
    }

    // === КОМПАКТНЫЙ АНИМИРОВАННЫЙ HUD-РЕАКТОР ===
    inner class ReactorHudView(context: Context) : View(context) {
        private var angle1 = 0f
        private var angle2 = 0f
        private var pulse = 0f
        var state = "idle"

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val scale = width / 620f

            val mainColor = when (state) {
                "speaking" -> Color.parseColor("#38BDF8")
                "listening" -> Color.parseColor("#FACC15")
                else -> Color.parseColor("#0EA5E9")
            }
            val glowColor = if (state == "listening") Color.parseColor("#CA8A04") else Color.parseColor("#0369A1")
            val speed = when (state) {
                "speaking" -> 2.8f
                "listening" -> 2.0f
                else -> 1.0f
            }

            angle1 = (angle1 + 2.2f * speed) % 360f
            angle2 = (angle2 - 3.5f * speed) % 360f
            pulse += 0.12f * speed

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 9f * scale
            paint.color = glowColor
            val rOut = 260f * scale
            val rectOut = RectF(cx - rOut, cy - rOut, cx + rOut, cy + rOut)
            for (i in 0 until 360 step 30) {
                canvas.drawArc(rectOut, i + angle1, 18f, false, paint)
            }

            paint.strokeWidth = 12f * scale
            paint.color = mainColor
            val rMid = 205f * scale
            val rectMid = RectF(cx - rMid, cy - rMid, cx + rMid, cy + rMid)
            for (i in 0 until 360 step 90) {
                canvas.drawArc(rectMid, i + angle2, 55f, false, paint)
            }

            val rCore = (115f + sin(pulse) * (if (state == "speaking") 16f else 6f)) * scale
            paint.style = Paint.Style.FILL
            paint.color = Color.parseColor("#082F49")
            canvas.drawCircle(cx, cy, rCore, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 8f * scale
            paint.color = mainColor
            canvas.drawCircle(cx, cy, rCore, paint)

            postInvalidateDelayed(25)
        }
    }
}
