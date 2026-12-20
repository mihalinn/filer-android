package local.filemanager

import androidx.media3.common.C
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ts.ElementaryStreamReader
import androidx.media3.extractor.ts.TsPayloadReader
import org.junit.Assert.assertEquals
import org.junit.Test

/** 録画 TS の音声で、PES に時刻が付いていないものがあっても、止まらないようにする部品の確認。 */
class TsAudioFixTest {
    private class Rec : ElementaryStreamReader {
        val times = ArrayList<Long>()
        var consumed = 0
        var seeks = 0
        override fun seek() { seeks++ }
        override fun createTracks(output: ExtractorOutput, idGenerator: TsPayloadReader.TrackIdGenerator) {}
        override fun packetStarted(pesTimeUs: Long, flags: Int) { times.add(pesTimeUs) }
        override fun consume(data: ParsableByteArray) { consumed += data.bytesLeft(); data.skipBytes(data.bytesLeft()) }
        override fun packetFinished(isEndOfInput: Boolean) {}
    }

    private fun feed(f: FillMissingPts, t: Long) {
        f.packetStarted(t, 0)
        f.consume(ParsableByteArray(ByteArray(10)))
    }

    @Test
    fun 時刻の無いPESには前の時刻に1つ分を足して渡す() {
        val rec = Rec()
        val f = FillMissingPts(rec)
        feed(f, 1_000_000)
        feed(f, 1_021_333)
        feed(f, C.TIME_UNSET)
        feed(f, 1_063_999)
        assertEquals(listOf(1_000_000L, 1_021_333L, 1_042_666L, 1_063_999L), rec.times)
        assertEquals(40, rec.consumed)
    }

    @Test
    fun 続けて時刻が無くても1つ分ずつ進む() {
        val rec = Rec()
        val f = FillMissingPts(rec)
        feed(f, 0)
        feed(f, 20_000)
        feed(f, C.TIME_UNSET)
        feed(f, C.TIME_UNSET)
        assertEquals(listOf(0L, 20_000L, 40_000L, 60_000L), rec.times)
    }

    @Test
    fun 最初から時刻が無いうちは読み飛ばし_付いたら始める() {
        val rec = Rec()
        val f = FillMissingPts(rec)
        feed(f, C.TIME_UNSET)
        feed(f, C.TIME_UNSET)
        assertEquals(emptyList<Long>(), rec.times)
        assertEquals(0, rec.consumed)
        feed(f, 5_000_000)
        assertEquals(listOf(5_000_000L), rec.times)
        assertEquals(10, rec.consumed)
    }

    @Test
    fun シークのあとは前の時刻を忘れる() {
        val rec = Rec()
        val f = FillMissingPts(rec)
        feed(f, 1_000_000)
        f.seek()
        feed(f, C.TIME_UNSET)
        assertEquals(1, rec.seeks)
        assertEquals(listOf(1_000_000L), rec.times)
    }

    @Test
    fun 間隔が大きく飛んだときは_間隔を学ばない() {
        val rec = Rec()
        val f = FillMissingPts(rec)
        feed(f, 0)
        feed(f, 10_000_000)
        feed(f, C.TIME_UNSET)
        assertEquals(10_000_000L + FillMissingPts.DEFAULT_STEP_US, rec.times.last())
    }
}
