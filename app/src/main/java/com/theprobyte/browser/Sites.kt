package com.theprobyte.browser

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import org.json.JSONArray
import org.json.JSONObject

/**
 * What Kite remembers about one site, as you set it (menu › This site): its text size, the desktop site,
 * other sites' cookies on it, what it may use without asking again, and things you hid on it. Kept on the
 * phone only, by site ("bbc.co.uk" for every page of the BBC).
 */
class Site(
    var zoom: Int = 0,
    var desktop: Boolean = false,
    /** Other sites' cookies here: null follows Settings › Privacy. */
    var cookies: Boolean? = null,
    /** What it may use without the pill asking: "camera", "microphone", "location". */
    val allowed: MutableSet<String> = sortedSetOf(),
    /** Things you hid on it, as CSS selectors. */
    val hidden: MutableList<String> = ArrayList(),
    /** With Desktop site, the width it's laid out at (0: the usual, [Web.USUAL]). */
    var width: Int = 0,
    /** Its page ends just above the line, for a bar of its own at the foot that doesn't move up by itself. */
    var room: Boolean = false,
    /** What you wrote with Write it here, newest first ([ComposerSheet.MAX] at most). */
    val prompts: MutableList<String> = ArrayList(),
) {
    val plain get() = zoom == 0 && !desktop && cookies == null && allowed.isEmpty() && hidden.isEmpty() && width == 0 && prompts.isEmpty() && !room

    fun json(): JSONObject = JSONObject().apply {
        if (zoom != 0) put("zoom", zoom)
        if (desktop) put("desktop", true)
        cookies?.let { put("cookies", it) }
        if (allowed.isNotEmpty()) put("allowed", JSONArray(allowed.toList()))
        if (hidden.isNotEmpty()) put("hidden", JSONArray(hidden))
        if (width != 0) put("width", width)
        if (room) put("room", true)
        if (prompts.isNotEmpty()) put("prompts", JSONArray(prompts))
    }

    companion object {
        fun from(o: JSONObject): Site {
            val s = Site(o.optInt("zoom", 0), o.optBoolean("desktop", false), if (o.has("cookies")) o.optBoolean("cookies") else null)
            s.width = o.optInt("width", 0).takeIf { it in Web.WIDTHS } ?: 0
            s.room = o.optBoolean("room", false)
            o.optJSONArray("prompts")?.let { a -> for (i in 0 until minOf(a.length(), ComposerSheet.MAX)) a.optString(i).takeIf { it.isNotBlank() }?.let { s.prompts.add(it) } }
            o.optJSONArray("allowed")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it in ASKS }?.let { s.allowed.add(it) } }
            o.optJSONArray("hidden")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { Sites.safeSelector(it) }?.let { s.hidden.add(it) } }
            return s
        }
        val ASKS = setOf("camera", "microphone", "location")
    }
}

object Sites {
    private var cache: HashMap<String, Site>? = null
    /** Screenshots: what's kept stays in memory only. */
    var demo = false
    private var sp: android.content.SharedPreferences? = null

    private fun all(ctx: Context): HashMap<String, Site> {
        cache?.let { return it }
        val p = ctx.applicationContext.getSharedPreferences("kite_sites", Context.MODE_PRIVATE)
        sp = p
        val m = HashMap<String, Site>()
        for ((k, v) in p.all) try { m[k] = Site.from(JSONObject(v as String)) } catch (e: Exception) { }
        cache = m
        return m
    }

    /** The site a page's host belongs to. */
    fun key(host: String) = Address.site(host)

    /** What's remembered for [host]'s site (a fresh, unsaved one when nothing is). */
    fun of(ctx: Context, host: String): Site = all(ctx)[key(host)] ?: Site()

    /** Keeps [s] for [host]'s site (or forgets it, when nothing about it differs from Kite's own way). */
    fun keep(ctx: Context, host: String, s: Site) {
        val k = key(host)
        if (k.isEmpty()) return
        val m = all(ctx)
        if (demo) { if (s.plain) m.remove(k) else m[k] = s; return }
        val e = sp!!.edit()
        if (s.plain) { m.remove(k); e.remove(k) } else { m[k] = s; e.putString(k, s.json().toString()) }
        e.apply()
    }

    fun forget(ctx: Context, host: String) = keep(ctx, host, Site())

    /**
     * A selector Kite will put in a page's style: no braces, quotes or comments, so it can't become anything
     * but the one rule it's written into.
     */
    fun safeSelector(s: String): Boolean =
        s.isNotBlank() && s.length <= 400 && s.none { it == '{' || it == '}' || it == '<' || it == '\\' || it == '"' || it == '\'' || it == ';' || it == '@' } && !s.contains("/*")
}

/**
 * Forgetting a site: its cookies (signing you out), what it kept in the phone's storage, and its history.
 * Android's WebView can't list a site's cookies by path, so those set for its whole site ("/") go; that's
 * where sign-ins live.
 */
object Forget {
    fun site(ctx: Context, host: String, done: () -> Unit = {}) {
        val site = Address.site(host)
        if (site.isEmpty()) { done(); return }
        cookies(setOf(host, site, "www.$site"), site)
        Store.forgetSite(ctx, setOf(site))
        storage(setOf(site), done)
    }

    /** Cookies of [hosts] (all on [site]) expire now. */
    fun cookies(hosts: Set<String>, site: String) {
        val cm = CookieManager.getInstance()
        for (h in hosts) for (scheme in listOf("https", "http")) {
            val url = "$scheme://$h/"
            val names = cm.getCookie(url)?.split(';')?.map { it.substringBefore('=').trim() }?.filter { it.isNotEmpty() } ?: continue
            val secure = if (scheme == "https") "; Secure" else ""
            for (n in names.toSet()) {
                cm.setCookie(url, "$n=; Max-Age=0; Path=/$secure")
                cm.setCookie(url, "$n=; Max-Age=0; Path=/; Domain=.$site$secure")
                cm.setCookie(url, "$n=; Max-Age=0; Path=/; Domain=$h$secure")
            }
        }
        cm.flush()
    }

    /** What [sites] kept in the phone's storage (local storage, databases) goes. */
    fun storage(sites: Set<String>, done: () -> Unit) {
        val ws = WebStorage.getInstance()
        val main = Handler(Looper.getMainLooper())
        try {
            ws.getOrigins { m ->
                for (o in m?.keys.orEmpty()) {
                    val origin = o as? String ?: continue
                    val h = try { Uri.parse(origin).host } catch (e: Exception) { null } ?: continue
                    if (Address.site(h) in sites) ws.deleteOrigin(origin)
                }
                main.post(done)
            }
        } catch (e: Exception) { main.post(done) }
    }
}

/**
 * Private tabs. They're kept out of history and tabs.json, and read nothing from the cache. Android's WebView
 * keeps one set of cookies for every tab, so a private tab can't have its own; instead, once the last private
 * tab closes (or the next time Kite starts, if it was closed first), every site only private tabs went to is
 * forgotten: its cookies, its storage. The sites are written down meanwhile only so they can be forgotten.
 */
object Private {
    fun went(ctx: Context, url: String) {
        val site = Address.site(Address.host(url))
        if (site.isEmpty()) return
        val p = KiteApp.prefs(ctx)
        val had = p.privateSites
        if (site !in had) p.privateSites = had + site
    }

    /** No private tab is left: the sites only they went to are forgotten (not ones in history or other tabs). */
    fun forgetAll(ctx: Context, done: (Int) -> Unit = {}) {
        val p = KiteApp.prefs(ctx)
        val went = p.privateSites
        if (went.isEmpty()) { done(0); return }
        val open = Tabs.all.filter { !it.isPrivate }.map { Address.site(Address.host(it.url)) }.toSet()
        Store.sitesKnown(ctx, went) { known ->
            val gone = went - known - open
            p.privateSites = emptySet()
            for (s in gone) Forget.cookies(setOf(s, "www.$s"), s)
            if (gone.isEmpty()) done(0) else Forget.storage(gone) { done(gone.size) }
        }
    }
}

/**
 * Kite's own small script for a page once it has loaded: answers cookie banners (Reject, or only what's
 * needed, as the page offers), hides the empty boxes ads leave behind, and hides what you chose to hide on
 * that site. It only clicks a banner's own reject button and only hides; it never reads the page.
 */
object PageTidy {
    /** Buttons that say no to everything but what's needed, in the common consent tools. */
    private val REJECT = listOf(
        "#onetrust-reject-all-handler", ".ot-pc-refuse-all-handler", "#CybotCookiebotDialogBodyButtonDecline",
        "#didomi-notice-disagree-button", ".cky-btn-reject", ".cmplz-btn.cmplz-deny", ".cc-btn.cc-deny",
        ".osano-cm-denyAll", ".iubenda-cs-reject-btn", "button.fc-cta-do-not-consent", "#truste-consent-required",
        "[data-testid=uc-deny-all-button]", "#axeptio_btn_dismiss", ".js-reject-cookies", "[data-cookiebanner=reject_button]",
    )

    /** What ads leave behind once their requests are kept away. */
    private const val ADS = "ins.adsbygoogle,div[id^=div-gpt-ad],[id^=google_ads_iframe],amp-ad,amp-embed[type=taboola],.trc_rbox_container"

    /** The words a reject button says, when a banner isn't one of the known ones. */
    private const val SAYS_NO = "^(reject|reject all|reject all cookies|decline|decline all|deny|deny all|refuse|refuse all|" +
        "only necessary|only essential|necessary only|essential only|use necessary cookies only|only use necessary cookies|" +
        "use essential cookies only|reject non-essential|reject optional cookies|continue without accepting|necessary cookies only)$"

    fun script(banners: Boolean, ads: Boolean, hidden: List<String>): String? {
        val hide = (if (ads) listOf(ADS) else emptyList()) + hidden.filter { Sites.safeSelector(it) }
        if (!banners && hide.isEmpty()) return null
        val css = hide.joinToString("") { "$it{display:none!important}" }
        val b = StringBuilder("(function(){")
        if (css.isNotEmpty()) {
            b.append("var s=document.getElementById('__kite_tidy');if(!s){s=document.createElement('style');s.id='__kite_tidy';(document.head||document.documentElement).appendChild(s);}")
            b.append("s.textContent=").append(JSONObject.quote(css)).append(";")
        }
        if (banners) {
            b.append("var known=").append(JSONArray(REJECT)).append(";var no=new RegExp(").append(JSONObject.quote(SAYS_NO)).append(",'i');")
            b.append("""
function shadow(){var r=document.querySelector('#usercentrics-root');return r&&r.shadowRoot?r.shadowRoot.querySelector('[data-testid=uc-deny-all-button]'):null;}
function seen(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0;}
function answer(){
 for(var i=0;i<known.length;i++){var e=document.querySelector(known[i]);if(e&&seen(e)){e.click();return true;}}
 var u=shadow();if(u){u.click();return true;}
 var boxes=document.querySelectorAll('[id*=cookie i],[class*=cookie i],[id*=consent i],[class*=consent i],[id*=gdpr i],[class*=gdpr i],[aria-label*=cookie i]');
 for(var j=0;j<boxes.length&&j<40;j++){var bs=boxes[j].querySelectorAll('button,a[role=button],[role=button],input[type=button]');
  for(var k=0;k<bs.length;k++){var t=(bs[k].innerText||bs[k].value||'').replace(/\s+/g,' ').trim();if(t.length<45&&no.test(t)&&seen(bs[k])){bs[k].click();return true;}}}
 return false;
}
if(!window.__kiteAnswered){
 if(answer())window.__kiteAnswered=1;
 else{var n=0,o=new MutationObserver(function(){if(++n>400||window.__kiteAnswered){o.disconnect();return;}if(answer()){window.__kiteAnswered=1;o.disconnect();}});
  o.observe(document.documentElement,{childList:true,subtree:true});setTimeout(function(){o.disconnect();},15000);}
}
""".trimIndent())
        }
        b.append("})()")
        return b.toString()
    }

    /** Picking something to hide: a tap lights it (and doesn't follow links); Bigger takes the block around it. */
    const val PICK = """(function(){
if(window.__kitePick)return;
var cur=null,box=document.createElement('div');
box.style.cssText='position:fixed;pointer-events:none;z-index:2147483647;border:2px solid #E8B53A;background:rgba(232,181,58,.2);border-radius:6px;display:none';
document.documentElement.appendChild(box);
function show(){if(!cur){box.style.display='none';return;}var r=cur.getBoundingClientRect();box.style.display='block';box.style.left=r.left+'px';box.style.top=r.top+'px';box.style.width=r.width+'px';box.style.height=r.height+'px';}
function grab(e){e.preventDefault();e.stopPropagation();cur=document.elementFromPoint(e.clientX,e.clientY);if(cur===document.body||cur===document.documentElement)cur=null;show();}
document.addEventListener('click',grab,true);window.addEventListener('scroll',show,true);
function ok(c){return /^[A-Za-z][A-Za-z0-9_-]*$/.test(c)&&c.length<40&&!/[0-9]{3}/.test(c);}
function path(el){var parts=[];while(el&&el.nodeType==1&&el!==document.body&&el!==document.documentElement&&parts.length<6){
 if(el.id&&ok(el.id)){parts.unshift('#'+el.id);break;}
 var s=el.tagName.toLowerCase(),cl=[].filter.call(el.classList,ok).slice(0,2);
 if(cl.length)s+='.'+cl.join('.');else{var i=1,p=el;while((p=p.previousElementSibling))if(p.tagName===el.tagName)i++;s+=':nth-of-type('+i+')';}
 parts.unshift(s);el=el.parentElement;}return parts.join(' > ');}
window.__kitePick={
 up:function(){if(cur&&cur.parentElement&&cur.parentElement!==document.body&&cur.parentElement!==document.documentElement){cur=cur.parentElement;show();return true;}return false;},
 take:function(){if(!cur)return '';var s=path(cur);cur.style.setProperty('display','none','important');cur=null;show();return s;},
 end:function(){document.removeEventListener('click',grab,true);window.removeEventListener('scroll',show,true);box.remove();delete window.__kitePick;}
};})()"""

    /** Shows again what [selectors] hid (the undo, and This site › Show them again). */
    fun unhide(selectors: List<String>): String {
        val ok = selectors.filter { Sites.safeSelector(it) }
        return "(function(){var s=" + JSONArray(ok) + ";s.forEach(function(q){try{document.querySelectorAll(q).forEach(function(e){e.style.removeProperty('display');});}catch(x){}});})()"
    }
}

/** What a page asks for, in words ("your camera"), as Android's permissions and as what This site remembers it may use. */
object Asking {
    fun perms(what: String) = when (what) {
        "where you are" -> listOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        "your camera" -> listOf(android.Manifest.permission.CAMERA)
        "your microphone" -> listOf(android.Manifest.permission.RECORD_AUDIO)
        else -> listOf(android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO)
    }
    fun keys(what: String) = when (what) {
        "where you are" -> setOf("location")
        "your camera" -> setOf("camera")
        "your microphone" -> setOf("microphone")
        else -> setOf("camera", "microphone")
    }
}
