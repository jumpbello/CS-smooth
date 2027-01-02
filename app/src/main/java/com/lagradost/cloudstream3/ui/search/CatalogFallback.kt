package com.lagradost.cloudstream3.ui.search

import kotlinx.coroutines.CancellationException

/**
 * Sumber katalog dengan cadangan. [primary] menerima jumlah item yang sudah diambil, [backup] menerima
 * nomor halaman (mulai 1). Setelah cadangan berhasil dipakai, sumber ini tetap di cadangan.
 * Halaman awal cadangan dibulatkan ke atas supaya isinya tidak dianggap halaman berulang;
 * akibatnya beberapa judul di perbatasan bisa terlewat.
 */
fun <T> sourceWithFallback(
    primary: suspend (offset: Int) -> List<T>,
    backup: suspend (page: Int) -> List<T>,
    backupPageSize: Int,
    onFallback: (Exception) -> Unit = {},
): suspend (Int) -> List<T> {
    var backupPage = 0 // 0 = masih memakai sumber utama
    return { offset ->
        var result: List<T>? = null
        if (backupPage == 0) {
            try {
                result = primary(offset)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFallback(e)
            }
        }
        result ?: run {
            val page = if (backupPage > 0) backupPage else (offset + backupPageSize - 1) / backupPageSize + 1
            val items = backup(page)
            backupPage = page + 1 // hanya maju kalau berhasil, jadi coba lagi tidak melewatkan halaman
            items
        }
    }
}
