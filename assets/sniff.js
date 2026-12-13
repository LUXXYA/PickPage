(function () {
  if (window.__snInstalled) return;
  window.__snInstalled = true;

  function abs(u) {
    try { return new URL(u, location.href).href; } catch (e) { return ''; }
  }
  function add(u) {
    if (!u) return;
    if (!/^https?:/i.test(u)) return;
    try { if (window.Android && Android.addMedia) Android.addMedia(u); } catch (e) {}
  }

  function scan() {
    var els = document.querySelectorAll('video,audio,source,track');
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      ['src', 'data-src', 'data-url'].forEach(function (a) {
        var v = el.getAttribute(a);
        if (v) add(abs(v));
      });
      var poster = el.getAttribute('poster');
      if (poster) add(abs(poster));
    }
    var txt = document.documentElement ? document.documentElement.innerHTML : '';
    var re = /https?:\/\/[^\s"'<>\\)]+\.(?:m3u8|mp4|mp3|m4a|webm|mov|flv)(?:\?[^\s"'<>\\)]*)?/gi;
    var m, n = 0;
    while ((m = re.exec(txt)) !== null && n < 60) {
      add(m[0]);
      n++;
    }
  }

  scan();
  window.addEventListener('load', scan);
  setTimeout(scan, 1500);
  setTimeout(scan, 4000);

  // 视频一播，真正的地址才会出现，监听 play 事件再扫一次
  document.addEventListener('play', scan, true);
})();
