// Reader view: finds a page's article and hands back its words and pictures as plain data (never its HTML).
// Kite draws them itself, in its own fonts, with the page's scripts left behind.
(function () {
  function words(n) { return (n.innerText || n.textContent || '').replace(/\s+/g, ' ').trim(); }
  function meta(sel) { var m = document.querySelector(sel); return m && m.content ? m.content.trim() : ''; }

  // The block with the most real paragraphs (and, half as much, the block around it) is the article.
  var scores = new Map(), best = null, top = 0;
  var ps = document.querySelectorAll('p');
  for (var i = 0; i < ps.length; i++) {
    var t = words(ps[i]);
    if (t.length < 40 || ps[i].closest('nav,aside,footer,header,form')) continue;
    var s = 1 + Math.min(t.length, 600) / 100;
    var up = ps[i].parentElement;
    if (!up) continue;
    scores.set(up, (scores.get(up) || 0) + s);
    if (up.parentElement) scores.set(up.parentElement, (scores.get(up.parentElement) || 0) + s / 2);
  }
  scores.forEach(function (v, k) { if (v > top) { top = v; best = k; } });
  // No article: a page that's still mostly words (a forum, a doc, a list of answers) is read whole instead.
  var whole = document.querySelector('main, [role="main"]') || document.body;
  var loose = !best || top < 6;
  if (loose) best = whole;
  var art = !loose && best.closest('article');
  if (art && words(art).length < words(best).length * 3) best = art;
  var first = read(best, loose);
  // A page of many short parts (a studio's home, a landing page) can have one wordy box that isn't the point:
  // when that box is too short to read, the whole page is read instead.
  if (first.total < (loose ? 400 : 600) && !loose) { best = whole; loose = true; first = read(best, loose); }
  if (first.total < 400) return JSON.stringify({ ok: false });
  return JSON.stringify({
    ok: true,
    title: first.title,
    site: meta('meta[property="og:site_name"]'),
    by: meta('meta[name="author"]'),
    blocks: first.out
  });

  function read(best, loose) {
  // The article's own heading reads best; the tab's title often carries the site's name too.
  var h1 = best.querySelector('h1') || (best.parentElement && best.parentElement.querySelector('h1')) || document.querySelector('article h1, main h1');
  var title = (h1 && words(h1)) || meta('meta[property="og:title"]') || document.title || '';
  var out = [], total = 0;
  var all = best.querySelectorAll(loose ? 'h1,h2,h3,h4,p,blockquote,li,pre,img,figcaption,dd,dt,td,div,span,section' : 'h1,h2,h3,h4,p,blockquote,li,pre,img,figcaption');
  for (var j = 0; j < all.length && out.length < 900; j++) {
    var e = all[j], tag = e.tagName.toLowerCase();
    if (e.closest('nav,aside,footer,form,button,[aria-hidden="true"],[hidden]')) continue;
    if (loose) {
      if (e.closest('header,menu,script,style,noscript,select')) continue;
      if (tag !== 'img' && e.getClientRects().length === 0) continue;
      // A box counts only for the words right in it, not those of the boxes inside (they're met on their own).
      if (tag === 'div' || tag === 'span' || tag === 'section' || tag === 'td' || tag === 'dd' || tag === 'dt') {
        if (e.parentElement && e.parentElement.closest('p,blockquote,li,pre,h1,h2,h3,h4')) continue;
        var own = '';
        for (var c = e.firstChild; c; c = c.nextSibling) if (c.nodeType === 3) own += c.nodeValue;
        own = own.replace(/\s+/g, ' ').trim();
        if (own.length < (tag === 'span' ? 80 : 30)) continue;
        out.push({ t: 'p', x: own.slice(0, 20000) });
        total += own.length;
        continue;
      }
    }
    if (tag === 'img') {
      var src = e.currentSrc || e.src || '';
      var w = e.naturalWidth || e.width || 0;
      if (/^https?:/.test(src) && w >= 160) out.push({ t: 'img', src: src, alt: (e.alt || '').slice(0, 300) });
      continue;
    }
    // Words inside a paragraph, quote or list item are said once, with it.
    var outer = e.parentElement && e.parentElement.closest('p,blockquote,li,pre');
    if (outer && best.contains(outer)) continue;
    var text = tag === 'pre' ? (e.textContent || '').replace(/\s+$/, '') : words(e);
    if (!text) continue;
    var kind = tag === 'blockquote' ? 'q' : tag === 'figcaption' ? 'cap' : tag === 'li' ? 'li' : tag === 'pre' ? 'pre' : tag[0] === 'h' ? 'h' + tag[1] : 'p';
    if (kind === 'h1' && out.length < 3 && text === title.trim()) continue;
    out.push({ t: kind, x: text.slice(0, 20000) });
    total += text.length;
  }
  return { out: out, total: total, title: title };
  }
})()
