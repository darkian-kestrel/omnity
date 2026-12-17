package com.darkian.omnity.data.articles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RssParserTest {
    private val url = "https://news.example.org/feed.xml"

    private val rss = """<?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/">
        <channel>
          <title>Example News</title>
          <description><![CDATA[A <b>small</b> &amp; useful feed.]]></description>
          <link>https://news.example.org/</link>
          <image><url>https://news.example.org/logo.png</url></image>
          <item>
            <title>First story</title>
            <link>https://news.example.org/first</link>
            <guid isPermaLink="false">first-1</guid>
            <pubDate>Mon, 02 Mar 2026 09:00:00 +0000</pubDate>
            <dc:creator>Ada</dc:creator>
            <description><![CDATA[<p>The short version &amp; more.</p>]]></description>
            <content:encoded><![CDATA[<p>The <b>full</b> story.</p><img src="/pic.png"/>]]></content:encoded>
            <enclosure url="https://news.example.org/pic.png" type="image/png"/>
            <category>World</category>
          </item>
          <item>
            <title>Second story</title>
            <link>https://news.example.org/second</link>
            <pubDate>2026-04-14T10:30:00Z</pubDate>
            <description>Another one.</description>
          </item>
        </channel></rss>"""

    @Test fun readsRssMetadataAndArticles() {
        val feed = RssParser.parse(rss, url)!!
        assertEquals("Example News", feed.title)
        assertEquals("A small & useful feed.", feed.description)
        assertEquals("https://news.example.org/logo.png", feed.imageUrl)
        assertEquals(2, feed.articles.size)
        val first = feed.articles[0]
        assertEquals("first-1", first.guid)
        assertEquals("First story", first.title)
        assertEquals("https://news.example.org/first", first.link)
        assertEquals("Ada", first.author)
        assertTrue(first.publishedMs > 0)
        assertEquals("The short version & more.", first.description)
        assertTrue(first.contentHtml!!.contains("<b>full</b>"))
        assertEquals("https://news.example.org/pic.png", first.imageUrl)
        assertEquals(listOf("World"), first.categories)
    }

    @Test fun readsAtomEntries() {
        val atom = """<?xml version="1.0"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom Journal</title>
              <subtitle>An atom feed</subtitle>
              <link rel="alternate" href="https://atom.example.org/"/>
              <entry>
                <title>An entry</title>
                <id>urn:entry:7</id>
                <link rel="alternate" href="https://atom.example.org/7"/>
                <published>2026-05-01T08:00:00Z</published>
                <author><name>Grace</name></author>
                <summary type="html">Short &amp; sweet</summary>
                <content type="html">&lt;p&gt;Full text here.&lt;/p&gt;</content>
              </entry>
            </feed>"""
        val feed = RssParser.parse(atom, "https://atom.example.org/feed")!!
        assertEquals("Atom Journal", feed.title)
        assertEquals("An atom feed", feed.description)
        assertEquals(1, feed.articles.size)
        val article = feed.articles[0]
        assertEquals("urn:entry:7", article.guid)
        assertEquals("https://atom.example.org/7", article.link)
        assertEquals("Grace", article.author)
        assertEquals("Short & sweet", article.description)
        assertTrue(article.publishedMs > 0)
    }

    @Test fun readsJsonFeed() {
        val json = """{"version":"https://jsonfeed.org/version/1","title":"JSON Daily",
            "description":"A <b>JSON</b> feed","icon":"https://json.example.org/i.png",
            "items":[{"id":"j1","url":"https://json.example.org/1","title":"Hello",
            "summary":"Teaser","content_html":"<p>Hello <i>world</i></p>",
            "date_published":"2026-06-02T12:00:00Z","author":{"name":"Lin"},"tags":["a"]}]}"""
        val feed = RssParser.parseJsonFeed(json, "https://json.example.org/feed.json")!!
        assertEquals("JSON Daily", feed.title)
        assertEquals("A JSON feed", feed.description)
        assertEquals("j1", feed.articles[0].guid)
        assertEquals("Lin", feed.articles[0].author)
        assertTrue(feed.articles[0].contentHtml!!.contains("<i>world</i>"))
        assertEquals(listOf("a"), feed.articles[0].categories)
    }

    @Test fun rejectsOrdinaryHtmlAndHandlesMissingMetadata() {
        assertNull(RssParser.parse("<!doctype html><html><body>Hello</body></html>", url))
        val feed = RssParser.parse(
            """<rss version="2.0"><channel><title>Bare</title><item><description>Only a body.</description></item></channel></rss>""",
            url,
        )!!
        assertEquals(1, feed.articles.size)
        assertEquals("Untitled", feed.articles[0].title)
        assertEquals(0L, feed.articles[0].publishedMs)
        assertNotNull(feed.articles[0].guid)
    }

    @Test fun mediaContentSuppliesTheImageWithoutSwallowingTheBody() {
        val feed = RssParser.parse(
            """<rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/" xmlns:content="http://purl.org/rss/1.0/modules/content/">
            <channel><title>Example</title>
              <item>
                <title>Story</title>
                <link>https://news.example.org/story</link>
                <media:content url="//cdn.example.org/hero.jpg" medium="image" type="image/jpeg"/>
                <content:encoded><![CDATA[<p>The body.</p>]]></content:encoded>
              </item>
            </channel></rss>""",
            url,
        )!!
        val article = feed.articles.single()
        assertEquals("https://cdn.example.org/hero.jpg", article.imageUrl)
        assertTrue(article.contentHtml!!.contains("The body."))
    }

    @Test fun findImageSkipsTrackersAndUsesLazySources() {
        assertEquals(
            "https://news.example.org/lazy.jpg",
            RssParser.findImage(
                """<img width="1" height="1" src="/pixel.gif"/><img data-src="/lazy.jpg"/>""",
                "https://news.example.org/story",
            ),
        )
        assertEquals(
            "https://news.example.org/wide.jpg",
            RssParser.findImage(
                """<img srcset="/wide.jpg 800w, /small.jpg 400w"/>""",
                "https://news.example.org/story",
            ),
        )
    }

    @Test fun parsesCommonDates() {
        assertTrue(RssParser.dateOf("Mon, 02 Mar 2026 09:00:00 +0000")!! > 0)
        assertTrue(RssParser.dateOf("2026-04-14T10:30:00Z")!! > 0)
        assertNull(RssParser.dateOf("not a date"))
        assertTrue(RssParser.plain("<p>A &amp; <b>B</b></p>") == "A & B")
    }
}
