package com.haitham.kidsvoice

/** What the screen needs from either mode: the smart call or the free repeat game. Main thread only. */
interface VoiceSession {
    val active: Boolean
    val lastSpeechAt: Long
    fun start()
    fun stop()
    /** Loudness (0..1) of what is playing right now, for the character's mouth. */
    fun currentLevel(): Float
}
