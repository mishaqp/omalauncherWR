package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaMarkdownTest {
    @Test fun russianHeadingAndEmphasizedListAreReadableWithoutTheirMarkers() {
        val blocks = parseEtaMarkdown("## Результат\n\n- **KWGT** установлен\n- Выберите *виджет* и `OWL`")
        val heading = blocks[0] as EtaMd.Heading
        assertEquals(2, heading.level)
        assertEquals("Результат", heading.body.text)
        val items = (blocks[1] as EtaMd.Items).items
        val first = (items[0].blocks.single() as EtaMd.Paragraph).body
        assertEquals("KWGT установлен", first.text)
        assertEquals("KWGT", first.styled(EtaMdMark.Bold))
        val second = (items[1].blocks.single() as EtaMd.Paragraph).body
        assertEquals("Выберите виджет и OWL", second.text)
        assertEquals("виджет", second.styled(EtaMdMark.Italic))
        assertEquals("OWL", second.styled(EtaMdMark.Code))
    }

    @Test fun orderedStartNestedListsQuotesAndFencesKeepTheirStructure() {
        val blocks = parseEtaMarkdown("3. Шаг\n   - вложенный\n4. Готово\n\n> Цитата\n\n```kotlin\nval text = \"**буквально**\"\n  println(text)\n```")
        val items = (blocks[0] as EtaMd.Items).items
        assertEquals(listOf("3.", "4."), items.map { it.marker })
        assertTrue(items.first().blocks.last() is EtaMd.Items)
        assertEquals("Цитата", (((blocks[1] as EtaMd.Quote).blocks.single()) as EtaMd.Paragraph).body.text)
        assertEquals(EtaMd.Code("kotlin", "val text = \"**буквально**\"\n  println(text)"), blocks.last())
    }

    @Test fun tablesContainStyledCellsAndNormalizeMissingData() {
        val table = parseEtaMarkdown("| Имя | Значение |\n| --- | :---: |\n| **A** | 42 |\n| B |").single() as EtaMd.Table
        assertEquals(listOf("Имя", "Значение"), table.rows.first().map { it.text })
        assertEquals("A", table.rows[1][0].styled(EtaMdMark.Bold))
        assertEquals("", table.rows[2][1].text)
    }

    @Test fun linksAreExplicitWebTargetsAndImagesAndHtmlAreInert() {
        val body = (parseEtaMarkdown("[Сайт](https://example.org/a) [Запуск](intent://bad) ![Фото](https://tracker.test/pixel) <i>текст</i>").single() as EtaMd.Paragraph).body
        assertEquals(listOf("https://example.org/a"), body.marks.mapNotNull { it.url })
        assertTrue(body.text.contains("Запуск"))
        assertTrue(body.text.contains("Фото"))
        assertFalse(body.text.contains("tracker.test"))
        assertTrue(body.text.contains("<i>текст</i>"))
    }

    @Test fun openFenceAndUnmatchedEmphasisRemainReadableWhileStreaming() {
        assertEquals(EtaMd.Code("sh", "echo '**x**'"), parseEtaMarkdown("```sh\necho '**x**'").single())
        assertEquals("Пока **не", (parseEtaMarkdown("Пока **не").single() as EtaMd.Paragraph).body.text)
        assertEquals("готово", (parseEtaMarkdown("**готово**").single() as EtaMd.Paragraph).body.styled(EtaMdMark.Bold))
        val escaped = (parseEtaMarkdown("\\*буквально\\* и `имя_файла`").single() as EtaMd.Paragraph).body
        assertEquals("*буквально* и имя_файла", escaped.text)
    }

    @Test fun longCodeLinesRetainTheirOriginalBreaksAndIndentation() {
        val source = "  printf '%s\\n' \"${"/long-file-name".repeat(16)}\"\n\n    echo done"
        assertEquals(EtaMd.Code("sh", source), parseEtaMarkdown("```sh\n$source\n```").single())
    }

    @Test fun boundedRenderingKeepsOversizeInputAsSelectablePlainText() {
        val text = "абв".repeat(12_000)
        assertEquals(text, (parseEtaMarkdown(text).single() as EtaMd.Paragraph).body.text)
    }

    @Test fun repeatedHeadingsUseBlockPositionsAndSkipNestedExamples() {
        val short = parseEtaMarkdown("# Heading\n\nBody")
        assertTrue(etaAnswerHeadings(short, 15).isEmpty())
        assertEquals(0, etaAnswerHeadings(short, 1400).single().index)
        val text = "## **Title**\n\n> # Quoted title\n\n```sh\n# example\n```\n\nTitle\n====="
        val sections = etaAnswerHeadings(parseEtaMarkdown(text), text.length)
        assertEquals(listOf(0, 3), sections.map { it.index })
        assertEquals(listOf("Title", "Title"), sections.map { it.value.body.text })
    }

    @Test fun longAnswersKeepNavigableHeadingsAndFencedCodeWithoutParsingTheCodeAsHeadings() {
        val code = "# not an outline item\n    echo done"
        val text = "# Начало\n\n" + "абв".repeat(12_000) + "\n\n~~~sh\n$code\n~~~\n\n## Итог"
        val blocks = parseEtaMarkdown(text)
        assertEquals(listOf("Начало", "Итог"), blocks.filterIsInstance<EtaMd.Heading>().map { it.body.text })
        assertEquals(EtaMd.Code("sh", code), blocks.filterIsInstance<EtaMd.Code>().single())
        assertTrue(blocks.filterIsInstance<EtaMd.Paragraph>().single().body.text.contains("абв".repeat(12_000)))
    }

    @Test fun malformedReferenceDestinationsCannotBreakOtherChatRows() {
        val text = "[ссылка][x]\n\n[x]: https://example.org/&#xffffffff;"
        val parsed = parseEtaMarkdown(text)
        assertTrue(parsed.isNotEmpty())
        assertTrue((parsed.first() as EtaMd.Paragraph).body.text.contains("ссылка"))
    }

    @Test fun textEntitiesDecodeWhileInlineCodeAndEscapedEntitiesStayLiteral() {
        val raw = "5 &lt; 7 &amp; &#x1F326; и `&lt;` и \\&amp;"
        val body = (parseEtaMarkdown(raw).single() as EtaMd.Paragraph).body
        assertEquals("5 < 7 & 🌦 и &lt; и &amp;", body.text)
    }

@Test fun gfmPreservesCellAlignmentAndInlineCode() {
        val table = parseEtaMarkdown("|left|middle|right|\n|:---|:---:|---:|\n|a|`b`|12|").single() as EtaMd.Table
        assertEquals(listOf(EtaColumn.Left, EtaColumn.Center, EtaColumn.Right), table.alignments)
        assertEquals("b", table.rows.last()[1].styled(EtaMdMark.Code))
    }

    @Test fun highlightsKeepSourceIntactAndIgnoreCommentMarkersInsideStrings() {
        val source = "val title = \"https://example.org\" // 42\nprint(12)"
        val block = parseEtaMarkdown("```kotlin\n$source\n```").single() as EtaMd.Code
        assertEquals(source, block.text)
        assertEquals(listOf(EtaCodeKind.Keyword, EtaCodeKind.StringValue, EtaCodeKind.Comment, EtaCodeKind.Function,
            EtaCodeKind.Literal), block.spans.map { it.kind })
        assertEquals(listOf("val", "\"https://example.org\"", "// 42", "print", "12"),
            block.spans.map { source.substring(it.start, it.end) })
    }

    @Test fun partialStringsAndDifferentLanguagesAreBounded() {
        val shell = "echo '# ok' # comment\n"
        val comment = etaCodeSpans("bash", shell).last()
        assertEquals(EtaCodeKind.Comment, comment.kind)
        assertEquals("# comment", shell.substring(comment.start, comment.end))
        assertEquals(EtaCodeKind.Key, etaCodeSpans("json", "{\"a\":1}").first().kind)
        assertEquals(EtaCodeKind.Comment, etaCodeSpans("sql", "SELECT 12 -- ok").last().kind)
        val unclosed = "val value = \"unfinished\\"
        assertEquals(unclosed.length, etaCodeSpans("kt", unclosed).last().end)
        assertTrue(etaCodeSpans("text", unclosed).isEmpty())
        assertTrue(etaCodeSpans("kt", "val ".repeat(6000)).size <= 1800)
    }


    private fun EtaRich.styled(mark: EtaMdMark): String {
        val span = marks.single { it.kind == mark }
        return text.substring(span.start, span.end)
    }
}
