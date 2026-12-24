package com.gtarayici.browser.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.IOException

/** [RangeReader]'ı oynatıcıya bağlar. */
@UnstableApi
class FetchDataSource(private val reader: RangeReader) : BaseDataSource(true) {
    private var spec: DataSpec? = null
    private var started = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        spec = dataSpec
        val length = translate(dataSpec, HttpDataSource.HttpDataSourceException.TYPE_OPEN) {
            reader.open(dataSpec.uri.toString(), dataSpec.position, dataSpec.length, dataSpec.httpRequestHeaders)
        }
        started = true
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = translate(spec!!, HttpDataSource.HttpDataSourceException.TYPE_READ) { reader.read(buffer, offset, length) }
        if (n < 0) return C.RESULT_END_OF_INPUT
        bytesTransferred(n)
        return n
    }

    private inline fun <T> translate(spec: DataSpec, type: Int, block: () -> T): T = try {
        block()
    } catch (e: RangeReader.StatusException) {
        throw HttpDataSource.InvalidResponseCodeException(e.status, null, null, e.headers, spec, ByteArray(0))
    } catch (e: IOException) {
        throw HttpDataSource.HttpDataSourceException(e, spec, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, type)
    }

    override fun getUri(): Uri? = reader.finalUrl?.let(Uri::parse) ?: spec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = reader.headers

    override fun close() {
        reader.close()
        if (started) {
            started = false
            transferEnded()
        }
    }

    class Factory(private val reader: () -> RangeReader) : DataSource.Factory {
        override fun createDataSource(): DataSource = FetchDataSource(reader())
    }
}
