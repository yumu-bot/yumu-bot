package com.now.nowbot.image.draw

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.time.Duration

internal class SvgFileCache(private val validate: (String) -> Unit = {}) {
    private data class Version(val path: Path, val key: Any?, val size: Long, val modified: FileTime)

    private val cache: Cache<Version, String> = Caffeine.newBuilder()
        .maximumWeight(8L * 1024 * 1024)
        .weigher<Version, String> { _, text -> 512 + text.length * 2 }
        .expireAfterWrite(Duration.ofMinutes(5))
        .build()

    fun read(path: Path): String? {
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!attrs.isRegularFile) return null
        val version = Version(path, attrs.fileKey(), attrs.size(), attrs.lastModifiedTime())
        return cache.get(version) { Files.readString(path).also(validate) }
    }
}
