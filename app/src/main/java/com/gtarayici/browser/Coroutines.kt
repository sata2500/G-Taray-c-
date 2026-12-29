package com.gtarayici.browser

import kotlinx.coroutines.CancellationException

/**
 * Askıya alan işler için [runCatching]: iptal, hata sayılmaz ve yukarı iletilir. Düz `runCatching` iptali de yakalar;
 * iptal edilen iş "başarısız" görünür ya da kaldığı yerden sürmeye çalışır.
 */
suspend inline fun <T> catching(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}
