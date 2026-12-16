package com.gtarayici.browser.downloads

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gtarayici.browser.downloads.manager.PublicFile
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Görüntü ve ses birleştirilirken her kare ayrı yazılır. Bu yazmaların doğrudan İndirilenler'e (MediaStore, FUSE)
 * gitmesi ile önce uygulamanın kendi alanına yazılıp sonra büyük parçalarla kopyalanması karşılaştırılır.
 * Süreler logcat'e "BirlestirmeTesti" etiketiyle yazılır; test yalnızca kopyanın doğruluğunu denetler (süreler
 * cihaza göre değişir).
 */
@RunWith(AndroidJUnit4::class)
class MergeSaveSpeedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun kendiAlandaYazipKopyalamakDogruVeHizli() {
        assumeTrue("MediaStore İndirilenler Android 10+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        // Yarım GB'lık bir bölümde ortalama kare/ses parçası birkaç KB; burada 24 MB, 6 KB'lık yazmalarla.
        val piece = 6 * 1024
        val data = Random(42).nextBytes(24 * 1024 * 1024)

        // 1) Eski yol: küçük yazmalar doğrudan İndirilenler'deki kayda.
        val direct = PublicFile.create(context, "birlestirme-testi-dogrudan.bin", "application/octet-stream")
        val directMs = try {
            timed {
                FileOutputStream(direct.fileDescriptor).channel.let { channel ->
                    var at = 0
                    while (at < data.size) {
                        val n = minOf(piece, data.size - at)
                        channel.write(ByteBuffer.wrap(data, at, n), at.toLong())
                        at += n
                    }
                }
            }
        } finally {
            direct.discard()
        }

        // 2) Yeni yol: küçük yazmalar uygulamanın kendi alanına, sonra tek seferde büyük parçalarla İndirilenler'e.
        val local = File(context.cacheDir, "birlestirme-testi.bin")
        val target = PublicFile.create(context, "birlestirme-testi-kopya.bin", "application/octet-stream")
        try {
            val localMs = timed {
                FileOutputStream(local).channel.use { channel ->
                    var at = 0
                    while (at < data.size) {
                        val n = minOf(piece, data.size - at)
                        channel.write(ByteBuffer.wrap(data, at, n), at.toLong())
                        at += n
                    }
                }
            }
            val copyMs = timed { target.copyFrom(local) }
            val (_, savedName) = target.commit()
            val saved = context.contentResolver.openInputStream(target.uri!!)!!.use { it.readBytes() }
            assertArrayEquals("İndirilenler'e kopyalanan dosya aynı olmalı ($savedName)", data, saved)
            Log.i(TAG, "doğrudan İndirilenler'e: $directMs ms · kendi alana: $localMs ms + kopyalama: $copyMs ms")
        } finally {
            local.delete()
            runCatching { context.contentResolver.delete(target.uri!!, null, null) }
        }
    }

    private inline fun timed(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    private companion object {
        const val TAG = "BirlestirmeTesti"
    }
}
