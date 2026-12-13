(function () {
  if (window.__ppInstalled) return;
  window.__ppInstalled = true;

  function txt(el) { return (el.textContent || '').replace(/\s+/g, ' ').trim(); }
  function cls(el) {
    if (!el.className || typeof el.className !== 'string') return '';
    return el.className.trim().split(/\s+/)
      .filter(function (c) { return c && c.indexOf('ng-') !== 0 && c.length < 30; })
      .slice(0, 2).join('.');
  }
  function sig(el) {
    var c = cls(el);
    return el.tagName.toLowerCase() + (c ? '.' + c : '');
  }

  function pathOf(el) {
    if (el.id) {
      var q = '#' + el.id;
      try { if (document.querySelectorAll(q).length === 1) return q; } catch (e) {}
    }
    var base = sig(el);
    try { if (document.querySelectorAll(base).length >= 2) return base; } catch (e) {}

    var parts = [], cur = el, i = 0;
    while (cur && cur.nodeType === 1 && i++ < 6) {
      parts.unshift(sig(cur));
      var cand = parts.join(' > ');
      try {
        var n = document.querySelectorAll(cand).length;
        if (n >= 1 && n <= 80) return cand;
      } catch (e) {}
      cur = cur.parentElement;
    }
    return parts.join(' > ');
  }

  function fieldsOf(box) {
    var out = [];
    var anchors = box.querySelectorAll('a'), a = null, i;
    for (i = 0; i < anchors.length; i++) {
      var t = txt(anchors[i]);
      if (t.length > 0 && t.length < 120) { a = anchors[i]; break; }
    }
    if (!a && anchors.length) a = anchors[0];

    var titleText = a ? txt(a) : '';
    if (a) {
      var p = a.parentElement, aSel = 'a';
      if (p && p !== box && titleText) {
        var ps = sig(p);
        if (ps) aSel = ps + ' > a';
      }
      if (titleText) out.push({ name: '标题', sel: aSel, attr: '' });
      if (a.getAttribute('href')) out.push({ name: '链接', sel: aSel, attr: 'href' });
    }

    var seen = {}, all = box.querySelectorAll('*');
    for (i = 0; i < all.length && out.length < 4; i++) {
      var el = all[i];
      if (el.children.length > 2) continue;
      var text = txt(el);
      if (text.length < 1 || text.length > 80) continue;
      if (titleText && text === titleText) continue;
      var s = sig(el);
      if (seen[s] || s === 'a' || s === 'img' || s === 'script') continue;
      seen[s] = 1;
      var name = cls(el) ? cls(el).split('.')[0] : el.tagName.toLowerCase();
      out.push({ name: name.slice(0, 8), sel: s.indexOf('.') > 0 ? s : el.tagName.toLowerCase(), attr: '' });
    }
    return out.slice(0, 4);
  }

  function flash(el) {
    try {
      var old = el.style.outline;
      el.style.outline = '3px solid #6750A4';
      setTimeout(function () { el.style.outline = old; }, 450);
    } catch (e) {}
  }

  document.addEventListener('click', function (e) {
    var el = e.target;
    if (!el || el.nodeType !== 1) return;
    e.preventDefault();
    e.stopPropagation();
    flash(el);
    var res = { rowSel: pathOf(el), fields: fieldsOf(el) };
    try {
      if (window.Android && Android.picked) Android.picked(JSON.stringify(res));
    } catch (err) {}
  }, true);

  document.addEventListener('touchstart', function (e) {
    var el = e.target;
    if (el && el.nodeType === 1) flash(el);
  }, true);
})();
