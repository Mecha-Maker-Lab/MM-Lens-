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
        assertThat(LabelPicker.pick(many, Focus.All)).hasSize(5)
    }

    @Test fun `التركيز على فئة أو منطقة يخفي غيرها`() {
        val text = Detection(Kind.TEXT, "EXIT", .9f, Box(.7f, .7f, .9f, .8f), 2)
        val all = listOf(obj("cup", .1f, .1f, id = 1), text)
        assertThat(LabelPicker.pick(all, Focus.Only(Kind.TEXT))).containsExactly(text)
        assertThat(LabelPicker.pick(all, Focus.Area(Box(.6f, .6f, 1f, 1f)))).containsExactly(text)
    }

    @Test fun `الشيء المختار يُتابَع ولو تغيّر معرّفه`() {
        val f = Focus.Thing(obj("cup", .1f, .1f, id = 1))
        val moved = obj("cup", .15f, .1f, id = 9)
        assertThat(f.follow(listOf(moved, obj("chair", .1f, .1f, id = 3)))).isEqualTo(Focus.Thing(moved))
        assertThat(f.follow(emptyList())).isEqualTo(f)
    }

    @Test fun `إطار مرسوم بالعكس وخارج الحدود يُصحَّح`() {
        assertThat(Focus.Area(Box(.8f, 1.4f, -.2f, .5f)).region()).isEqualTo(Box(0f, .5f, .8f, 1f))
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

    @Test fun `الطلب المكتوب يدخل في النص بأمان`() {
        val p = Prompts.image("ar", Focus.Query("العدادات \"الثلاثة\""))
        assertThat(p).contains("العدادات 'الثلاثة'")
        assertThat(p).contains("Arabic")
    }

    @Test fun `أخطاء المزود تُفهم`() {
        assertThat(ProviderApi.failureOf(401, "")).isEqualTo(Failure.BAD_KEY)
        assertThat(ProviderApi.failureOf(400, "API_KEY_INVALID")).isEqualTo(Failure.BAD_KEY)
        assertThat(ProviderApi.failureOf(429, "")).isEqualTo(Failure.BUSY)
    }
}

class SessionTest {
    private val name = { d: Detection -> Labels.name(d.key, "ar") }

    @Test fun `يسجل أكبر عدد ظهر معًا والنص مرة واحدة`() {
        val r = Recorder()
        assertThat(r.observe(listOf(obj("chair", 0f, 0f), obj("chair", .5f, 0f)), 1, name)).isTrue()
        assertThat(r.observe(listOf(obj("chair", 0f, 0f)), 2, name)).isFalse()
        val t = { s: String -> listOf(Detection(Kind.TEXT, s, .9f, Box(0f, 0f, 1f, 1f))) }
        r.observe(t("EXIT now"), 3) { it.key }
        assertThat(r.observe(t("exit NOW!"), 4) { it.key }).isFalse()
        assertThat(r.rows().map { it.text to it.count }).containsExactly("كرسي" to 2, "EXIT now" to 1).inOrder()
    }

    @Test fun `سطر الشرح يجمع المتكرر`() {
        assertThat(LiveLine.of(listOf(obj("person", 0f, 0f), obj("person", .5f, 0f), obj("cup", .3f, .3f, score = .5f)), "ar", name))
            .isEqualTo("شخص ×2، كوب")
        // القراءة اللاتينية معزولة حتى لا ينقلب ترتيبها داخل سطر عربي
        assertThat(isolate("0-10 bar")).isEqualTo("\u20680-10 bar\u2069")
        assertThat(isolate("كرسي")).isEqualTo("كرسي")
        assertThat(LiveLine.of(emptyList(), "ar", name)).isEmpty()
    }
}
