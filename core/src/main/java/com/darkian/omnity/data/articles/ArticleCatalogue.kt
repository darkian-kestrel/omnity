package com.darkian.omnity.data.articles

/** One starter source in the discovery catalogue: where it is, and what it is about. */
data class CatalogueFeed(
    /** Stable identifier, kept apart from the feed address so entries can be retitled. */
    val id: String,
    val name: String,
    val feedUrl: String,
    val category: String,
    val description: String,
    val websiteUrl: String? = null,
    val iconUrl: String? = null,
)

/**
 * The curated sources bundled with Omnity, offered beside typing an address in by hand.
 * Kept apart from the reader's own subscriptions ([ArticleStore.feeds]): this list is
 * only ever read, and subscribing to an entry goes through the one subscription path.
 * New entries are added here alone; the discovery list and its categories follow.
 */
object ArticleCatalogue {
    val feeds: List<CatalogueFeed> = listOf(
        CatalogueFeed("hacker-news", "Hacker News", "https://news.ycombinator.com/rss", "Programming", "Tech and startup discussion from the front page.", websiteUrl = "https://news.ycombinator.com"),
        CatalogueFeed("github-blog", "GitHub Blog", "https://blog.github.com/feed/", "Programming", "GitHub's announcements, product news and engineering posts.", websiteUrl = "https://github.blog"),
        CatalogueFeed("julia-evans", "Julia Evans", "https://jvns.ca/atom.xml", "Programming", "Zines and posts that explain how computers really work.", websiteUrl = "https://jvns.ca"),
        CatalogueFeed("pragmatic-engineer", "The Pragmatic Engineer", "https://blog.pragmaticengineer.com/rss/", "Engineering", "Big-tech engineering, and the teams behind the products.", websiteUrl = "https://blog.pragmaticengineer.com"),
        CatalogueFeed("ars-technica", "Ars Technica", "https://feeds.arstechnica.com/arstechnica/index", "Technology", "Technology news and in-depth reporting.", websiteUrl = "https://arstechnica.com"),
        CatalogueFeed("google-deepmind", "Google DeepMind", "https://deepmind.google/blog/rss.xml", "AI", "Research and product news from Google DeepMind.", websiteUrl = "https://deepmind.google"),
        CatalogueFeed("bleepingcomputer", "BleepingComputer", "https://www.bleepingcomputer.com/feed/", "Cybersecurity", "Security news: breaches, malware and vulnerability alerts.", websiteUrl = "https://www.bleepingcomputer.com"),
        CatalogueFeed("techcrunch-startups", "TechCrunch Startups", "https://techcrunch.com/category/startups/feed/", "Startups", "Startup launches, funding rounds and venture news.", websiteUrl = "https://techcrunch.com"),
        CatalogueFeed("stratechery", "Stratechery", "https://stratechery.com/feed/", "Business", "Technology business strategy and analysis.", websiteUrl = "https://stratechery.com"),
        CatalogueFeed("the-economist", "The Economist", "https://www.economist.com/finance-and-economics/rss.xml", "Economics", "Finance and economics coverage from The Economist.", websiteUrl = "https://www.economist.com"),
        CatalogueFeed("our-world-in-data", "Our World in Data", "https://ourworldindata.org/atom.xml", "Data", "Research and charts on the world's biggest problems.", websiteUrl = "https://ourworldindata.org"),
        CatalogueFeed("bbc-africa", "BBC Africa", "https://feeds.bbci.co.uk/news/world/africa/rss.xml", "African news", "African news from the BBC.", websiteUrl = "https://www.bbc.com/news/world/africa"),
        CatalogueFeed("african-business", "African Business", "https://african.business/feed", "African business", "Business and markets across Africa.", websiteUrl = "https://african.business"),
        CatalogueFeed("quanta-magazine", "Quanta Magazine", "https://www.quantamagazine.org/feed/", "Science", "Science and mathematics, explained.", websiteUrl = "https://www.quantamagazine.org"),
        CatalogueFeed("farnam-street", "Farnam Street", "https://fs.blog/feed/", "Critical thinking", "Mental models and ideas for better decisions.", websiteUrl = "https://fs.blog"),
    )

    /** The catalogue's categories, in the order its entries first use them. */
    val categories: List<String> = feeds.map { it.category }.distinct()
}
