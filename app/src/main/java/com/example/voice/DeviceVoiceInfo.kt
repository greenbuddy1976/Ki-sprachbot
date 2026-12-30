package com.example.voice

data class DeviceVoiceInfo(
    val name: String,
    val friendlyLabel: String,
    val qualityLabel: String,
    val qualityScore: Int,
    val isOffline: Boolean,
    val localeTag: String
)
