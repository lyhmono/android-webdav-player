package com.example.webdavplayer.domain.model

/** 编译进当前应用且真正可用的内核。旧 VLC 偏好读取时迁移，绝不宣传虚构支持。 */
enum class EngineType {
    MEDIA3;

    companion object {
        fun fromStored(@Suppress("UNUSED_PARAMETER") value: String?): EngineType = MEDIA3
    }
}
