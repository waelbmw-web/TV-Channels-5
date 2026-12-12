package com.example.tvchannels

import android.app.Application
import android.content.Context
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/** مصادر جاهزة: قوائم عامة ومجانية من مشروع iptv-org (بثوث متاحة للعموم). */
data class Source(val title: String, val url: String)

private const val BASE = "https://iptv-org.github.io/iptv"

val PRESET_SOURCES = listOf(
    Source("كل دول العالم", "$BASE/index.m3u"),
    Source("قنوات عربية", "$BASE/languages/ara.m3u"),
    Source("السعودية", "$BASE/countries/sa.m3u"),
    Source("مصر", "$BASE/countries/eg.m3u"),
    Source("الإمارات", "$BASE/countries/ae.m3u"),
    Source("الأردن", "$BASE/countries/jo.m3u"),
    Source("لبنان", "$BASE/countries/lb.m3u"),
    Source("العراق", "$BASE/countries/iq.m3u"),
    Source("المغرب", "$BASE/countries/ma.m3u"),
    Source("أخبار", "$BASE/categories/news.m3u"),
    Source("رياضة", "$BASE/categories/sports.m3u"),
    Source("أطفال", "$BASE/categories/kids.m3u")
)

private const val DEFAULT_UA =
    "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

private val ARAB_COUNTRIES = setOf(
    "SA", "EG", "AE", "JO", "LB", "IQ", "SY", "PS", "KW", "QA", "BH", "OM",
    "YE", "MA", "DZ", "TN", "LY", "SD", "MR", "SO", "DJ", "KM"
)

/** عنصر في عمود الدول أو التصنيفات. */
data class Entry(
    val key: String,
    val title: String,
    val total: Int,
    val ok: Int,
    val checked: Int,
    val flag: String? = null
)

fun flagOf(code: String): String =
    if (code.length == 2 && code.all { it in 'A'..'Z' })
        String(Character.toChars(0x1F1E6 + (code[0] - 'A'))) +
            String(Character.toChars(0x1F1E6 + (code[1] - 'A')))
    else "🌐"

private val countryNames = HashMap<String, String>()

fun countryName(code: String): String = countryNames.getOrPut(code) {
    if (code.isBlank()) "غير محددة / دولية"
    else {
        val n = Locale("", code).getDisplayCountry(Locale("ar"))
        if (n.isBlank() || n == code) code else n
    }
}

class ChannelsViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("tv_prefs", Context.MODE_PRIVATE)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** عميل سريع لفحص القنوات: مهلات قصيرة. */
    private val checkClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    var channels by mutableStateOf<List<Channel>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set

    var sourceUrl by mutableStateOf(prefs.getString("source", PRESET_SOURCES.first().url)!!); private set
    var query by mutableStateOf("")
    var favorites by mutableStateOf(prefs.getStringSet("favs", emptySet())!!.toSet()); private set
    var onlyFavorites by mutableStateOf(false)
    var onlyWorking by mutableStateOf(true)
    var playing by mutableStateOf<Channel?>(null)

    var selectedCountry by mutableStateOf<String?>(null); private set
    var selectedCategory by mutableStateOf<String?>(null); private set

    /** نتيجة الفحص لكل رابط: true يعمل، false لا يعمل. غير موجود = لم يُفحص بعد. */
    val status = mutableStateMapOf<String, Boolean>()
    private var pending by mutableIntStateOf(0)
    val checking: Boolean get() = pending > 0

    private val gate = Semaphore(24)
    private val inFlight = HashSet<String>()
    private var epoch = 0

    init { load() }

    fun setSource(url: String) {
        sourceUrl = url.trim()
        prefs.edit().putString("source", sourceUrl).apply()
        load()
    }

    fun load() {
        epoch++
        status.clear()
        inFlight.clear()
        selectedCountry = null
        selectedCategory = null
        loading = true
        error = null
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    val req = Request.Builder().url(sourceUrl).build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                        M3uParser.parse(resp.body?.string().orEmpty())
                    }
                }
                channels = list
                if (list.isEmpty()) error = "لم يتم العثور على قنوات في هذه القائمة"
            } catch (e: Exception) {
                error = "تعذّر تحميل القنوات، تحقق من الاتصال بالإنترنت أو من الرابط"
            } finally {
                loading = false
            }
        }
    }

    // ---------- فحص القنوات (عند الحاجة فقط) ----------

    private fun checkChannels(list: List<Channel>) {
        val todo = list.filter { it.url !in status && it.url !in inFlight }
        if (todo.isEmpty()) return
        val myEpoch = epoch
        todo.forEach { inFlight.add(it.url) }
        pending += todo.size
        viewModelScope.launch {
            todo.forEach { ch ->
                launch {
                    gate.withPermit {
                        if (myEpoch == epoch) {
                            status[ch.url] = check(ch)
                            inFlight.remove(ch.url)
                        }
                    }
                    pending -= 1
                }
            }
        }
    }

    private suspend fun check(ch: Channel): Boolean = withContext(Dispatchers.IO) {
        try {
            val rb = Request.Builder().url(ch.url)
                .header("User-Agent", ch.userAgent ?: DEFAULT_UA)
                .header("Range", "bytes=0-2047")
            ch.referrer?.let { rb.header("Referer", it) }
            checkClient.newCall(rb.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                val head = resp.body?.byteStream()?.use { s ->
                    val buf = ByteArray(1024)
                    val n = s.read(buf)
                    if (n > 0) String(buf, 0, n, Charsets.ISO_8859_1) else ""
                }.orEmpty()
                if (head.isEmpty()) return@use false
                if (ct.contains("text/html")) return@use false
                head.contains("#EXTM3U") || head.contains("<MPD") ||
                    ct.contains("video/") || ct.contains("audio/") ||
                    ct.contains("mp2t") || ct.contains("octet-stream") ||
                    ct.contains("mpegurl")
            }
        } catch (e: Exception) {
            false
        }
    }

    fun markDead(url: String) { status[url] = false }

    /** عند البحث: افحص القنوات المطابقة (حتى 200 قناة). */
    fun checkMatching() {
        if (query.isBlank()) return
        checkChannels(tree.values.flatMap { it.values.flatten() }.take(200))
    }

    // ---------- الشجرة ----------

    private val countryNorm = HashMap<String, String>()
    private fun countryNormOf(code: String) = countryNorm.getOrPut(code) { normalize(countryName(code)) }

    /** دولة -> تصنيف -> قنوات، بعد تطبيق البحث والمفضلة (دون شرط العمل). */
    private val tree by derivedStateOf {
        val terms = normalize(query).split(' ').filter { it.isNotBlank() }
        channels
            .filter { ch ->
                (!onlyFavorites || ch.url in favorites) &&
                    terms.all { ch.norm.contains(it) || countryNormOf(ch.country).contains(it) }
            }
            .groupBy { it.country }
            .mapValues { (_, list) -> list.groupBy { it.group } }
    }

    private fun okCount(list: List<Channel>) = list.count { status[it.url] == true }
    private fun checkedCount(list: List<Channel>) = list.count { status.containsKey(it.url) }

    /** عمود الدول. */
    val countryEntries: List<Entry> by derivedStateOf {
        tree.keys
            .sortedWith(compareBy({ if (it in ARAB_COUNTRIES) 0 else 1 }, { countryName(it) }))
            .mapNotNull { code ->
                val all = tree.getValue(code).values.flatten()
                val ok = okCount(all)
                val chk = checkedCount(all)
                if (onlyWorking && chk == all.size && ok == 0) null
                else Entry(code, countryName(code), all.size, ok, chk, flagOf(code))
            }
    }

    /** عمود التصنيفات للدولة المختارة. */
    val categoryEntries: List<Entry> by derivedStateOf {
        val cats = selectedCountry?.let { tree[it] }
        if (cats == null) emptyList()
        else cats.keys.sorted().mapNotNull { cat ->
            val cl = cats.getValue(cat)
            val ok = okCount(cl)
            val chk = checkedCount(cl)
            if (onlyWorking && chk == cl.size && ok == 0) null
            else Entry(cat, cat, cl.size, ok, chk)
        }
    }

    /** عمود القنوات: قنوات التصنيف المختار، أو نتائج البحث. */
    val visibleChannels: List<Channel> by derivedStateOf {
        val c = selectedCountry
        val g = selectedCategory
        val base = when {
            c != null && g != null -> tree[c]?.get(g).orEmpty()
            query.isNotBlank() -> tree.values.flatMap { it.values.flatten() }.take(300)
            else -> emptyList()
        }
        if (onlyWorking) base.filter { status[it.url] == true } else base
    }

    /** الرجوع مستوى واحد: القنوات ثم التصنيفات ثم الدول. */
    fun backLevel() {
        if (selectedCategory != null) selectedCategory = null
        else if (selectedCountry != null) selectedCountry = null
    }

    fun selectCountry(code: String) {
        selectedCountry = code
        selectedCategory = null
    }

    fun selectCategory(cat: String) {
        selectedCategory = cat
        checkChannels(selectedCountry?.let { tree[it]?.get(cat) }.orEmpty())
    }

    // ---------- المفضلة والتنقل ----------

    fun toggleFavorite(ch: Channel) {
        favorites = if (ch.url in favorites) favorites - ch.url else favorites + ch.url
        prefs.edit().putStringSet("favs", favorites).apply()
    }

    /** الانتقال للقناة التالية/السابقة بين القنوات الظاهرة حالياً في الشجرة. */
    fun step(delta: Int) {
        val list = visibleChannels
        val cur = playing ?: return
        val i = list.indexOfFirst { it.url == cur.url }
        if (i < 0 || list.isEmpty()) return
        playing = list[(i + delta + list.size) % list.size]
    }
}
