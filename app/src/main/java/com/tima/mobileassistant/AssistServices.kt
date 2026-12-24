package com.tima.mobileassistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/** Being the active VoiceInteractionService is what makes this app the default assistant. */
class AssistService : VoiceInteractionService() {
    override fun onLaunchVoiceAssistFromKeyguard() {
        startActivity(AssistActivity.intent(this))
    }
}

class AssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistSession(this)
}

/** Has no UI of its own: it opens [AssistActivity], which also works over the lock screen. */
private class AssistSession(context: Context) : VoiceInteractionSession(context) {
    override fun onPrepareShow(args: Bundle?, showFlags: Int) = setUiEnabled(false)

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        startAssistantActivity(AssistActivity.intent(context))
        hide()
    }
}

class StubRecognitionService : RecognitionService() {
    override fun onStartListening(intent: Intent?, callback: Callback?) {
        callback?.error(SpeechRecognizer.ERROR_CLIENT)
    }
    override fun onStopListening(callback: Callback?) = Unit
    override fun onCancel(callback: Callback?) = Unit
}
