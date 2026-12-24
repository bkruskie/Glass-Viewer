package app.universalmedia.media.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * File readers that make every saved video skippable. When the player finds no index in a file on
 * the phone, one is made on the spot by [SeekIndex]; the file itself isn't changed.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class SeekableExtractorsFactory(private val context: Context) : ExtractorsFactory {
    // High-bitrate (4K) .ts files need a wider search to find their length; without it they
    // play but can't be seeked. Constant-bitrate seeking covers files with no index at all.
    private val base = DefaultExtractorsFactory()
        .setTsExtractorTimestampSearchBytes(188 * 20_000)
        .setConstantBitrateSeekingEnabled(true)

    override fun createExtractors(): Array<Extractor> = base.createExtractors()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> {
        val extractors = base.createExtractors(uri, responseHeaders)
        val local = uri.scheme == "content" || uri.scheme == "file" || uri.scheme == null
        return if (local) Array(extractors.size) { IndexingExtractor(extractors[it], uri) } else extractors
    }

    private inner class IndexingExtractor(private val inner: Extractor, private val uri: Uri) : Extractor {
        override fun sniff(input: ExtractorInput): Boolean = inner.sniff(input)
        override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int = inner.read(input, seekPosition)
        override fun seek(position: Long, timeUs: Long) = inner.seek(position, timeUs)
        override fun release() = inner.release()
        override fun getUnderlyingImplementation(): Extractor = inner.underlyingImplementation

        override fun init(output: ExtractorOutput) = inner.init(
            object : ExtractorOutput {
                private var made: SeekMap? = null
                override fun track(id: Int, type: Int): TrackOutput = output.track(id, type)
                override fun endTracks() = output.endTracks()

                // Called on the player's loading thread, so reading the file here is fine.
                override fun seekMap(seekMap: SeekMap) {
                    if (seekMap.isSeekable) return output.seekMap(seekMap)
                    val map = made ?: scan()?.let { IndexSeekMap(it, seekMap.durationUs) }.also { made = it }
                    output.seekMap(map ?: seekMap)
                }
            },
        )

        private fun scan(): SeekIndex? = runCatching {
            val descriptor = context.contentResolver.openFileDescriptor(if (uri.scheme == null) Uri.fromFile(java.io.File(uri.path!!)) else uri, "r")
            descriptor?.use { d ->
                val channel = FileInputStream(d.fileDescriptor).channel
                SeekIndex.scan(
                    object : ByteSource {
                        override val length = channel.size()
                        override fun read(position: Long, buffer: ByteArray, count: Int): Int =
                            channel.read(ByteBuffer.wrap(buffer, 0, count), position)
                    },
                )
            }
        }.getOrNull()
    }

    private class IndexSeekMap(private val index: SeekIndex, declaredUs: Long) : SeekMap {
        private val lengthUs = if (declaredUs != C.TIME_UNSET && declaredUs > 0) declaredUs else index.durationUs
        override fun isSeekable(): Boolean = true
        override fun getDurationUs(): Long = lengthUs
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val i = index.before(timeUs)
            val first = SeekPoint(index.timesUs[i], index.positions[i])
            return if (i + 1 < index.timesUs.size && first.timeUs < timeUs) {
                SeekMap.SeekPoints(first, SeekPoint(index.timesUs[i + 1], index.positions[i + 1]))
            } else {
                SeekMap.SeekPoints(first)
            }
        }
    }
}

/** A separate player for library files (Shorts, Multi-view) with the same abilities as the main one. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
fun libraryPlayer(context: Context): ExoPlayer = ExoPlayer.Builder(context)
    .setMediaSourceFactory(DefaultMediaSourceFactory(context, SeekableExtractorsFactory(context.applicationContext)))
    .setRenderersFactory(DefaultRenderersFactory(context).setEnableDecoderFallback(true))
    .build()
