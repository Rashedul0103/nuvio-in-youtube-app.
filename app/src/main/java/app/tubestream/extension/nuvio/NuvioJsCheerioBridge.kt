package app.tubestream.extension.nuvio

import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight Cheerio-compatible HTML DOM bridge backed by Jsoup (already bundled in TubeStream).
 *
 * All DOM nodes stay on the Kotlin side referenced by bounded integer handle IDs, so
 * JavaScript plugins can parse HTML with CSS selectors without loading heavy JS parsers
 * or holding references to JVM objects.
 */
internal class NuvioJsCheerioBridge {
    private val nextId = AtomicInteger(1)
    private val docCount = AtomicInteger(0)
    private val nodes = HashMap<Int, Element>()
    private val lock = Any()

    fun load(html: String): Int {
        if (html.length > MAX_HTML_CHARS) {
            throw IllegalArgumentException("HTML input exceeds safe limit (2 MB).")
        }
        if (docCount.incrementAndGet() > MAX_DOCS_PER_SCRAPE) {
            throw IllegalStateException("Exceeded maximum HTML documents per plugin run.")
        }
        val doc = Jsoup.parse(html)
        return register(doc)
    }

    fun select(rootId: Int, selector: String): String {
        val root = get(rootId) ?: return "[]"
        if (selector.isBlank() || selector.length > MAX_SELECTOR_LEN) return "[]"
        val matched = runCatching { root.select(selector) }.getOrNull() ?: return "[]"
        return registerAll(matched)
    }

    fun find(nodeId: Int, selector: String): String = select(nodeId, selector)

    fun children(nodeId: Int): String {
        val el = get(nodeId) ?: return "[]"
        return registerAll(el.children())
    }

    fun parent(nodeId: Int): Int {
        val p = get(nodeId)?.parent() ?: return 0
        return register(p)
    }

    fun closest(nodeId: Int, selector: String): Int {
        val el = get(nodeId) ?: return 0
        if (selector.isBlank() || selector.length > MAX_SELECTOR_LEN) return 0
        val found = runCatching { el.closest(selector) }.getOrNull() ?: return 0
        return register(found)
    }

    fun text(nodeId: Int): String = get(nodeId)?.text().orEmpty()

    fun html(nodeId: Int): String = get(nodeId)?.html().orEmpty()

    fun outerHtml(nodeId: Int): String = get(nodeId)?.outerHtml().orEmpty()

    fun attr(nodeId: Int, name: String): String? {
        val el = get(nodeId) ?: return null
        if (name.isBlank() || !el.hasAttr(name)) return null
        return el.attr(name)
    }

    fun hasClass(nodeId: Int, className: String): Boolean =
        get(nodeId)?.hasClass(className) ?: false

    fun tagName(nodeId: Int): String = get(nodeId)?.tagName().orEmpty()

    fun clear() {
        synchronized(lock) {
            nodes.clear()
        }
    }

    private fun get(id: Int): Element? {
        if (id <= 0) return null
        synchronized(lock) {
            return nodes[id]
        }
    }

    private fun register(element: Element): Int {
        synchronized(lock) {
            if (nodes.size >= MAX_HANDLES) return 0
            val id = nextId.getAndIncrement()
            nodes[id] = element
            return id
        }
    }

    private fun registerAll(elements: List<Element>): String {
        val arr = JSONArray()
        synchronized(lock) {
            for (el in elements) {
                if (nodes.size >= MAX_HANDLES) break
                val id = nextId.getAndIncrement()
                nodes[id] = el
                arr.put(id)
            }
        }
        return arr.toString()
    }

    companion object {
        private const val MAX_HTML_CHARS = 2 * 1024 * 1024
        private const val MAX_DOCS_PER_SCRAPE = 8
        private const val MAX_HANDLES = 4000
        private const val MAX_SELECTOR_LEN = 512
    }
}
