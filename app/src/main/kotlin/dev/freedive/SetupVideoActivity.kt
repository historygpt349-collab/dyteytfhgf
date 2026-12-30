package dev.freedive

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.sin

// Full 9-chapter animated Setup Video player showing exact Fluffy Pilot & Android Settings paths,
// live typing demos, flipping switches, Restricted Settings tip, real-time pipeline animation,
// jump-to-step tabs, and 3-tier audio (bundled res/raw/sv_ch* -> live Gemini Leda -> cute local TTS).
class SetupVideoActivity : PipSettingsPage() {
    private enum class RowKind { SWITCH, TYPING, ACTION, ALERT, INFO }
    private enum class SceneMode { MOCK_PHONE, PIPELINE }

    private data class MockRow(
        val label: String,
        val detail: String,
        val kind: RowKind = RowKind.INFO,
        val highlight: Boolean = false,
        val toggleAtProgress: Float = 0.50f,
        val typedText: String = ""
    )

    private data class Chapter(
        val tabRes: Int,
        val pathRes: Int,
        val titleRes: Int,
        val captionRes: Int,
        val narrationRes: Int,
        val actionLabelRes: Int,
        val durationMs: Long,
        val pose: Int,
        val mode: SceneMode = SceneMode.MOCK_PHONE,
        val rows: List<MockRow>
    )

    private val chapters by lazy {
        listOf(
            Chapter(
                R.string.sv_ch1_tab, R.string.sv_ch1_path, R.string.sv_ch1_title,
                R.string.sv_ch1_caption, R.string.sv_ch1_narration, R.string.sv_ch1_action,
                11840L, R.drawable.pip_idle, SceneMode.MOCK_PHONE,
                listOf(
                    MockRow("Watch · Chat · Background", "Pick mode beside message box", RowKind.ACTION, highlight = true, toggleAtProgress = 0.32f),
                    MockRow("Top-Right Gear Icon", "Opens Fluffy Pilot Settings", RowKind.ACTION, highlight = true, toggleAtProgress = 0.58f),
                    MockRow("Check the setup video", "No sign-in · No Discord needed", RowKind.INFO)
                )
            ),
            Chapter(
                R.string.sv_ch2_tab, R.string.sv_ch2_path, R.string.sv_ch2_title,
                R.string.sv_ch2_caption, R.string.sv_ch2_narration, R.string.sv_ch2_action,
                16790L, R.drawable.pip_thinking, SceneMode.MOCK_PHONE,
                listOf(
                    MockRow("Google Gemini", "Default ID: gemini-2.5-flash", RowKind.TYPING, highlight = true, toggleAtProgress = 0.25f, typedText = "gemini-2.5-flash"),
                    MockRow("Paste API key", "Google AI Studio · RAM only", RowKind.TYPING, highlight = true, toggleAtProgress = 0.48f, typedText = "AIzaSy••••••••••••••"),
                    MockRow("Use for this session", "Also supports OpenRouter / Ollama", RowKind.ACTION, highlight = true, toggleAtProgress = 0.72f),
                    MockRow("Never saved on disk", "Zero API keys stored in app/.env", RowKind.ALERT)
                )
            ),
            Chapter(
                R.string.sv_ch3_tab, R.string.sv_ch3_path, R.string.sv_ch3_title,
                R.string.sv_ch3_caption, R.string.sv_ch3_narration, R.string.sv_ch3_action,
                14380L, R.drawable.pip_listening, SceneMode.MOCK_PHONE,
                listOf(
                    MockRow("Voice style", "Ultra Cute (Leda) · Bright & sweet", RowKind.ACTION, highlight = true, toggleAtProgress = 0.28f),
                    MockRow("Gemini real cute voice", "gemini-2.5-flash-preview-tts", RowKind.SWITCH, highlight = true, toggleAtProgress = 0.48f),
                    MockRow("Speak replies aloud", "Speaks steps & replies live", RowKind.SWITCH, highlight = true, toggleAtProgress = 0.64f),
                    MockRow("Test cute voice", "Tap to preview Leda right now", RowKind.ACTION, highlight = true, toggleAtProgress = 0.80f)
                )
            ),
            Chapter(
                R.string.sv_ch4_tab, R.string.sv_ch4_path, R.string.sv_ch4_title,
                R.string.sv_ch4_caption, R.string.sv_ch4_narration, R.string.sv_ch4_action,
                16490L, R.drawable.pip_working, SceneMode.MOCK_PHONE,
                listOf(
                    MockRow("Accessibility", "Downloaded apps / Installed services", RowKind.INFO),
                    MockRow("Fluffy Pilot Control", "Flip ON › Tap Allow", RowKind.SWITCH, highlight = true, toggleAtProgress = 0.42f),
                    MockRow("Android 13–15 greyed out?", "App info › ⋮ › Allow restricted settings", RowKind.ALERT, highlight = true, toggleAtProgress = 0.70f),
                    MockRow("Status: Connected", "Screen controls ready anytime", RowKind.INFO)
                )
            ),
            Chapter(
                R.string.sv_ch5_tab, R.string.sv_ch5_path, R.string.sv_ch5_title,
                R.string.sv_ch5_caption, R.string.sv_ch5_narration, R.string.sv_ch5_action,
                14160L, R.drawable.pip_listening, SceneMode.MOCK_PHONE,
                listOf(
                    MockRow("Agent mode", "Screen sharing · Reads controls", RowKind.SWITCH, highlight = true, toggleAtProgress = 0.26f),
                    MockRow("Quick navigation", "Runs routine taps fast", RowKind.SWITCH, highlight = true, toggleAtProgress = 0.45f),
                    MockRow("Plan while listening", "Acts while you are still talking", RowKind.SWITCH, highlight = true, toggleAtProgress = 0.64f),
                    MockRow("Keep listening after task", "Leave OFF for early planning", RowKind.ALERT)
                )
            ),
            Chapter(
                R.string.sv_ch6_tab, R.string.sv_ch6_path, R.string.sv_ch6_title,
                R.string.sv_ch6_caption, R.string.sv_ch6_narration, R.string.sv_ch6_action,
                12740L, R.drawable.pip_working, SceneMode.MOCK_PHONE,
                listOf(
                    MockRow("Microphone & Camera", "App info › Permissions › Allow", RowKind.SWITCH, highlight = true, toggleAtProgress = 0.30f),
                    MockRow("Battery: Unrestricted", "Prevents OS killing voice service", RowKind.ACTION, highlight = true, toggleAtProgress = 0.54f),
                    MockRow("Ask Pip Quick Tile", "Settings › Open Pip anywhere", RowKind.SWITCH, highlight = true, toggleAtProgress = 0.74f),
                    MockRow("Default Digital Assistant", "Optional: Gesture launches Pip", RowKind.INFO)
                )
            ),
            Chapter(
                R.string.sv_ch7_tab, R.string.sv_ch7_path, R.string.sv_ch7_title,
                R.string.sv_ch7_caption, R.string.sv_ch7_narration, R.string.sv_ch7_action,
                16030L, R.drawable.pip_thinking, SceneMode.MOCK_PHONE,
                listOf(
                    MockRow("Non-Root Full Access", "Works on every Android phone", RowKind.INFO),
                    MockRow("Root & Non-Root engine", "Optional su check for Wi-Fi/BT", RowKind.SWITCH, highlight = true, toggleAtProgress = 0.44f),
                    MockRow("Operating pace", "As soon as the screen is ready", RowKind.ACTION, highlight = true, toggleAtProgress = 0.68f),
                    MockRow("UPI & Banking Guard", "PhonePe/Paytm/GPay always blocked", RowKind.ALERT)
                )
            ),
            Chapter(
                R.string.sv_ch8_tab, R.string.sv_ch8_path, R.string.sv_ch8_title,
                R.string.sv_ch8_caption, R.string.sv_ch8_narration, R.string.sv_ch8_action,
                12670L, R.drawable.pip_working, SceneMode.PIPELINE,
                listOf(
                    MockRow("1. Live Voice Stream", "Partial speech captured as you talk", RowKind.INFO, highlight = true, toggleAtProgress = 0.20f),
                    MockRow("2. Early Plan (~100ms)", "Fast path skips AI · Else Gemini plans", RowKind.INFO, highlight = true, toggleAtProgress = 0.50f),
                    MockRow("3. Execute & Cute Reply", "Cursor taps · Leda speaks instantly", RowKind.INFO, highlight = true, toggleAtProgress = 0.80f)
                )
            ),
            Chapter(
                R.string.sv_ch9_tab, R.string.sv_ch9_path, R.string.sv_ch9_title,
                R.string.sv_ch9_caption, R.string.sv_ch9_narration, R.string.sv_ch9_action,
                12090L, R.drawable.pip_done, SceneMode.MOCK_PHONE,
                listOf(
                    MockRow("Front Selfie", "Instant Camera2 capture", RowKind.TYPING, highlight = true, toggleAtProgress = 0.24f, typedText = "\"Front camera se selfie lo\""),
                    MockRow("WhatsApp Message", "Opens chat pre-filled", RowKind.TYPING, highlight = true, toggleAtProgress = 0.48f, typedText = "\"WhatsApp par hi bhejo\""),
                    MockRow("System Fast Path", "Torch · Volume · Wi-Fi · Bluetooth", RowKind.TYPING, highlight = true, toggleAtProgress = 0.72f, typedText = "\"Torch on karo\""),
                    MockRow("Floating Bubble Stop", "Pause or Stop anytime in 1 tap", RowKind.INFO)
                )
            )
        )
    }

    private val ui by lazy { ControlViews(this) }
    private val main = Handler(Looper.getMainLooper())
    private var chapterIndex = 0
    private var playing = true
    private var soundMuted = false
    private var chapterProgress = 0f
    private var totalDurationMs = 0L
    private var lastTickMs = 0L
    private var mediaPlayer: MediaPlayer? = null
    private var mediaActive = false

    private lateinit var stageView: SetupVideoCanvas
    private lateinit var mascotView: ImageView
    private lateinit var stepBadge: TextView
    private lateinit var pathPill: TextView
    private lateinit var voiceBadge: TextView
    private lateinit var chapterTitle: TextView
    private lateinit var captionText: TextView
    private lateinit var timeText: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var playPauseBtn: ImageButton
    private lateinit var muteBtn: Button
    private lateinit var actionBtn: Button
    private lateinit var chapterBar: LinearLayout
    private lateinit var tabRow: LinearLayout
    private lateinit var tabScroll: HorizontalScrollView
    private val tabButtons = mutableListOf<TextView>()

    private val ticker = object : Runnable {
        override fun run() {
            if (!playing) return
            val now = System.currentTimeMillis()
            val dt = (now - lastTickMs).coerceIn(0L, 120L)
            lastTickMs = now
            val ch = chapters[chapterIndex]
            val mp = mediaPlayer
            if (mediaActive && mp != null) {
                try {
                    val dur = mp.duration.coerceAtLeast(1)
                    chapterProgress = (mp.currentPosition.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                } catch (_: IllegalStateException) {
                    chapterProgress += dt.toFloat() / ch.durationMs.toFloat()
                }
            } else {
                chapterProgress += dt.toFloat() / ch.durationMs.toFloat()
            }

            if (chapterProgress >= 1f && !mediaActive) {
                advanceAfterChapter()
                return
            }
            updateTimelineUi()
            stageView.update(chapterProgress, playing && !soundMuted)
            main.postDelayed(this, 16L)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        totalDurationMs = chapters.sumOf { it.durationMs }
        buildUi()
        refreshVoiceBadge()
        goToChapter(0, narrate = true)
        startTicker()
    }

    private fun bundledRawId(index: Int): Int =
        resources.getIdentifier("sv_ch${index + 1}", "raw", packageName)

    private fun hasAnyBundledAudio(): Boolean =
        chapters.indices.any { bundledRawId(it) != 0 }

    private fun refreshVoiceBadge() {
        val textRes = when {
            hasAnyBundledAudio() -> R.string.sv_voice_bundled
            GeminiVoice.canUse(this) -> R.string.sv_voice_live
            else -> R.string.sv_voice_device
        }
        voiceBadge.setText(textRes)
    }

    private fun buildUi() = with(ui) {
        val root = FrameLayout(context).apply {
            setBackgroundColor(ink)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        root.addView(LiquidBackdropView(context, dark), MATCH_PARENT, MATCH_PARENT)

        val content = column().apply {
            setPadding(dp(16), dp(10), dp(16), dp(14))
        }

        // Top header bar
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(R.drawable.pip_back, R.string.pip_back, card).apply {
                background = glassCard(context, dark, 22)
                attachGlassPress()
                setOnClickListener { finish() }
            })
            val titleCol = column().apply {
                addView(title(R.string.setup_video_title, 19))
                voiceBadge = label(R.string.sv_voice_device, 11, mint).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                addView(voiceBadge)
            }
            addView(titleCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
                marginEnd = dp(8)
            })
            muteBtn = button(R.string.sv_sound_on, color = card).apply {
                background = glassCard(context, dark, 20)
                setTextColor(mint)
                textSize = 12f
                minHeight = dp(48)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                attachGlassPress()
                setOnClickListener {
                    soundMuted = !soundMuted
                    setText(if (soundMuted) R.string.sv_sound_off else R.string.sv_sound_on)
                    if (soundMuted) stopAllAudio()
                    else speakCurrentChapter()
                }
            }
            addView(muteBtn)
        }
        content.line(header, 0)

        // Chapter segment bars
        chapterBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chapters.indices.forEach { idx ->
            val seg = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                progress = 0
                progressTintList = ColorStateList.valueOf(mint)
                progressBackgroundTintList = ColorStateList.valueOf(if (dark) 0x44FFFFFF else 0x33B23660)
                setOnClickListener { jumpTo(idx) }
            }
            chapterBar.addView(seg, LinearLayout.LayoutParams(0, dp(5), 1f).apply {
                if (idx > 0) marginStart = dp(4)
            })
        }
        content.line(chapterBar, 10)

        // Scrollable chapter pill tabs for instant jump-to-step
        tabScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chapters.forEachIndexed { idx, ch ->
            val pill = label(ch.tabRes, 12, primaryText).apply {
                typeface = strong
                minHeight = dp(48)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = glassCard(context, dark, 18)
                attachGlassPress(0.95f)
                setOnClickListener { jumpTo(idx) }
            }
            tabButtons.add(pill)
            tabRow.addView(pill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                if (idx > 0) marginStart = dp(6)
            })
        }
        tabScroll.addView(tabRow, WRAP_CONTENT, WRAP_CONTENT)
        content.line(tabScroll, 8)

        // Main Animated Video Screen Frame
        val videoFrame = FrameLayout(context).apply {
            background = glassCard(context, dark, 26)
            elevation = dp(10).toFloat()
            clipToOutline = true
        }
        stageView = SetupVideoCanvas(context, dark, mint, primaryText, muted)
        mascotView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val topLeftCol = column().apply {
            stepBadge = label(size = 11, color = if (dark) ink else Color.WHITE).apply {
                typeface = strong
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = glassPill(context, mint, dark, 14)
            }
            pathPill = label(size = 11, color = primaryText).apply {
                typeface = strong
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = glassCard(context, dark, 12)
            }
            addView(stepBadge, WRAP_CONTENT, WRAP_CONTENT)
            addView(pathPill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
        }
        videoFrame.addView(stageView, MATCH_PARENT, MATCH_PARENT)
        videoFrame.addView(mascotView, FrameLayout.LayoutParams(dp(74), dp(74), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(10)
            marginEnd = dp(10)
        })
        videoFrame.addView(topLeftCol, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(12)
            marginStart = dp(12)
            marginEnd = dp(88)
        })

        content.addView(videoFrame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(10)
            bottomMargin = dp(10)
        })

        // Detailed subtitles card (scrollable for small screens)
        val captionCard = FrameLayout(context).apply {
            background = glassCard(context, dark, 22)
        }
        val captionScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            val inner = column().apply {
                setPadding(dp(14), dp(10), dp(14), dp(10))
                chapterTitle = label(size = 16, color = primaryText).apply { typeface = strong }
                captionText = label(size = 13, color = muted).apply {
                    setLineSpacing(dp(2).toFloat(), 1f)
                }
                line(chapterTitle, 0)
                line(captionText, 4)
            }
            addView(inner, MATCH_PARENT, WRAP_CONTENT)
        }
        captionCard.addView(captionScroll, MATCH_PARENT, WRAP_CONTENT)
        content.addView(captionCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(2)
        })
        captionCard.post {
            val maxCaptionH = (root.height * 0.16f).toInt().coerceAtLeast(dp(84))
            if (captionCard.height > maxCaptionH) {
                captionCard.layoutParams = (captionCard.layoutParams as LinearLayout.LayoutParams).apply {
                    height = maxCaptionH
                }
            }
        }

        // Video Timeline Scrubber + Timecode
        seekBar = SeekBar(context).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(mint)
            thumbTintList = ColorStateList.valueOf(mint)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val targetMs = (totalDurationMs * (progress / 1000f)).toLong()
                    seekToMs(targetMs)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        timeText = label(size = 11, color = muted).apply { gravity = Gravity.END }
        content.line(seekBar, 4)
        content.line(timeText, 0)

        // Playback controls
        val controls = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val prev = button(R.string.sv_prev, color = card).apply {
                background = glassCard(context, dark, 22)
                setTextColor(primaryText)
                minHeight = dp(48)
                attachGlassPress()
                setOnClickListener { jumpTo((chapterIndex - 1).coerceAtLeast(0)) }
            }
            playPauseBtn = iconButton(R.drawable.video_pause, R.string.sv_play_pause, mint, if (dark) ink else Color.WHITE).apply {
                background = glassPill(context, mint, dark, 28)
                attachGlassPress()
                setOnClickListener { togglePlayPause() }
            }
            val next = button(R.string.sv_next, color = card).apply {
                background = glassCard(context, dark, 22)
                setTextColor(primaryText)
                minHeight = dp(48)
                attachGlassPress()
                setOnClickListener {
                    jumpTo(if (chapterIndex < chapters.lastIndex) chapterIndex + 1 else 0)
                }
            }
            addView(prev, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(playPauseBtn, LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            })
            addView(next, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        content.line(controls, 6)

        actionBtn = button(R.string.sv_ch1_action, R.id.setup_video_action, mint).apply {
            background = glassPill(context, mint, dark, 24)
            setTextColor(if (dark) ink else Color.WHITE)
            minHeight = dp(48)
            attachGlassPress()
            setOnClickListener { openChapterSetting() }
        }
        content.line(actionBtn, 8)

        root.addView(content, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)
    }

    private fun jumpTo(index: Int) {
        goToChapter(index, narrate = true)
        if (!playing) {
            playing = true
            updatePlayIcon()
            startTicker()
        }
    }

    private fun advanceAfterChapter() {
        if (chapterIndex < chapters.lastIndex) {
            goToChapter(chapterIndex + 1, narrate = true)
            startTicker()
        } else {
            chapterProgress = 1f
            playing = false
            main.removeCallbacks(ticker)
            updateTimelineUi()
            stageView.update(1f, false)
            updatePlayIcon()
        }
    }

    private fun togglePlayPause() {
        if (chapterIndex == chapters.lastIndex && chapterProgress >= 0.99f) {
            jumpTo(0)
            return
        }
        playing = !playing
        updatePlayIcon()
        if (playing) {
            val mp = mediaPlayer
            if (mediaActive && mp != null && !soundMuted) {
                try { mp.start() } catch (_: IllegalStateException) {}
            } else if (!soundMuted) {
                speakCurrentChapter()
            }
            startTicker()
        } else {
            main.removeCallbacks(ticker)
            val mp = mediaPlayer
            if (mediaActive && mp != null) {
                try { if (mp.isPlaying) mp.pause() } catch (_: IllegalStateException) {}
            }
            PipVoiceOutput.stop()
            stageView.update(chapterProgress, false)
        }
    }

    private fun updatePlayIcon() {
        val iconRes = when {
            chapterIndex == chapters.lastIndex && chapterProgress >= 0.99f -> R.drawable.video_replay
            playing -> R.drawable.video_pause
            else -> R.drawable.video_play
        }
        playPauseBtn.setImageDrawable(ui.icon(iconRes, if (ui.dark) ui.ink else Color.WHITE))
    }

    private fun startTicker() {
        main.removeCallbacks(ticker)
        lastTickMs = System.currentTimeMillis()
        main.post(ticker)
    }

    private fun goToChapter(index: Int, narrate: Boolean) {
        chapterIndex = index.coerceIn(chapters.indices)
        chapterProgress = 0f
        stopAllAudio()
        val ch = chapters[chapterIndex]
        stepBadge.text = getString(R.string.intro_page, chapterIndex + 1, chapters.size)
        pathPill.setText(ch.pathRes)
        chapterTitle.setText(ch.titleRes)
        captionText.setText(ch.captionRes)
        actionBtn.setText(ch.actionLabelRes)
        mascotView.setImageResource(ch.pose)
        mascotView.scaleX = 0.84f
        mascotView.scaleY = 0.84f
        mascotView.animate().scaleX(1f).scaleY(1f).setDuration(260L).start()
        highlightActiveTab()
        stageView.setChapter(ch.mode, ch.rows)
        updateTimelineUi()
        updatePlayIcon()
        if (narrate && !soundMuted) speakCurrentChapter()
    }

    private fun highlightActiveTab() = with(ui) {
        tabButtons.forEachIndexed { idx, tv ->
            val selected = idx == chapterIndex
            tv.background = if (selected) glassPill(context, mint, dark, 18) else glassCard(context, dark, 18)
            tv.setTextColor(if (selected) (if (dark) ink else Color.WHITE) else primaryText)
            if (selected) {
                tabScroll.post {
                    val targetX = (tv.left - tabScroll.width / 3).coerceAtLeast(0)
                    tabScroll.smoothScrollTo(targetX, 0)
                }
            }
        }
    }

    private fun speakCurrentChapter(seekProgress: Float = 0f) {
        if (soundMuted) return
        stopAllAudio()
        val rawId = bundledRawId(chapterIndex)
        if (rawId != 0) {
            var mp: MediaPlayer? = null
            try {
                val afd = resources.openRawResourceFd(rawId)
                if (afd != null) {
                    mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                        afd.close()
                        prepare()
                        setVolume(1f, 1f)
                        if (seekProgress > 0.01f && seekProgress < 0.99f) {
                            seekTo((duration * seekProgress).toInt())
                        }
                        setOnErrorListener { player, _, _ ->
                            if (mediaPlayer === player) {
                                stopAllAudio()
                                PipVoiceOutput.speak(
                                    this@SetupVideoActivity,
                                    getString(chapters[chapterIndex].narrationRes),
                                    flush = true,
                                    maxChars = 420
                                )
                            }
                            true
                        }
                        setOnCompletionListener { player ->
                            if (mediaPlayer === player && playing) {
                                mediaActive = false
                                advanceAfterChapter()
                            }
                        }
                    }
                    mediaPlayer = mp
                    mediaActive = true
                    if (playing) mp.start()
                    return
                }
            } catch (_: Exception) {
                try { mp?.release() } catch (_: Exception) {}
                mediaPlayer = null
                mediaActive = false
            }
        }
        // Fallback: live GeminiVoice (if user pasted key in Model Settings) else cute local TTS.
        PipVoiceOutput.speak(this, getString(chapters[chapterIndex].narrationRes), flush = true, maxChars = 420)
    }

    private fun stopAllAudio() {
        mediaActive = false
        mediaPlayer?.let { mp ->
            try {
                mp.setOnCompletionListener(null)
                mp.setOnErrorListener(null)
                if (mp.isPlaying) mp.stop()
                mp.release()
            } catch (_: Exception) {}
        }
        mediaPlayer = null
        PipVoiceOutput.stop()
    }

    private fun seekToMs(ms: Long) {
        var acc = 0L
        for (i in chapters.indices) {
            val dur = chapters[i].durationMs
            if (ms <= acc + dur || i == chapters.lastIndex) {
                val changed = i != chapterIndex
                chapterIndex = i
                chapterProgress = ((ms - acc).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                val ch = chapters[i]
                if (changed) {
                    stopAllAudio()
                    stepBadge.text = getString(R.string.intro_page, i + 1, chapters.size)
                    pathPill.setText(ch.pathRes)
                    chapterTitle.setText(ch.titleRes)
                    captionText.setText(ch.captionRes)
                    actionBtn.setText(ch.actionLabelRes)
                    mascotView.setImageResource(ch.pose)
                    highlightActiveTab()
                    stageView.setChapter(ch.mode, ch.rows)
                    if (!soundMuted && playing) speakCurrentChapter()
                } else if (mediaActive) {
                    mediaPlayer?.let { mp ->
                        try {
                            mp.seekTo((mp.duration * chapterProgress).toInt())
                        } catch (_: Exception) {}
                    }
                }
                stageView.update(chapterProgress, playing && !soundMuted)
                updateTimelineUi()
                updatePlayIcon()
                return
            }
            acc += dur
        }
    }

    private fun updateTimelineUi() {
        var elapsed = 0L
        for (i in chapters.indices) {
            val bar = chapterBar.getChildAt(i) as? ProgressBar ?: continue
            val p = when {
                i < chapterIndex -> { elapsed += chapters[i].durationMs; 1000 }
                i == chapterIndex -> {
                    elapsed += (chapters[i].durationMs * chapterProgress).toLong()
                    (chapterProgress * 1000f).toInt().coerceIn(0, 1000)
                }
                else -> 0
            }
            bar.progress = p
        }
        val overall = if (totalDurationMs > 0) (elapsed * 1000L / totalDurationMs).toInt().coerceIn(0, 1000) else 0
        seekBar.progress = overall
        timeText.text = "${fmt(elapsed)} / ${fmt(totalDurationMs)}"
    }

    private fun fmt(ms: Long): String {
        val sec = (ms / 1000L).toInt()
        return String.format("%02d:%02d", sec / 60, sec % 60)
    }

    private fun openChapterSetting() {
        when (chapterIndex) {
            0, 2, 4 -> startActivity(Intent(this, PipSettings::class.java))
            1 -> startActivity(Intent(this, ModelSettings::class.java))
            3 -> accessSettings()
            5 -> microphoneSettings()
            6 -> startActivity(Intent(this, PhoneControls::class.java))
            7 -> startActivity(Intent(this, LiveSettings::class.java))
            8 -> startActivity(
                Intent(this, SelfieCaptureActivity::class.java)
                    .putExtra(SelfieCaptureActivity.EXTRA_LENS_FRONT, true)
                    .putExtra(SelfieCaptureActivity.EXTRA_AUTO_CAPTURE, false)
            )
        }
    }

    override fun onPause() {
        main.removeCallbacks(ticker)
        stopAllAudio()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        refreshVoiceBadge()
        if (playing) {
            if (!mediaActive && !soundMuted && chapterProgress > 0.01f && chapterProgress < 0.99f) {
                speakCurrentChapter(chapterProgress)
            }
            startTicker()
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(ticker)
        stopAllAudio()
        super.onDestroy()
    }

    // Crisp animated phone mockup & real-time pipeline visualizer inside the video player.
    private class SetupVideoCanvas(
        context: android.content.Context,
        private val dark: Boolean,
        private val accent: Int,
        private val textPrimary: Int,
        private val textMuted: Int
    ) : View(context) {
        private val dp = resources.displayMetrics.density
        private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * dp
        }
        private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12.8f * dp
            isFakeBoldText = true
            color = textPrimary
        }
        private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 10.6f * dp
            color = textMuted
        }
        private val switchTrack = Paint(Paint.ANTI_ALIAS_FLAG)
        private val switchThumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * dp
            color = accent
        }
        private val phonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xD8211927.toInt() else 0xF5FFFFFF.toInt()
        }
        private val phoneStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * dp
            color = if (dark) 0x65FFFFFF else 0xC8FFFFFF.toInt()
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * dp
            strokeCap = Paint.Cap.ROUND
            color = accent
        }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
        }
        private val ease = AccelerateDecelerateInterpolator()
        private var mode: SceneMode = SceneMode.MOCK_PHONE
        private var rows: List<MockRow> = emptyList()
        private var progress = 0f
        private var speakingWave = true

        fun setChapter(sceneMode: SceneMode, list: List<MockRow>) {
            mode = sceneMode
            rows = list
            progress = 0f
            invalidate()
        }

        fun update(p: Float, showWave: Boolean) {
            progress = p.coerceIn(0f, 1f)
            speakingWave = showWave
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f || rows.isEmpty()) return

            // Phone mockup frame below top badges
            val padH = w * 0.055f
            val top = (h * 0.24f).coerceAtLeast(78f * dp)
            val bottom = h - 22f * dp
            if (bottom - top < 80f * dp) return
            val phoneRect = RectF(padH, top, w - padH, bottom)
            canvas.drawRoundRect(phoneRect, 24f * dp, 24f * dp, phonePaint)
            canvas.drawRoundRect(phoneRect, 24f * dp, 24f * dp, phoneStroke)

            // Dynamic island pill
            val islandW = 58f * dp
            val islandH = 8f * dp
            val islandRect = RectF(w / 2f - islandW / 2f, top + 8f * dp, w / 2f + islandW / 2f, top + 8f * dp + islandH)
            cardPaint.color = if (dark) 0x66FFFFFF else 0x22000000
            canvas.drawRoundRect(islandRect, islandH / 2f, islandH / 2f, cardPaint)

            if (mode == SceneMode.PIPELINE) {
                drawPipeline(canvas, phoneRect, top + 28f * dp, bottom - 14f * dp)
            } else {
                drawMockRows(canvas, phoneRect, top + 26f * dp, bottom - 12f * dp)
            }

            // Live audio waveform bars below phone mockup
            val bars = 16
            val barW = 4f * dp
            val barGap = 6f * dp
            val totalWaveW = bars * barW + (bars - 1) * barGap
            val startX = (w - totalWaveW) / 2f
            val baseY = h - 10f * dp
            for (i in 0 until bars) {
                val amp = if (speakingWave) {
                    (0.28f + 0.72f * kotlin.math.abs(sin((progress * 18f + i * 0.6f).toDouble())).toFloat())
                } else 0.16f
                val bh = (4f + amp * 9f) * dp
                wavePaint.alpha = if (speakingWave) 185 else 75
                val left = startX + i * (barW + barGap)
                canvas.drawRoundRect(RectF(left, baseY - bh, left + barW, baseY), barW / 2f, barW / 2f, wavePaint)
            }
        }

        private fun drawPipeline(canvas: Canvas, phoneRect: RectF, innerTop: Float, innerBottom: Float) {
            val innerPad = 16f * dp
            val availH = innerBottom - innerTop
            val gap = 16f * dp
            val nodeH = ((availH - gap * (rows.size - 1)) / rows.size).coerceIn(48f * dp, 76f * dp)
            val totalH = nodeH * rows.size + gap * (rows.size - 1)
            val startY = innerTop + (availH - totalH) / 2f
            val cx = phoneRect.centerX()

            // Vertical connector line + animated traveling pulse
            linePaint.alpha = 85
            canvas.drawLine(cx, startY + nodeH / 2f, cx, startY + totalH - nodeH / 2f, linePaint)
            val pulseY = startY + nodeH / 2f + ((progress * 1.4f) % 1f) * (totalH - nodeH)
            cursorPaint.alpha = 235
            canvas.drawCircle(cx, pulseY, 6.5f * dp, cursorPaint)
            ripplePaint.alpha = 140
            canvas.drawCircle(cx, pulseY, 12f * dp, ripplePaint)

            rows.forEachIndexed { idx, row ->
                val active = progress >= row.toggleAtProgress - 0.12f
                val rTop = startY + idx * (nodeH + gap)
                val rect = RectF(phoneRect.left + innerPad, rTop, phoneRect.right - innerPad, rTop + nodeH)
                cardPaint.color = if (active) {
                    if (dark) 0x55B23660 else 0x26B23660
                } else {
                    if (dark) 0x33FFFFFF else 0xFFF7F0F3.toInt()
                }
                cardPaint.alpha = 255
                canvas.drawRoundRect(rect, 16f * dp, 16f * dp, cardPaint)
                strokePaint.color = accent
                strokePaint.alpha = if (active) 240 else 80
                canvas.drawRoundRect(rect, 16f * dp, 16f * dp, strokePaint)

                // Step dot
                cursorPaint.alpha = if (active) 255 else 110
                canvas.drawCircle(rect.left + 20f * dp, rect.centerY(), 8f * dp, cursorPaint)
                switchThumb.alpha = 255
                canvas.drawCircle(rect.left + 20f * dp, rect.centerY(), 3f * dp, switchThumb)

                val maxTextW = rect.width() - 48f * dp
                val t = TextUtils.ellipsize(row.label, titlePaint, maxTextW, TextUtils.TruncateAt.END).toString()
                val s = TextUtils.ellipsize(row.detail, subPaint, maxTextW, TextUtils.TruncateAt.END).toString()
                titlePaint.alpha = 255
                subPaint.alpha = 235
                canvas.drawText(t, rect.left + 38f * dp, rect.centerY() - 3f * dp, titlePaint)
                canvas.drawText(s, rect.left + 38f * dp, rect.centerY() + 13f * dp, subPaint)
            }
        }

        private fun drawMockRows(canvas: Canvas, phoneRect: RectF, innerTop: Float, innerBottom: Float) {
            val innerPad = 12f * dp
            val availH = innerBottom - innerTop
            val gap = 7f * dp
            val rowH = ((availH - gap * (rows.size - 1)) / rows.size).coerceIn(38f * dp, 66f * dp)

            var targetX = phoneRect.right - 36f * dp
            var targetY = innerTop + rowH / 2f
            var activeRowFound = false

            rows.forEachIndexed { idx, row ->
                val appear = ((progress - idx * 0.06f) / 0.16f).coerceIn(0f, 1f)
                val eased = ease.getInterpolation(appear)
                val slide = (1f - eased) * 14f * dp
                val rTop = innerTop + idx * (rowH + gap) + slide
                val rect = RectF(phoneRect.left + innerPad, rTop, phoneRect.right - innerPad, rTop + rowH)

                val isAlert = row.kind == RowKind.ALERT
                val toggledOn = row.kind == RowKind.SWITCH && progress >= row.toggleAtProgress
                val flip = if (row.kind == RowKind.SWITCH) ((progress - row.toggleAtProgress) / 0.10f).coerceIn(0f, 1f) else 0f

                cardPaint.color = when {
                    isAlert -> if (dark) 0x55E08A2B else 0x26E08A2B
                    row.highlight && progress >= row.toggleAtProgress - 0.10f ->
                        if (dark) 0x52B23660 else 0x22B23660
                    else -> if (dark) 0x33FFFFFF else 0xFFF7F0F3.toInt()
                }
                cardPaint.alpha = (cardPaint.alpha * eased).toInt()
                canvas.drawRoundRect(rect, 14f * dp, 14f * dp, cardPaint)

                if (row.highlight || isAlert) {
                    strokePaint.color = if (isAlert) 0xFFE08A2B.toInt() else accent
                    strokePaint.alpha = ((if (toggledOn || isAlert) 220 else 115) * eased).toInt()
                    canvas.drawRoundRect(rect, 14f * dp, 14f * dp, strokePaint)
                }

                val rightReserve = when (row.kind) {
                    RowKind.SWITCH -> 56f * dp
                    RowKind.ACTION -> 52f * dp
                    else -> 16f * dp
                }
                val maxTextW = (rect.width() - 14f * dp - rightReserve).coerceAtLeast(40f * dp)

                val subtitle = if (row.kind == RowKind.TYPING && row.typedText.isNotEmpty()) {
                    val tp = ((progress - (row.toggleAtProgress - 0.16f)) / 0.22f).coerceIn(0f, 1f)
                    val count = (row.typedText.length * tp).toInt().coerceIn(0, row.typedText.length)
                    val cursor = if (tp in 0.01f..0.99f && ((progress * 10f).toInt() % 2 == 0)) "|" else ""
                    if (count > 0) row.typedText.substring(0, count) + cursor else row.detail
                } else row.detail

                titlePaint.alpha = (255 * eased).toInt()
                subPaint.alpha = (235 * eased).toInt()
                val titleStr = TextUtils.ellipsize(row.label, titlePaint, maxTextW, TextUtils.TruncateAt.END).toString()
                val subStr = TextUtils.ellipsize(subtitle, subPaint, maxTextW, TextUtils.TruncateAt.END).toString()
                canvas.drawText(titleStr, rect.left + 12f * dp, rect.centerY() - 2.5f * dp, titlePaint)
                canvas.drawText(subStr, rect.left + 12f * dp, rect.centerY() + 12f * dp, subPaint)

                if (row.kind == RowKind.SWITCH) {
                    val swW = 38f * dp
                    val swH = 21f * dp
                    val swRect = RectF(rect.right - swW - 10f * dp, rect.centerY() - swH / 2f, rect.right - 10f * dp, rect.centerY() + swH / 2f)
                    switchTrack.color = if (flip > 0.4f) accent else if (dark) 0x55FFFFFF else 0x336F5F69
                    canvas.drawRoundRect(swRect, swH / 2f, swH / 2f, switchTrack)
                    val cx = swRect.left + swH / 2f + ease.getInterpolation(flip) * (swW - swH)
                    canvas.drawCircle(cx, swRect.centerY(), swH * 0.36f, switchThumb)

                    if (row.highlight && !activeRowFound && progress in (row.toggleAtProgress - 0.18f)..(row.toggleAtProgress + 0.14f)) {
                        targetX = swRect.centerX()
                        targetY = swRect.centerY()
                        activeRowFound = true
                    }
                } else if (row.kind == RowKind.ACTION) {
                    val pillW = 36f * dp
                    val pillH = 20f * dp
                    val pr = RectF(rect.right - pillW - 10f * dp, rect.centerY() - pillH / 2f, rect.right - 10f * dp, rect.centerY() + pillH / 2f)
                    switchTrack.color = if (progress >= row.toggleAtProgress) accent else if (dark) 0x55FFFFFF else 0x26B23660
                    canvas.drawRoundRect(pr, pillH / 2f, pillH / 2f, switchTrack)
                    if (row.highlight && !activeRowFound && progress in (row.toggleAtProgress - 0.18f)..(row.toggleAtProgress + 0.14f)) {
                        targetX = pr.centerX()
                        targetY = pr.centerY()
                        activeRowFound = true
                    }
                } else if (row.highlight && !activeRowFound && progress in (row.toggleAtProgress - 0.16f)..(row.toggleAtProgress + 0.14f)) {
                    targetX = rect.right - 26f * dp
                    targetY = rect.centerY()
                    activeRowFound = true
                }
            }

            if (activeRowFound && progress > 0.10f) {
                val pulse = ((progress * 5.0f) % 1f)
                ripplePaint.alpha = ((1f - pulse) * 215f).toInt()
                canvas.drawCircle(targetX, targetY, (9f + 20f * pulse) * dp, ripplePaint)
                cursorPaint.alpha = 215
                canvas.drawCircle(targetX, targetY, 7f * dp, cursorPaint)
                switchThumb.alpha = 255
                canvas.drawCircle(targetX, targetY, 3f * dp, switchThumb)
            }
        }
    }
}
