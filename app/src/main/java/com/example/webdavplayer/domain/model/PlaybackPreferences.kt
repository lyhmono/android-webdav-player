package com.example.webdavplayer.domain.model

/** Media3 的时间缓冲目标；不是网络速度或内存占用保证。 */
enum class BufferProfile(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val playbackBufferMs: Int,
    val rebufferMs: Int,
) {
    QUICK_START(10_000, 60_000, 1_000, 2_000),
    BALANCED(30_000, 120_000, 2_500, 5_000),
    RESILIENT(60_000, 300_000, 5_000, 15_000),
}

/** 当前版本只提供 Media3。fallback 仅尝试设备中其他可用解码器，不保证软件解码。 */
data class PlaybackPreferences(
    val engineType: EngineType = EngineType.MEDIA3,
    val bufferProfile: BufferProfile = BufferProfile.BALANCED,
    val decoderFallbackEnabled: Boolean = true,
    val defaultSpeed: Float = 1f,
) {
    init {
        require(defaultSpeed.isFinite() && defaultSpeed in MIN_SPEED..MAX_SPEED) {
            "播放倍速必须在 $MIN_SPEED 至 $MAX_SPEED 之间"
        }
    }

    companion object {
        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 3f

        /** 容忍旧版本、未知值和损坏数值；写入 API 仍严格验证。 */
        fun fromStored(
            engine: String?,
            buffer: String?,
            fallback: Boolean?,
            speed: Float?,
        ): PlaybackPreferences = PlaybackPreferences(
            engineType = EngineType.fromStored(engine),
            bufferProfile = BufferProfile.entries.firstOrNull { it.name == buffer } ?: BufferProfile.BALANCED,
            decoderFallbackEnabled = fallback ?: true,
            defaultSpeed = speed?.takeIf { it.isFinite() && it in MIN_SPEED..MAX_SPEED } ?: 1f,
        )
    }
}
