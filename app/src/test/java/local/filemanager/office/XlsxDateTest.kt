package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XlsxDateTest {
    private fun f(v: String, code: String, ja: Boolean = true, d1904: Boolean = false) = XlsxDate.format(v, code, d1904, ja)

    @Test fun 年月日の形() {
        assertEquals("2026/10/24", f("46319", "yyyy/mm/dd"))
        assertEquals("2026/12/5", f("46361", "yyyy/m/d"))
        assertEquals("2026/12/05", f("46361", "yyyy/mm/dd"))
        assertEquals("26/12/5", f("46361", "yy/m/d"))
        assertEquals("2026年12月5日", f("46361", "yyyy\"年\"m\"月\"d\"日\""))
        assertEquals("12/5", f("46361", "m/d"))
    }

    @Test fun 日付だけの形では時刻の端数は出さない() {
        assertEquals("2023/03/15", f("45000.5", "yyyy/mm/dd"))
        assertEquals("2023/03/15 12:00:00", f("45000.5", "yyyy/mm/dd hh:mm:ss"))
        assertEquals("2023/3/15 12:00", f("45000.5", "yyyy/m/d h:mm"))
    }

    @Test fun 時刻だけの形() {
        assertEquals("12:00", f("0.5", "h:mm"))
        assertEquals("12:00:00 PM", f("0.5", "h:mm:ss AM/PM"))
        assertEquals("12:00 AM", f("0", "h:mm AM/PM"))
        assertEquals("6:00 PM", f("0.75", "h:mm AM/PM"))
        assertEquals("9:05 am", f("0.37847222222222", "h:mm am/pm"))
        assertEquals("9:05 A", f("0.37847222222222", "h:mm A/P"))
        // 日付の整数部分があっても、時刻の形なら時刻だけ
        assertEquals("12:00", f("46319.5", "h:mm"))
        assertEquals("12時0分", f("0.5", "h\"時\"m\"分\""))
    }

    @Test fun 経過時間() {
        assertEquals("36:00:00", f("1.5", "[h]:mm:ss"))
        assertEquals("2160:00", f("1.5", "[m]:ss"))
        assertEquals("2160:00", f("1.5", "[mm]:ss"))
        assertEquals("129600", f("1.5", "[s]"))
        assertEquals("25:30", f("1.0625", "[h]:mm"))
    }

    @Test fun 分と月の見分け() {
        assertEquals("10月", f("46319", "mmmm"))
        assertEquals("Oct", f("46319", "[\$-409]mmm"))
        assertEquals("October", f("46319", "mmmm", ja = false))
        assertEquals("O", f("46319", "mmmmm", ja = false))
        assertEquals("10", f("46319", "m"))
        assertEquals("05:30", f("0.2291666666667", "hh:mm"))
        assertEquals("30:15", f("0.0210069444444", "mm:ss"))
        assertEquals("7:30", f("0.3125", "h:m"))
        assertEquals("12:30", f("0.5208333333333", "h:mm"))
    }

    @Test fun 曜日() {
        assertEquals("土", f("46319", "aaa"))
        assertEquals("土曜日", f("46319", "aaaa"))
        assertEquals("2026年10月24日(土)", f("46319", "yyyy\"年\"m\"月\"d\"日(\"aaa\")\""))
        assertEquals("Sat", f("46319", "ddd", ja = false))
        assertEquals("Saturday, October 24, 2026", f("46319", "dddd, mmmm d, yyyy", ja = false))
        assertEquals("土", f("46319", "ddd", ja = true))
        // Excel の 1900 年 1 月 1 日は日曜
        assertEquals("Sunday", f("1", "dddd", ja = false))
    }

    @Test fun 和暦() {
        assertEquals("令和8年10月24日", f("46319", "ggge年m月d日"))
        assertEquals("令和8年10月24日", f("46319", "[\$-411]ggge\"年\"m\"月\"d\"日\";@"))
        assertEquals("平成31年4月30日", f("43585", "ggge\"年\"m\"月\"d\"日\""))
        assertEquals("令和1年5月1日", f("43586", "ggge\"年\"m\"月\"d\"日\""))
        assertEquals("昭和64年1月7日", f("32515", "ggge\"年\"m\"月\"d\"日\""))
        assertEquals("平成1年1月8日", f("32516", "ggge\"年\"m\"月\"d\"日\""))
        assertEquals("R8.10.24", f("46319", "ge.mm.dd"))
        assertEquals("令8", f("46319", "gge"))
        assertEquals("08", f("46319", "ee"))
    }

    @Test fun 秒の端数と丸め() {
        assertEquals("12:00:00.0", f("0.5", "h:mm:ss.0"))
        assertEquals("12:00:00.000", f("0.5", "hh:mm:ss.000"))
        // 丸めて日をまたぐ
        assertEquals("2026/10/25 0:00:00", f("46319.99999999999", "yyyy/m/d h:mm:ss"))
        assertEquals("0:00:00", f("0.99999999999999", "h:mm:ss"))
        // 1 秒未満の誤差は四捨五入
        assertEquals("17:00:00", f("0.70833333333333", "hh:mm:ss"))
    }

    @Test fun 千九百年の誤りと千九百四年() {
        assertEquals("1900/1/0", f("0", "yyyy/m/d"))
        assertEquals("1900/2/28", f("59", "yyyy/m/d"))
        assertEquals("1900/2/29", f("60", "yyyy/m/d"))
        assertEquals("1900/3/1", f("61", "yyyy/m/d"))
        assertEquals("1904/1/1", f("0", "yyyy/m/d", d1904 = true))
        assertEquals("1904/1/2", f("1", "yyyy/m/d", d1904 = true))
    }

    @Test fun 読めないものはnull() {
        assertNull(f("-1", "yyyy/m/d"))
        assertNull(f("abc", "yyyy/m/d"))
        assertNull(f("3000000", "yyyy/m/d"))
        assertNull(f("1", "\"文字だけ\""))
        assertNull(f("NaN", "yyyy"))
    }

    @Test fun 書式の番号から使う() {
        assertEquals("2026/10/24", XlsxFormat.dateTextFor("46319", 14, null, false))
        assertEquals("13:30", XlsxFormat.dateTextFor("0.5625", 20, null, false))
        assertEquals("2026/10/24 12:00", XlsxFormat.dateTextFor("46319.5", 22, null, false))
        // 番号だけで定義が無い地域別の形は、決まった形の日付
        assertEquals("2026/10/24", XlsxFormat.dateTextFor("46319", 30, null, false))
        assertEquals("2026年10月24日", XlsxFormat.dateTextFor("46319", 164, "yyyy\"年\"m\"月\"d\"日\"", false))
        assertEquals(true, XlsxFormat.isDateFormat(170, "ggge\"年\""))
        assertEquals(true, XlsxFormat.isDateFormat(171, "aaa"))
        assertEquals(false, XlsxFormat.isDateFormat(172, "0.00E+00"))
    }

    @Test fun 千単位への縮小と_ゼロを空にする形() {
        assertEquals("1,235", XlsxFormat.formatNumber("1234567", "#,##0,"))
        assertEquals("1.2M", XlsxFormat.formatNumber("1234567", "0.0,,\"M\""))
        assertEquals("1,235千円", XlsxFormat.formatNumber("1234567", "#,##0,\"千円\""))
        assertEquals("", XlsxFormat.formatNumber("0", "#,###"))
        assertEquals("1,234", XlsxFormat.formatNumber("1234", "#,###"))
        assertEquals("0", XlsxFormat.formatNumber("0", "#,##0"))
        assertEquals("0.50", XlsxFormat.formatNumber("0.5", "0.00"))
        assertEquals(".5", XlsxFormat.formatNumber("0.5", "#.##"))
    }

    @Test fun 標準と分数() {
        assertEquals("1234.5円", XlsxFormat.formatNumber("1234.5", "General\"円\""))
        assertEquals("1234.5円", XlsxFormat.formatNumber("1234.5", "G/標準\"円\""))
        assertEquals("-3.25", XlsxFormat.formatNumber("-3.25", "General"))
        // 分数は扱えないので、そのままの数
        assertEquals("1.5", XlsxFormat.formatNumber("1.5", "# ?/?"))
        assertEquals("0.5", XlsxFormat.formatNumber("0.5", "# ??/??"))
        // 分数に見えるが、文字として書いた / は普通に出す
        assertEquals("5/6", XlsxFormat.formatNumber("5", "0\"/6\""))
    }
}
