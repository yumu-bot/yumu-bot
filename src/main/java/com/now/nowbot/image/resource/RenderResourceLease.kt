package com.now.nowbot.image.resource

import com.now.nowbot.image.draw.RenderReport
import org.springframework.http.MediaType

internal class RenderResourceLeaseState {
    val ids = LinkedHashSet<String>()
    var closed = false
    var readers = 0
}

class RenderResourceLease internal constructor(
    private val service: RenderResourceService,
    internal val state: RenderResourceLeaseState,
    val report: RenderReport,
) : AutoCloseable {
    fun register(bytes: ByteArray, mediaType: MediaType): RenderResource =
        service.registerInLease(this, bytes, mediaType)

    fun register(bytes: ByteArray, mediaType: String): RenderResource =
        service.registerInLease(this, bytes, mediaType)

    fun registerImage(bytes: ByteArray): RenderResource =
        service.registerImageInLease(this, bytes)

    fun resourceUrls(): Set<String> = service.resourceUrls(this)

    internal fun retain() = service.retain(this)

    internal fun release() = service.release(this)

    override fun close() {
        if (service.closeLease(this)) report.logSummary()
    }
}
