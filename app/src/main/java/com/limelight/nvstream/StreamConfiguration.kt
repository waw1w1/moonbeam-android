package com.limelight.nvstream

import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.jni.MoonBridge

class StreamConfiguration private constructor() {
    companion object {
        const val INVALID_APP_ID = 0
        const val STREAM_CFG_LOCAL = 0
        const val STREAM_CFG_REMOTE = 1
        const val STREAM_CFG_AUTO = 2
    }

    var app: NvApp? = NvApp("Steam")
        private set
    var width = 1280
        private set
    var height = 720
        private set
    var refreshRate = 60
        private set
    var launchRefreshRate = 60
        private set
    var clientRefreshRateX100 = 0
        private set
    var bitrate = 10000
        private set
    var sops = true
        private set
    var playLocalAudio = false
        private set
    var muteHostAudioOnExit = false
        private set
    var maxPacketSize = 1024
        private set
    var remote = STREAM_CFG_AUTO
        private set
    var audioConfiguration: MoonBridge.AudioConfiguration? = MoonBridge.AUDIO_CONFIGURATION_STEREO
        private set
    var supportedVideoFormats = MoonBridge.VIDEO_FORMAT_H264
        private set
    var attachedGamepadMask = 0
        private set
    var colorRange = 0
        private set
    var colorSpace = 0
        private set
    var persistGamepadsAfterDisconnect = false
        private set

    class Builder {
        private val config = StreamConfiguration()

        fun setResolution(width: Int, height: Int) = apply {
            config.width = width
            config.height = height
        }

        fun setApp(app: NvApp?) = apply { config.app = app }
        fun setRemoteConfiguration(remote: Int) = apply { config.remote = remote }
        fun setRefreshRate(refreshRate: Int) = apply { config.refreshRate = refreshRate }
        fun setLaunchRefreshRate(refreshRate: Int) = apply { config.launchRefreshRate = refreshRate }
        fun setBitrate(bitrate: Int) = apply { config.bitrate = bitrate }
        fun setEnableSops(enable: Boolean) = apply { config.sops = enable }
        fun enableLocalAudioPlayback(enable: Boolean) = apply { config.playLocalAudio = enable }
        fun setMuteHostAudioOnExit(mute: Boolean) = apply { config.muteHostAudioOnExit = mute }
        fun setMaxPacketSize(maxPacketSize: Int) = apply { config.maxPacketSize = maxPacketSize }
        fun setAttachedGamepadMask(mask: Int) = apply { config.attachedGamepadMask = mask }
        fun setPersistGamepadsAfterDisconnect(value: Boolean) = apply { config.persistGamepadsAfterDisconnect = value }
        fun setClientRefreshRateX100(rate: Int) = apply { config.clientRefreshRateX100 = rate }
        fun setAudioConfiguration(audio: MoonBridge.AudioConfiguration?) = apply { config.audioConfiguration = audio }
        fun setSupportedVideoFormats(formats: Int) = apply { config.supportedVideoFormats = formats }
        fun setColorRange(range: Int) = apply { config.colorRange = range }
        fun setColorSpace(space: Int) = apply { config.colorSpace = space }

        fun build() = config
    }
}
