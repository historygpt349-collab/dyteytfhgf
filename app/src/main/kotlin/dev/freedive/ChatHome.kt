package dev.freedive

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowInsets
import android.widget.Button
import android.content.IntentFilter
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.view.HapticFeedbackConstants
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.doOnPreDraw
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import java.time.LocalTime

internal enum class ChatMode(val label: Int, val id: Int, val prompt: Int) {
    TEXT(R.string.chat_only, R.id.chat_mode_only, R.string.chat_text_prompt),
    WATCH(R.string.chat_watch, R.id.chat_mode_watch, R.string.chat_watch_prompt),
    BACKGROUND(R.string.chat_background, R.id.chat_mode_background, R.string.chat_background_prompt)
}

// Keep the composer anchored while the transcript scrolls and Android resizes the viewport.
internal class ChatHome(
    private val host: Activity,
    private val changeMode: (ChatMode) -> Unit,
    private val switch: (String?, Boolean) -> Unit,
    private val stop: () -> Unit
) {
    private val ui = ControlViews(host)
    private val modes = ChatModes(ui, changeMode)
    private val closeDisplay = ui.button(R.string.pip_display_close, R.id.pip_display_close, ui.ink).apply {
        visibility = View.GONE
        setTextColor(ui.mint)
        setCompoundDrawablesRelativeWithIntrinsicBounds(ui.icon(R.drawable.answer_close, ui.mint), null, null, null)
        compoundDrawablePadding = ui.dp(5)
        setOnClickListener {
            if (!host.isFinishing && !host.isDestroyed && host.hasPipPreview)
                host.closePipDisplay()
        }
    }
    private val greeting = ui.title(R.string.chat_help, if (ui.compact) 24 else 29)
    private val time = ui.label(size = 15, color = ui.mint)
    private val scroll = ScrollView(host)
    private val feed = ui.column()
    private val intro = ui.column()
    private val expanded = mutableSetOf<Long>()
    private lateinit var portrait: PipPortrait
    private lateinit var handle: ImageButton
    private lateinit var updateDot: View
    private lateinit var updateBanner: LinearLayout
    private lateinit var updateBannerTitle: TextView
    private lateinit var updateBannerBody: TextView
    private lateinit var quickStrip: HorizontalScrollView
    private var drawer: Dialog? = null
    private var empty = true
    private var typing = false
    private var last = -1L
    private var ticker: TextView? = null
    private val clock = object : Runnable {
        override fun run() {
            val label = ticker ?: return
            label.text = DateUtils.formatElapsedTime(ChatTasks.elapsed / 1000)
            label.postDelayed(this, 1000)
        }
    }

    private fun fit(width: Int = WRAP_CONTENT, height: Int = WRAP_CONTENT) =
        LinearLayout.LayoutParams(width, height)
    private fun stretch() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
    private fun horizontal() = LinearLayout(host).apply {
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
    }

    fun layout(model: Button, toggle: Button, summary: Button, compose: View, status: TextView, review: Button): View =
        with(ui) {
            val compactHeight = config.screenHeightDp < 560
            val margin = maxOf(dp(if (compact) 12 else 16), dp((config.screenWidthDp - 660) / 2))
            val header = horizontal().apply {
                addView(iconButton(R.drawable.chat_menu, R.string.chat_menu, ink).apply {
                    id = R.id.chat_menu
                    setOnClickListener { openDrawer() }
                })
                addView(iconButton(R.drawable.chat_new, R.string.chat_new, ink).apply {
                    id = R.id.chat_new
                    setOnClickListener { switch(null, false) }
                })
                model.apply {
                    background = ripple(card, 24)
                    compoundDrawablePadding = dp(4)
                    setPadding(dp(14), 0, dp(12), 0)
                }
                addView(FrameLayout(host).apply {
                    addView(model, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
                }, stretch())
                handle = iconButton(R.drawable.pip_access, R.string.control_show, ink).apply {
                    setOnClickListener { toggle.performClick() }
                    isVisible = false
                }
                addView(handle)
                val settingsFrame = FrameLayout(host).apply {
                    addView(iconButton(R.drawable.pip_settings, R.string.pip_settings, ink).apply {
                        id = R.id.pip_settings
                        setOnClickListener { host.safeStartActivity(Intent(host, PipSettings::class.java)) }
                    })
                    updateDot = View(host).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(0xFFFF002B.toInt())
                            setStroke(dp(1), ink)
                        }
                        visibility = View.GONE
                    }
                    addView(updateDot, FrameLayout.LayoutParams(dp(10), dp(10), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(8)
                        marginEnd = dp(8)
                    })
                }
                addView(settingsFrame)
            }
            updateBannerTitle = label(size = 14, color = primaryText).apply { typeface = strong }
            updateBannerBody = label(size = 12, color = muted)
            updateBanner = LinearLayout(host).apply {
                id = R.id.update_banner
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(10), dp(10))
                background = glassCard(host, dark, 22)
                visibility = View.GONE
                addView(column().apply {
                    addView(updateBannerTitle)
                    addView(updateBannerBody)
                }, stretch())
                addView(button(R.string.update_download_install, R.id.update_banner_btn, mint).apply {
                    textSize = 12f
                    minHeight = dp(48)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    setTextColor(if (dark) ink else Color.WHITE)
                    background = glassPill(host, mint, dark, 20)
                    attachGlassPress()
                    setOnClickListener {
                        AppUpdater.latestUpdate?.let { rel -> AppUpdater.showUpdateDialog(host, rel) }
                    }
                })
                addView(iconButton(R.drawable.answer_close, R.string.update_later, Color.TRANSPARENT, muted).apply {
                    id = R.id.update_banner_dismiss
                    setOnClickListener {
                        AppUpdater.latestUpdate?.let { rel -> AppUpdater.skipTag(host, rel.tag) }
                        refreshUpdateBanner()
                    }
                })
            }
            quickStrip = buildQuickStrip()
            portrait = PipPortrait(host, scene = false)
            intro.apply {
                gravity = Gravity.CENTER
                addView(portrait, fit(MATCH_PARENT, dp(if (config.screenHeightDp < 730) 162 else 214)))
                time.typeface = strong
                time.gravity = Gravity.CENTER
                line(time, 0)
                greeting.gravity = Gravity.CENTER
                line(greeting, 3)
                line(label(R.string.chat_private_hint, 14).apply {
                    id = R.id.chat_private
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(4), dp(14), dp(4))
                }, 8)
                addView(toggle, fit().apply { topMargin = dp(18) })
                addView(button(R.string.check_setup_video, R.id.setup_video_button, card).apply {
                    minHeight = dp(48)
                    textSize = 14f
                    setTextColor(mint)
                    setPadding(dp(18), dp(8), dp(18), dp(8))
                    compoundDrawablePadding = dp(7)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(icon(R.drawable.video_play, mint), null, null, null)
                    background = glassCard(context, dark, 24)
                    elevation = dp(4).toFloat()
                    attachGlassPress()
                    setOnClickListener { host.safeStartActivity(Intent(host, SetupVideoActivity::class.java)) }
                }, fit().apply { topMargin = dp(10) })
            }
            scroll.apply {
                id = R.id.chat_history
                isFillViewport = true
                isVerticalScrollBarEnabled = false
                isFocusableInTouchMode = true
                importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
                addView(column().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(3), 0, dp(3), dp(10))
                    addView(intro, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
                    line(feed, 0)
                    line(status)
                    line(review)
                })
            }
            val latest = Runnable { follow() }
            val mainCol = column().apply {
                setPadding(margin, dp(6), margin, dp(1))
                post { requestApplyInsets() }
                line(header, 0)
                line(updateBanner, 6)
                addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                addView(closeDisplay, fit().apply { gravity = Gravity.CENTER_HORIZONTAL })
                line(quickStrip, 4)
                line(modes, 6)
                line(compose, 10)
                line(summary, 1)
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = compatBarInsets(insets, includeIme = true)
                    val ime = compatImeVisible(insets)
                    view.setPadding(bars.left + margin, bars.top + dp(6), bars.right + margin,
                        bars.bottom + if (ime) dp(8) else dp(1))
                    if (typing != ime) {
                        typing = ime
                        closeDisplay.isVisible = !ime && host.hasPipPreview
                        if (nearEnd()) view.post(latest)
                    }
                    val height = host.windowManager.compatBounds().height() - bars.top - bars.bottom
                    header.isVisible = height >= dp(230)
                    summary.isVisible = !ime
                    quickStrip.isVisible = !ime && height >= dp(360)
                    modes.isVisible = height >= dp(280)
                    portrait.isVisible = !ime && !compactHeight
                    toggle.isVisible = !ime
                    intro.isVisible = empty && !ime
                    insets
                }
            }
            header.glassEnter(0L, 10f)
            intro.glassEnter(60L, 16f)
            modes.glassEnter(110L, 14f)
            compose.glassEnter(150L, 16f)
            FrameLayout(host).apply {
                setBackgroundColor(ink)
                addView(LiquidBackdropView(host, dark), MATCH_PARENT, MATCH_PARENT)
                addView(mainCol, MATCH_PARENT, MATCH_PARENT)
            }
        }

    private fun tick() {
        ticker?.removeCallbacks(clock)
        clock.run()
    }

    fun pause() { ticker?.removeCallbacks(clock) }

    fun dispose() {
        pause()
        drawer?.dismiss()
    }

    fun refresh(mode: ChatMode) = with(ui) {
        val privateChat = ChatTasks.privateMode
        closeDisplay.isVisible = !typing && host.hasPipPreview
        closeDisplay.setText(if (ChatTasks.active && mode == ChatMode.BACKGROUND)
            R.string.pip_display_end else R.string.pip_display_close)
        val toggle = intro.findViewById<Button>(R.id.control_toggle)
        if (toggle != null) {
            handle.contentDescription = toggle.text
            handle.setImageDrawable(toggle.compoundDrawablesRelative.firstOrNull()?.constantState?.newDrawable())
        }
        intro.findViewById<View>(R.id.chat_private)?.isVisible = privateChat
        time.setText(if (privateChat) R.string.chat_private else when (LocalTime.now().hour) {
            in 5..11 -> R.string.chat_morning
            in 12..17 -> R.string.chat_afternoon
            else -> R.string.chat_evening
        })
        greeting.setText(if (mode == ChatMode.TEXT) R.string.chat_welcome else R.string.chat_help)
        if (modes.select(mode) && empty && !typing) {
            portrait.greet(when (mode) {
                ChatMode.TEXT -> R.drawable.pip_listening
                ChatMode.WATCH -> R.drawable.pip_done
                ChatMode.BACKGROUND -> R.drawable.pip_working
            })
        }
        refreshUpdateBanner()
    }

    fun refreshUpdateBanner() {
        if (!::updateBanner.isInitialized) return
        val rel = AppUpdater.latestUpdate
        updateDot.isVisible = rel != null
        updateBanner.isVisible = rel != null && !typing
        if (rel != null) {
            updateBannerTitle.text = host.getString(R.string.update_banner_title, rel.tag)
            updateBannerBody.text = host.getString(R.string.update_banner_body, rel.apkName.ifBlank { "APK" })
        }
    }

    private fun buildQuickStrip(): HorizontalScrollView = with(ui) {
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        var torchOn = false
        fun chip(labelRes: Int, iconRes: Int, onClick: () -> Unit): Button = button(labelRes, color = card).apply {
            textSize = 12.5f
            minHeight = dp(48)
            isSingleLine = true
            setTextColor(primaryText)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            compoundDrawablePadding = dp(5)
            val glyph = icon(iconRes, mint).apply { setBounds(0, 0, dp(16), dp(16)) }
            setCompoundDrawablesRelative(glyph, null, null, null)
            background = glassCard(host, dark, 24)
            attachGlassPress(0.94f)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }
        val chips = listOf(
            chip(R.string.qa_selfie, R.drawable.camera_flip) {
                SystemActions.tryExecuteFast(host, "front camera selfie")
            },
            chip(R.string.qa_torch, R.drawable.chat_star) {
                torchOn = !torchOn
                SystemActions.tryExecuteFast(host, if (torchOn) "torch on" else "torch off")
            },
            chip(R.string.qa_mute, R.drawable.pip_mic) {
                SystemActions.tryExecuteFast(host, "mute")
            },
            chip(R.string.qa_wifi, R.drawable.model_server) {
                SystemActions.tryExecuteFast(host, "wifi on")
            },
            chip(R.string.qa_battery, R.drawable.model_device) {
                val intent = host.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
                val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                val msg = host.getString(
                    R.string.qa_battery_reply,
                    pct,
                    host.getString(if (charging) R.string.qa_charging else R.string.qa_discharging)
                )
                android.widget.Toast.makeText(host, msg, android.widget.Toast.LENGTH_SHORT).show()
                PipVoiceOutput.speak(host, msg)
            },
            chip(R.string.qa_video, R.drawable.video_play) {
                host.safeStartActivity(Intent(host, SetupVideoActivity::class.java))
            },
            chip(R.string.qa_update, R.drawable.model_next) {
                val rel = AppUpdater.latestUpdate
                when {
                    rel != null -> AppUpdater.showUpdateDialog(host, rel)
                    AppUpdater.getRepo(host).isEmpty() -> AppUpdater.showRepoDialog(host) { refreshUpdateBanner() }
                    else -> {
                        android.widget.Toast.makeText(host, R.string.update_checking, android.widget.Toast.LENGTH_SHORT).show()
                        AppUpdater.checkForUpdate(host, manual = true) { found, err ->
                            if (host.isFinishing || host.isDestroyed) return@checkForUpdate
                            refreshUpdateBanner()
                            when {
                                found != null -> AppUpdater.showUpdateDialog(host, found)
                                err != null -> android.widget.Toast.makeText(
                                    host,
                                    host.getString(R.string.update_check_failed, err),
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                                else -> android.widget.Toast.makeText(
                                    host,
                                    host.getString(R.string.update_up_to_date, BuildConfig.VERSION_NAME),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            }
        )
        chips.forEachIndexed { i, v ->
            row.addView(v, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                if (i > 0) marginStart = dp(8)
            })
        }
        return HorizontalScrollView(host).apply {
            id = R.id.quick_strip
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(row, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
    }

    private fun nearEnd() = (scroll.getChildAt(0)?.height ?: 0) - scroll.height - scroll.scrollY < ui.dp(96)

    fun follow() {
        scroll.doOnPreDraw { scroll.getChildAt(0)?.let { child -> scroll.scrollTo(0, child.height) } }
    }

    fun render(draft: String? = null) = with(ui) {
        val pending = ChatTasks.pending
        val rows = ChatTasks.messages + listOfNotNull(pending)
        val instant = rows.lastOrNull()?.time
        val tail = nearEnd() || last != instant
        last = instant ?: -1L
        empty = rows.isEmpty() && draft == null
        intro.isVisible = empty && !typing
        handle.isVisible = !empty
        pause()
        ticker = null
        feed.removeAllViews()
        var previous = 0L
        for (row in rows) {
            if (row.time - previous > 15 * DateUtils.MINUTE_IN_MILLIS) {
                feed.line(label(size = 12).apply {
                    gravity = Gravity.CENTER
                    text = stamp(row.time)
                }, 16)
            }
            previous = row.time
            bubble(row.question, true)
            if (row.phone) feed.line(task(row), 10)
            if (row.reply.isNotBlank()) bubble(row.reply, false, row.status)
        }
        if (draft != null) bubble(draft, true)
        tick()
        if (tail || draft != null) follow()
    }

    private fun stamp(whenMs: Long): String {
        val extra = if (DateUtils.isToday(whenMs)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        return DateUtils.formatDateTime(host, whenMs, DateUtils.FORMAT_SHOW_TIME or extra)
    }

    private fun bubble(body: String, mine: Boolean, status: ExchangeStatus? = null) = with(ui) {
        val row = horizontal().apply {
            gravity = if (mine) Gravity.END else Gravity.START or Gravity.TOP
            if (mine) {
                setPadding(dp(36), 0, 0, 0)
            } else {
                setPadding(0, 0, dp(8), 0)
                addView(ImageView(host).apply {
                    setImageResource(when (status) {
                        ExchangeStatus.COMPLETE -> R.drawable.pip_done
                        ExchangeStatus.BLOCKED, ExchangeStatus.UNVERIFIED -> R.drawable.pip_thinking
                        ExchangeStatus.INTERRUPTED -> R.drawable.pip_paused
                        else -> R.drawable.pip_idle
                    })
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, fit(dp(32), dp(32)).apply {
                    marginEnd = dp(7)
                    topMargin = dp(6)
                })
            }
            addView(label(size = 16, color = primaryText).apply {
                text = body
                setPadding(dp(15), dp(11), dp(15), dp(11))
                setTextIsSelectable(true)
                setLineSpacing(dp(3).toFloat(), 1f)
                val fill = if (mine && dark) 0xFF593947.toInt() else if (mine) surface else card
                background = shape(fill).apply {
                    val short = if (mine == (config.layoutDirection == View.LAYOUT_DIRECTION_LTR)) 2 else 0
                    cornerRadii = FloatArray(8) { dp(if (it == short || it == short + 1) 7 else 21).toFloat() }
                }
            })
        }
        feed.line(row, if (mine) 15 else 9)
    }

    private fun task(turn: ChatMessage): View = with(ui) {
        val state = when (turn.status) {
            null -> R.string.chat_running
            ExchangeStatus.COMPLETE -> R.string.chat_done
            ExchangeStatus.REPLIED -> R.string.chat_replied
            ExchangeStatus.INTERRUPTED -> R.string.chat_stopped
            ExchangeStatus.BLOCKED -> R.string.chat_blocked
            ExchangeStatus.UNVERIFIED -> R.string.chat_unverified
        }
        val color = when (turn.status) {
            ExchangeStatus.COMPLETE -> host.getColor(if (dark) R.color.pip_night_success else R.color.pip_success)
            ExchangeStatus.BLOCKED, ExchangeStatus.UNVERIFIED -> rose
            ExchangeStatus.INTERRUPTED -> muted
            else -> mint
        }
        val details = turn.time in expanded
        val disclosure = if (turn.steps.isEmpty()) null else
            button(if (details) R.string.chat_collapse else R.string.chat_steps, R.id.chat_steps, card).apply {
                setTextColor(mint)
                textSize = 14f
                compoundDrawablePadding = dp(3)
                setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
                    icon(if (details) R.drawable.model_collapse else R.drawable.model_expand, mint), null)
                setOnClickListener {
                    if (!expanded.add(turn.time)) expanded.remove(turn.time)
                    render()
                }
            }
        val inline = !compact && disclosure != null && turn.status != ExchangeStatus.UNVERIFIED
        column().apply {
            background = glassCard(context, dark, 21)
            elevation = dp(4).toFloat()
            setPadding(dp(14), dp(if (inline) 1 else 13), dp(12), dp(10))
            line(horizontal().apply {
                if (turn.status == ExchangeStatus.COMPLETE) {
                    addView(ImageView(host).apply {
                        setImageDrawable(icon(R.drawable.chat_checked, color))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, fit(dp(19), dp(19)))
                } else addView(View(host).apply { background = shape(color, 5) }, fit(dp(9), dp(9)))
                addView(label(state, 15, color).apply { typeface = strong }, stretch().apply { marginStart = dp(7) })
                addView(label(size = 13).apply {
                    if (turn.status == null) ticker = this else text = DateUtils.formatElapsedTime(turn.duration / 1000)
                }, fit().apply { marginEnd = dp(8) })
                if (inline) addView(disclosure)
            }, 0)
            val steps = if (details) turn.steps else turn.steps.takeLast(1)
            for ((i, step) in steps.withIndex()) line(label(size = 14).apply {
                setPadding(dp(3), 0, 0, 0)
                text = if (details) "${i + 1}.  $step" else step
            }, if (inline && i == 0) 0 else 6)
            val controls = horizontal()
            if (turn.status == null) controls.addView(button(R.string.stop, color = card).apply {
                setTextColor(rose)
                setOnClickListener { stop() }
            })
            val display = ControlService.connected?.background?.takeIf { it.handoff == turn.time }
            val takeover = display?.let {
                val name = if (turn.status == null) R.string.pip_display_takeover else R.string.pip_display_open_here
                button(name, R.id.pip_take_over).apply {
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    contentDescription = host.getString(R.string.pip_display_handoff_detail)
                    setOnClickListener { display.takeOver() }
                }
            }
            if (takeover != null && !compact) controls.addView(takeover)
            if (!inline && disclosure != null) {
                controls.addView(View(host), LinearLayout.LayoutParams(0, 1, 1f))
                controls.addView(disclosure)
            }
            if (controls.isNotEmpty()) line(controls, 5)
            if (takeover != null && compact) line(takeover, 4)
        }
    }

    private fun openDrawer() = with(ui) {
        val sheet = Dialog(host)
        drawer = sheet
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val results = column()
        val search = field(R.string.chat_search, R.id.chat_search).apply {
            background = shape(card, 26)
            compoundDrawablePadding = dp(8)
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon(R.drawable.chat_search, muted), null, null, null)
        }
        fun populate(query: String) {
            results.removeAllViews()
            val matches = ChatTasks.history.filter { chat ->
                chat.messages.any { it.question.contains(query, true) || it.reply.contains(query, true) }
            }
            if (matches.isEmpty()) results.line(label(
                if (query.isEmpty()) R.string.chat_empty else R.string.chat_no_results, 14), 10)
            for (chat in matches) {
                results.line(horizontal().apply {
                    addView(button(R.string.chat_history, color = ink).apply {
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        text = chat.title
                        typeface = font
                        setTextColor(primaryText)
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setOnClickListener {
                            sheet.dismiss()
                            switch(chat.id, false)
                        }
                    }, stretch())
                    addView(iconButton(R.drawable.chat_delete, R.string.chat_delete, ink, muted).apply {
                        isEnabled = !ChatTasks.active
                        contentDescription = host.getString(R.string.chat_delete) + " " + chat.title
                        setOnClickListener {
                            AlertDialog.Builder(host).setTitle(R.string.chat_delete)
                                .setMessage(R.string.chat_delete_prompt)
                                .setPositiveButton(R.string.chat_delete_action) { _, _ ->
                                    ChatTasks.delete(chat.id)
                                    populate(search.text.toString())
                                }.setNegativeButton(android.R.string.cancel, null).show()
                        }
                    })
                }, 0)
            }
        }
        fun link(name: Int, glyph: Int, action: () -> Unit) = button(name, color = ink).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextColor(primaryText)
            compoundDrawablePadding = dp(12)
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon(glyph, muted), null, null, null)
            setOnClickListener {
                sheet.dismiss()
                action()
            }
        }
        val body = column().apply {
            line(horizontal().apply {
                addView(ImageView(host).apply {
                    setImageResource(R.drawable.pip_idle)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, fit(dp(40), dp(40)).apply { marginEnd = dp(8) })
                addView(title(R.string.control_name, 24), stretch())
                addView(iconButton(R.drawable.answer_close, android.R.string.cancel, ink).apply {
                    setOnClickListener { sheet.dismiss() }
                })
            }, 0)
            val shortcuts = column().apply {
                line(link(R.string.chat_new, R.drawable.chat_new) { switch(null, false) }, 0)
                line(link(R.string.chat_private, R.drawable.chat_private) { switch(null, true) }, 0)
                line(link(R.string.live_sessions, R.drawable.pip_mic) {
                    host.safeStartActivity(Intent(host, LiveSettings::class.java))
                }.apply { isEnabled = !ChatTasks.active }, 0)
                line(link(R.string.pip_skills, R.drawable.chat_star) {
                    host.safeStartActivity(Intent(host, PipSkills::class.java))
                }, 0)
                line(link(R.string.check_setup_video, R.drawable.video_play) {
                    host.safeStartActivity(Intent(host, SetupVideoActivity::class.java))
                }, 0)
            }
            search.doAfterTextChanged {
                shortcuts.isVisible = it.isNullOrEmpty()
                populate(it.toString().trim())
            }
            line(search)
            addView(ScrollView(host).apply {
                isFocusableInTouchMode = true
                addView(column().apply {
                    line(shortcuts)
                    section(R.string.chat_history)
                    line(results, 2)
                })
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            line(link(R.string.pip_settings, R.drawable.pip_settings) {
                host.safeStartActivity(Intent(host, PipSettings::class.java))
            }, 0)
            line(label(R.string.chat_local_history, 12).apply { gravity = Gravity.CENTER }, 0)
            setBackgroundColor(ink)
            setPadding(dp(16), dp(10), dp(16), dp(16))
            isFocusableInTouchMode = true
            requestFocus()
        }
        populate("")
        sheet.setContentView(body)
        sheet.setCanceledOnTouchOutside(true)
        sheet.show()
        sheet.window?.apply {
            setBackgroundDrawable(ink.toDrawable())
            setGravity(Gravity.START)
            setLayout(minOf(dp(364), dp(config.screenWidthDp * 9 / 10)), MATCH_PARENT)
        }
    }
}

@android.annotation.SuppressLint("ViewConstructor")
private class ChatModes(private val ui: ControlViews, choose: (ChatMode) -> Unit) : LinearLayout(ui.context) {
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (ui.dark) 0xFF593947.toInt() else Color.WHITE }
    private val from = RectF()
    private val bounds = RectF()
    private val inset = ui.dp(4)
    private var selected: ChatMode? = null
    private var travel: ValueAnimator? = null

    init {
        isBaselineAligned = false
        background = glassCard(ui.context, ui.dark, 28)
        setPadding(inset, inset, inset, inset)
        setWillNotDraw(false)
        for (mode in ChatMode.entries) {
            val weight = when (mode) {
                ChatMode.TEXT -> .8f
                ChatMode.WATCH -> 1f
                ChatMode.BACKGROUND -> 1.2f
            }
            val option = ui.button(mode.label, mode.id, Color.TRANSPARENT).apply {
                textSize = if (ui.compact) 12f else 14f
                setPadding(ui.dp(5), ui.dp(6), ui.dp(5), ui.dp(6))
                if (ui.config.screenWidthDp in 374..540 && ui.config.fontScale <= 1.1f) {
                    val glyph = when (mode) {
                        ChatMode.TEXT -> R.drawable.model_chat
                        ChatMode.WATCH -> R.drawable.chat_watch
                        ChatMode.BACKGROUND -> R.drawable.chat_workspace
                    }
                    val symbol = ui.icon(glyph).apply { setBounds(0, 0, ui.dp(17), ui.dp(17)) }
                    setCompoundDrawablesRelative(symbol, null, null, null)
                    compoundDrawablePadding = ui.dp(4)
                    setPadding(ui.dp(11), ui.dp(6), ui.dp(9), ui.dp(6))
                }
                setOnClickListener { choose(mode) }
            }
            addView(option, LayoutParams(0, WRAP_CONTENT, weight))
        }
    }

    fun select(mode: ChatMode): Boolean {
        for (choice in ChatMode.entries) {
            val button = getChildAt(choice.ordinal) as Button
            button.isEnabled = !ChatTasks.active
            if (selected == mode) continue
            val active = choice == mode
            button.isSelected = active
            button.typeface = if (active) ui.strong else ui.font
            button.setTextColor(if (active) ui.mint else ui.muted)
            button.compoundDrawablesRelative.first()?.setTint(button.currentTextColor)
        }
        if (selected == mode) return false
        val animate = selected != null && isShown && !bounds.isEmpty
        selected = mode
        travel?.cancel()
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            from.set(bounds)
            travel = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220
                addUpdateListener { invalidate() }
                start()
            }
        }
        invalidate()
        return animate
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val target = getChildAt(selected?.ordinal ?: return)
        val t = travel?.takeIf { it.isRunning }?.animatedFraction ?: 1f
        bounds.set(from.left + t * (target.left - from.left), inset.toFloat(),
            from.right + t * (target.right - from.right), (height - inset).toFloat())
        val radius = bounds.height() / 2f
        canvas.drawRoundRect(bounds, radius, radius, pill)
    }

    override fun onDetachedFromWindow() {
        travel?.cancel()
        super.onDetachedFromWindow()
    }
}
