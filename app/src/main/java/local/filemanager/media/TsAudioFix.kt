package local.filemanager

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ts.AdtsReader
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.ElementaryStreamReader
import androidx.media3.extractor.ts.PesReader
import androidx.media3.extractor.ts.TsExtractor
import androidx.media3.extractor.ts.TsPayloadReader

/**
 * 放送を録画した TS の中には、音声の PES のところどころに、時刻(PTS)が付いていないものがある
 * (1 フレームごとの PES で、前後の時刻は一定の間隔で並んでいる)。
 * 再生エンジンの AAC(ADTS)の読み取りは、時刻が無いまま音声が 1 つ分できあがると「予期しない例外」で止まってしまい、
 * 再生は「ERROR_CODE_IO_UNSPECIFIED」で、そこから先へ進めなくなる。
 * ここでは、時刻の無い PES に、前の時刻 + 1 つ分の間隔 を渡して、その例外を避ける。
 */
@OptIn(UnstableApi::class)
internal class FillMissingPts(private val inner: ElementaryStreamReader) : ElementaryStreamReader by inner {
    private var last = C.TIME_UNSET
    private var step = DEFAULT_STEP_US
    private var skipping = false

    override fun seek() {
        last = C.TIME_UNSET
        skipping = false
        inner.seek()
    }

    override fun packetStarted(pesTimeUs: Long, flags: Int) {
        var t = pesTimeUs
        if (t == C.TIME_UNSET) {
            if (last == C.TIME_UNSET) {
                // 時刻が 1 つも分からないうちは、渡しても落ちるだけなので、次に時刻が付くまで読み飛ばす
                skipping = true
                return
            }
            t = last + step
        } else if (last != C.TIME_UNSET && t > last && t - last <= MAX_STEP_US) {
            step = t - last
        }
        skipping = false
        last = t
        inner.packetStarted(t, flags)
    }

    override fun consume(data: ParsableByteArray) {
        if (skipping) data.skipBytes(data.bytesLeft()) else inner.consume(data)
    }

    companion object {
        /** AAC 1 フレーム(48kHz で 1024 サンプル)のおよその長さ。前後の時刻から分かるまでの仮の値 */
        const val DEFAULT_STEP_US = 21_333L
        private const val MAX_STEP_US = 200_000L
    }
}

/** AAC(ADTS)だけ [FillMissingPts] を挟む。ほかは標準のまま。 */
@OptIn(UnstableApi::class)
internal class FixingTsReaderFactory(private val flags: Int) : TsPayloadReader.Factory {
    private val base = DefaultTsPayloadReaderFactory(flags)

    override fun createInitialPayloadReaders() = base.createInitialPayloadReaders()

    override fun createPayloadReader(streamType: Int, esInfo: TsPayloadReader.EsInfo): TsPayloadReader? =
        if (streamType == TsExtractor.TS_STREAM_TYPE_AAC_ADTS && flags and DefaultTsPayloadReaderFactory.FLAG_IGNORE_AAC_STREAM == 0) {
            PesReader(FillMissingPts(AdtsReader(false, esInfo.language, 0, MimeTypes.VIDEO_MP2T)))
        } else {
            base.createPayloadReader(streamType, esInfo)
        }
}

/** 標準の抽出器の一覧のうち、TS のものを、[FixingTsReaderFactory] 入りのものに差し替える。 */
@OptIn(UnstableApi::class)
internal class TsFixingExtractors(private val base: ExtractorsFactory, private val tsFlags: Int) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = fix(base.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        fix(base.createExtractors(uri, responseHeaders))

    private fun fix(all: Array<Extractor>): Array<Extractor> = Array(all.size) { i ->
        if (all[i] is TsExtractor) {
            TsExtractor(TsExtractor.MODE_SINGLE_PMT, TimestampAdjuster(0), FixingTsReaderFactory(tsFlags), TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES)
        } else {
            all[i]
        }
    }
}
