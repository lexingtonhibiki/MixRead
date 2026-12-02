package io.legado.app.feature.reader.core.source

import io.legado.app.feature.reader.core.layout.*
import io.legado.app.feature.reader.core.model.*
import io.legado.app.feature.reader.core.navigation.ReaderPageNavigator
import io.legado.app.feature.reader.core.selection.ReaderSelection
import io.legado.app.feature.reader.core.selection.ReaderSelectionPolicy
import io.legado.app.feature.reader.core.style.ReaderCharacterStyle
import io.legado.app.feature.reader.core.style.ReaderStyleRange
import io.legado.app.feature.reader.core.style.ReaderStyleTarget
import io.legado.app.mixread.WordState
import com.google.gson.JsonParser
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ReaderMixReadIntegrationTest {
    @Test fun transformsMeasurePaginateAndSelectInOriginalCoordinates() = runChecks()

    companion object {
        /** Also runnable in a JVM-only harness without an Android framework. */
        fun runChecks() = runBlocking {
            val original = "甲灰尘乙😀丙\n丁"
            val source = ReaderChapterSourceParser.parse(1, "", listOf("甲灰尘乙😀丙", "丁"), false, false)
            val replacement = ReaderMixReadReplacement(1, 3, "dust", "dust", "灰尘")
            val transformed = ReaderMixReadTransformer.transform(source, listOf(replacement))
            check(transformed.semanticContent == original + "\n")
            check(transformed.characterCount == source.characterCount)
            val items = (transformed.blocks.first() as ReaderChapterSourceBlock.Paragraph).items
                .filterIsInstance<ReaderChapterInlineSource.Text>()
            check(items.map { it.chapterPosition } == listOf(0, 1, 3))
            check(items.joinToString("") { it.originalText ?: it.value } == "甲灰尘乙😀丙")
            check(items[1].semanticLength == 2 && items[1].value == "dust")

            val textStyle = ReaderTextStyle(0xff111111.toInt(), 10f)
            val shaper = object : ReaderTextShaper {
                override val fontLineMetrics = ReaderFontLineMetrics(12f, 9f)
                override fun shape(text: String) = GlyphClusters(
                    text.codePoints().toArray().map { String(Character.toChars(it)) },
                    List(text.codePointCount(0, text.length)) { 10f },
                )
            }
            val measurer = ReaderChapterBlockMeasurer(
                bodyShaper = shaper, titleShaper = shaper,
                imageDimensionsResolver = { null }, textShaperFactory = { shaper },
            )
            val measureStyle = ReaderChapterMeasureStyle(
                textStyle, textStyle, 0, ReaderTextAlignment.START, ReaderTextAlignment.START,
                bodyLineHeightPx = 12f, bodyBaselineOffsetPx = 9f,
            )
            val measured = measurer.measure(transformed, measureStyle) as ReaderChapterMeasureResult.Success
            val runs = measured.blocks.filterIsInstance<ReaderMeasuredBlock.InlineParagraph>()
                .flatMap { it.items }.filterIsInstance<ReaderMeasuredInlineItem.Text>()
            val token = runs.single { it.mixTokenId == "dust" }
            check(token.value == "dust" && kotlin.math.abs(token.widthPx - 42.8f) < 0.001f)
            check(token.semanticLength == 2 && token.chapterPosition == 1)
            check(token.hintHeightPx > 0 && token.lineHeightPx!! > 12f)
            check(runs.first { it.value == "乙" }.chapterPosition == 3)
            check(runs.first { it.value == "😀" }.chapterPosition == 4)
            check(runs.first { it.value == "丙" }.chapterPosition == 6)

            val config = ReaderPaginationConfig(1, "", 50, 45, 0f, 0f, 0f, 0f, 12f, 9f)
            val pages = ReaderPaginator.paginateBlocks(measured.blocks, config)
            val elements = pages.flatMap { it.elements }.filterIsInstance<ReaderElement.Text>()
            val visibleToken = elements.single { it.mixTokenId == "dust" }
            check(visibleToken.value == "dust" && visibleToken.semanticLength == 2)
            check(kotlin.math.abs(visibleToken.bounds.width - token.widthPx) < 0.001f &&
                visibleToken.bounds.height >= token.lineHeightPx!!)
            val selected = ReaderSelection(1, 0, 6).selectedText(pages)
            check(selected == "甲灰尘乙😀丙") { selected }
            val tokenPage = pages.single { visibleToken in it.elements }
            check("dust" !in pages.joinToString("") { it.text })
            check("灰尘" in pages.joinToString("") { it.text })
            val selection = ReaderSelectionPolicy.startWord(tokenPage,
                (visibleToken.bounds.left + visibleToken.bounds.right) / 2f,
                (visibleToken.bounds.top + visibleToken.bounds.bottom) / 2f,
            )!!
            check(selection.start == 1 && selection.endInclusive == 2)
            check(selection.selectedText(tokenPage) == "灰尘")
            check(ReaderSelection(1, 2, 2).contains(visibleToken, 1))
            val tokenOnlyPage = tokenPage.copy(elements = listOf(visibleToken), text = "dust")
            check(ReaderPageNavigator.pageContext(listOf(tokenOnlyPage), 0)?.endPosition == 3)
            check(ReaderPageNavigator.containsChapterPosition(tokenOnlyPage, 2))
            check(!ReaderPageNavigator.containsChapterPosition(tokenOnlyPage, 3))
            check(ReaderPageNavigator.pageContext(listOf(tokenOnlyPage), 0)?.anchorText == "灰尘")

            val noHint = ReaderMixReadTransformer.transform(source, listOf(replacement.copy(hint = null)))
            val noHintBlocks = (measurer.measure(noHint, measureStyle) as ReaderChapterMeasureResult.Success).blocks
            val noHintToken = noHintBlocks.filterIsInstance<ReaderMeasuredBlock.InlineParagraph>()
                .flatMap { it.items }.filterIsInstance<ReaderMeasuredInlineItem.Text>()
                .single { it.mixTokenId != null }
            check(noHintToken.hintHeightPx == 0f && noHintToken.lineHeightPx == 12f)
            check(ReaderMixReadTransformer.transform(source, emptyList()) === source)

            // The planner's learning policy reaches the rendered Chinese hint unchanged.
            for ((wordState, expectedOpacity) in listOf(
                null to 1f,
                WordState(exposures = 2) to 0.45f,
                WordState(exposures = 3, correct = 2) to 0f,
                WordState(familiar = true) to 0f,
            )) {
                val learningPlan = ReaderMixReadPlanner.plan(source.semanticContent, 1, true, emptySet(), "general",
                    states = wordState?.let { mapOf("dust" to it) }.orEmpty(), nowMillis = 0)
                val plannedToken = learningPlan.single { it.tokenId == "dust" }
                check(plannedToken.hintOpacity == expectedOpacity)
                check((plannedToken.hint != null) == (expectedOpacity > 0f))
                val learningSource = ReaderMixReadTransformer.transform(source, learningPlan)
                val sourceToken = learningSource.blocks.filterIsInstance<ReaderChapterSourceBlock.Paragraph>()
                    .flatMap { it.items }.filterIsInstance<ReaderChapterInlineSource.Text>().single { it.mixTokenId == "dust" }
                check(sourceToken.hintOpacity == expectedOpacity)
                val learningBlocks = (measurer.measure(learningSource, measureStyle) as ReaderChapterMeasureResult.Success).blocks
                val measuredToken = learningBlocks.filterIsInstance<ReaderMeasuredBlock.InlineParagraph>()
                    .flatMap { it.items }.filterIsInstance<ReaderMeasuredInlineItem.Text>().single { it.mixTokenId == "dust" }
                check(measuredToken.hintOpacity == expectedOpacity)
                val learningPages = ReaderPaginator.paginateBlocks(learningBlocks, config)
                val learningElement = learningPages.flatMap { it.elements }
                    .filterIsInstance<ReaderElement.Text>().single { it.mixTokenId == "dust" }
                check(learningElement.hintOpacity == expectedOpacity)
                check(learningElement.chapterPosition == 1 && learningElement.semanticLength == 2)
                check(learningElement.originalText == "灰尘")
                check((learningElement.hintHeightPx > 0f) == (expectedOpacity > 0f))
                check(learningSource.semanticContent == source.semanticContent)
            }

            // A pre-existing mark on only one Chinese character must retain its exact range.
            val markedStyle = ReaderCharacterStyle(colorArgb = 0xff336699.toInt(), markingId = "partial-mark")
            for ((start, end) in listOf(1 to 2, 2 to 3)) {
                val partialStyle = measureStyle.copy(styleRanges = listOf(
                    ReaderStyleRange(start, end, ReaderStyleTarget.BODY, markedStyle),
                ))
                val partialBlocks = (measurer.measure(transformed, partialStyle) as ReaderChapterMeasureResult.Success).blocks
                val partialRuns = partialBlocks.filterIsInstance<ReaderMeasuredBlock.InlineParagraph>()
                    .flatMap { it.items }.filterIsInstance<ReaderMeasuredInlineItem.Text>()
                check(partialRuns.none { it.mixTokenId != null }) { "Partial mark [$start,$end) must preserve Chinese" }
                val baselineBlocks = (measurer.measure(source, partialStyle) as ReaderChapterMeasureResult.Success).blocks
                val baselineRuns = baselineBlocks.filterIsInstance<ReaderMeasuredBlock.InlineParagraph>()
                    .flatMap { it.items }.filterIsInstance<ReaderMeasuredInlineItem.Text>()
                check(partialRuns == baselineRuns) { "Partial mark [$start,$end) changed original glyph styling" }
                check(partialRuns.filter { it.markingId == "partial-mark" }.map { it.chapterPosition } == listOf(start))
            }
            val completeMarkStyle = measureStyle.copy(styleRanges = listOf(
                ReaderStyleRange(1, 3, ReaderStyleTarget.BODY, markedStyle),
            ))
            val completeMarkBlocks = (measurer.measure(transformed, completeMarkStyle) as ReaderChapterMeasureResult.Success).blocks
            val completeMarkToken = completeMarkBlocks.filterIsInstance<ReaderMeasuredBlock.InlineParagraph>()
                .flatMap { it.items }.filterIsInstance<ReaderMeasuredInlineItem.Text>().single { it.mixTokenId != null }
            check(completeMarkToken.value == "dust" && completeMarkToken.markingId == "partial-mark")
            check(completeMarkToken.semanticLength == 2)

            val narrowMeasurer = ReaderChapterBlockMeasurer(
                shaper, shaper, { null }, textShaperFactory = { sizeStyle ->
                    object : ReaderTextShaper {
                        override val fontLineMetrics = ReaderFontLineMetrics(sizeStyle.fontSizePx * 1.2f, sizeStyle.fontSizePx * 0.9f)
                        override fun shape(text: String) = GlyphClusters(
                            text.map(Char::toString), List(text.length) { sizeStyle.fontSizePx },
                        )
                    }
                },
            )
            val narrowBlocks = (narrowMeasurer.measure(transformed,
                measureStyle.copy(imageAvailableWidthPx = 25f)) as ReaderChapterMeasureResult.Success).blocks
            val narrowToken = narrowBlocks.filterIsInstance<ReaderMeasuredBlock.InlineParagraph>()
                .flatMap { it.items }.filterIsInstance<ReaderMeasuredInlineItem.Text>().single { it.mixTokenId != null }
            check(narrowToken.widthPx <= 25f)
            check(narrowToken.value == "dust" && narrowToken.originalText == "灰尘")

            val manyParagraphs = ("灰尘" + "甲".repeat(38) + "\n").repeat(12)
            check(ReaderMixReadPlanner.plan(manyParagraphs, 1, true, emptySet(), "general", nowMillis = 0).size <= 2)
            val longQuote = "甲".repeat(600) + "“" + "灰尘".repeat(200) + "”" + "乙".repeat(300)
            val units = ReaderMixReadPlanner.units(longQuote, emptySet())
            check(units.joinToString("") { longQuote.substring(it.first, it.last + 1) } == longQuote)
            check(units.none { it.last in 601..1000 })
            val emojiBoundary = "甲".repeat(649) + "😀乙"
            check(ReaderMixReadPlanner.units(emojiBoundary, emptySet()).none { emojiBoundary[it.last].isHighSurrogate() })

            val html = source.copy(blocks = listOf(ReaderChapterSourceBlock.Html("<p>甲灰尘乙</p>", 0, 4)),
                semanticContent = "甲灰尘乙\n", characterCount = 5)
            val mixedHtml = ReaderMixReadTransformer.transform(html, listOf(replacement))
            val htmlMeasurer = ReaderChapterBlockMeasurer(shaper, shaper, { null },
                htmlSourceResolver = { _, position -> listOf(ReaderHtmlParagraph(
                    listOf(ReaderChapterInlineSource.Text("甲灰尘乙", position)), firstLineMarginPx = 3f,
                )) })
            val htmlBlocks = (htmlMeasurer.measure(mixedHtml, measureStyle) as ReaderChapterMeasureResult.Success).blocks
            val htmlParagraph = htmlBlocks.single() as ReaderMeasuredBlock.InlineParagraph
            check(htmlParagraph.indentWidthPx == 3f)
            check(htmlParagraph.items.filterIsInstance<ReaderMeasuredInlineItem.Text>().single { it.mixTokenId != null }.semanticLength == 2)

            // The legacy setting is tenths of a line-height multiplier, not extra pixels.
            // Read the shipped profile so an invalid default cannot hide behind test constants.
            val defaultAsset = listOf(
                File("src/main/assets/defaultData/readConfig.json"),
                File("app/src/main/assets/defaultData/readConfig.json"),
                File("android/legado-md3/app/src/main/assets/defaultData/readConfig.json"),
            ).firstOrNull { it.isFile } ?: error("Default reading profile asset not found")
            val defaultProfile = JsonParser.parseString(defaultAsset.readText()).asJsonArray[0].asJsonObject
            val lineMultiplier = defaultProfile["lineSpacingExtra"].asFloat / 10f
            val spacingText = "甲灰尘乙丙丁戊己庚辛壬癸"
            val spacingSource = source.copy(
                blocks = listOf(ReaderChapterSourceBlock.Html("<p>$spacingText</p>", 0, spacingText.length)),
                semanticContent = "$spacingText\n", characterCount = spacingText.length + 1,
            )
            val spacingMeasurer = ReaderChapterBlockMeasurer(shaper, shaper, { null },
                htmlSourceResolver = { _, position -> listOf(ReaderHtmlParagraph(
                    listOf(ReaderChapterInlineSource.Text(spacingText, position)),
                )) })
            for ((mode, spacingInput) in listOf(
                "plain" to spacingSource,
                "hint" to ReaderMixReadTransformer.transform(spacingSource, listOf(replacement)),
                "no-hint" to ReaderMixReadTransformer.transform(spacingSource, listOf(replacement.copy(hint = null))),
            )) {
                val spacingBlocks = (spacingMeasurer.measure(spacingInput,
                    measureStyle.copy(bodyLineSpacingMultiplier = lineMultiplier)) as ReaderChapterMeasureResult.Success).blocks
                val spacingPages = ReaderPaginator.paginateBlocks(spacingBlocks, config.copy(
                    viewportHeightPx = 500, lineSpacingMultiplier = lineMultiplier,
                    htmlLineSpacingAddPx = defaultProfile["paragraphSpacing"].asFloat,
                ))
                val rows = spacingPages.single().elements.filterIsInstance<ReaderElement.Text>()
                    .map { it.bounds.top to it.bounds.bottom }.distinct().sortedBy { it.first }
                check(rows.size >= 2)
                println("Default HTML spacing probe ($mode): multiplier=$lineMultiplier, firstBottom=${rows[0].second}, nextTop=${rows[1].first}")
                check(rows.zipWithNext().all { (previous, next) -> next.first + 0.001f >= previous.second }) {
                    "Shipped default overlaps HTML rows ($mode), multiplier=$lineMultiplier: $rows"
                }
            }
            check(lineMultiplier >= 1f) { "Default line-spacing value must reserve at least a complete line box" }

            // A single annotation must not make only its own line taller. Check both
            // source routes, narrow phone columns, fading/no hints and original offsets.
            val flowingText = "甲".repeat(24) + "灰尘" + "乙".repeat(120) + "😀丙"
            val flowingReplacement = replacement.copy(originalStart = 24, originalEnd = 26)
            for (width in listOf(272, 345)) {
                for (htmlMode in listOf(false, true)) {
                    val flowingSource = ReaderChapterSourceParser.parse(1, "", listOf(flowingText), false, false)
                        .let { plain -> if (htmlMode) plain.copy(blocks = listOf(
                            ReaderChapterSourceBlock.Html("<p>$flowingText</p>", 0, flowingText.length),
                        )) else plain }
                    val flowingMeasurer = ReaderChapterBlockMeasurer(shaper, shaper, { null },
                        textShaperFactory = { sizeStyle -> object : ReaderTextShaper {
                            override val fontLineMetrics = ReaderFontLineMetrics(sizeStyle.fontSizePx * 1.2f, sizeStyle.fontSizePx * 0.9f)
                            override fun shape(text: String) = GlyphClusters(
                                text.codePoints().toArray().map { String(Character.toChars(it)) },
                                List(text.codePointCount(0, text.length)) { sizeStyle.fontSizePx },
                            )
                        } },
                        htmlSourceResolver = { _, position -> listOf(ReaderHtmlParagraph(
                            listOf(ReaderChapterInlineSource.Text(flowingText, position)),
                        )) })
                    for (hint in listOf("灰尘", null)) {
                        val input = ReaderMixReadTransformer.transform(flowingSource, listOf(flowingReplacement.copy(hint = hint)))
                        val blocks = (flowingMeasurer.measure(input, measureStyle.copy(
                            bodyLineSpacingMultiplier = lineMultiplier, imageAvailableWidthPx = width.toFloat(),
                        )) as ReaderChapterMeasureResult.Success).blocks
                        val flowPages = ReaderPaginator.paginateBlocks(blocks, config.copy(
                            viewportWidthPx = width, viewportHeightPx = 1500,
                            lineSpacingMultiplier = lineMultiplier,
                            htmlLineSpacingAddPx = defaultProfile["paragraphSpacing"].asFloat,
                        ))
                        val flowElements = flowPages.flatMap { it.elements }.filterIsInstance<ReaderElement.Text>()
                        val flowRows = flowElements.map { it.bounds.top to it.bounds.bottom }.distinct().sortedBy { it.first }
                        check(flowRows.size > 3)
                        check(flowRows.zipWithNext().all { (previous, next) -> next.first >= previous.second })
                        val advances = flowRows.zipWithNext().map { (previous, next) -> next.first - previous.first }
                        check(advances.max() - advances.min() < 0.01f) {
                            "Inconsistent hint leading: html=$htmlMode width=$width hint=$hint advances=$advances"
                        }
                        val normalAdvance = if (htmlMode) {
                            (12f * lineMultiplier + defaultProfile["paragraphSpacing"].asFloat) * lineMultiplier
                        } else 12f * lineMultiplier
                        val hintLineHeight = 12f + 10f * 0.40f * 1.2f + 10f * 0.02f
                        val expectedAdvance = if (hint != null) {
                            maxOf(normalAdvance, hintLineHeight + 10f * 0.02f)
                        } else normalAdvance
                        check(advances.all { kotlin.math.abs(it - expectedAdvance) < 0.01f }) {
                            "Unexpected compact leading: html=$htmlMode hint=$hint expected=$expectedAdvance actual=$advances"
                        }
                        check(advances.all { it + 0.01f >= normalAdvance }) {
                            "Hint leading must preserve the normal HTML/TXT lower bound"
                        }
                        check(flowElements.all { it.bounds.left >= 0f && it.bounds.right <= width + 0.001f })
                        check(flowPages.joinToString("") { it.text }.trimEnd('\n') == flowingText)
                        val flowToken = flowElements.single { it.mixTokenId != null }
                        check(flowToken.chapterPosition == 24 && flowToken.semanticLength == 2)
                        check(flowToken.bounds.width > 40f)
                    }
                }
            }

            // User hint settings must cross the planner/source/measurement/page chain,
            // and change real geometry rather than only the settings screen's state.
            val adjustableText = "甲".repeat(30) + "😀灰尘" + "乙".repeat(80)
            val adjustableSource = ReaderChapterSourceParser.parse(1, "", listOf(adjustableText), false, false)
            val adjustableMeasurer = ReaderChapterBlockMeasurer(shaper, shaper, { null },
                textShaperFactory = { sizeStyle -> object : ReaderTextShaper {
                    override val fontLineMetrics = ReaderFontLineMetrics(sizeStyle.fontSizePx * 1.2f, sizeStyle.fontSizePx * 0.9f)
                    override fun shape(text: String) = GlyphClusters(
                        text.codePoints().toArray().map { String(Character.toChars(it)) },
                        List(text.codePointCount(0, text.length)) { sizeStyle.fontSizePx },
                    )
                } })
            val geometry = mutableListOf<Triple<Float, Float, Float>>()
            for ((scale, spacingEm) in listOf(0.30f to 0f, 0.60f to 0f, 0.60f to 0.25f)) {
                val plan = ReaderMixReadPlanner.plan(adjustableSource.semanticContent, 1, true, emptySet(), "general",
                    nowMillis = 0, hintScale = scale, hintSpacingEm = spacingEm)
                check(plan.single().hintScale == scale && plan.single().hintSpacingEm == spacingEm)
                val input = ReaderMixReadTransformer.transform(adjustableSource, plan)
                val sourceToken = input.blocks.filterIsInstance<ReaderChapterSourceBlock.Paragraph>()
                    .flatMap { it.items }.filterIsInstance<ReaderChapterInlineSource.Text>().single { it.mixTokenId != null }
                check(sourceToken.hintScale == scale && sourceToken.hintSpacingEm == spacingEm)
                val blocks = (adjustableMeasurer.measure(input,
                    measureStyle.copy(bodyLineSpacingMultiplier = lineMultiplier)) as ReaderChapterMeasureResult.Success).blocks
                val measuredToken = blocks.filterIsInstance<ReaderMeasuredBlock.InlineParagraph>().flatMap { it.items }
                    .filterIsInstance<ReaderMeasuredInlineItem.Text>().single { it.mixTokenId != null }
                check(kotlin.math.abs(measuredToken.hintFontSizePx - 10f * scale) < 0.001f)
                check(kotlin.math.abs(measuredToken.hintSpacingPx - 10f * spacingEm) < 0.001f)
                val pages = ReaderPaginator.paginateBlocks(blocks, config.copy(
                    viewportWidthPx = 272, viewportHeightPx = 1500, lineSpacingMultiplier = lineMultiplier,
                ))
                val texts = pages.flatMap { it.elements }.filterIsInstance<ReaderElement.Text>()
                val element = texts.single { it.mixTokenId != null }
                check(element.hintFontSizePx == measuredToken.hintFontSizePx)
                check(element.hintSpacingPx == measuredToken.hintSpacingPx)
                check(element.chapterPosition == 32 && element.semanticLength == 2 && element.originalText == "灰尘")
                check(pages.joinToString("") { it.text }.trimEnd('\n') == adjustableText)
                val rows = texts.map { it.bounds.top to it.bounds.bottom }.distinct().sortedBy { it.first }
                check(rows.zipWithNext().all { (previous, next) -> next.first + 0.001f >= previous.second })
                val advances = rows.zipWithNext().map { (previous, next) -> next.first - previous.first }
                check(advances.max() - advances.min() < 0.01f)
                geometry += Triple(element.hintFontSizePx, element.hintHeightPx, advances.first())
            }
            check(geometry[1].first > geometry[0].first && geometry[1].second > geometry[0].second)
            check(geometry[1].third > geometry[0].third) { "Hint size must change measured leading: $geometry" }
            check(geometry[2].second > geometry[1].second && geometry[2].third > geometry[1].third) {
                "Hint spacing must change measured leading: $geometry"
            }
            val defaultHintPlan = ReaderMixReadPlanner.plan(adjustableSource.semanticContent, 1, true, emptySet(), "general", nowMillis = 0)
            val restoredHintPlan = ReaderMixReadPlanner.plan(adjustableSource.semanticContent, 1, true, emptySet(), "general",
                nowMillis = 0, hintScale = 0.40f, hintSpacingEm = 0.02f)
            check(defaultHintPlan == restoredHintPlan)
            println("Adjustable hint geometry (font, band, advance): $geometry")
        }
    }
}
