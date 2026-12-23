package com.mmlab.mmlens.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

private fun obj(key: String, l: Float, t: Float, s: Float = .2f, score: Float = .8f, id: Int = 0) =
    Detection(Kind.OBJECT, key, score, Box(l, t, l + s, t + s), id)

class VisionTest {
    @Test fun `يظهر الشيء بعد إطارين ويبقى معرّفه ثابتًا`() {
        val t = Tracker()
        assertThat(t.update(listOf(obj("cup", .1f, .1f)))).isEmpty()
        val a = t.update(listOf(obj("cup", .12f, .1f))).single()
        val b = t.update(listOf(obj("cup", .14f, .1f))).single()
        assertThat(b.id).isEqualTo(a.id)
        assertThat(b.box.l).isLessThan(.14f)
    }

    @Test fun `غياب قصير لا يخفي الوسم وغياب طويل يخفيه`() {
        val t = Tracker(maxMisses = 2)
        repeat(2) { t.update(listOf(obj("cup", .1f, .1f))) }
        assertThat(t.update(emptyList())).hasSize(1)
        t.update(emptyList())
        assertThat(t.update(emptyList())).isEmpty()
    }

    @Test fun `لا يظهر أكثر من خمسة وسوم`() {
        val many = (0 until 9).map { obj("k$it", (it % 3) * .3f, (it / 3) * .3f, id = it + 1) }
        assertThat(LabelPicker.pick(many)).hasSize(5)
    }

    @Test fun `كل عدسة تبرز ما يخصها`() {
        val text = Detection(Kind.TEXT, "EXIT", .9f, Box(.7f, .7f, .9f, .8f), 2)
        val chairs = (0 until 7).map { obj("chair", it * .1f, 0f, .08f, id = 10 + it) }
        val all = chairs + obj("cup", .1f, .5f, id = 1) + text
        assertThat(LabelPicker.pick(all, Lens.TEXT)).containsExactly(text)
        assertThat(LabelPicker.pick(all, Lens.INSPECT)).doesNotContain(text)
        assertThat(Counting.key(all, null)).isEqualTo("chair")
        assertThat(LabelPicker.pick(all, Lens.COUNT, "chair")).hasSize(7)
        assertThat(LabelPicker.pick(all, Lens.COUNT, Counting.key(all, "cup"))).hasSize(1)
    }

    @Test fun `اقتراح العدسة يظهر مرة بعد ثبات السبب`() {
        val h = LensHint(holdMs = 1000, showMs = 1000)
        val texts = (0 until 6).map { Detection(Kind.TEXT, "line $it", .9f, Box(.1f, it * .1f, .5f, it * .1f + .05f), it) }
        assertThat(h.update(texts, Lens.GENERAL, 0)).isNull()
        assertThat(h.update(texts, Lens.TEXT, 500)).isNull()
        assertThat(h.update(texts, Lens.GENERAL, 600)).isNull()
        assertThat(h.update(texts, Lens.GENERAL, 1700)).isEqualTo(Lens.TEXT)
        assertThat(h.update(texts, Lens.GENERAL, 2700)).isNull()
        assertThat(h.update(texts, Lens.GENERAL, 9000)).isNull()
    }

    @Test fun `المكان حول الإصبع يبقى داخل الصورة ومربعًا`() {
        for ((x, y) in listOf(0f to 0f, .5f to .5f, 1f to 1f)) {
            val b = LabelPicker.around(x, y, .75f)
            assertThat(b.l).isAtLeast(0f); assertThat(b.b).isAtMost(1f)
            assertThat(b.w * 3).isWithin(.01f).of(b.h * 4)
        }
    }

    @Test fun `اللمس يختار الأصغر`() {
        val table = obj("dining table", 0f, 0f, .9f, id = 1)
        val cup = obj("cup", .4f, .4f, .1f, id = 2)
        assertThat(LabelPicker.hit(listOf(table, cup), .45f, .45f)).isEqualTo(cup)
        assertThat(LabelPicker.hit(listOf(cup), .9f, .9f)).isNull()
    }

    @Test fun `تحويل الشاشة يعود لنفس النقطة`() {
        val m = ViewMap(480f, 640f, 1080f, 2400f)
        val v = m.toView(Box(.25f, .5f, .75f, .6f))
        val (x, y) = m.toImage(v.l, v.t)
        assertThat(x).isWithin(1e-4f).of(.25f)
        assertThat(y).isWithin(1e-4f).of(.5f)
        assertThat(m.toView(Box(0f, 0f, 1f, 1f)).l).isLessThan(0f)
    }

    @Test fun `الأرقام مع وحداتها قياسات`() {
        for (s in listOf("23.5 °C", "120 km/h", "12:45", "99%", "٤٥")) assertThat(textKind(s)).isEqualTo(Kind.CODE)
        for (s in listOf("EXIT", "Room 12 open", "")) assertThat(textKind(s)).isEqualTo(Kind.TEXT)
    }

    @Test fun `كل الأسماء مترجمة`() {
        assertThat(Labels.ar).hasSize(80)
        assertThat(Labels.name("chair", "ar")).isEqualTo("كرسي")
        assertThat(Labels.name("chair", "en")).isEqualTo("Chair")
    }
}

class AnalysisTest {
    @Test fun `يقرأ JSON داخل علامات وكلام`() {
        val a = ReplyParser.analysis("إليك:\n```json\n{\"title\":\"عداد\",\"summary\":\"قراءة\",\"items\":[{\"name\":\"ضغط\",\"value\":2.4},\"x\"],\"confidence\":0.8,\"notes\":null}\n```")
        assertThat(a.items).containsExactly(Item("ضغط", "2.4"), Item("x", ""))
        assertThat(a.confidence).isEqualTo(80)
        assertThat(a.notes).isEmpty()
    }

    @Test fun `النص الحر يظهر ملخصًا والمقطوع خطأ`() {
        assertThat(ReplyParser.analysis("هذه طاولة").summary).isEqualTo("هذه طاولة")
        for (bad in listOf("{\"title\":\"a", "", "{}")) {
            assertThat(assertThrows(AnalysisException::class.java) { ReplyParser.analysis(bad) }.failure).isEqualTo(Failure.BAD_REPLY)
        }
    }

    @Test fun `الطلب يحمل الصورة والنموذج لكل مزود`() {
        for (p in Provider.entries - Provider.MMLENS) {
            val c = ProviderApi.ask(p, "KEY", "m1", "سؤال \"مقتبس\"", "QUJD")
            assertThat(c.body).contains("QUJD")
            assertThat(c.url + c.body).contains("m1")
            assertThat(c.headers.values.joinToString()).contains("KEY")
            assertThat(c.url).doesNotContain("KEY")
        }
    }

    @Test fun `يقرأ رد كل مزود`() {
        assertThat(ProviderApi.replyText(Provider.GEMINI, """{"candidates":[{"content":{"parts":[{"text":"x","thought":true},{"text":"A"}]}}]}""")).isEqualTo("A")
        assertThat(ProviderApi.replyText(Provider.CLAUDE, """{"content":[{"type":"thinking","thinking":"t"},{"type":"text","text":"B"}]}""")).isEqualTo("B")
        assertThat(ProviderApi.replyText(Provider.OPENROUTER, """{"choices":[{"message":{"content":"C"}}]}""")).isEqualTo("C")
        assertThrows(AnalysisException::class.java) { ProviderApi.replyText(Provider.OPENAI, "<html>") }
    }

    @Test fun `نماذج OpenRouter البصرية فقط والمجاني أولًا`() {
        val m = ProviderApi.parseModels(
            Provider.OPENROUTER,
            """{"data":[{"id":"a","name":"A","architecture":{"input_modalities":["text","image"]},"pricing":{"prompt":"0.1","completion":"0"}},
            {"id":"b","name":"B","architecture":{"input_modalities":["text"]},"pricing":{"prompt":"0","completion":"0"}},
            {"id":"c","architecture":{"input_modalities":["image"]},"pricing":{"prompt":"0","completion":"0"}}]}""",
        )
        assertThat(m).containsExactly(ModelInfo("c", "c", true), ModelInfo("a", "A", false)).inOrder()
    }

    @Test fun `الطلب يحمل ما أكده المستخدم ويهرّب الاقتباس`() {
        val f = Finding("1", 0, Kind.OBJECT, "tv", "تلفاز", text = "MODEL \"X1\"", codes = listOf("123"))
        val p = Prompts.of(Deep.EXPLAIN, "ar", f)
        assertThat(p).contains("MODEL 'X1'"); assertThat(p).contains("123"); assertThat(p).contains("Arabic")
        assertThat(Prompts.of(Deep.EXPLAIN, "ar", f.copy(query = "العدادات \"الثلاثة\""))).contains("العدادات 'الثلاثة'")
        assertThat(Prompts.of(Deep.INSPECT, "en", f)).contains("severity")
        assertThat(Prompts.of(Deep.COUNT, "en", f.copy(key = ""), Pt(.25f, .5f))).contains("x=250, y=500")
    }

    @Test fun `العيوب والجدول تُصحَّح ولو أخطأ النموذج`() {
        val a = ReplyParser.analysis("""{"title":"أنبوب","summary":"صدأ","defects":[{"name":"صدأ","severity":"Severe","x0":900,"y0":100,"x1":400,"y1":1700},
            {"name":"خدش","x0":0.1,"y0":0.1,"x1":0.2,"y1":0.2},{"name":""},{"name":"كسر","severity":"medium"}],
            "table":{"columns":["أ","ب"],"rows":[["1"],["2","3","4"],[]]}}""")
        assertThat(a.defects.map { it.severity }).containsExactly(Severity.MAJOR, Severity.MINOR, Severity.MEDIUM).inOrder()
        assertThat(a.defects[0].box).isEqualTo(Box(.4f, .1f, .9f, 1f))
        assertThat(a.defects[1].box!!.r).isWithin(1e-4f).of(.2f)
        assertThat(a.defects[2].box).isNull()
        assertThat(a.table).isEqualTo(Table(listOf("أ", "ب", ""), listOf(listOf("1", "", ""), listOf("2", "3", "4"))))
    }

    @Test fun `العدد من النقاط والترجمة`() {
        val c = ReplyParser.counted("""{"name":"برغي","count":9,"points":[{"x":100,"y":200},{"x":5000,"y":1},{"x":"a"}]}""")
        assertThat(c.count).isEqualTo(2)
        assertThat(c.points[1]).isEqualTo(Pt(1f, .001f))
        assertThat(ReplyParser.counted("""{"name":"x","count":320,"points":[]}""").count).isEqualTo(320)
        assertThrows(AnalysisException::class.java) { ReplyParser.counted("""{"name":"x"}""") }
        assertThat(ReplyParser.translation("""{"translation":"مخرج"}""")).isEqualTo("مخرج")
        assertThrows(AnalysisException::class.java) { ReplyParser.translation("""{"translation":""}""") }
    }

    @Test fun `أخطاء المزود تُفهم`() {
        assertThat(ProviderApi.failureOf(401, "")).isEqualTo(Failure.BAD_KEY)
        assertThat(ProviderApi.failureOf(400, "API_KEY_INVALID")).isEqualTo(Failure.BAD_KEY)
        assertThat(ProviderApi.failureOf(429, "")).isEqualTo(Failure.BUSY)
    }
}

class SessionTest {
    private val name = { d: Detection -> Labels.name(d.key, "ar") }
    private fun item(kind: Kind, key: String, at: Long = 0, id: String = key) = Finding(id, at, kind, key, key)

    @Test fun `سطر الشرح يجمع المتكرر`() {
        assertThat(LiveLine.of(listOf(obj("person", 0f, 0f), obj("person", .5f, 0f), obj("cup", .3f, .3f, score = .5f)), "ar", name))
            .isEqualTo("شخص ×2، كوب")
        // القراءة اللاتينية معزولة حتى لا ينقلب ترتيبها داخل سطر عربي
        assertThat(isolate("0-10 bar")).isEqualTo("\u20680-10 bar\u2069")
        assertThat(isolate("كرسي")).isEqualTo("كرسي")
        assertThat(LiveLine.of(emptyList(), "ar", name)).isEmpty()
    }

    @Test fun `العنصر نفسه لا يتكرر في الجلسة`() {
        val cup = item(Kind.OBJECT, "cup")
        assertThat(cup.sameAs(cup.copy(id = "2"), .9f)).isTrue()
        assertThat(cup.sameAs(cup.copy(id = "2"), .5f)).isFalse()
        assertThat(cup.sameAs(cup.copy(id = "2"), null)).isFalse()
        assertThat(item(Kind.TEXT, "EXIT now").sameAs(item(Kind.TEXT, "exit NOW!"), null)).isTrue()
        assertThat(item(Kind.TEXT, "--").sameAs(item(Kind.TEXT, "=="), null)).isFalse()
        assertThat(item(Kind.OBJECT, "cup").copy(lens = Lens.COUNT).sameAs(cup, 1f)).isFalse()
    }

    @Test fun `الجلسة تنتهي بعد ربع ساعة والملخص القديم يُمحى عند التغيير`() {
        val s = Session("s", lang = "ar", startMs = 0, summary = "قديم").add(item(Kind.OBJECT, "cup", 60_000))
        assertThat(s.summary).isEmpty()
        assertThat(s.active(60_000 + 14 * 60_000L)).isTrue()
        assertThat(s.active(60_000 + 15 * 60_000L)).isFalse()
        assertThat(s.copy(endMs = 5).active(6)).isFalse()
    }
}

class FactsTest {
    private fun of(s: String) = Facts.of(s).groupBy({ it.kind }, { it.value })

    @Test fun `ملصق جهاز`() {
        val f = of("SAMSUNG\nModel: AR18TXHQASINEU\nS/N: 0B3K4PTR500123X\nInput 220-240V~ 50Hz 1.85 kW\nMade 2023-05\nIP65 R32 850g")
        assertThat(f[FactKind.BRAND]).containsExactly("Samsung")
        assertThat(f[FactKind.MODEL]).containsExactly("AR18TXHQASINEU")
        assertThat(f[FactKind.SERIAL]).containsExactly("0B3K4PTR500123X")
        assertThat(f[FactKind.VALUE]).containsAtLeast("220-240V", "50Hz", "1.85 kW", "850g", "IP65")
        assertThat(f[FactKind.DATE]).containsExactly("2023-05")
    }

    @Test fun `تواريخ الصلاحية ولا التباس مع الأرقام`() {
        assertThat(of("EXP 12/2027 MFG 03/11/2025")[FactKind.DATE]).containsExactly("12/2027", "03/11/2025")
        assertThat(of("Room 12 open, call 0501234567, v 1.2.3")).isEmpty()
        assertThat(of("")).isEmpty()
    }

    @Test fun `الروابط الصريحة فقط تُفتح`() {
        assertThat(Links.web("https://a.com/x")).isEqualTo("https://a.com/x")
        assertThat(Links.web("www.a.com")).isEqualTo("https://www.a.com")
        for (s in listOf("intent://x", "javascript:alert(1)", "tel:123", "6281000000", "file:///x", "https://a b")) assertThat(Links.web(s)).isNull()
        assertThat(Links.search("مضخة A&B")).endsWith("%D9%85%D8%B6%D8%AE%D8%A9+A%26B")
    }
}

class PinTest {
    private fun scene(cx: Int, cy: Int): Gray {
        val r = java.util.Random(7)
        val tex = ByteArray(40 * 40) { r.nextInt(256).toByte() }
        val px = ByteArray(160 * 120) { ((it % 160) / 4 + (it / 160) / 3).toByte() }
        for (j in 0 until 40) for (i in 0 until 40) {
            val x = cx - 20 + i; val y = cy - 20 + j
            // ملمس خشن 5×5 يشبه تفاصيل حقيقية بعد التصغير
            if (x in 0 until 160 && y in 0 until 120) px[y * 160 + x] = tex[(j / 5) * 40 + i / 5]
        }
        return Gray(160, 120, px)
    }
    private fun at(cx: Int, cy: Int) = Box((cx - 20) / 160f, (cy - 20) / 120f, (cx + 20) / 160f, (cy + 20) / 120f)

    @Test fun `الرقعة تُتابَع وتضيع ثم تعود`() {
        val t = PatchTracker(scene(50, 50), at(50, 50))
        for (x in 50..90 step 4) assertThat(t.update(scene(x, 55))!!.cx * 160).isWithin(4f).of(x.toFloat())
        assertThat(t.update(scene(-60, 55))).isNull()
        assertThat(t.update(scene(120, 80))!!.cx * 160).isWithin(5f).of(120f)
    }

    private val red = ColorSig.of(IntArray(50) { 0xFFD02020.toInt() })
    private val green = ColorSig.of(IntArray(50) { 0xFF20D020.toInt() })
    private val dimRed = ColorSig.of(IntArray(50) { 0xFF701010.toInt() })

    @Test fun `اللون لا يتأثر بشدة الإضاءة`() {
        assertThat(red.distance(dimRed)).isLessThan(.15f)
        assertThat(red.distance(green)).isGreaterThan(.8f)
    }

    private fun tracker(key: String = "cup") = PinTracker(Kind.OBJECT, key, Box(.4f, .4f, .6f, .6f), 1, red, false)
    private fun List<TrackNote>.events() = map { it.event }

    @Test fun `توقف التحليل أثناء التجميد ليس خروجًا للعنصر`() {
        val t = tracker()
        t.update(listOf(obj("cup", .4f, .4f, id = 1)), null, 100, false) { red }
        // عشر ثوانٍ على شاشة أخرى، ثم إطار فاته العنصر، ثم عاد
        assertThat(t.update(emptyList(), null, 10_100, false) { red }).isEmpty()
        assertThat(t.update(listOf(obj("cup", .4f, .4f, id = 1)), null, 10_200, false) { red }).isEmpty()
        assertThat(t.visibleMs).isAtMost(600)
    }

    @Test fun `عنصر ثُبّت من صورة مجمدة يُربط بشبيهه الحي ولو تحرك الهاتف`() {
        val t = tracker()
        t.update(listOf(obj("cup", .1f, .1f, id = 5)), null, 100, true) { red }
        assertThat(t.box!!.l).isWithin(.01f).of(.1f)
        // وبعد ربطه لا يقفز إلى كوب آخر بعيد
        t.update(listOf(obj("cup", .7f, .7f, id = 6)), null, 200, true) { red }
        assertThat(t.box!!.l).isWithin(.01f).of(.1f)
    }

    @Test fun `الخروج ثم العودة بمعرّف جديد يستأنف`() {
        val t = tracker()
        var now = 0L
        repeat(10) { now += 100; t.update(listOf(obj("cup", .4f, .4f, id = 1)), null, now, false) { red } }
        val out = mutableListOf<TrackNote>()
        repeat(12) { now += 100; out += t.update(emptyList(), null, now, false) { red } }
        assertThat(out.events()).containsExactly(PinEvent.LEFT)
        assertThat(t.box).isNull()
        // شبيه بلون آخر ليس هو
        assertThat(t.update(listOf(obj("cup", .1f, .1f, id = 7)), null, now + 100, false) { green }).isEmpty()
        assertThat(t.update(listOf(obj("cup", .1f, .1f, id = 8)), null, now + 200, false) { red }.events()).containsExactly(PinEvent.BACK)
        assertThat(t.visibleMs).isEqualTo(900)
        assertThat(t.log().notes.events()).containsExactly(PinEvent.LEFT, PinEvent.BACK).inOrder()
    }

    @Test fun `تتبع الشخص ينتهي بخروجه دون تنبيه ولا استئناف`() {
        val t = tracker("person")
        t.update(listOf(obj("person", .4f, .4f, id = 1)), null, 100, false) { red }
        t.update(emptyList(), null, 1200, false) { red }
        assertThat(t.ended).isTrue()
        assertThat(t.path).isEmpty()
        assertThat(t.notes).isEmpty()
        assertThat(t.update(listOf(obj("person", .4f, .4f, id = 2)), null, 1300, false) { red }).isEmpty()
    }

    @Test fun `الحركة المفاجئة بعد سكون فقط ولا تُحسب حركة الهاتف`() {
        for (moving in listOf(false, true)) {
            val t = tracker()
            var now = 0L
            repeat(15) { now += 100; t.update(listOf(obj("cup", .4f, .4f, id = 1)), null, now, moving) { red } }
            val out = mutableListOf<TrackNote>()
            for (i in 1..4) { now += 100; out += t.update(listOf(obj("cup", .4f + i * .06f, .4f, id = 1)), null, now, moving) { red } }
            assertThat(out.events()).isEqualTo(if (moving) emptyList() else listOf(PinEvent.MOVED))
        }
    }

    @Test fun `تغير اللون يحتاج ثباتًا والاقتراب يُنبه مرة`() {
        val t = tracker()
        var now = 0L
        fun step(n: Int, c: ColorSig, vararg other: Detection): List<TrackNote> =
            (1..n).flatMap { now += 100; t.update(listOf(obj("cup", .4f, .4f, id = 1), *other), null, now, false) { b -> c } }
        val near0 = obj("book", .62f, .4f, id = 5)
        assertThat(step(5, red, near0)).isEmpty()
        assertThat(step(3, green, near0)).isEmpty()
        assertThat(step(3, red, near0)).isEmpty()
        assertThat(step(10, green, near0).events()).containsExactly(PinEvent.COLOR)
        assertThat(step(2, green, obj("scissors", .8f, .4f, id = 6))).isEmpty()
        val n = step(5, green, obj("scissors", .61f, .4f, id = 6))
        assertThat(n).hasSize(1)
        assertThat(n[0].name).isEqualTo("scissors")
    }

    @Test fun `أيقونة الظلام لا تومض`() {
        val d = DarkSwitch()
        assertThat(listOf(80, 50, 40, 50, 60, 70, 50).map(d::update)).containsExactly(false, false, true, true, true, false, false).inOrder()
    }
}

class MeasureTest {
    @Test fun `الطول والزاوية وهامشهما`() {
        val a = P3(0.0, 0.0, 0.0)
        val m = Ruler.length(a, P3(.24, 0.0, 0.0), .5)
        assertThat(MeasureText.of(m, "ar")).isEqualTo("24 سم ± 1 (9.4 بوصة ± 0.4)")
        assertThat(Ruler.angle(P3(1.0, 0.0, 0.0), a, P3(0.0, 1.0, 0.0), 1.0)!!.value).isWithin(1e-6).of(90.0)
        assertThat(Ruler.angle(a, a, P3(0.0, 1.0, 0.0), 1.0)).isNull()
        assertThat(MeasureText.of(Ruler.distance(2.35), "en")).isEqualTo("2.35 m ± 0.05 (93 in ± 2)")
        assertThat(MeasureText.of(Measure(MeasureKind.ANGLE, 89.6, 2.2), "ar")).isEqualTo("90° ± 2")
        // كلما بعد الشيء كبر الهامش
        assertThat(Ruler.length(a, P3(1.0, 0.0, 0.0), 4.0).margin).isGreaterThan(Ruler.length(a, P3(1.0, 0.0, 0.0), 1.0).margin)
    }

    @Test fun `القياس بمرجع يرفض مرجعًا صغيرًا جدًا`() {
        val m = Ruler.fromReference(Ruler.CARD, Pt(0f, 0f), Pt(200f, 0f), Pt(0f, 100f), Pt(400f, 100f), 1600f)!!
        assertThat(m.value).isWithin(1e-3).of(.1712)
        assertThat(m.margin).isLessThan(.02)
        assertThat(Ruler.fromReference(Ruler.CARD, Pt(0f, 0f), Pt(20f, 0f), Pt(0f, 0f), Pt(400f, 0f), 1600f)).isNull()
    }
}

class LogQueryTest {
    private val zone = java.time.ZoneId.of("Asia/Riyadh")
    private fun ms(d: String) = java.time.LocalDateTime.parse(d).atZone(zone).toInstant().toEpochMilli()
    // الأربعاء 23 ديسمبر 2026
    private val now = ms("2026-12-23T15:00:00")
    private fun item(name: String, at: String, kind: Kind = Kind.OBJECT, note: String = "") = Finding(name, ms(at), kind, name, name, note = note)

    @Test fun `جملة المالك`() {
        val q = LogQuery.parse("أرني كل الأجهزة التي فحصتها الأسبوع الماضي", now, zone)
        assertThat(q).isEqualTo(LogQuery(emptyList(), ms("2026-12-13T00:00:00"), ms("2026-12-20T00:00:00"), LogKind.OBJECTS))
        assertThat(q.matches(item("مضخة", "2026-12-15T10:00:00"))).isTrue()
        assertThat(q.matches(item("مضخة", "2026-12-21T10:00:00"))).isFalse()
        assertThat(q.matches(item("ملصق", "2026-12-15T10:00:00", Kind.TEXT))).isFalse()
    }

    @Test fun `الكلمات بأي شكل كتابة`() {
        for (s in listOf("العدادات", "عداد", "عَدّاد", "العداد امس")) assertThat(LogQuery.parse(s, now, zone).matches(item("عدّاد ضغط", "2026-12-22T10:00:00"))).isTrue()
        assertThat(LogQuery.parse("مضخات", now, zone).matches(item("مضخة", "2026-12-22T10:00:00"))).isTrue()
        assertThat(LogQuery.parse("pumps", now, zone).words).containsExactly("pumps")
        assertThat(LogQuery.parse("عداد المستودع", now, zone).matches(item("عداد", "2026-12-22T10:00:00", note = "في مستودع 3"))).isTrue()
        assertThat(LogQuery.parse("عداد حديقة", now, zone).matches(item("عداد", "2026-12-22T10:00:00"))).isFalse()
    }

    @Test fun `العيوب والإنجليزية والفراغ`() {
        assertThat(LogQuery.parse("show me all defects this month", now, zone)).isEqualTo(LogQuery(emptyList(), ms("2026-12-01T00:00:00"), ms("2027-01-01T00:00:00"), LogKind.DEFECTS))
        assertThat(LogQuery.parse("   ", now, zone)).isEqualTo(LogQuery(emptyList(), null, null, null))
        assertThat(LogKind.DEFECTS.has(item("a", "2026-12-01T00:00:00").copy(check = Analysis("a")))).isTrue()
    }
}
