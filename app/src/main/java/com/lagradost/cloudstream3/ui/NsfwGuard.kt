package com.lagradost.cloudstream3.ui

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType

/**
 * Satu pintu penyaring 18+. Judul tanpa jenis, tag, atau tanda penyedia tidak bisa dikenali,
 * jadi diperiksa lagi saat detailnya (LoadResponse) dimuat.
 */
object NsfwGuard {
    // dicocokkan utuh, bukan potongan kata: "Young Adult" tidak ikut tersaring
    private val adultTags = setOf(
        "18+", "adult", "erotic", "erotica", "hentai", "jav", "nsfw", "porn", "porno", "pornography", "smut", "xxx",
    )

    fun isAdult(type: TvType?, tags: Collection<String>? = null, providerTypes: Set<TvType>? = null): Boolean =
        type == TvType.NSFW ||
                (!providerTypes.isNullOrEmpty() && providerTypes.all { it == TvType.NSFW }) ||
                tags?.any { it.trim().lowercase() in adultTags } == true

    fun allowed(type: TvType?, apiName: String?, tags: Collection<String>? = null): Boolean =
        MainAPI.settingsForProvider.enableAdult ||
                !isAdult(type, tags, APIHolder.getApiFromNameNull(apiName)?.supportedTypes)
}
