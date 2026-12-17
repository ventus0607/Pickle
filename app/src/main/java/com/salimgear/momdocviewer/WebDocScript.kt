package com.salimgear.momdocviewer

/**
 * JavaScript injected into the WebView after every HTML document load (v1.7).
 *
 * Provides:
 *  - exact in-page search highlighting (all hits soft yellow `mark.sb-hit`, the current hit
 *    orange `.sb-cur`) that also works when a word is split across formatting spans,
 *  - the pen drawing layer (`#sb-pen-layer` with an SVG overlay) used while 펜 mode is on.
 *
 * Text selection / copy is the WebView's own long-press selection (the page CSS enables
 * `user-select: text`); no touch handler intercepts it while pen mode is off.
 */
object WebDocScript {

    val JS: String = """
(function(){
  if (window.__sbDoc && window.__sbDoc.ready) return;
  var D = {};
  D.ready = true;
  D.matches = [];
  D.index = -1;

  function isSpace(ch){
    return ch === ' ' || ch === '\n' || ch === '\r' || ch === '\t' || ch === '\u00A0' ||
      ch === '\u2007' || ch === '\u202F' || /\s/.test(ch);
  }
  function normChar(ch){
    var code = ch.charCodeAt(0);
    if (code === 0x2010 || code === 0x2011 || code === 0x2012 || code === 0x2013 ||
        code === 0x2014 || code === 0x2212 || code === 0xFE63 || code === 0xFF0D) return '-';
    if (code === 0xA0 || code === 0x2007 || code === 0x202F) return ' ';
    if (ch >= 'A' && ch <= 'Z') return String.fromCharCode(code + 32);
    return ch;
  }

  function clearMarks(){
    var marks = Array.prototype.slice.call(document.querySelectorAll('mark.sb-hit'));
    for (var i = 0; i < marks.length; i++) {
      var m = marks[i];
      var p = m.parentNode;
      if (!p) continue;
      while (m.firstChild) p.insertBefore(m.firstChild, m);
      p.removeChild(m);
      try { if (p.normalize) p.normalize(); } catch (e) {}
    }
  }

  var BLOCK_RE = /^(P|DIV|TD|TH|LI|H1|H2|H3|H4|H5|H6|PRE|BLOCKQUOTE|SECTION|ARTICLE|TR|TABLE|UL|OL|BODY|CAPTION|FIGCAPTION|DD|DT|HEADER|FOOTER|MAIN|ASIDE|NAV|FIGURE)$/;
  function isSkippedTag(tag){
    return tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT' || tag === 'TEXTAREA' || tag === 'SVG';
  }
  function collectInline(node, out){
    for (var c = node.firstChild; c; c = c.nextSibling) {
      if (c.nodeType === 3) {
        out.push(c);
      } else if (c.nodeType === 1) {
        var tag = c.tagName ? c.tagName.toUpperCase() : '';
        if (isSkippedTag(tag)) continue;
        if (tag === 'BR') { out.push(null); continue; }
        if (BLOCK_RE.test(tag)) continue;
        if (c.id === 'sb-pen-layer') continue;
        collectInline(c, out);
      }
    }
  }
  function collectBlocks(){
    var blocks = [];
    var walk = function(el){
      var tag = el.tagName ? el.tagName.toUpperCase() : '';
      if (isSkippedTag(tag)) return;
      if (el.id === 'sb-pen-layer') return;
      if (BLOCK_RE.test(tag)) {
        var nodes = [];
        collectInline(el, nodes);
        if (nodes.length) blocks.push(nodes);
      }
      for (var c = el.firstChild; c; c = c.nextSibling) {
        if (c.nodeType === 1) walk(c);
      }
    };
    if (document.body) walk(document.body);
    return blocks;
  }

  function searchBlock(nodes, needle){
    var raw = '';
    var nodeOf = [];
    var offOf = [];
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      if (n === null) { raw += ' '; nodeOf.push(null); offOf.push(-1); continue; }
      var data = n.data || '';
      for (var j = 0; j < data.length; j++) {
        raw += data.charAt(j);
        nodeOf.push(n);
        offOf.push(j);
      }
    }
    var hay = '';
    var map = [];
    for (var k = 0; k < raw.length; k++) {
      var nc = normChar(raw.charAt(k));
      if (isSpace(nc)) continue;
      hay += nc;
      map.push(k);
    }
    if (hay.length === 0) return [];
    var res = [];
    var from = 0;
    while (from <= hay.length - needle.length) {
      var idx = hay.indexOf(needle, from);
      if (idx < 0) break;
      var os = map[idx];
      var oe = map[idx + needle.length - 1] + 1;
      var ranges = [];
      var curNode = null, curStart = -1, curEnd = -1;
      for (var r = os; r < oe; r++) {
        var nd = nodeOf[r];
        if (nd === null) continue;
        var off = offOf[r];
        if (nd === curNode && off === curEnd) {
          curEnd = off + 1;
        } else {
          if (curNode !== null) ranges.push({node: curNode, start: curStart, end: curEnd});
          curNode = nd; curStart = off; curEnd = off + 1;
        }
      }
      if (curNode !== null) ranges.push({node: curNode, start: curStart, end: curEnd});
      if (ranges.length) res.push(ranges);
      from = idx + needle.length;
    }
    return res;
  }

  function findAll(query){
    var needle = '';
    for (var i = 0; i < query.length; i++) {
      var nc = normChar(query.charAt(i));
      if (!isSpace(nc)) needle += nc;
    }
    if (needle.length === 0) return [];
    var blocks = collectBlocks();
    var matches = [];
    for (var b = 0; b < blocks.length; b++) {
      var found = searchBlock(blocks[b], needle);
      for (var f = 0; f < found.length; f++) matches.push(found[f]);
    }
    var perNode = [];
    var nodeMap = new Map();
    for (var mi = 0; mi < matches.length; mi++) {
      var ranges = matches[mi];
      for (var r = 0; r < ranges.length; r++) {
        var rg = ranges[r];
        var entry = nodeMap.get(rg.node);
        if (!entry) {
          entry = {node: rg.node, items: []};
          nodeMap.set(rg.node, entry);
          perNode.push(entry);
        }
        entry.items.push({start: rg.start, end: rg.end, mi: mi});
      }
    }
    var markByMatch = [];
    for (var m = 0; m < matches.length; m++) markByMatch.push([]);
    for (var e = 0; e < perNode.length; e++) {
      var en = perNode[e];
      var items = en.items.slice().sort(function(a, b){ return b.start - a.start; });
      for (var it = 0; it < items.length; it++) {
        var item = items[it];
        var node = en.node;
        if (item.end > node.length) continue;
        try {
          var tail = node.splitText(item.start);
          var spanLen = item.end - item.start;
          var mid = (spanLen >= tail.length) ? tail : tail.splitText(spanLen);
          var mark = document.createElement('mark');
          mark.className = 'sb-hit';
          mark.setAttribute('data-sb-m', String(item.mi));
          mid.parentNode.insertBefore(mark, mid);
          mark.appendChild(mid);
          markByMatch[item.mi].push(mark);
        } catch (err) {}
      }
    }
    var groups = [];
    for (var g = 0; g < markByMatch.length; g++) {
      var arr = markByMatch[g];
      if (!arr.length) continue;
      arr.sort(function(a, b){
        try {
          var pos = a.compareDocumentPosition(b);
          if (pos & Node.DOCUMENT_POSITION_FOLLOWING) return -1;
          if (pos & Node.DOCUMENT_POSITION_PRECEDING) return 1;
        } catch (err) {}
        return 0;
      });
      groups.push(arr);
    }
    return groups;
  }

  D.setCurrent = function(i){
    var n = D.matches.length;
    if (n === 0) { D.index = -1; return; }
    i = ((i % n) + n) % n;
    D.index = i;
    for (var m = 0; m < n; m++) {
      var arr = D.matches[m];
      var cls = (m === i) ? 'sb-hit sb-cur' : 'sb-hit';
      for (var j = 0; j < arr.length; j++) arr[j].className = cls;
    }
    var first = D.matches[i][0];
    if (first && first.scrollIntoView) {
      try { first.scrollIntoView({behavior: 'smooth', block: 'center'}); }
      catch (e) { try { first.scrollIntoView(); } catch (e2) {} }
    }
  };

  D.search = function(query){
    clearMarks();
    D.matches = [];
    D.index = -1;
    if (!query || !String(query).trim()) return '0:-1';
    try { D.matches = findAll(String(query)); } catch (e) { D.matches = []; }
    if (!D.matches.length) return '0:-1';
    D.setCurrent(0);
    return D.matches.length + ':' + D.index;
  };

  D.nav = function(delta){
    if (!D.matches || !D.matches.length) return '0:-1';
    D.setCurrent((D.index < 0 ? 0 : D.index) + (Number(delta) || 0));
    return D.matches.length + ':' + D.index;
  };

  D.clear = function(){
    clearMarks();
    D.matches = [];
    D.index = -1;
  };

  // ---- 펜 레이어 -------------------------------------------------------------------------
  var pen = {
    enabled: false,
    color: '#1565C0',
    width: 4,
    strokes: [],
    active: null,
    layer: null,
    svg: null,
    init: function(){
      if (!document.body) return;
      if (!pen.layer) {
        var layer = document.createElement('div');
        layer.id = 'sb-pen-layer';
        var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        svg.setAttribute('id', 'sb-pen-svg');
        layer.appendChild(svg);
        document.body.appendChild(layer);
        layer.addEventListener('touchstart', function(ev){ pen.onStart(ev); }, {passive: false});
        layer.addEventListener('touchmove', function(ev){ pen.onMove(ev); }, {passive: false});
        layer.addEventListener('touchend', function(ev){ pen.onEnd(ev); }, {passive: false});
        layer.addEventListener('touchcancel', function(ev){ pen.onEnd(ev); }, {passive: false});
        pen.layer = layer;
        pen.svg = svg;
      }
      var docEl = document.documentElement;
      var w = Math.max(docEl.scrollWidth, document.body.scrollWidth, window.innerWidth || 0);
      var h = Math.max(docEl.scrollHeight, document.body.scrollHeight, window.innerHeight || 0);
      pen.layer.style.width = w + 'px';
      pen.layer.style.height = h + 'px';
      pen.svg.setAttribute('width', String(w));
      pen.svg.setAttribute('height', String(h));
      pen.svg.setAttribute('viewBox', '0 0 ' + w + ' ' + h);
    },
    onStart: function(ev){
      if (!pen.enabled) return;
      if (ev.cancelable) ev.preventDefault();
      if (!ev.touches || ev.touches.length !== 1) return;
      var t = ev.touches[0];
      pen.begin(t.pageX, t.pageY);
    },
    onMove: function(ev){
      if (!pen.enabled) return;
      if (ev.cancelable) ev.preventDefault();
      if (!pen.active || !ev.touches || ev.touches.length !== 1) return;
      var t = ev.touches[0];
      pen.add(t.pageX, t.pageY);
    },
    onEnd: function(ev){
      if (!pen.enabled) return;
      if (ev.cancelable) ev.preventDefault();
      pen.finish();
    },
    begin: function(x, y){
      var el = document.createElementNS('http://www.w3.org/2000/svg', 'polyline');
      el.setAttribute('stroke', pen.color);
      el.setAttribute('stroke-width', String(pen.width));
      el.setAttribute('points', x.toFixed(1) + ',' + y.toFixed(1));
      pen.svg.appendChild(el);
      pen.active = {color: pen.color, width: pen.width, points: [[x, y]], el: el};
    },
    add: function(x, y){
      var a = pen.active;
      if (!a) return;
      var last = a.points[a.points.length - 1];
      var dx = x - last[0];
      var dy = y - last[1];
      if (dx * dx + dy * dy < 2.25) return;
      if (a.points.length >= 4000) return;
      a.points.push([x, y]);
      a.el.setAttribute('points', a.el.getAttribute('points') + ' ' + x.toFixed(1) + ',' + y.toFixed(1));
    },
    finish: function(){
      var a = pen.active;
      pen.active = null;
      if (!a) return;
      if (a.points.length === 0) {
        if (a.el.parentNode) a.el.parentNode.removeChild(a.el);
        return;
      }
      pen.strokes.push({color: a.color, width: a.width, points: a.points, el: a.el});
      var parts = [];
      for (var i = 0; i < a.points.length; i++) {
        parts.push(a.points[i][0].toFixed(1) + ',' + a.points[i][1].toFixed(1));
      }
      try {
        if (window.SbPen) window.SbPen.onStroke(a.color, String(a.width), parts.join(' '));
      } catch (e) {}
    },
    undo: function(){
      var a = pen.strokes.pop();
      if (!a) return 'false';
      if (a.el && a.el.parentNode) a.el.parentNode.removeChild(a.el);
      try { if (window.SbPen) window.SbPen.onUndo(); } catch (e) {}
      return 'true';
    },
    clearAll: function(){
      pen.strokes = [];
      if (pen.svg) { while (pen.svg.firstChild) pen.svg.removeChild(pen.svg.firstChild); }
      try { if (window.SbPen) window.SbPen.onClear(); } catch (e) {}
    },
    load: function(list){
      pen.init();
      if (!pen.svg) return;
      while (pen.svg.firstChild) pen.svg.removeChild(pen.svg.firstChild);
      pen.strokes = [];
      if (!list) return;
      for (var i = 0; i < list.length; i++) {
        var s = list[i];
        if (!s || !s.points) continue;
        var el = document.createElementNS('http://www.w3.org/2000/svg', 'polyline');
        var col = s.color || '#1565C0';
        var wid = Number(s.width) || 4;
        el.setAttribute('stroke', col);
        el.setAttribute('stroke-width', String(wid));
        var parts = [];
        var pts = [];
        for (var j = 0; j < s.points.length; j++) {
          var p = s.points[j];
          var x = Number(p[0]);
          var y = Number(p[1]);
          pts.push([x, y]);
          parts.push(x.toFixed(1) + ',' + y.toFixed(1));
        }
        el.setAttribute('points', parts.join(' '));
        pen.svg.appendChild(el);
        pen.strokes.push({color: col, width: wid, points: pts, el: el});
      }
    },
    setEnabled: function(on){
      pen.enabled = !!on;
      pen.init();
      if (pen.layer) pen.layer.className = on ? 'on' : '';
      if (!on) pen.active = null;
    },
    setColor: function(c){ pen.color = c; },
    setWidth: function(w){ pen.width = Number(w) || 4; }
  };

  window.__sbDoc = D;
  window.__sbDocSearch = function(q){ return D.search(q); };
  window.__sbDocSearchNav = function(d){ return D.nav(d); };
  window.__sbDocSearchClear = function(){ D.clear(); };
  window.__sbDocPen = pen;
  window.__sbDocPenSetEnabled = function(on){ pen.setEnabled(!!on); };
  window.__sbDocPenColor = function(c){ pen.setColor(c); };
  window.__sbDocPenWidth = function(w){ pen.setWidth(w); };
  window.__sbDocPenLoad = function(list){ pen.load(list); };
  window.__sbDocPenUndo = function(){ return pen.undo(); };
  window.__sbDocPenClear = function(){ pen.clearAll(); };
})();
""".trimIndent()
}
