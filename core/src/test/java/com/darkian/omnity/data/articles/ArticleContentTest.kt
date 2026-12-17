package com.darkian.omnity.data.articles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ArticleContentTest {
    @Test fun htmlBecomesComposableBlocks() {
        val html = """<h2>Heading</h2>
            <p>Some <b>bold</b> and <a href="/next">a link</a>.</p>
            <blockquote>Quoted.</blockquote>
            <img src="/pic.png" alt="A picture"/>
            <ul><li>One</li><li>Two</li></ul>"""
        val blocks = ArticleContent.linearize(html, "https://example.org/story")
        assertTrue(blocks.isNotEmpty())
        assertEquals(ArticleBlock.Heading::class, blocks[0]::class)
        val paragraph = blocks.filterIsInstance<ArticleBlock.Paragraph>().first()
        assertTrue(paragraph.runs.any { it.text.contains("bold") && it.bold })
        assertTrue(paragraph.runs.any { it.link == "https://example.org/next" })
        assertTrue(blocks.any { it is ArticleBlock.Image && it.url == "https://example.org/pic.png" })
        assertTrue(blocks.any { it is ArticleBlock.Items && it.entries.size == 2 })
        assertTrue(blocks.any { it is ArticleBlock.Quote })
    }

    @Test fun mailAndPhoneLinksSurviveAsLinks() {
        val blocks = ArticleContent.linearize(
            """<p>Write to <a href="mailto:desk@example.org">the desk</a> or call <a href="tel:+441234">us</a>.</p>""",
            "https://example.org/story",
        )
        val paragraph = blocks.filterIsInstance<ArticleBlock.Paragraph>().first()
        assertTrue(paragraph.runs.any { it.link == "mailto:desk@example.org" })
        assertTrue(paragraph.runs.any { it.link == "tel:+441234" })
    }

    @Test fun extractionPrefersTheLargestArticleContainer() {
        val doc = org.jsoup.Jsoup.parse(
            """<html><body><nav>Navigation</nav><div class="share">Share</div>
                <article><p>${"Article body. ".repeat(40)}</p></article>
                <footer>Footer</footer></body></html>""",
            "https://example.org/story",
        )
        val html = ArticleContent.extract(doc)
        assertTrue(html.contains("Article body"))
        assertTrue(!html.contains("Navigation"))
        assertTrue(!html.contains("Footer"))
    }
}
