package com.theprobyte.browser

/**
 * Made-up pages for screenshots (only while [on]): favorites, history and three pages drawn from words here,
 * on made-up sites under `.example`, so nothing is fetched and nothing real is shown.
 */
object DemoPages {
    @Volatile var on = false

    private const val DAY = 86_400_000L

    fun favorites(): List<Favorite> {
        val now = System.currentTimeMillis()
        return listOf(
            "https://kettleandcrumb.example/" to "Kettle & Crumb",
            "https://trailbook.example/" to "Trailbook",
            "https://dailyhum.example/" to "Daily Hum",
            "https://mapleradio.example/" to "Maple Radio",
            "https://tidepool.example/" to "Tidepool",
            "https://inkwell.example/" to "Inkwell",
            "https://quietbank.example/" to "Quiet Bank",
        ).mapIndexed { i, (u, t) -> Favorite(u, t, null, now - i * DAY) }
    }

    fun history(): List<Visit> {
        val now = System.currentTimeMillis()
        val m = 60_000L
        return listOf(
            Visit("https://kettleandcrumb.example/sourdough", "Slow sourdough, start to finish · Kettle & Crumb", now - 4 * m, 6),
            Visit("https://trailbook.example/ridge-loop", "Cedar Ridge loop · Trailbook", now - 38 * m, 3),
            Visit("https://dailyhum.example/", "Daily Hum", now - 2 * 60 * m, 14),
            Visit("https://tidepool.example/tides", "Tides this week · Tidepool", now - 5 * 60 * m, 2),
            Visit("https://inkwell.example/notebooks", "Notebooks that lie flat · Inkwell", now - DAY - 40 * m, 1),
            Visit("https://mapleradio.example/live", "Maple Radio, live", now - DAY - 3 * 60 * m, 9),
            Visit("https://quietbank.example/", "Quiet Bank", now - 3 * DAY, 4),
            Visit("https://trailbook.example/", "Trailbook", now - 3 * DAY - 2 * 60 * m, 5),
        )
    }

    /** A made-up page for [url], or null when it isn't one (or screenshots aren't on). */
    fun html(url: String): String? {
        if (!on) return null
        val host = Address.host(url)
        return when {
            host.startsWith("lumen") -> studio()
            host.startsWith("kettleandcrumb") -> page("#f4ead8", "#3b2a1a", "#b4532a", "Kettle &amp; Crumb", "Slow sourdough, start to finish",
                "A loaf that takes two days and asks for ten minutes of you.",
                listOf(
                    "The starter" to "Feed it the night before: 50 g flour, 50 g water, a spoon of what you kept. By morning it should be domed and smell of yoghurt.",
                    "The dough" to "500 g bread flour, 350 g water, 100 g starter, 10 g salt. Mix, rest an hour, then fold it over itself every 30 minutes, 4 times.",
                    "The long rest" to "Shape it, flour a tea towel, and leave it in the fridge overnight. Cold makes the crust blister and the inside open.",
                    "Baking" to "A lidded pot at 250 °C for 20 minutes, lid off for 25 more at 230 °C. Let it cool an hour before cutting; it's still baking inside.",
                ))
            host.startsWith("trailbook") -> page("#e3efe6", "#18301f", "#2f7a4f", "Trailbook", "Cedar Ridge loop",
                "11.4 km · 520 m up · about 4 hours · open all year",
                listOf(
                    "Getting there" to "Park at the north lot, past the old mill. It fills by 9 on weekends; the lower lot adds 10 minutes.",
                    "The climb" to "Steady switchbacks through cedar for the first 3 km. Water at the second bridge, then the trail opens onto the ridge.",
                    "On top" to "The lookout faces west over the valley. Late afternoon light is the reason to go; bring a layer, it's windy.",
                    "Coming down" to "Take the right fork at the cairn for the creek trail: longer, gentler, and shaded the whole way.",
                ))
            else -> page("#1d2230", "#e8e6df", "#e0a83a", "Daily Hum", "Small news, kindly told",
                "Monday · what changed while you slept",
                listOf(
                    "The library stays open late" to "From next month the central library keeps its doors open until 10 on weeknights, with the reading room heated through the winter.",
                    "A new ferry timetable" to "Boats now leave every 20 minutes at rush hour, and the last crossing moves from 11 to midnight on Fridays.",
                    "The market moves indoors" to "Saturday's market spends the cold months in the old tram shed. Same stalls, same hours, fewer frozen fingers.",
                    "Clear skies tonight" to "A good night for the meteor shower after 2 AM, away from street lights. Look north-east and give your eyes 20 minutes.",
                ))
        }
    }

    /**
     * A made-up picture studio with its prompt bar pinned to the foot, kept clear of a phone's home bar the way such sites
     * do (`viewport-fit=cover` and `env(safe-area-inset-bottom)`): it should sit above Kite's line.
     * Its header is close to the top, as an app-like site's is: the fade under the status bar must leave it readable.
     */
    private fun studio(): String {
        val tiles = listOf("#7a4b8c,#e0a83a", "#2f5d7a,#9ad0c2", "#b4532a,#f4ead8", "#18301f,#5fae7c", "#3b2a1a,#c98b5a", "#1d2230,#7d86c9")
            .joinToString("") { val (a, b) = it.split(","); "<div style=\"background:linear-gradient(160deg,$a,$b)\"></div>" }
        return """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="theme-color" content="#0f1117"><title>Explore · Lumen</title><style>
body{margin:0;background:#0f1117;color:#e8e6df;font:16px/1.4 sans-serif}
header{padding:8px 14px 10px 18px;font-weight:600;display:flex;align-items:center;justify-content:space-between}
header b{background:#5fae7c;color:#0f1117;border-radius:12px;padding:9px 14px}
.grid{display:grid;grid-template-columns:1fr 1fr;gap:6px;padding:0 14px 140px}
.grid div{height:260px;border-radius:10px}
.bar{position:fixed;left:12px;right:12px;bottom:calc(10px + env(safe-area-inset-bottom));height:56px;border-radius:16px;
background:#1b1e27;border:1px solid #2c303c;display:flex;align-items:center;padding:0 18px;color:#8a8f9c}
</style></head><body><header>Images · Top day<b>Save</b></header><div class="grid">$tiles</div><div class="bar">Imagine…</div>
<script>
// As the picture makers do: a picture made in the page, offered as a download, and let go of in the same moment,
// through a way of letting go kept from before Kite's line came (as Gemini's does), so nothing can slow it down.
var kiteLetGo=URL.revokeObjectURL.bind(URL);
function kiteDemoSave(){var c=document.createElement('canvas');c.width=640;c.height=640;var g=c.getContext('2d');
var l=g.createLinearGradient(0,0,640,640);l.addColorStop(0,'#7a4b8c');l.addColorStop(1,'#e0a83a');g.fillStyle=l;g.fillRect(0,0,640,640);
c.toBlob(function(b){var u=URL.createObjectURL(b);var a=document.createElement('a');a.href=u;a.download='Lumen sunrise.png';
document.body.appendChild(a);a.click();a.remove();kiteLetGo(u)},'image/png')}
</script></body></html>"""
    }

    private fun page(bg: String, ink: String, accent: String, site: String, title: String, lead: String, parts: List<Pair<String, String>>): String {
        val body = parts.joinToString("") { (h, p) -> "<h2>$h</h2><p>$p</p>" }
        return """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="theme-color" content="$bg"><title>$title · $site</title><style>
body{margin:0;background:$bg;color:$ink;font:17px/1.55 Georgia,serif}
header{padding:22px 22px 8px;font:600 14px/1 sans-serif;letter-spacing:.08em;text-transform:uppercase;color:$accent}
main{padding:0 22px 120px}
h1{font-size:34px;line-height:1.15;margin:10px 0 8px}
.lead{opacity:.75;font-style:italic;margin:0 0 18px}
.pic{height:190px;border-radius:18px;background:linear-gradient(135deg,$accent,$bg);margin:0 0 20px}
h2{font:600 19px/1.3 sans-serif;margin:26px 0 6px}
p{margin:0 0 10px}
</style></head><body><header>$site</header><main><h1>$title</h1><p class="lead">$lead</p><div class="pic"></div>$body</main></body></html>"""
    }
}
