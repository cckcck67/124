package com.cck.vrweb

/**
 * 擋廣告(設定頁開關,預設開):
 * 1. 常見廣告網站的連線直接擋掉(網頁裡的小窗廣告、播放前廣告大多從這些網站來)
 * 2. 網頁自己開新視窗(點一下就跳出廣告頁)擋掉;主畫面要跳到廣告網站也擋掉
 * 3. 浮在網頁上的廣告小框(固定位置、裡面是廣告框架)藏起來
 * 4. 播放器的「跳過廣告 / Skip」按鈕出現時自動按下(網頁裡和播放器框架裡都會找)
 * YouTube 不處理(使用者用 YouTube App 看 VR 影片,也避免違反 YouTube 條款)。
 */
object AdBlock {
    /** 廣告網站(網域結尾比對,子網域也算) */
    private val HOSTS = listOf(
        // Google 廣告
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "imasdk.googleapis.com", "googletagservices.com",
        // 常見廣告聯播網(影片網站常用的小窗、彈出、播放前廣告)
        "exoclick.com", "exosrv.com", "exdynsrv.com", "realsrv.com", "magsrv.com",
        "juicyads.com", "trafficjunky.net", "trafficjunky.com", "trafficstars.com", "tsyndicate.com",
        "popads.net", "popcash.net", "propellerads.com", "onclickads.net", "onclckmn.com",
        "adsterra.com", "adsterratech.com", "hilltopads.net", "hilltopads.com", "clickadu.com",
        "adcash.com", "a-ads.com", "adspyglass.com", "admaven.com", "ad-maven.com",
        "mgid.com", "revcontent.com", "taboola.com", "outbrain.com", "zeropark.com",
        "adnxs.com", "pubmatic.com", "rubiconproject.com", "openx.net", "criteo.com", "criteo.net",
        "amazon-adsystem.com", "adform.net", "smartadserver.com", "33across.com", "yieldmo.com",
        "trafficfactory.biz", "twinrdsrv.com", "adxpansion.com", "plugrush.com", "ero-advertising.com",
        "spotxchange.com", "springserve.com", "vidoomy.com", "aniview.com",
    )

    fun isAd(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return HOSTS.any { h == it || h.endsWith(".$it") }
    }

    fun isYouTube(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "youtube.com" || h.endsWith(".youtube.com") || h.endsWith("youtube-nocookie.com")
    }

    /** 每個網頁(含播放器框架)一開始就執行 */
    const val SCRIPT = """
(function(){
  try {
    var h = location.hostname || '';
    if (/(^|\.)youtube\.com$|youtube-nocookie\.com$/.test(h)) return;
    if (window.__vrAdBlock) return;
    window.__vrAdBlock = 1;
    // 網頁自己開新視窗(彈出廣告)
    try { window.open = function(){ return null; }; } catch (e) {}
    var css = '.adsbygoogle,ins.adsbygoogle,[id^="google_ads"],[id^="div-gpt-ad"],' +
      'iframe[src*="doubleclick"],iframe[src*="exoclick"],iframe[src*="exosrv"],iframe[src*="juicyads"],' +
      'iframe[src*="trafficjunky"],iframe[src*="magsrv"],iframe[src*="adsterra"]{display:none!important}';
    function addCss(){
      if (!document.documentElement || document.getElementById('__vrAdCss')) return;
      var s = document.createElement('style'); s.id = '__vrAdCss'; s.textContent = css;
      (document.head || document.documentElement).appendChild(s);
    }
    function visible(e){
      var r = e.getBoundingClientRect();
      if (r.width < 8 || r.height < 8) return false;
      var st = getComputedStyle(e);
      return st.visibility !== 'hidden' && st.display !== 'none' && st.opacity !== '0';
    }
    // 浮在網頁上的小框:固定位置、不到半個畫面、裡面有框架(廣告)但沒有影片
    function hideFloating(){
      var W = innerWidth, H = innerHeight;
      var all = document.querySelectorAll('body > *, body > * > *');
      for (var i = 0; i < all.length && i < 600; i++) {
        var e = all[i];
        var pos = getComputedStyle(e).position;
        if (pos !== 'fixed' && pos !== 'sticky') continue;
        if (e.__vrKeep) continue;
        var r = e.getBoundingClientRect();
        if (r.width * r.height > W * H * 0.5) continue;
        if (e.querySelector('video')) { e.__vrKeep = 1; continue; }
        if (e.querySelector('iframe') || e.tagName === 'IFRAME') e.style.setProperty('display', 'none', 'important');
      }
    }
    // 跳過廣告按鈕
    var SKIP = /^\s*(skip(\s*ad(s)?)?|跳過(廣告)?|略過(廣告)?|关闭广告|跳过(广告)?)\s*[›>»▶►]*\s*$/i;
    function clickSkip(){
      var c = document.querySelectorAll('button,a,[role="button"],[class*="skip" i],[id*="skip" i]');
      for (var i = 0; i < c.length; i++) {
        var e = c[i], t = (e.innerText || e.textContent || '').trim();
        if (t.length > 20 || !SKIP.test(t) || !visible(e)) continue;
        if (e.disabled || /disabled/i.test(e.className || '')) continue;
        try { e.click(); } catch (x) {}
      }
    }
    // 影片正在播時不掃浮動小框(避免影響播放順暢),只找跳過按鈕
    function playing(){
      var v = document.querySelectorAll('video');
      for (var i = 0; i < v.length; i++) if (!v[i].paused && v[i].readyState > 2) return true;
      return false;
    }
    function tick(){ try { addCss(); if (!playing()) hideFloating(); clickSkip(); } catch (e) {} }
    setInterval(tick, 1500);
    document.addEventListener('DOMContentLoaded', tick);
  } catch (e) {}
})();
"""

    /** 主畫面裡看得到的「跳過」按鈕位置(給 App 用真的點擊按下,有些播放器不接受程式點擊);沒有回傳 null */
    const val FIND_SKIP = """
(function(){
  var h = location.hostname || '';
  if (/(^|\.)youtube\.com$/.test(h)) return null;
  var SKIP = /^\s*(skip(\s*ad(s)?)?|跳過(廣告)?|略過(廣告)?|跳过(广告)?)\s*[›>»▶►]*\s*$/i;
  var c = document.querySelectorAll('button,a,[role="button"],[class*="skip" i],[id*="skip" i]');
  var W = innerWidth, H = innerHeight;
  for (var i = 0; i < c.length; i++) {
    var e = c[i], t = (e.innerText || e.textContent || '').trim();
    if (t.length > 20 || !SKIP.test(t)) continue;
    var r = e.getBoundingClientRect();
    if (r.width < 8 || r.height < 8 || r.right < 0 || r.bottom < 0 || r.left > W || r.top > H) continue;
    return [(r.left + r.width / 2) / W, (r.top + r.height / 2) / H];
  }
  return null;
})()
"""
}
