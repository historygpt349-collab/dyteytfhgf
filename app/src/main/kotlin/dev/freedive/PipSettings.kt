package dev.freedive

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.Switch
import android.widget.Toast

internal fun Activity.microphoneSettings() {
    try {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.pip_mic_off, Toast.LENGTH_LONG).show()
    } catch (_: SecurityException) {
        Toast.makeText(this, R.string.pip_mic_off, Toast.LENGTH_LONG).show()
    }
}

internal fun Activity.accessSettings() {
    fun open() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.control_settings_error, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.control_settings_error, Toast.LENGTH_LONG).show()
        }
    }
    if (ControlService.connected != null) return open()

    with(ControlViews(this)) {
        val dialog = AlertDialog.Builder(this@accessSettings).create()
        dialog.setView(page {
            line(title(R.string.control_heading, 24), 8)
            line(label(R.string.control_disclosure, 15), 14)
            line(label(R.string.control_privacy, 15), 12)
            line(label(R.string.pip_setup_step, 15, primaryText), 16)
            line(button(R.string.control_open_settings, R.id.control_access, primaryText).apply {
                setOnClickListener {
                    dialog.dismiss()
                    open()
                }
            }, 20)
            line(button(android.R.string.cancel).apply { setOnClickListener { dialog.dismiss() } })
        }.apply { background = null })
        dialog.window?.setBackgroundDrawable(shape(ink, 28))
        dialog.show()
    }
}

private const val MIC = 1

class PipSettings : PipSettingsPage() {
    private val ui by lazy { ControlViews(this) }
    private lateinit var model: Button
    private lateinit var guide: Button
    private lateinit var access: Button
    private lateinit var mic: Button
    private lateinit var agent: CompoundButton
    private lateinit var live: CompoundButton
    private lateinit var early: CompoundButton
    private lateinit var vision: CompoundButton
    private lateinit var recognize: CompoundButton
    private lateinit var quick: CompoundButton
    private lateinit var classic: CompoundButton
    private lateinit var followUp: CompoundButton
    private lateinit var interrupt: CompoundButton
    private lateinit var speak: CompoundButton
    private lateinit var geminiTts: CompoundButton
    private lateinit var voiceStyle: Button
    private lateinit var voiceStatus: android.widget.TextView
    private lateinit var rootToggle: Button
    private lateinit var cameraPerm: Button
    private lateinit var updateBtn: Button
    private lateinit var updateRepoBtn: Button
    private lateinit var updateAuto: CompoundButton
    private lateinit var crashRow: Button
    private var refreshing = false
    private var micBlocked = false
    private var displayedModel: ModelSession? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        with(ui) {
            model = option(R.string.pip_model, R.string.control_model_setup, R.drawable.pip_model,
                R.drawable.model_next, R.id.control_model).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener { safeStartActivity(Intent(context, ModelSettings::class.java)) }
            }
            guide = option(R.string.model_guide_title, R.string.model_guide_intro, R.drawable.pip_guide,
                R.drawable.model_next, R.id.model_guide).apply {
                setOnClickListener { safeStartActivity(Intent(context, ModelGuide::class.java)) }
            }
            access = option(R.string.pip_access, R.string.control_not_enabled, R.drawable.pip_access,
                R.drawable.model_external, R.id.control_access).apply {
                setOnClickListener { accessSettings() }
            }
            mic = option(R.string.pip_microphone, R.string.pip_mic_hint, R.drawable.pip_mic,
                R.drawable.model_external, R.id.pip_mic).apply {
                setOnClickListener {
                    if (hasMic() || micBlocked) microphoneSettings()
                    else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC)
                }
            }
            agent = preference(R.id.agent_screen_access) { agentScreenAccess = it }
            live = preference(R.id.agent_live) { agentLive = it }
            early = preference(R.id.agent_early_planning) { earlyPlanning = it }
            vision = preference(R.id.agent_vision) { agentVision = it }
            recognize = preference(R.id.agent_recognize) { ModelSession.current?.recognizeText = it }.apply {
                text = itemText(R.string.pip_recognize, getString(R.string.pip_recognize_detail))
            }
            followUp = preference(R.id.pip_follow_up_voice) {
                followUpVoiceEnabled = it
                if (!it) {
                    interruptibleVoiceEnabled = false
                    ControlService.connected?.turnOffVoiceFollowUp()
                }
            }.apply {
                text = itemText(R.string.pip_follow_up_voice, getString(R.string.pip_follow_up_detail))
            }
            interrupt = preference(R.id.pip_voice_interrupt) {
                ControlService.connected?.turnOffVoiceFollowUp()
                interruptibleVoiceEnabled = it
            }.apply {
                text = itemText(R.string.pip_voice_interrupt, getString(R.string.pip_voice_interrupt_detail))
            }
            speak = preference(R.id.pip_speak_aloud) {
                speakAloud = it
                if (!it) PipVoiceOutput.stop()
            }.apply {
                text = itemText(R.string.pip_speak_aloud, getString(R.string.pip_speak_aloud_detail))
            }
            geminiTts = preference(R.id.gemini_tts_toggle) {
                useGeminiTts = it
            }.apply {
                text = itemText(R.string.voice_gemini_tts, getString(R.string.voice_gemini_tts_detail))
            }
            voiceStatus = label(size = 13, color = mint).apply {
                setPadding(dp(4), 0, dp(4), 0)
            }
            voiceStyle = option(R.string.voice_style_title, R.string.voice_style_ultra_cute,
                R.drawable.pip_mic, R.drawable.model_next, R.id.voice_style_picker).apply {
                setOnClickListener {
                    if (isFinishing || isDestroyed) return@setOnClickListener
                    val styles = CuteVoicePreset.entries
                    val labels = styles.map { getString(it.titleRes) }.toTypedArray()
                    val current = styles.indexOf(cuteVoicePreset).coerceAtLeast(0)
                    AlertDialog.Builder(this@PipSettings)
                        .setTitle(R.string.voice_style_title)
                        .setSingleChoiceItems(labels, current) { dialog, which ->
                            val picked = styles[which]
                            cuteVoicePreset = picked
                            GeminiVoice.activeVoiceName = picked.geminiName
                            GeminiVoice.lastError = null
                            dialog.dismiss()
                            refresh()
                            PipVoiceOutput.speak(
                                this@PipSettings,
                                getString(R.string.voice_test_phrase),
                                onStatus = { msg ->
                                    if (!isFinishing && !isDestroyed) {
                                        voiceStatus.text = msg
                                        Toast.makeText(this@PipSettings, msg, Toast.LENGTH_LONG).show()
                                    }
                                }
                            )
                        }.show()
                }
            }
            rootToggle = option(R.string.access_mode_title, R.string.access_mode_non_root,
                R.drawable.model_device, R.drawable.model_next, R.id.root_mode_toggle).apply {
                setOnClickListener {
                    if (rootModeEnabled) {
                        rootModeEnabled = false
                        refresh()
                    } else {
                        RootBridge.checkRoot { granted ->
                            runOnUiThread {
                                if (granted) {
                                    rootModeEnabled = true
                                    Toast.makeText(this@PipSettings, R.string.access_mode_root_active, Toast.LENGTH_SHORT).show()
                                } else {
                                    rootModeEnabled = false
                                    Toast.makeText(this@PipSettings, R.string.access_mode_root_denied, Toast.LENGTH_LONG).show()
                                }
                                refresh()
                            }
                        }
                    }
                }
            }
            cameraPerm = option(R.string.camera_perm_title, R.string.camera_perm_hint,
                R.drawable.camera_flip, R.drawable.model_external, R.id.camera_permission_button).apply {
                setOnClickListener {
                    if (hasCamera()) {
                        startActivity(Intent(this@PipSettings, SelfieCaptureActivity::class.java)
                            .putExtra(SelfieCaptureActivity.EXTRA_LENS_FRONT, true)
                            .putExtra(SelfieCaptureActivity.EXTRA_AUTO_CAPTURE, false))
                    } else {
                        requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
                    }
                }
            }
            quick = preference(R.id.screen_quick) { quickNavigation = it }.apply {
                text = itemText(R.string.screen_quick, getString(R.string.pip_quick_detail))
            }
            classic = preference(R.id.pip_classic) { classicPlanner = it }.apply {
                text = itemText(R.string.pip_classic, getString(R.string.pip_classic_detail))
            }
            updateBtn = option(R.string.update_title, R.string.update_current,
                R.drawable.chat_star, R.drawable.model_next, R.id.update_row).apply {
                setOnClickListener {
                    val existing = AppUpdater.latestUpdate
                    if (existing != null) {
                        AppUpdater.showUpdateDialog(this@PipSettings, existing)
                    } else if (AppUpdater.getRepo(this@PipSettings).isEmpty()) {
                        AppUpdater.showRepoDialog(this@PipSettings) { refresh() }
                    } else {
                        text = itemText(R.string.update_title, getString(R.string.update_checking))
                        AppUpdater.checkForUpdate(this@PipSettings, manual = true) { rel, err ->
                            if (isFinishing || isDestroyed) return@checkForUpdate
                            when {
                                rel != null -> {
                                    refresh()
                                    AppUpdater.showUpdateDialog(this@PipSettings, rel)
                                }
                                err != null -> {
                                    refresh()
                                    Toast.makeText(
                                        this@PipSettings,
                                        getString(R.string.update_check_failed, err),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                else -> {
                                    refresh()
                                    Toast.makeText(
                                        this@PipSettings,
                                        getString(R.string.update_up_to_date, BuildConfig.VERSION_NAME),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                }
            }
            updateRepoBtn = option(R.string.update_repo_title, R.string.update_repo_unset,
                R.drawable.model_server, R.drawable.model_next, R.id.update_repo_row).apply {
                setOnClickListener { AppUpdater.showRepoDialog(this@PipSettings) { refresh() } }
            }
            updateAuto = preference(R.id.update_auto_toggle) {
                AppUpdater.setAutoCheckEnabled(this@PipSettings, it)
            }.apply {
                text = itemText(R.string.update_auto_title, getString(R.string.update_auto_detail))
            }
            crashRow = option(R.string.crash_report_title, R.string.crash_none,
                R.drawable.model_device, R.drawable.model_next, R.id.crash_report_row).apply {
                setOnClickListener { FluffyCrashGuard.showDialog(this@PipSettings) { refresh() } }
            }
            setContentView(page {
                header(R.string.pip_settings) { finish() }
                line(option(R.string.check_setup_video, R.string.check_setup_video_detail,
                    R.drawable.video_play, R.drawable.model_next, R.id.setup_video_button).apply {
                    setOnClickListener { safeStartActivity(Intent(context, SetupVideoActivity::class.java)) }
                }, 16)
                section(R.string.update_section)
                line(updateBtn, 10)
                line(updateRepoBtn)
                line(updateAuto)
                val appearances = listOf(R.string.pip_auto_theme, R.string.pip_light_mode, R.string.pip_dark_mode)
                line(option(R.string.pip_appearance, appearances[pipOptions.getInt("appearance", 0)],
                    R.drawable.pip_settings, R.drawable.model_next).apply {
                    setOnClickListener {
                        pipChoice(R.string.pip_appearance, appearances, "appearance") {
                            ControlService.connected?.refreshAppearance()
                            recreate()
                        }
                    }
                }, 14)
                section(R.string.voice_section_title)
                line(voiceStatus, 8)
                line(voiceStyle, 8)
                line(geminiTts)
                line(speak)
                line(option(R.string.voice_test_title, R.string.voice_test_detail,
                    R.drawable.chat_star, R.drawable.video_play, R.id.voice_test_button).apply {
                    setOnClickListener {
                        PipVoiceOutput.speak(
                            this@PipSettings,
                            getString(R.string.voice_test_phrase),
                            onStatus = { msg ->
                                if (!isFinishing && !isDestroyed) {
                                    voiceStatus.text = msg
                                    Toast.makeText(this@PipSettings, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    }
                })
                section(R.string.access_mode_section)
                line(rootToggle, 10)
                line(cameraPerm)
                line(option(R.string.pip_phone_settings, R.string.pip_phone_settings_detail, R.drawable.model_device,
                    R.drawable.model_next).apply {
                    setOnClickListener { safeStartActivity(Intent(context, PhoneControls::class.java)) }
                })
                line(option(R.string.pip_skills, R.string.pip_learn_detail, R.drawable.pip_entries,
                    R.drawable.model_next).apply {
                    setOnClickListener { safeStartActivity(Intent(context, PipSkills::class.java)) }
                })
                section(R.string.pip_setup_group)
                line(model, 10)
                line(guide)
                line(access)
                line(mic)
                line(option(R.string.intro_review, R.string.intro_review_detail, R.drawable.pip_model,
                    R.drawable.model_next).apply {
                    setOnClickListener { safeStartActivity(Intent(context, PipSetup::class.java)) }
                })
                section(R.string.pip_privacy)
                line(agent, 10)
                line(vision)
                line(recognize)
                line(live)
                line(option(R.string.live_sessions, R.string.live_sessions_detail, R.drawable.model_device,
                    R.drawable.model_next, R.id.live_sessions).apply {
                    setOnClickListener { safeStartActivity(Intent(context, LiveSettings::class.java)) }
                })
                section(R.string.pip_assistant)
                line(followUp, 10)
                line(interrupt)
                line(quick)
                line(early)
                line(classic)
                line(option(R.string.pip_entries, R.string.pip_entries_detail, R.drawable.pip_entries,
                    R.drawable.model_next, R.id.pip_entries).apply {
                    setOnClickListener { safeStartActivity(Intent(context, PipEntrySettings::class.java)) }
                })
                section(R.string.crash_section_title)
                line(crashRow, 10)

            })
        }
    }

    private fun ControlViews.preference(viewId: Int, change: (Boolean) -> Unit) = Switch(context).apply {
        id = viewId
        minHeight = dp(56)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        switchPadding = dp(16)
        background = glassCard(context, dark, 22)
        attachGlassPress(0.975f)
        textSize = if (compact) 15f else 16f
        typeface = font
        setTextColor(primaryText)
        setLineSpacing(dp(3).toFloat(), 1f)
        isSaveEnabled = false
        filterTouchesWhenObscured = true
        setOnCheckedChangeListener { _, checked ->
            if (!refreshing) {
                if (isEnabled && ModelSession.current === displayedModel) change(checked)
                refresh()
            }
        }
    }

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private fun hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (results.isEmpty()) return
        if (requestCode == MIC) {
            micBlocked = !hasMic() && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        displayedModel = null
        super.onPause()
    }

    private fun refresh() = with(ui) {
        displayedModel = ModelSession.current
        val config = displayedModel?.config
        guide.text = itemText(R.string.model_guide_title, if (config == null) getString(R.string.model_guide_intro)
            else getString(R.string.model_guide_selected, getString(config.provider.advice(config.model).label)))
        model.text = itemText(R.string.pip_model, when {
            config == null -> getString(R.string.control_model_setup)
            config.phone -> getString(R.string.provider_phone)
            else -> getString(config.provider.title) + " · " + config.model
        })
        access.text = itemText(R.string.pip_access, getString(
            if (ControlService.connected == null) R.string.control_not_enabled else R.string.control_enabled
        ))
        mic.text = itemText(R.string.pip_microphone, getString(when {
            hasMic() -> R.string.pip_mic_on
            micBlocked -> R.string.pip_mic_off
            else -> R.string.pip_mic_hint
        }))
        // Updating the switches must never grant consent.
        refreshing = true
        agent.isChecked = agentScreenAccess
        live.isChecked = agentLive
        early.isChecked = earlyPlanning
        vision.isChecked = agentVision
        recognize.isChecked = ModelSession.current?.recognizeText == true
        recognize.visibility = if (agentVision && !agentLive) View.VISIBLE else View.GONE
        quick.isChecked = quickNavigation
        classic.isChecked = classicPlanner
        classic.visibility = if (quickNavigation && agentScreenAccess && !agentLive && !earlyPlanning)
            View.VISIBLE else View.GONE
        speak.isChecked = speakAloud
        geminiTts.isChecked = useGeminiTts
        voiceStyle.text = itemText(R.string.voice_style_title, getString(cuteVoicePreset.titleRes))
        voiceStatus.text = GeminiVoice.statusSummary(this@PipSettings)
        voiceStatus.setTextColor(if (!GeminiVoice.lastError.isNullOrBlank()) rose else mint)
        crashRow.text = itemText(R.string.crash_report_title, FluffyCrashGuard.summary(this@PipSettings))
        rootToggle.text = itemText(R.string.access_mode_title, RootBridge.modeLabel(this@PipSettings))
        val pendingRel = AppUpdater.latestUpdate
        val repo = AppUpdater.getRepo(this@PipSettings)
        updateBtn.text = if (pendingRel != null) {
            itemText(
                getString(R.string.update_available_title, pendingRel.tag),
                getString(R.string.update_available_detail, BuildConfig.VERSION_NAME, pendingRel.tag, "APK")
            )
        } else {
            itemText(R.string.update_title, getString(R.string.update_current, BuildConfig.VERSION_NAME))
        }
        updateRepoBtn.text = itemText(
            R.string.update_repo_title,
            if (repo.isEmpty()) getString(R.string.update_repo_unset)
            else getString(R.string.update_repo_set, repo)
        )
        updateAuto.isChecked = AppUpdater.isAutoCheckEnabled(this@PipSettings)
        cameraPerm.text = itemText(R.string.camera_perm_title, getString(
            if (hasCamera()) R.string.camera_perm_on else R.string.camera_perm_hint
        ))
        followUp.isChecked = followUpVoiceEnabled
        followUp.isEnabled = config != null && !config.isRealtime
        followUp.visibility = if (followUp.isEnabled) View.VISIBLE else View.GONE
        interrupt.isChecked = interruptibleVoiceEnabled
        interrupt.visibility = if (followUp.isEnabled && followUp.isChecked) View.VISIBLE else View.GONE
        refreshing = false
        agent.isEnabled = config != null
        val recipient = displayedModel?.recipient(context)
        agent.text = itemText(R.string.pip_agent, when {
            recipient == null -> getString(R.string.pip_choose_first)
            ControlService.connected == null -> getString(R.string.pip_agent_pending, recipient)
            else -> getString(R.string.pip_agent_detail, recipient)
        })
        live.visibility = if (config?.isRealtime == true) View.VISIBLE else View.GONE
        live.isEnabled = agentScreenAccess && config?.isRealtime == true
        live.text = itemText(R.string.pip_live, getString(when {
            !agentScreenAccess -> R.string.pip_live_enable
            agentVision -> R.string.pip_live_images
            else -> R.string.pip_live_detail
        }))
        early.visibility = if (config?.supportsEarlyPlanning == true) View.VISIBLE else View.GONE
        early.isEnabled = config?.supportsEarlyPlanning == true && agentScreenAccess && quickNavigation && !followUp.isChecked
        early.text = itemText(R.string.pip_early, getString(when {
            followUp.isChecked -> R.string.pip_early_hands_free
            early.isEnabled -> R.string.pip_early_detail
            else -> R.string.pip_early_enable
        }))
        vision.isEnabled = agentScreenAccess && config?.supportsVision == true
        vision.text = itemText(R.string.pip_vision, getString(when {
            config?.imageSupport == ImageSupport.UNSUPPORTED -> R.string.pip_vision_unsupported
            config != null && !config.supportsVision -> R.string.pip_vision_off
            !agentScreenAccess -> R.string.pip_enable_first
            config?.imageSupport == ImageSupport.UNKNOWN ->
                if (agentLive) R.string.pip_vision_unknown_live else R.string.pip_vision_unknown
            agentLive -> R.string.pip_vision_live
            else -> R.string.pip_vision_detail
        }))
    }
}
