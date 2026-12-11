package com.now.nowbot.model

data class YearPanelResponse(
    val status: String? = null,
    val images: List<YearPanelImage?>? = null,
)

data class YearPanelImage(
    val mode: Int? = null,
    val mime: String? = null,
    val base64: String? = null,
)
